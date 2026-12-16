package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind

/**
 * Общий разбор банковских пушей (рус/каз/англ): сначала схема «Тип: сумма …», затем слова-признаки.
 * Один на все банки — привязки к конкретным приложениям нет.
 *
 * Правила сверены с опубликованными образцами пушей Halyk, Freedom, Jusan, Forte и БЦК
 * (источники — в README), но не с пушами владельца: после этапа 0 их нужно перепроверить.
 */
internal object BankText {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val declined = rx("отклон|otklon|отказ|недостаточно средств|не удалось|не прошл|превышен лимит|declined|insufficient|қабылданбады|жеткіліксіз")
    private val ownTransfer = rx("между своими|на свой сч[её]т|со своего сч[её]та|с депозита|на депозит|own account|өз шот")
    private val advert = rx("скидк|акци[яи]|розыгрыш|выиграй|успей|предложени|одобрен|оформи|спецпредлож|распродаж|жеңілдік|sale\\b")
    private val login = rx("код|парол|вход в|sms|подтвержд|никому не|code\\b")

    private val otp = rx("никому не|код\\s*:\\s*\\d")
    private val weak = rx("списан\\p{L}*|пополнен\\p{L}*")

    /** Ключевые слова типа операции. При равной позиции в тексте побеждает тот, что выше в списке. */
    private val kinds: List<Pair<TxKind, Regex>> = listOf(
        TxKind.REFUND to rx("возврат|возвращен|отмена (?:операции|покупк)|операция отменена|refund|қайтар"),
        TxKind.CASHBACK to rx("кэшбэк|кешбэк|кэшбек|cashback|бонус\\p{L}* начислен"),
        TxKind.FEE to rx("комисси|commission|\\bfee\\b"),
        TxKind.TRANSFER_IN to rx("перевод от|поступлени|зачислен|вам перев|получен перевод|получили перевод|received|түсті"),
        TxKind.TOPUP to rx("пополнен|top.?up|толтыр|толықтыр"),
        TxKind.TRANSFER_OUT to rx("перевод|перевели|аударым|transfer|\\bsent\\b"),
        TxKind.PURCHASE to rx("покупка|оплат|плат[её]ж|списан|сатып ал|төлем|purchase|payment|\\bpaid\\b"),
    )

    private val balanceBefore = rx("(доступно|остаток|баланс|balans|кэшбэк|лимит|собственные|қолжетімді|қалдық|available|balance)\\s*:?\\s*$")
    private val balanceWord = rx("доступно|остаток|баланс|balans|лимит\\s*:|қолжетімді|қалдық|available|balance")
    private val cardMask = rx("(?:[•*·●x]{1,4}\\s?|\\d[*•]{2}|карт\\p{L}*\\s+(?:№\\s?|[*•]+)?|karta\\s+|card\\s+)(\\d{4})(?!\\d)")
    private val counterparty = rx("(?:получатель|отправитель|кому|от кого|алушы|жіберуші)\\s*:?\\s*|\\bот\\s+|\\bto\\s+|\\bfrom\\s+")
    private val leadIn = rx("^(?:[\\s.,:;—–-]|в\\s|на\\s(?:сумму\\s)?|at\\s|в магазине\\s)+")

    private val reminder = rx("напомина|не забудьте|предстоящ|reminder|еске сал")

    /** Напоминание о будущем платеже: сумма есть, а денег ещё никто не списал. */
    fun isReminder(text: String): Boolean = reminder.containsMatchIn(text)

    fun classify(text: String): TxKind? = when {
        declined.containsMatchIn(text) -> TxKind.DECLINED
        ownTransfer.containsMatchIn(text) -> TxKind.OWN_TRANSFER
        else -> kinds
            .mapNotNull { (kind, re) -> re.find(text)?.let { kind to it.range.first } }
            .minByOrNull { it.second }?.first
    }

    /** Первая сумма операции; суммы после «Доступно/Остаток/Баланс» пропускаются. */
    fun operationAmount(text: String): AmountMatch? = AmountParser.findAll(text).firstOrNull { m ->
        !balanceBefore.containsMatchIn(text.substring(0, m.range.first))
    }

    private val availableBefore = rx("(доступно|остаток|баланс|balans|қолжетімді|қалдық|available|balance)\\s*:?\\s*$")

    /** Остаток после операции, если банк его написал («Доступно: 12 345 ₸»). Только тенге. */
    fun available(text: String): Long? = AmountParser.findAll(text)
        .firstOrNull { m -> availableBefore.containsMatchIn(text.substring(0, m.range.first)) }
        ?.money?.takeIf { it.currency == "KZT" }?.minor

    fun cardMask(text: String): String? = cardMask.find(text)?.groupValues?.get(1)

    /** Магазин (или получатель/отправитель перевода). */
    fun merchant(text: String, amount: AmountMatch, kind: TxKind): String? {
        val after = text.substring(amount.range.last + 1)
        val isTransfer = kind == TxKind.TRANSFER_OUT || kind == TxKind.TRANSFER_IN
        if (isTransfer) {
            counterparty.find(text)?.let { m ->
                cutTail(text.substring(m.range.last + 1))?.let { return it }
            }
        }
        cutTail(after)?.let { return it }
        // «Покупка в MAGNUM на сумму 2 450 ₸» — магазин стоит между ключевым словом и суммой.
        val before = text.substring(0, amount.range.first)
        val keywordEnd = kinds.mapNotNull { (_, re) -> re.find(before)?.range }.minByOrNull { it.first }?.last ?: return null
        val word = before.substring(keywordEnd + 1).dropWhile { it.isLetter() } // хвост слова («оплат|а»)
        return cutTail(word.replace(rx("\\s(?:на сумму|на|for|сумма)\\s*:?\\s*$"), ""))
    }

    /** «Покупка Minutka cooking» → «Minutka cooking»: магазин в заголовке после слова-типа. */
    private fun merchantFromTitle(title: String): String? {
        val end = kinds.mapNotNull { (_, re) -> re.find(title)?.range }.minByOrNull { it.first }?.last ?: return null
        return cutTail(title.substring(end + 1).dropWhile { it.isLetter() }.replace(rx("^\\s*(?:через|по)\\s+\\S+\\s+QR"), ""))
    }

    internal fun cutTail(s: String): String? {
        var t = s.replace(leadIn, "")
        // «…, карта 1111, YANDEX.EDA»: упоминание карты перед магазином пропускаем.
        cardMask.find(t)?.takeIf { it.range.first == 0 }?.let { t = t.substring(it.range.last + 1).replace(leadIn, "") }
        val stops = listOfNotNull(
            Regex("[.!]\\s|\\n|[.!]$").find(t)?.range?.first,
            balanceWord.find(t)?.range?.first,
            cardMask.find(t)?.range?.first,
        )
        stops.minOrNull()?.let { t = t.substring(0, it) }
        t = t.trim().trim(',', ';', ':', '-', '—', '.', '«', '»', '"').trim()
        // Отбрасываем то, что магазином быть не может: пусто, только цифры, ещё одна сумма.
        if (t.length < 2 || t.none { it.isLetter() } || AmountParser.findAll(t).isNotEmpty()) return null
        return t.take(80)
    }

    // Схема «Тип: сумма [магазин или человек] Доступно: остаток» — так пишут Kaspi и Forte.
    // Слово-тип с заглавной буквы: «Вы получили перевод: …» сюда попадать не должно.
    private val structured = Regex("(Покупка|Перевод|Пополнение|Толықтыру|Поступление|Снятие|Комиссия|Оплата|Возврат суммы|Частичный возврат|Отмена покупк[аи]|Внесено|Попытка оплаты)\\s*:\\s*[-−+]?\\s*")
    private val noise = rx("напоминаем|квитанция оплачена|покажите qr|начислено\\s*:|перевод поступил|погашен|сч[её]т полностью оплачен")
    private val structuredStop = rx("доступно|остаток|баланс|карт\\p{L}*\\s*[*•]|комиссия\\s*:|лимит\\s*:|:\\s|\\(")
    private val notPerson = rx("^(?:в|с|со|на|через)\\s|банкомат|терминал|\\bбанк|atm")

    /** Разбор по схеме «Тип: сумма …». Возвращает null, если текст в неё не укладывается. */
    private fun parseStructured(n: RawNotification): ParseResult? {
        val text = n.body.replace(Regex("\\s+"), " ").trim()
        val m = structured.find(text) ?: return null
        val rest = text.substring(m.range.last + 1)
        val amount = AmountParser.findAll(rest).firstOrNull()?.takeIf { it.range.first == 0 }
            ?: return ParseResult.Failed("после «${m.groupValues[1]}:» нет суммы")
        if (amount.money.minor <= 0) return ParseResult.Ignored("нулевая сумма")
        val tail = rest.substring(amount.range.last + 1).trim()
        val who = (structuredStop.find(tail)?.let { tail.substring(0, it.range.first) } ?: tail)
            .trim().trim(',', '.', ';', '"').trim().ifEmpty { null }?.take(80)

        val word = m.groupValues[1].lowercase()
        val kind = when {
            word.startsWith("попытка") -> TxKind.DECLINED
            word.startsWith("покупка") -> TxKind.PURCHASE
            word.startsWith("перевод") -> TxKind.TRANSFER_OUT
            word.contains("возврат") || word.startsWith("отмена") -> TxKind.REFUND
            word.startsWith("комиссия") -> TxKind.FEE
            word.startsWith("оплата") -> if (who?.contains("обслуживание", ignoreCase = true) == true) TxKind.FEE else TxKind.PURCHASE
            // Снятие наличных уходит в «Наличные», погашение кредитной линии — деньги остаются своими.
            word.startsWith("снятие") -> TxKind.WITHDRAWAL
            word.startsWith("внесено") -> TxKind.OWN_TRANSFER
            // «Пополнение: 40 000 ₸ Гүлнұр А.» — входящий перевод от человека; «В Терминале» — пополнение.
            else -> if (who != null && !notPerson.containsMatchIn(who)) TxKind.TRANSFER_IN else TxKind.TOPUP
        }
        return ParseResult.Parsed(ParsedTx(kind, amount.money.minor, amount.money.currency, who, cardMask(text), n.postTime, available(text)))
    }

    /** Общий сценарий разбора банковского пуша. */
    fun parse(n: RawNotification): ParseResult {
        val text = listOfNotNull(n.title, n.body.ifEmpty { null }).joinToString(". ")
        if (text.isBlank()) return ParseResult.Ignored("пустое уведомление")
        if (otp.containsMatchIn(text)) return ParseResult.Ignored("код подтверждения")
        parseStructured(n)?.let { return it }
        if (noise.containsMatchIn(text)) return ParseResult.Ignored("служебное сообщение")
        val body = n.body.ifEmpty { n.title.orEmpty() }
        val amount = operationAmount(body)
        // Freedom и Jusan пишут тип операции в заголовке, а в тексте — только «Списано»/«Пополнено».
        // Поэтому такие общие слова в тексте уступают заголовку.
        val titleKind = n.title?.let(::classify)
        val kind = classify(body.replace(weak, " ")) ?: titleKind ?: classify(body)

        if (amount == null) {
            return when {
                kind == null -> ParseResult.Ignored("нет суммы и признаков операции")
                kind == TxKind.DECLINED -> ParseResult.Ignored("отказ без суммы")
                login.containsMatchIn(text) -> ParseResult.Ignored("служебное сообщение")
                else -> ParseResult.Failed("похоже на операцию «${kind.title}», но сумма не найдена")
            }
        }
        if (kind == null) {
            return if (advert.containsMatchIn(text)) ParseResult.Ignored("реклама")
            else ParseResult.Failed("есть сумма, но тип операции не распознан")
        }
        if (amount.money.minor <= 0) return ParseResult.Ignored("нулевая сумма")
        return ParseResult.Parsed(
            ParsedTx(
                kind = kind,
                amountMinor = amount.money.minor,
                currency = amount.money.currency,
                merchantRaw = merchant(body, amount, kind) ?: titleKind?.let { merchantFromTitle(n.title!!) },
                cardMask = cardMask(body),
                occurredAt = n.postTime,
                availableMinor = available(body),
            ),
        )
    }
}
