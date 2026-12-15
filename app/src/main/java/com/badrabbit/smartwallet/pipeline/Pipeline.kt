package com.badrabbit.smartwallet.pipeline

import androidx.room.withTransaction
import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.RawNotificationEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.MerchantNormalizer
import com.badrabbit.smartwallet.domain.isBankKey
import com.badrabbit.smartwallet.domain.packageOfKey
import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.RECEIPT_PACKAGE
import com.badrabbit.smartwallet.domain.RECEIPT_SOURCE
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.STATEMENT_SOURCE
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.domain.sourceKey
import com.badrabbit.smartwallet.domain.SourceKind
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.parse.BankText
import com.badrabbit.smartwallet.parse.Parsers
import com.badrabbit.smartwallet.parse.Templates
import com.badrabbit.smartwallet.receipt.ReceiptParser
import com.badrabbit.smartwallet.statement.StatementRow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/** Итог загрузки выписки: сколько операций добавлено, сколько уже было, сколько строк не поняты. */
data class StatementResult(val added: Int, val existing: Int, val skipped: Int)

enum class IngestOutcome { NOT_WHITELISTED, DUPLICATE, PARSED, MERGED, IGNORED, FAILED }

/**
 * Конвейер из спеки §3:
 * SourceFilter → RawStore → Parser → Normalizer → Deduplicator → Categorizer → transactions.
 */
class Pipeline(
    private val db: AppDatabase,
    /** Название источника из настроек: так называется счёт, который создаётся для нового банка. */
    private val labelOf: (packageName: String) -> String = { it },
    /**
     * Белый список из настроек: вид источника по пакету и каналу, null — источник не подключён.
     * Всё, что не прошло, отбрасывается и нигде не хранится.
     */
    private val kindOf: (packageName: String, channelId: String?) -> SourceKind?,
) {
    private val accountDao = db.accountDao()
    private val cardDao = db.cardDao()
    private val templateDao = db.templateDao()
    private val mutex = Mutex()
    private val rawDao = db.rawDao()
    private val txDao = db.transactionDao()

    suspend fun ingest(n: RawNotification): IngestOutcome = ingestWithTx(n).first

    /** То же, что [ingest], плюс id операции, которая записана или дополнена. */
    suspend fun ingestWithTx(n: RawNotification): Pair<IngestOutcome, Long?> {
        if (kindOf(n.packageName, n.channelId) == null) return IngestOutcome.NOT_WHITELISTED to null
        return mutex.withLock {
            storedId = null
            ingestLocked(n) to storedId
        }
    }

    /** id операции из последнего разбора; читается и пишется только под [mutex]. */
    private var storedId: Long? = null

    private suspend fun ingestLocked(n: RawNotification): IngestOutcome = run {
        run {
            db.withTransaction {
                if (isRepeat(n)) return@withTransaction IngestOutcome.DUPLICATE
                val entity = RawNotificationEntity(
                    packageName = n.packageName, channelId = n.channelId, title = n.title, text = n.text,
                    bigText = n.bigText, subText = n.subText, postTime = n.postTime.toEpochMilli(), sbnKey = n.sbnKey,
                )
                val id = rawDao.insert(entity)
                if (id == -1L) return@withTransaction IngestOutcome.DUPLICATE // тот же sbn_key + post_time
                process(entity.copy(id = id))
            }
        }
    }

    /**
     * Квитанция, которой поделились с приложением: [text] — текст, распознанный с картинки.
     * Одна и та же квитанция (по номеру, а если его нет — по тексту) второй раз не записывается.
     */
    suspend fun ingestReceipt(text: String, now: Long = System.currentTimeMillis()): IngestOutcome {
        val key = "receipt:" + (ReceiptParser.receiptNumber(text) ?: text.hashCode().toString())
        return mutex.withLock {
            db.withTransaction {
                if (rawDao.latestByKey(key) != null) return@withTransaction IngestOutcome.DUPLICATE
                val entity = RawNotificationEntity(
                    packageName = RECEIPT_PACKAGE, channelId = null, title = null, text = text,
                    bigText = null, subText = null, postTime = now, sbnKey = key,
                )
                val id = rawDao.insert(entity)
                if (id == -1L) return@withTransaction IngestOutcome.DUPLICATE
                process(entity.copy(id = id))
            }
        }
    }

    /**
     * Загрузка выписки. У строки выписки есть только дата, поэтому сверка идёт по дню:
     * если на этот день уже есть столько же операций на ту же сумму в ту же сторону
     * (из уведомлений, квитанций, прошлой выписки или внесённых вручную), новые не создаются.
     * Добавляется только недостающее, так что одну и ту же выписку можно загружать сколько угодно раз.
     */
    suspend fun importStatement(rows: List<StatementRow>, text: String? = null): StatementResult = mutex.withLock {
        db.withTransaction {
            val rules = db.ruleDao().all()
            val accountId = text?.let { accountByName(it) } ?: soleBankAccount()
            val cashId = cashAccount()
            var added = 0
            var existing = 0
            // Выписка идёт от новых операций к старым: запоминаем место строки внутри её дня.
            val orderInDay = HashMap<java.time.LocalDate, Int>()
            val known = rows.filter { it.kind != null }.map { r -> r to orderInDay.merge(r.date, 1, Int::plus)!! }

            for ((key, group) in known.groupBy { (r, _) -> StatementKey(r.date, r.amountMinor, r.currency, r.incoming) }) {
                val dayStart = key.date.atStartOfDay(ALMATY).toInstant().toEpochMilli()
                val dayEnd = key.date.plusDays(1).atStartOfDay(ALMATY).toInstant().toEpochMilli()
                val present = txDao.byAmountBetween(key.amountMinor, key.currency, dayStart, dayEnd)
                    .filter { fits(it.kind, key.incoming) }
                    .toMutableList()
                val missing = group.toMutableList()
                // Сначала снимаем пары с тем же получателем, потом остальные совпадения по сумме.
                missing.removeAll { (r, _) -> present.firstOrNull { it.merchantKey == MerchantNormalizer.key(r.details) }?.also(present::remove) != null }
                repeat(minOf(present.size, missing.size)) { missing.removeAt(missing.lastIndex) }
                existing += group.size - missing.size

                for ((r, order) in missing) {
                    val merchantKey = MerchantNormalizer.key(r.details)
                    txDao.insert(
                        TransactionEntity(
                            source = STATEMENT_SOURCE,
                            kind = r.kind!!,
                            amountMinor = r.amountMinor,
                            currency = r.currency,
                            merchantRaw = r.details,
                            merchantKey = merchantKey,
                            cardMask = null,
                            // Времени в выписке нет: ставим полдень и разводим операции дня по секундам.
                            occurredAt = dayStart + NOON_MS - order * 1000L,
                            categoryId = Categorizer.categorize(merchantKey, rules),
                            accountId = accountId,
                            toAccountId = cashId.takeIf { r.kind == TxKind.WITHDRAWAL },
                        ),
                    )
                    added++
                }
            }
            StatementResult(added, existing, skipped = rows.size - known.size)
        }
    }

    private data class StatementKey(val date: java.time.LocalDate, val amountMinor: Long, val currency: String, val incoming: Boolean)

    /** Подходит ли уже записанная операция к строке выписки по направлению денег. Отказ не сверяется. */
    private fun fits(kind: TxKind, incoming: Boolean): Boolean = when (kind) {
        TxKind.PURCHASE, TxKind.FEE, TxKind.TRANSFER_OUT -> !incoming
        TxKind.TRANSFER_IN, TxKind.TOPUP, TxKind.CASHBACK, TxKind.REFUND -> incoming
        TxKind.OWN_TRANSFER -> true
        TxKind.WITHDRAWAL -> !incoming
        TxKind.DECLINED -> false
    }

    /**
     * Идемпотентность (спека §7): то же уведомление, обновлённое системой (тот же ключ,
     * тот же текст, почти то же время), не должно породить вторую запись.
     */
    private suspend fun isRepeat(n: RawNotification): Boolean {
        val last = rawDao.latestByKey(n.sbnKey) ?: return false
        val postTime = n.postTime.toEpochMilli()
        if (last.postTime == postTime) return true
        return last.title == n.title && last.text == n.text && last.bigText == n.bigText &&
            abs(last.postTime - postTime) <= REPOST_WINDOW_MS
    }

    private suspend fun fromTemplate(n: RawNotification): ParseResult? {
        val text = Templates.textOf(n)
        for (t in templateDao.forPackage(n.packageName)) {
            val e = Templates.compile(t.sample, Templates.decode(t.marks))?.extract(text) ?: continue
            return ParseResult.Parsed(Templates.toTx(t.kind, e, n))
        }
        return null
    }

    /**
     * После сохранения шаблона: заново разбирает уведомления приложения, которые раньше
     * не разобрались или были пропущены. Возвращает, сколько из них стали операциями.
     */
    suspend fun retryUnparsed(packageName: String): Int = mutex.withLock {
        db.withTransaction {
            rawDao.unparsedOf(packageName).count { process(it).let { r -> r == IngestOutcome.PARSED || r == IngestOutcome.MERGED } }
        }
    }

    /** Разбор одного сырого уведомления и запись результата. Вызывать внутри транзакции БД. */
    private suspend fun process(raw: RawNotificationEntity): IngestOutcome {
        val n = raw.toDomain()
        val receipt = n.packageName == RECEIPT_PACKAGE
        val kind = if (receipt) null else kindOf(n.packageName, n.channelId)
        if (!receipt && kind == null) {
            rawDao.setStatus(raw.id, ParseStatus.IGNORED, 0, "источник отключён или удалён")
            return IngestOutcome.IGNORED
        }
        val parser = if (kind == null) ReceiptParser else Parsers.forKind(kind)
        // Шаблон, собранный по образцу, точнее общего разбора: сначала пробуем его.
        val byTemplate = if (receipt) null else fromTemplate(n)
        val result = byTemplate ?: runCatching { parser.parse(n) }
            .getOrElse { ParseResult.Failed("ошибка парсера: ${it.javaClass.simpleName}") }

        return when (result) {
            is ParseResult.Ignored -> {
                rawDao.setStatus(raw.id, ParseStatus.IGNORED, parser.version, result.reason)
                IngestOutcome.IGNORED
            }
            is ParseResult.Failed -> {
                rawDao.setStatus(raw.id, ParseStatus.FAILED, parser.version, result.reason)
                IngestOutcome.FAILED
            }
            is ParseResult.Parsed -> {
                val tx = result.tx
                val key = if (kind == null) RECEIPT_SOURCE else sourceKey(kind, n.packageName)
                val new = TransactionEntity(
                    rawIds = listOf(raw.id),
                    source = key,
                    kind = tx.kind,
                    amountMinor = tx.amountMinor,
                    currency = tx.currency,
                    merchantRaw = tx.merchantRaw?.trim()?.ifEmpty { null },
                    merchantKey = MerchantNormalizer.key(tx.merchantRaw),
                    cardMask = tx.cardMask?.takeLast(4),
                    occurredAt = tx.occurredAt.toEpochMilli(),
                    categoryId = null,
                    availableMinor = tx.availableMinor,
                ).let { it.copy(accountId = accountFor(it, n.body, n.title), toAccountId = cashAccount().takeIf { _ -> it.kind == TxKind.WITHDRAWAL }) }
                val rules = db.ruleDao().all()
                val target = Deduplicator.findTarget(
                    new,
                    txDao.dedupCandidates(
                        new.amountMinor, new.currency,
                        new.occurredAt - Deduplicator.WINDOW_MS, new.occurredAt + Deduplicator.WINDOW_MS,
                    ).filter { sameMoney(it, new) },
                )
                rawDao.setStatus(raw.id, ParseStatus.PARSED, parser.version, null)
                if (target != null) {
                    val merged = Deduplicator.merge(target, new)
                    txDao.update(merged.copy(categoryId = merged.categoryId ?: Categorizer.categorize(merged.merchantKey, rules)))
                    seedOpening(merged)
                    storedId = merged.id
                    IngestOutcome.MERGED
                } else {
                    storedId = txDao.insert(new.copy(categoryId = Categorizer.categorize(new.merchantKey, rules)))
                    seedOpening(new)
                    IngestOutcome.PARSED
                }
            }
        }
    }

    /**
     * Банк операции. У уведомления банка это его приложение. Кошелёк банк не называет, поэтому
     * берём банк счёта, к которому привязана карта; не привязана — банк неизвестен, гадать не будем.
     * У квитанции — банк счёта, найденного по её тексту.
     */
    private suspend fun bankOf(tx: TransactionEntity): String? {
        tx.mergedSources.firstOrNull(::isBankKey)?.let { return packageOfKey(it) }
        val wallet = tx.source.startsWith(SourceKind.WALLET.name + ":")
        val accountId = if (wallet) tx.cardMask?.let { cardDao.byMask(it) }?.accountId else tx.accountId
        return accountId?.let { accountDao.byId(it) }?.packageName
    }

    /**
     * Два уведомления считаются одной операцией, только если они про одни и те же деньги:
     * та же карта либо тот же банк. Иначе две покупки на одинаковую сумму с разных карт слиплись бы.
     */
    private suspend fun sameMoney(a: TransactionEntity, b: TransactionEntity): Boolean {
        if (a.cardMask != null && a.cardMask == b.cardMask) return true
        val bank = bankOf(a) ?: return false
        return bank == bankOf(b)
    }

    /** Счёт банка по пакету его приложения; для нового банка счёт создаётся сам. */
    private suspend fun bankAccount(packageName: String, product: String?): Long {
        val own = accountDao.all().filter { it.kind == AccountKind.BANK && it.packageName == packageName }
        own.firstOrNull { it.product == product }?.let { return it.id }
        if (product != null) {
            // Заголовок уведомления может совпадать с названием счёта или карты, заведённых вручную.
            own.firstOrNull { it.name.equals(product, ignoreCase = true) }?.let { return it.id }
            val ids = own.map { it.id }.toSet()
            cardDao.all().firstOrNull { it.accountId in ids && it.name.equals(product, ignoreCase = true) }?.let { return it.accountId }
        } else {
            // Банк не называет продукт: если счёт у него один, это он.
            own.singleOrNull()?.let { return it.id }
        }
        return accountDao.insert(AccountEntity(name = product ?: labelOf(packageName), kind = AccountKind.BANK, packageName = packageName, product = product))
    }

    /**
     * Название продукта — заголовок уведомления, если это именно название («Kaspi Gold»),
     * а не тип операции или сумма (некоторые банки пишут в заголовке «Покупка»).
     */
    private fun productOf(title: String?): String? = title?.trim()?.takeIf {
        it.length in 2..30 && BankText.classify(it) == null && AmountParser.findAll(it).isEmpty()
    }

    private suspend fun soleBankAccount(): Long? = accountDao.all().singleOrNull { it.kind == AccountKind.BANK }?.id

    private suspend fun cashAccount(): Long? = accountDao.all().firstOrNull { it.kind == AccountKind.CASH }?.id

    /**
     * Счёт, чьё название встречается в тексте квитанции или выписки: сначала ищем название целиком
     * («Kaspi Gold»), потом по первому слову — если так называется только один счёт.
     */
    private suspend fun accountByName(text: String): Long? {
        val banks = accountDao.all().filter { it.kind == AccountKind.BANK && it.name.trim().length >= 3 }
        banks.firstOrNull { text.contains(it.name.trim(), ignoreCase = true) }?.let { return it.id }
        return banks.singleOrNull { a ->
            val word = a.name.trim().substringBefore(' ').substringBefore('.')
            word.length >= 3 && text.contains(word, ignoreCase = true)
        }?.id
    }

    /**
     * К какому счёту отнести операцию. Банк — по своему приложению. Кошелёк сам банк не называет:
     * берём счёт прошлой операции по той же карте. Квитанция — по названию банка в тексте.
     * Если подсказок нет, а банк подключён один, то это он.
     */
    private suspend fun accountFor(tx: TransactionEntity, text: String?, title: String? = null): Long? {
        val pkg = packageOfKey(tx.source)
        // Номер карты — самая точная подсказка: карта привязана к счёту.
        tx.cardMask?.let { cardDao.byMask(it) }?.let { return it.accountId }
        if (isBankKey(tx.source) && pkg != null) return bankAccount(pkg, productOf(title))
        return tx.cardMask?.let { txDao.accountOfCard(it) } ?: text?.let { accountByName(it) } ?: soleBankAccount()
    }

    /**
     * Карта запоминается сама, когда банк подтвердил операцию с её номером: либо банк сам написал
     * цифры, либо его уведомление склеилось с уведомлением кошелька.
     */
    private suspend fun learnCard(tx: TransactionEntity) {
        val mask = tx.cardMask ?: return
        if (tx.mergedSources.none(::isBankKey) || cardDao.byMask(mask) != null) return
        val account = tx.accountId?.let { accountDao.byId(it) } ?: return
        cardDao.upsert(com.badrabbit.smartwallet.data.CardEntity(accountId = account.id, name = account.name, mask = mask))
    }

    /**
     * Первый остаток счёта берём из уведомления банка: если начальная сумма ещё не задана,
     * а банк написал «Доступно», отсчёт начинается с этой операции.
     */
    private suspend fun seedOpening(tx: TransactionEntity) {
        learnCard(tx)
        val available = tx.availableMinor ?: return
        val account = tx.accountId?.let { accountDao.byId(it) } ?: return
        if (account.openingMinor != null) return
        accountDao.update(account.copy(openingMinor = available - Money.effect(tx, account.id), openingAt = tx.occurredAt))
    }

    /** Операции, записанные до появления счетов, разносим по счетам. Ручные не трогаем. */
    suspend fun assignAccounts(): Int = mutex.withLock {
        db.withTransaction {
            var n = 0
            for (tx in txDao.withoutAccount()) {
                val title = tx.rawIds.firstNotNullOfOrNull { rawDao.byId(it) }?.title
                val accountId = accountFor(tx, null, title) ?: continue
                txDao.update(tx.copy(accountId = accountId, toAccountId = tx.toAccountId ?: cashAccount().takeIf { tx.kind == TxKind.WITHDRAWAL }))
                n++
            }
            n
        }
    }

    /**
     * «Перепарсить сырые за период» (спека §5). Автоматические транзакции, построенные на этих
     * пушах, пересобираются заново; выбранные вручную категории и заметки сохраняются.
     * Записи, которые пользователь правил руками, и ручные траты не трогаются.
     * Возвращает число обработанных уведомлений.
     */
    suspend fun reparse(from: Long, to: Long): Int = mutex.withLock {
        db.withTransaction {
            val toProcess = LinkedHashMap<Long, RawNotificationEntity>()
            val keep = HashMap<Long, Pair<Long?, String?>>() // raw id → (категория, заметка)
            val drop = HashSet<Long>()
            val frozen = HashSet<Long>() // raw id записей, которые трогать нельзя

            val inPeriod = rawDao.inPeriod(from, to)
                .filter { it.parseStatus != ParseStatus.RESOLVED && it.parseStatus != ParseStatus.DISMISSED }
            for (raw in inPeriod) {
                for (tx in txDao.byRawId(raw.id)) {
                    if (tx.isManual || tx.userEdited) {
                        frozen += tx.rawIds
                    } else if (drop.add(tx.id)) {
                        // Склеенная транзакция может ссылаться на пуш за границей периода — берём и его.
                        for (rawId in tx.rawIds) {
                            keep[rawId] = tx.categoryId to tx.note
                            if (rawId !in toProcess) rawDao.byId(rawId)?.let { toProcess[rawId] = it }
                        }
                    }
                }
                toProcess.putIfAbsent(raw.id, raw)
            }
            frozen.forEach { toProcess.remove(it) }
            if (drop.isNotEmpty()) txDao.deleteByIds(drop.toList())

            val ordered = toProcess.values.sortedWith(compareBy({ it.postTime }, { it.id }))
            for (raw in ordered) process(raw)

            // Возвращаем ручные категории и заметки.
            for ((rawId, saved) in keep) {
                val (categoryId, note) = saved
                if (categoryId == null && note == null) continue
                for (tx in txDao.byRawId(rawId)) {
                    txDao.update(tx.copy(categoryId = categoryId ?: tx.categoryId, note = note ?: tx.note))
                }
            }
            ordered.size
        }
    }

    companion object {
        const val REPOST_WINDOW_MS = 2 * 60 * 1000L
        private const val NOON_MS = 12 * 60 * 60 * 1000L
    }
}
