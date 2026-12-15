package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.TxKind

/** Что модель думает об уведомлении: вид операции (null — не операция) и отметки на тексте. */
data class AiGuess(val isOperation: Boolean, val kind: TxKind?, val marks: List<Mark>)

/**
 * Разметка уведомления моделью на телефоне. Модель не пишет правило и не считает деньги:
 * она называет вид уведомления и переписывает из текста куски — сумму, валюту, карту.
 * Каждый кусок потом ищется в тексте дословно; чего в тексте нет, то отбрасывается,
 * так что выдумать сумму модель не может. Дальше работает обычный шаблон.
 */
object AiMarkup {
    private val types = mapOf(
        "purchase" to TxKind.PURCHASE, "top_up" to TxKind.TOPUP, "transfer_out" to TxKind.TRANSFER_OUT,
        "transfer_in" to TxKind.TRANSFER_IN, "refund" to TxKind.REFUND, "cashback" to TxKind.CASHBACK,
        "withdrawal" to TxKind.WITHDRAWAL, "fee" to TxKind.FEE, "declined" to TxKind.DECLINED,
    )

    fun prompt(text: String): String = """
        You label parts of a bank push notification. Reply with one JSON object and nothing else.
        Keys, all values are strings:
        "type": one of ${types.keys.joinToString(", ") { "\"$it\"" }}, "advertisement", "other".
        "sign": "+" or "-" if this character stands right before the amount in the text, otherwise "".
        "amount": the amount of the operation, copied exactly as written, without the currency.
        "currency": the currency sign or word next to the amount, copied exactly, otherwise "".
        "card": the last digits of the card, or the card or account name, copied exactly, otherwise "".
        "merchant": the shop or the person, copied exactly, otherwise "".
        "balance": the remaining balance, copied exactly as written, without the currency, otherwise "".
        Copy every value character by character from the notification. Never invent or reformat.
        Use "advertisement" for promotions and offers, "other" for logins, codes and reminders.

        Notification:
    """.trimIndent() + "\n" + text

    private fun value(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.replace("\\n", "\n")?.replace("\\\\", "\\")?.trim()?.ifEmpty { null }

    /** Ответ модели → отметки на блоках текста. null — ответ не похож на то, что просили. */
    fun parse(text: String, answer: String): AiGuess? {
        val type = value(answer, "type")?.lowercase() ?: return null
        val kind = types[type]
        if (kind == null) return AiGuess(false, null, emptyList())
        val blocks = Templates.blocks(text)
        val marks = ArrayList<Mark>()

        /** Находит кусок в тексте и растягивает его до границ блоков, не залезая на уже отмеченное. */
        fun mark(field: Field, key: String, from: Int = 0): Int? {
            val v = value(answer, key) ?: return null
            var at = text.indexOf(v, from)
            while (at >= 0) {
                val covered = blocks.filter { it.start < at + v.length && it.end > at }
                if (covered.isNotEmpty()) {
                    val m = Mark(field, covered.first().start, covered.last().end)
                    if (marks.none { it.start < m.end && it.end > m.start }) { marks += m; return m.end }
                }
                at = text.indexOf(v, at + 1)
            }
            return null
        }

        val afterAmount = mark(Field.AMOUNT, "amount") ?: return AiGuess(true, kind, emptyList())
        val amount = marks.first()
        value(answer, "sign")?.let { s ->
            blocks.lastOrNull { it.end <= amount.start }?.takeIf { it.text == s && it.text in setOf("+", "-", "−", "–") }
                ?.let { marks += Mark(Field.SIGN, it.start, it.end) }
        }
        mark(Field.CURRENCY, "currency", (amount.start - 4).coerceAtLeast(0))
        mark(Field.AVAILABLE, "balance", afterAmount)
        mark(Field.CARD, "card")
        mark(Field.MERCHANT, "merchant")
        return AiGuess(true, kind, marks.sortedBy { it.start })
    }
}
