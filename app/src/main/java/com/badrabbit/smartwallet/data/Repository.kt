package com.badrabbit.smartwallet.data

import androidx.room.withTransaction
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.MatchType
import com.badrabbit.smartwallet.domain.PlanType
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.Money
import com.badrabbit.smartwallet.pipeline.MoneyState
import java.time.LocalDate
import com.badrabbit.smartwallet.domain.MerchantNormalizer
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.MANUAL_SOURCE
import com.badrabbit.smartwallet.pipeline.Categorizer
import com.badrabbit.smartwallet.pipeline.Export
import com.badrabbit.smartwallet.pipeline.Pipeline
import com.badrabbit.smartwallet.pipeline.TxRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.io.Writer

/** Все операции с данными для UI. Агент из «задела на потом» сможет читать transactions отсюда же. */
class Repository(private val db: AppDatabase, val settings: Settings, val pipeline: Pipeline) {
    private val txDao = db.transactionDao()
    private val rawDao = db.rawDao()
    private val categoryDao = db.categoryDao()
    private val ruleDao = db.ruleDao()
    private val accountDao = db.accountDao()
    private val planDao = db.planDao()

    val categories: Flow<List<CategoryEntity>> = categoryDao.observeAll()
    val rules: Flow<List<MerchantRuleEntity>> = ruleDao.observeAll()
    val failedRaws: Flow<List<RawNotificationEntity>> = rawDao.observeFailed()
    val rawCount: Flow<Int> = rawDao.observeCount()
    val ignoredRaws: Flow<List<RawNotificationEntity>> = rawDao.observeIgnored(40)
    val templates: Flow<List<TemplateEntity>> = db.templateDao().observeAll()

    /** Сохраняет шаблон и сразу пробует им то, что раньше не разобралось. Возвращает число новых операций. */
    suspend fun saveTemplate(t: TemplateEntity): Int {
        db.templateDao().upsert(t)
        return pipeline.retryUnparsed(t.packageName)
    }

    suspend fun deleteTemplate(t: TemplateEntity) = db.templateDao().delete(t)

    /** Последние уведомления приложения — чтобы показать, к каким из них подходит шаблон. */
    suspend fun recentRaws(packageName: String): List<RawNotificationEntity> = rawDao.recentOf(packageName, 60)

    val transactions: Flow<List<TxRow>> = combine(txDao.observeAll(), categories) { txs, cats ->
        val byId = cats.associateBy { it.id }
        txs.map { TxRow(it, it.categoryId?.let(byId::get)) }
    }

    val channelSamples: Flow<List<ChannelSampleEntity>> = db.channelSampleDao().observeAll()

    /** Пример уведомления для экрана каналов: в канале остаются только последние [SAMPLES_PER_CHANNEL]. */
    suspend fun recordSample(packageName: String, channelId: String, title: String?, text: String?, postTime: Long) = db.withTransaction {
        val dao = db.channelSampleDao()
        if (dao.insert(ChannelSampleEntity(packageName = packageName, channelId = channelId, title = title, text = text, postTime = postTime)) != -1L) {
            dao.trim(packageName, channelId, SAMPLES_PER_CHANNEL)
        }
    }

    suspend fun removeSource(packageName: String) {
        settings.removeSource(packageName)
        db.channelSampleDao().deleteFor(packageName)
    }

    val accounts: Flow<List<AccountEntity>> = accountDao.observeAll()
    val plans: Flow<List<PlanEntity>> = planDao.observeAll()
    val cards: Flow<List<CardEntity>> = db.cardDao().observeAll()

    /** Карта привязывает последние 4 цифры к счёту. Старые операции с этой картой переносятся на её счёт. */
    suspend fun saveCard(card: CardEntity) = db.withTransaction {
        db.cardDao().upsert(card.copy(name = card.name.trim()))
        txDao.setAccountForCard(card.mask, card.accountId)
    }

    suspend fun deleteCard(card: CardEntity) = db.cardDao().delete(card)

    /** Деньги на сегодня: остатки, обязательное, свободное и ожидаемое. */
    val money: Flow<MoneyState> = combine(transactions, categories, accounts, plans, settings.state) { rows, cats, accs, plans, s ->
        Money.compute(accs, rows, cats, plans, LocalDate.now(ALMATY), s.monthStartDay, s.transferOutIsSpending)
    }

    suspend fun moneyNow(today: LocalDate = LocalDate.now(ALMATY)): MoneyState {
        val cats = categoryDao.all()
        val byId = cats.associateBy { it.id }
        val s = settings.state.value
        return Money.compute(accountDao.all(), txDao.all().map { TxRow(it, it.categoryId?.let(byId::get)) }, cats, planDao.all(), today, s.monthStartDay, s.transferOutIsSpending)
    }

    suspend fun seedDefaults(now: Long = System.currentTimeMillis()) {
        db.withTransaction {
            if (categoryDao.count() == 0) categoryDao.insertAll(DEFAULT_CATEGORIES)
            if (accountDao.all().none { it.kind == AccountKind.CASH }) {
                accountDao.insert(AccountEntity(name = "Наличные", kind = AccountKind.CASH, openingMinor = 0, openingAt = now))
            }
        }
        pipeline.assignAccounts()
    }

    /** Новый счёт или правка. [balanceMinor] — сколько на счёте прямо сейчас: с этой суммы начинается отсчёт. */
    suspend fun saveAccount(account: AccountEntity, balanceMinor: Long?, now: Long = System.currentTimeMillis()) {
        val a = if (balanceMinor != null) account.copy(openingMinor = balanceMinor, openingAt = now) else account
        if (a.id == 0L) accountDao.insert(a) else accountDao.update(a)
    }

    suspend fun deleteAccount(account: AccountEntity) = db.withTransaction {
        txDao.clearAccount(account.id)
        txDao.clearToAccount(account.id)
        db.cardDao().deleteForAccount(account.id)
        accountDao.delete(account)
    }

    /** Расхождение с банком: принять остаток банка как верный и считать дальше от него. */
    suspend fun acceptBankBalance(accountId: Long) = db.withTransaction {
        val account = accountDao.byId(accountId) ?: return@withTransaction
        val state = Money.accountState(account, txDao.all())
        val at = state.bankSaidAt ?: return@withTransaction
        accountDao.update(account.copy(openingMinor = state.bankSaysMinor, openingAt = at + 1))
    }

    suspend fun savePlan(plan: PlanEntity, today: LocalDate = LocalDate.now(ALMATY)) {
        val p = plan.copy(name = plan.name.trim(), merchantKey = MerchantNormalizer.key(plan.merchantKey))
        // Новую зарплату ждём со следующего раза: прошедший срок этого месяца считаем полученным.
        val day = p.dayOfMonth
        if (p.id == 0L) planDao.insert(if (p.type == PlanType.SALARY && day != null) p.copy(doneDay = Money.lastDue(today, day).toEpochDay()) else p)
        else planDao.update(p)
    }

    suspend fun deletePlan(plan: PlanEntity) = db.withTransaction {
        txDao.clearPlan(plan.id)
        planDao.delete(plan)
    }

    /** Операция прошла в счёт обязательного платежа [planId]; null — снять отметку. */
    suspend fun setPurpose(txId: Long, planId: Long?) = txDao.setPlan(txId, planId)

    /** Обязательный платёж из операции: запоминаем получателя, сумму и число, сама операция идёт в его счёт. */
    suspend fun planFromTx(tx: TransactionEntity, type: PlanType) = db.withTransaction {
        val id = planDao.insert(
            PlanEntity(
                type = type, name = tx.merchantRaw?.ifBlank { null } ?: type.title, amountMinor = tx.amountMinor,
                dayOfMonth = java.time.Instant.ofEpochMilli(tx.occurredAt).atZone(ALMATY).dayOfMonth, merchantKey = tx.merchantKey, accountId = tx.accountId,
            ),
        )
        if (type == PlanType.MANDATORY) txDao.setPlan(tx.id, id)
    }

    suspend fun transaction(id: Long): TransactionEntity? = txDao.byId(id)

    /**
     * «Оплачено» или «Получено». Если указан счёт [toAccountId], поступление записывается на него
     * (например зарплата наличными). Разовое ожидаемое поступление после этого исчезает.
     */
    suspend fun markPlanDone(plan: PlanEntity, toAccountId: Long?, today: LocalDate = LocalDate.now(ALMATY), now: Long = System.currentTimeMillis()) = db.withTransaction {
        if (plan.type.isIncome && toAccountId != null) {
            txDao.insert(
                TransactionEntity(
                    source = MANUAL_SOURCE, kind = TxKind.TOPUP, amountMinor = plan.amountMinor, currency = "KZT",
                    merchantRaw = plan.name, merchantKey = MerchantNormalizer.key(plan.name), cardMask = null, occurredAt = now,
                    categoryId = null, isManual = true, userEdited = true, accountId = toAccountId,
                ),
            )
        }
        if (plan.type == PlanType.EXPECTED) planDao.delete(plan) else planDao.update(plan.copy(doneDay = today.toEpochDay()))
    }

    suspend fun unmarkPlan(plan: PlanEntity) = planDao.update(plan.copy(doneDay = null))

    /** Сохранить транзакцию, введённую или исправленную руками. [resolvesRawId] — «неразобранный» пуш, который она закрывает. */
    suspend fun saveTransaction(tx: TransactionEntity, resolvesRawId: Long? = null): Long = db.withTransaction {
        val normalized = tx.copy(
            merchantRaw = tx.merchantRaw?.trim()?.ifEmpty { null },
            merchantKey = MerchantNormalizer.key(tx.merchantRaw),
            note = tx.note?.trim()?.ifEmpty { null },
            // Снятие наличных кладёт деньги в «Наличные», если не выбрано другое.
            toAccountId = when {
                !tx.kind.movesBetweenAccounts -> null
                tx.toAccountId != null -> tx.toAccountId
                tx.kind == TxKind.WITHDRAWAL -> accountDao.all().firstOrNull { it.kind == AccountKind.CASH && it.id != tx.accountId }?.id
                else -> null
            },
        )
        val withCategory = normalized.copy(
            categoryId = normalized.categoryId ?: Categorizer.categorize(normalized.merchantKey, ruleDao.all()),
        )
        if (tx.id == 0L) {
            val isManual = resolvesRawId == null
            val id = txDao.insert(
                withCategory.copy(
                    isManual = isManual,
                    userEdited = true,
                    source = if (isManual) MANUAL_SOURCE else withCategory.source,
                    mergedSources = listOf(if (isManual) MANUAL_SOURCE else withCategory.source),
                    rawIds = listOfNotNull(resolvesRawId),
                ),
            )
            resolvesRawId?.let { rawDao.setStatus(it, ParseStatus.RESOLVED) }
            id
        } else {
            txDao.update(withCategory.copy(userEdited = true))
            tx.id
        }
    }

    suspend fun deleteTransaction(tx: TransactionEntity) = txDao.delete(tx)

    suspend fun setCategory(txId: Long, categoryId: Long?) = txDao.setCategory(txId, categoryId)

    /** «Запомнить для всех покупок в X»: точное правило по merchant_key. */
    suspend fun rememberMerchant(merchantKey: String, categoryId: Long) {
        ruleDao.upsert(MerchantRuleEntity(pattern = merchantKey, matchType = MatchType.EXACT, categoryId = categoryId))
    }

    /** Применить категорию ко всем прошлым покупкам в этом магазине. Возвращает число затронутых. */
    suspend fun applyToPast(merchantKey: String, categoryId: Long): Int = txDao.setCategoryForMerchant(merchantKey, categoryId)

    /** Прогнать правила по всем транзакциям без категории. */
    suspend fun applyRulesToUncategorized(): Int = db.withTransaction {
        val rules = ruleDao.all()
        var n = 0
        for (tx in txDao.uncategorized()) {
            val categoryId = Categorizer.categorize(tx.merchantKey, rules) ?: continue
            txDao.setCategory(tx.id, categoryId)
            n++
        }
        n
    }

    suspend fun saveCategory(c: CategoryEntity) { if (c.id == 0L) categoryDao.insert(c) else categoryDao.update(c) }
    suspend fun deleteCategory(c: CategoryEntity) = categoryDao.delete(c)
    suspend fun saveRule(r: MerchantRuleEntity) { ruleDao.upsert(r) }
    suspend fun deleteRule(r: MerchantRuleEntity) = ruleDao.delete(r)

    suspend fun dismissRaw(rawId: Long) = rawDao.setStatus(rawId, ParseStatus.DISMISSED)

    suspend fun reparse(from: Long, to: Long): Int = pipeline.reparse(from, to)

    /** Политика хранения сырых пушей (спека §11): по умолчанию 90 дней. */
    suspend fun purgeOldRaw(now: Long = System.currentTimeMillis()): Int =
        rawDao.deleteOlderThan(now - settings.state.value.rawRetentionDays * 24L * 60 * 60 * 1000)

    /** [days] — за сколько последних дней; null — все операции. Сначала новые, как в ленте. */
    suspend fun exportCsv(out: Writer, days: Int? = null, now: Long = System.currentTimeMillis()) {
        val cats = categoryDao.all().associateBy { it.id }
        val from = days?.let { now - it * 24L * 60 * 60 * 1000 } ?: Long.MIN_VALUE
        val rows = txDao.all().filter { it.occurredAt >= from }.sortedByDescending { it.occurredAt }
        Export.writeTransactionsCsv(rows.map { TxRow(it, it.categoryId?.let(cats::get)) }, out, accountDao.all().associate { it.id to it.name })
    }

    /** Лента и уведомления за срок одним файлом Excel. [days] — за сколько последних дней; null — всё. */
    suspend fun exportWorkbook(out: java.io.OutputStream, days: Int? = null, now: Long = System.currentTimeMillis()) {
        val cats = categoryDao.all().associateBy { it.id }
        val from = days?.let { now - it * 24L * 60 * 60 * 1000 } ?: Long.MIN_VALUE
        val rows = txDao.all().filter { it.occurredAt >= from }.sortedByDescending { it.occurredAt }
        val raws = rawDao.all().filter { it.postTime >= from }.sortedByDescending { it.postTime }
        Export.writeWorkbook(
            rows.map { TxRow(it, it.categoryId?.let(cats::get)) }, raws, accountDao.all().associate { it.id to it.name },
            { pkg -> settings.source(pkg)?.label ?: pkg }, out,
        )
    }

    suspend fun exportRawSamples(out: Writer) = Export.writeRawSamples(rawDao.all(), out)

    companion object {
        const val SAMPLES_PER_CHANNEL = 5
    }
}
