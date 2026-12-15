package com.badrabbit.smartwallet.parse

/** Сумма в минимальных единицах валюты (тиыны, центы). Никаких Double. */
data class Money(val minor: Long, val currency: String)

data class AmountMatch(val money: Money, val range: IntRange)

/**
 * Достаёт из текста суммы с валютой.
 * Понимает пробелы-разделители тысяч (в т.ч. неразрывные), запятую/точку, валюту до и после числа:
 * символ (₸, $), код (KZT, CHF) или слово («т», «тг», «грн»).
 */
object AmountParser {
    private const val SPACE = "[ \\u00A0\\u202F\\u2009'’]"
    private const val NUM =
        "\\d{1,3}(?:$SPACE\\d{3})+(?:[.,]\\d{1,2})?(?!\\d)" +
            "|\\d+(?:[.,]\\d{3})+(?:[.,]\\d{1,2})?(?!\\d)" +
            "|\\d+(?:[.,]\\d{1,2})?(?!\\d)"
    /** Коды валют, которые встречаются в пушах: свои и частые в поездках и подписках. */
    private const val ISO = "KZT|USD|EUR|RUB|UAH|GBP|CHF|CNY|TRY|AED|KGS|UZS|GEL|THB|VND|MDL|CLP|PLN|JPY|KRW"
    private const val CUR_PRE = "₸|\\$|€|₽|£|(?:$ISO)(?![\\p{L}])"
    private const val CUR_POST = "₸|\\$|€|₽|£|(?:$ISO|тенге|тңг|тг|т|руб|грн)(?![\\p{L}\\d])\\.?"

    private val pattern = Regex(
        "(?<![\\d.,])(?:($CUR_PRE)$SPACE?)?($NUM)(?:$SPACE?($CUR_POST))?",
        RegexOption.IGNORE_CASE,
    )

    /** Все суммы, у которых явно указана валюта, в порядке появления. */
    fun findAll(text: String): List<AmountMatch> = pattern.findAll(text).mapNotNull { m ->
        val currency = normalizeCurrency(m.groupValues[1].ifEmpty { m.groupValues[3] }) ?: return@mapNotNull null
        val minor = parseNumber(m.groupValues[2]) ?: return@mapNotNull null
        AmountMatch(Money(minor, currency), m.range)
    }.toList()

    /** "1 250,50" → 125050. Возвращает null, если это не число или оно не помещается в Long. */
    fun parseNumber(raw: String): Long? {
        val s = raw.filter { it.isDigit() || it == '.' || it == ',' }
        if (s.isEmpty() || !s.first().isDigit()) return null
        val lastSep = s.indexOfLast { it == '.' || it == ',' }
        val fractionLen = if (lastSep < 0) 0 else s.length - lastSep - 1
        // Разделитель, после которого ровно 3 цифры, — это тысячи ("1,250"), иначе дробная часть.
        val hasFraction = lastSep >= 0 && fractionLen in 1..2
        val whole = (if (hasFraction) s.substring(0, lastSep) else s).filter { it.isDigit() }
        val fraction = if (hasFraction) s.substring(lastSep + 1).padEnd(2, '0') else "00"
        if (whole.isEmpty() || whole.length > 15) return null
        return whole.toLong() * 100 + fraction.toLong()
    }

    private fun normalizeCurrency(raw: String): String? = when (val c = raw.lowercase().trimEnd('.')) {
        "" -> null
        "₸", "тенге", "тңг", "тг", "т" -> "KZT"
        "$" -> "USD"
        "€" -> "EUR"
        "₽", "руб" -> "RUB"
        "£" -> "GBP"
        "грн" -> "UAH"
        else -> c.uppercase().takeIf { it.length == 3 && it.all { ch -> ch in 'A'..'Z' } }
    }
}
