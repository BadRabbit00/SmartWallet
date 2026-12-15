package com.badrabbit.smartwallet.receipt

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.parse.NotificationParser
import com.badrabbit.smartwallet.pipeline.ALMATY
import java.time.LocalDateTime

/**
 * Разбор текста, распознанного с банковской квитанции («Поделиться» → Кошелёк).
 * Квитанция — картинка, поэтому текст приходит после распознавания и может быть с огрехами:
 * знак тенге читается как буква «Т», латинские буквы путаются с похожими русскими.
 *
 * Ожидаемый вид: строка «<Операция> успешно совершен(а)», под ней сумма, под ней получатель,
 * дальше пары «подпись — значение» (дата, номер квитанции и т.д.).
 */
object ReceiptParser : NotificationParser {
    override val version = 1

    private val failed = Regex("""не\s+(совершен|выполнен|проведен|прошел|прошла)|отклонен|отменен|ошибка""")
    private val heading = Regex("""^(\p{L}+)\s.*успешно(\s|$)""")
    private val amount = Regex("""^(\d[\d  ]*(?:[.,]\d{1,2})?)\s*(?:₸|[TТтF]|KZT|тг|тенге)\.?$""")
    private val dateTime = Regex("""(\d{2})\.(\d{2})\.(\d{4})\s+(\d{1,2}):(\d{2})""")
    private val number = Regex("""\d{12,}""")

    /** Подписи полей: строка с такой подписью не может быть получателем. */
    private val labels = listOf("тип ", "№", "n°", "дата", "по астане", "комиссия", "отправитель", "откуда", "получатель", "куда", "счет", "номер")

    /** Номер квитанции — по нему повторная отправка той же квитанции не создаёт вторую запись. */
    fun receiptNumber(text: String): String? = number.find(text)?.value

    override fun parse(n: RawNotification): ParseResult {
        val lines = n.text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ParseResult.Failed("на картинке не нашлось текста")
        val plain = lines.map { it.lowercase().replace('ё', 'е') }

        if (plain.any { failed.containsMatchIn(it) }) return ParseResult.Ignored("операция в квитанции не прошла")

        val headIndex = plain.indexOfFirst { heading.containsMatchIn(it) }
        if (headIndex < 0) return ParseResult.Failed("не похоже на квитанцию: нет строки «… успешно совершен»")

        val word = heading.find(plain[headIndex])!!.groupValues[1]
        val own = plain.any { "между своими" in it || "своими счетами" in it }
        val kind = when {
            word.startsWith("перевод") -> if (own) TxKind.OWN_TRANSFER else TxKind.TRANSFER_OUT
            word.startsWith("плат") || word.startsWith("оплат") || word.startsWith("покупк") -> TxKind.PURCHASE
            word.startsWith("пополнен") -> TxKind.TOPUP
            word.startsWith("возврат") -> TxKind.REFUND
            word.startsWith("снят") -> TxKind.OWN_TRANSFER
            else -> return ParseResult.Failed("неизвестный вид операции: $word")
        }

        // Сумма стоит сразу под заголовком; берём первую подходящую строку из ближайших.
        val after = lines.drop(headIndex + 1)
        val amountIndex = after.take(3).indexOfFirst { money(it) != null }
        if (amountIndex < 0) return ParseResult.Failed("не нашлась сумма под заголовком")
        val (minor, currency) = money(after[amountIndex])!!
        if (minor <= 0) return ParseResult.Failed("сумма равна нулю")

        val counterparty = after.getOrNull(amountIndex + 1)
            ?.takeIf { line -> labels.none { line.lowercase().startsWith(it) } && money(line) == null }
            ?.let(::fixLookalikes)

        val at = dateTime.find(n.text.orEmpty())?.let { m ->
            val (d, mo, y, h, mi) = m.destructured
            runCatching { LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt()).atZone(ALMATY).toInstant() }.getOrNull()
        } ?: n.postTime

        return ParseResult.Parsed(ParsedTx(kind, minor, currency, counterparty, null, at))
    }

    private fun money(line: String): Pair<Long, String>? {
        amount.find(line)?.let { m -> AmountParser.parseNumber(m.groupValues[1])?.let { return it to "KZT" } }
        // Другая валюта, записанная обычным образом («12.50 USD»).
        val found = AmountParser.findAll(line).singleOrNull() ?: return null
        return if (found.range.first == 0 && found.range.last >= line.length - 2) found.money.minor to found.money.currency else null
    }

    /**
     * Распознавание иногда ставит латинскую букву вместо такой же на вид русской («Айдар H.»).
     * Если строка в основном русская, возвращаем русские буквы, чтобы один и тот же получатель
     * всегда давал один и тот же ключ для правил категорий.
     */
    private fun fixLookalikes(line: String): String {
        val cyr = line.count { it in 'А'..'я' || it == 'ё' || it == 'Ё' }
        val lat = line.count { it in 'A'..'Z' || it in 'a'..'z' }
        if (cyr <= lat) return line
        return line.map { LOOKALIKES[it] ?: it }.joinToString("")
    }

    private val LOOKALIKES = "ABCEHKMOPTXaceopxy".zip("АВСЕНКМОРТХасеорху").toMap()
}
