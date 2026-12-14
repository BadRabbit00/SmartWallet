package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind

/**
 * Общий разбор банковских пушей по ключевым словам (рус/каз/англ).
 * Используется парсером Kaspi и парсером «прочих банков».
 *
 * ВАЖНО: правила составлены по типичным формулировкам, а не по реальным образцам.
 * После этапа 0 (сбор образцов логгером) их нужно сверить и поправить — см. README.
 */
internal object BankText {
    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val declined = rx("отклон|отказ|недостаточно средств|не удалось|не прошл|declined|insufficient|қабылданбады|жеткіліксіз")
    private val ownTransfer = rx("между своими|на свой сч[её]т|со своего сч[её]та|с депозита|на депозит|own account|өз шот")
    private val advert = rx("скидк|акци[яи]|розыгрыш|выиграй|успей|предложени|одобрен|оформи|спецпредлож|распродаж|жеңілдік|sale\\b")
    private val login = rx("код|парол|вход в|sms|подтвержд|никому не сообщайте|code\\b")

    /** Ключевые слова типа операции. При равной позиции в тексте побеждает тот, что выше в списке. */
    private val kinds: List<Pair<TxKind, Regex>> = listOf(
        TxKind.REFUND to rx("возврат|refund|қайтар"),
        TxKind.CASHBACK to rx("кэшбэк|кешбэк|кэшбек|cashback|бонус\\p{L}* начислен"),
        TxKind.FEE to rx("комисси|commission|\\bfee\\b"),
        TxKind.TRANSFER_IN to rx("перевод от|поступлени|зачислен|вам перев|получен перевод|received|түсті"),
        TxKind.TOPUP to rx("пополнени|top.?up|толтыр"),
        TxKind.TRANSFER_OUT to rx("перевод|аударым|transfer|\\bsent\\b"),
        TxKind.PURCHASE to rx("покупка|оплат|плат[её]ж|списани|сатып ал|төлем|purchase|payment|\\bpaid\\b"),
    )

    private val balanceBefore = rx("(доступно|остаток|баланс|қолжетімді|қалдық|available|balance)\\s*:?\\s*$")
    private val balanceWord = rx("доступно|остаток|баланс|қолжетімді|қалдық|available|balance")
    private val cardMask = rx("(?:[•*·●x]{1,4}\\s?|карт\\p{L}*\\s+(?:№\\s?)?|card\\s+)(\\d{4})(?!\\d)")
    private val counterparty = rx("(?:получатель|отправитель|кому|от кого|алушы|жіберуші)\\s*:?\\s*|\\bот\\s+|\\bto\\s+|\\bfrom\\s+")
    private val leadIn = rx("^(?:[\\s.,:;—–-]|в\\s|на\\s(?:сумму\\s)?|at\\s|в магазине\\s)+")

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

    private fun cutTail(s: String): String? {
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

    /** Общий сценарий разбора банковского пуша. */
    fun parse(n: RawNotification): ParseResult {
        val text = listOfNotNull(n.title, n.body.ifEmpty { null }).joinToString(". ")
        if (text.isBlank()) return ParseResult.Ignored("пустое уведомление")
        val body = n.body.ifEmpty { n.title.orEmpty() }
        val amount = operationAmount(body)
        val kind = classify(body) ?: classify(text)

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
                merchantRaw = merchant(body, amount, kind),
                cardMask = cardMask(body),
                occurredAt = n.postTime,
            ),
        )
    }
}
