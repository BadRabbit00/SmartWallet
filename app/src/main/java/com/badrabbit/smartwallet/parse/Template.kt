package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind

/** Что означает отмеченный кусок уведомления. */
enum class Field(val title: String) {
    SIGN("Знак"),
    AMOUNT("Сумма"),
    CURRENCY("Валюта"),
    CARD("Карта или счёт"),
    MERCHANT("Кто или где"),
    AVAILABLE("Остаток"),
    SKIP("Меняется, не важно"),
}

/** Блок текста: число целиком («8 712,00»), слово или отдельный знак. */
data class Block(val start: Int, val end: Int, val text: String) {
    val isNumber: Boolean get() = text.first().isDigit()
}

/** Отметка на образце: поле и диапазон символов. */
data class Mark(val field: Field, val start: Int, val end: Int)

/** Что шаблон достал из уведомления. */
data class Extracted(
    val amountMinor: Long,
    val currency: String?,
    /** +1 или -1, если в тексте стоит знак. */
    val sign: Int?,
    val card: String?,
    val merchant: String?,
    val availableMinor: Long?,
)

/**
 * Разбор уведомлений по образцу. Пользователь (или модель на телефоне) отмечает на одном
 * уведомлении, где сумма, валюта, карта и так далее; всё неотмеченное считается постоянным
 * текстом. Из отметок собирается правило, по которому разбираются остальные уведомления
 * того же вида. Числа в постоянном тексте могут быть любыми — даты и время меняются.
 */
object Templates {
    private const val SP = "[ \\u00A0\\u202F\\u2009]"
    private const val NUM = "\\d{1,3}(?:$SP\\d{3})+(?:[.,]\\d{1,2})?(?!\\d)|\\d+(?:[.,]\\d+)*"
    private val blockPattern = Regex("$NUM|\\p{L}+|\\S")

    /** Текст, по которому строится и проверяется шаблон: заголовок и тело уведомления. */
    fun textOf(n: RawNotification): String = listOfNotNull(n.title?.trim()?.ifEmpty { null }, n.body.trim().ifEmpty { null }).joinToString("\n")

    fun blocks(text: String): List<Block> = blockPattern.findAll(text).map { Block(it.range.first, it.range.last + 1, it.value) }.toList()

    /** Отметки из выбора по блокам: соседние блоки одного поля сливаются в одну отметку. */
    fun marksOf(blocks: List<Block>, fields: Map<Int, Field>): List<Mark> {
        val out = ArrayList<Mark>()
        var i = 0
        while (i < blocks.size) {
            val f = fields[i]
            if (f == null) { i++; continue }
            var j = i
            while (j + 1 < blocks.size && fields[j + 1] == f) j++
            out += Mark(f, blocks[i].start, blocks[j].end)
            i = j + 1
        }
        return out
    }

    /** Обратно: какому полю принадлежит каждый блок. */
    fun fieldsOf(blocks: List<Block>, marks: List<Mark>): Map<Int, Field> = buildMap {
        blocks.forEachIndexed { i, b -> marks.firstOrNull { b.start < it.end && b.end > it.start }?.let { put(i, it.field) } }
    }

    fun encode(marks: List<Mark>): String = marks.joinToString(",") { "${it.field.name}:${it.start}:${it.end}" }

    fun decode(s: String): List<Mark> = s.split(',').mapNotNull { part ->
        val p = part.split(':')
        val field = Field.entries.firstOrNull { it.name == p.getOrNull(0) } ?: return@mapNotNull null
        Mark(field, p.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null, p.getOrNull(2)?.toIntOrNull() ?: return@mapNotNull null)
    }

    class Compiled internal constructor(private val regex: Regex, private val groups: List<Field>) {
        fun extract(text: String): Extracted? {
            val m = regex.matchEntire(text) ?: return null
            fun value(f: Field): String? = groups.indexOf(f).takeIf { it >= 0 }?.let { m.groups[it + 1]?.value?.trim() }?.ifEmpty { null }
            val amount = value(Field.AMOUNT)?.let(AmountParser::parseNumber) ?: return null
            val currency = value(Field.CURRENCY)?.let { raw -> AmountParser.normalizeCurrency(raw) ?: raw.trimEnd('.').uppercase().take(6) }
            val sign = value(Field.SIGN)?.let { if (it == "+") 1 else -1 }
            return Extracted(amount, currency, sign, value(Field.CARD), value(Field.MERCHANT), value(Field.AVAILABLE)?.let(AmountParser::parseNumber))
        }
    }

    /** Собирает правило из образца и отметок. Без суммы правила нет. */
    fun compile(sample: String, marks: List<Mark>): Compiled? {
        if (marks.none { it.field == Field.AMOUNT }) return null
        val blocks = blocks(sample)
        val fields = fieldsOf(blocks, marks)
        val groups = ArrayList<Field>()
        val sb = StringBuilder("^\\s*")
        var i = 0
        var prevWord = false
        while (i < blocks.size) {
            val f = fields[i]
            var j = i
            if (f != null) while (j + 1 < blocks.size && fields[j + 1] == f) j++
            val marked = sample.substring(blocks[i].start, blocks[j].end)
            val word = f == null && !blocks[i].isNumber && blocks[i].text.first().isLetter()
            val gap = i > 0 && sample.substring(blocks[i - 1].end, blocks[i].start).isNotEmpty()
            if (i > 0) sb.append(if (gap && word && prevWord) "\\s+" else "\\s*")
            fun group(field: Field, body: String) {
                if (field in groups) sb.append("(?:").append(body).append(")") else { groups += field; sb.append("(").append(body).append(")") }
            }
            when (f) {
                null -> sb.append(if (blocks[i].isNumber) "(?:$NUM)" else Regex.escape(blocks[i].text))
                Field.AMOUNT, Field.AVAILABLE -> group(f, NUM)
                Field.CURRENCY -> group(f, "\\p{L}{1,6}\\.?|[^\\s\\d\\p{L}]")
                Field.SIGN -> { group(f, "[+\\-−–]"); sb.append("?") }
                Field.CARD ->
                    if (marked.none { it.isLetter() }) { sb.append("[^\\d\\p{L}]*"); group(f, "\\d{4}") } else group(f, ".+?")
                Field.MERCHANT -> group(f, ".+?")
                Field.SKIP -> sb.append(".*?")
            }
            prevWord = word
            i = j + 1
        }
        sb.append("\\s*$")
        return runCatching { Compiled(Regex(sb.toString(), setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), groups) }.getOrNull()
    }

    /** Операция из того, что достал шаблон. Знак в тексте важнее вида, выбранного для шаблона. */
    fun toTx(kind: TxKind, e: Extracted, n: RawNotification): ParsedTx {
        val actual = when {
            e.sign == 1 && kind.balanceSign < 0 -> TxKind.TOPUP
            e.sign == -1 && kind.balanceSign > 0 -> TxKind.PURCHASE
            else -> kind
        }
        val mask = e.card?.takeIf { c -> c.length == 4 && c.all { it.isDigit() } }
        val currency = e.currency ?: "KZT"
        return ParsedTx(actual, e.amountMinor, currency, e.merchant, mask, n.postTime, e.availableMinor.takeIf { currency == "KZT" })
    }
}
