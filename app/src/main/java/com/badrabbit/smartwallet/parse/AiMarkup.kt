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
        "merchant": the shop or the person, copied exactly, otherwise "". The first line is usually the bank or app name: use it only when no other shop or person is named.
        "balance": the remaining balance, digits only as written, without the currency, otherwise "".
        Copy every value character by character from the notification. Never invent or reformat.
        What each type means:
        purchase - paying a shop or a service: покупка, оплата, списание, платёж, purchase, payment.
        top_up - money added to the account with no sender named: пополнение, внесено.
        transfer_in - money received from a person or a company: перевод от, вам перевели, поступление, зачисление.
        transfer_out - money sent to a person: перевод, перевод клиенту, sent. A bare "Перевод" is transfer_out.
        withdrawal - cash taken from an ATM only: снятие, снятие наличных, банкомат, ATM. "Списание" is not withdrawal.
        refund - a shop returned money: возврат, отмена покупки, refund.
        cashback - bonuses or cashback credited: кэшбэк, бонусы, начислено.
        fee - a bank charge: комиссия, fee.
        declined - the operation did not go through: отказ, отклонено, недостаточно средств.
        advertisement - promotions and offers. other - logins, codes, reminders, delivery messages.
        A line with only an amount, a shop and a card is a purchase; with "+" before the amount it is top_up.

        Notification:
    """.trimIndent() + "\n" + text

    private fun value(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json)?.groupValues?.get(1)
            ?.replace("\\\"", "\"")?.replace("\\n", "\n")?.replace("\\\\", "\\")?.trim()?.ifEmpty { null }

    private val signs = setOf("+", "-", "−", "–")

    /**
     * Ответ модели → отметки на блоках текста. null — ответ не похож на то, что просили.
     * Модели доверяем не во всём: вид операции сначала ищется по словарю, от числа берётся
     * только само число (модель любит прихватить валюту), карта — по четырём цифрам из текста.
     */
    fun parse(text: String, answer: String): AiGuess? {
        val type = value(answer, "type")?.lowercase() ?: return null
        val said = types[type]
        if (said == null && type != "other") return AiGuess(false, null, emptyList())
        // Без суммы операции нет, что бы модель ни говорила про вид. Напоминание о платеже — тоже не операция.
        val saidAmount = value(answer, "amount")
        if (saidAmount == null || saidAmount.none { it.isDigit() } || BankText.isReminder(text)) return AiGuess(false, null, emptyList())
        val blocks = Templates.blocks(text)
        val marks = ArrayList<Mark>()

        /** Находит кусок в тексте и растягивает его до границ блоков, не залезая на уже отмеченное. */
        fun mark(field: Field, v: String?, from: Int = 0): Int? {
            if (v == null) return null
            val number = field == Field.AMOUNT || field == Field.AVAILABLE
            var at = text.indexOf(v, from)
            while (at >= 0) {
                val covered = blocks.filter { it.start < at + v.length && it.end > at }.let { c -> if (number) c.filter { it.isNumber }.take(1) else c }
                if (covered.isNotEmpty()) {
                    val m = Mark(field, covered.first().start, covered.last().end)
                    if (marks.none { it.start < m.end && it.end > m.start }) { marks += m; return m.end }
                }
                at = text.indexOf(v, at + 1)
            }
            return null
        }

        val afterAmount = mark(Field.AMOUNT, saidAmount)
        if (afterAmount == null) return if (said == null) AiGuess(false, null, emptyList()) else AiGuess(true, said, emptyList())
        val amount = marks.first()
        val sign = blocks.lastOrNull { it.end <= amount.start }?.takeIf { it.text in signs && it.end == amount.start }
        if (sign != null) marks += Mark(Field.SIGN, sign.start, sign.end)
        val digits = BankText.cardMask(text)
        // «Другое» с суммой — операция, только если рядом знак или карта: так пишут банки без слов.
        if (said == null && sign == null && digits == null) return AiGuess(false, null, emptyList())
        val kind = BankText.classify(text)?.takeIf { it != TxKind.OWN_TRANSFER } ?: said
            ?: if (sign?.text == "+") TxKind.TOPUP else TxKind.PURCHASE
        mark(Field.CURRENCY, value(answer, "currency"), (amount.start - 4).coerceAtLeast(0))
        mark(Field.AVAILABLE, value(answer, "balance"), afterAmount)
        // Голым цифрам от модели не верим: «ATM 0456» — не карта. Название карты без цифр принимаем.
        if (digits != null) mark(Field.CARD, digits, text.lastIndexOf(digits))
        else mark(Field.CARD, value(answer, "card")?.takeIf { c -> c.any { it.isLetter() } })
        mark(Field.MERCHANT, value(answer, "merchant"))
        return AiGuess(true, kind, marks.sortedBy { it.start })
    }
}
