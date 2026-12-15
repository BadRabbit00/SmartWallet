package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.MANUAL_SOURCE
import com.badrabbit.smartwallet.domain.TxKind

/**
 * Операция со слов: «потратил 1000 наличкой, купил воды». Модель на телефоне раскладывает фразу
 * по полям, приложение сверяет счета и категории со своими списками и показывает черновик.
 * Сохраняет его только человек.
 */
object AiEntry {
    private val types = mapOf(
        "purchase" to TxKind.PURCHASE, "income" to TxKind.TRANSFER_IN, "transfer_to_person" to TxKind.TRANSFER_OUT,
        "own_transfer" to TxKind.OWN_TRANSFER, "withdrawal" to TxKind.WITHDRAWAL, "refund" to TxKind.REFUND,
    )

    fun prompt(text: String, accounts: List<AccountEntity>, categories: List<CategoryEntity>): String = """
        You turn a short note about money into one JSON object. Reply with the JSON object and nothing else.
        Keys, all values are strings:
        "type": "purchase" (paid for something), "income" (someone gave or sent money to me), "transfer_to_person" (I sent money to someone),
          "own_transfer" (money moved between my own accounts, for example I gave cash and received the same sum on a card), "withdrawal" (cash from an ATM), "refund".
        "amount": digits only, no spaces. 10к or 10k means 10000, 1.5 тыс means 1500.
        "currency": KZT, USD, EUR or RUB. KZT when not said.
        "account": my account the money left, or for income the account that received it. Exactly one name from the accounts list, or "".
        "to_account": only for own_transfer and withdrawal: my account that received the money, from the accounts list, otherwise "".
        "who": the shop or the person, as written, otherwise "".
        "category": exactly one name from the categories list, or "".
        "note": what was bought or why, a few words, otherwise "".
        Accounts: ${accounts.joinToString("; ") { it.name + if (it.kind == AccountKind.CASH) " (cash)" else "" }}
        Categories: ${categories.joinToString("; ") { it.name }}

        Note:
    """.trimIndent() + "\n" + text

    private fun value(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*\"?((?:[^\"\\\\,}]|\\\\.)*)\"?").find(json)?.groupValues?.get(1)?.trim()?.ifEmpty { null }

    /** «10к», «1,5 тыс», «2 млн», «1 000» → минимальные единицы. Первое число в тексте. */
    fun quickAmount(text: String): Long? {
        val m = Regex("(\\d[\\d \\u00A0]*(?:[.,]\\d+)?)\\s*(к|k|тыс|т\\.|млн)?(?![\\p{L}])", RegexOption.IGNORE_CASE).find(text) ?: return null
        val number = m.groupValues[1].replace(" ", "").replace(" ", "").replace(',', '.').toDoubleOrNull() ?: return null
        val factor = when (m.groupValues[2].lowercase()) { "к", "k", "тыс", "т." -> 1_000; "млн" -> 1_000_000; else -> 1 }
        return Math.round(number * factor * 100).takeIf { it > 0 }
    }

    private fun <T> byName(name: String?, items: List<T>, nameOf: (T) -> String): T? {
        val n = name?.substringBefore(" (")?.trim()?.lowercase()?.ifEmpty { null } ?: return null
        return items.firstOrNull { nameOf(it).lowercase() == n }
            ?: items.firstOrNull { nameOf(it).lowercase().contains(n) || n.contains(nameOf(it).lowercase()) }
    }

    /**
     * Черновик операции из ответа модели. Если ответа нет или он непонятен, остаётся то, что
     * видно в самой фразе: сумма и текст в заметке. null — суммы нет ни там, ни там.
     */
    fun draft(text: String, answer: String?, accounts: List<AccountEntity>, categories: List<CategoryEntity>, now: Long): TransactionEntity? {
        val kind = answer?.let { value(it, "type") }?.lowercase()?.let(types::get)
        val amount = answer?.let { value(it, "amount") }?.let(AmountParser::parseNumber)?.takeIf { it > 0 } ?: quickAmount(text) ?: return null
        val understood = kind != null
        val cash = accounts.firstOrNull { it.kind == AccountKind.CASH }
        val account = byName(answer?.let { value(it, "account") }, accounts) { it.name }
        val to = byName(answer?.let { value(it, "to_account") }, accounts) { it.name }
        val actual = kind ?: TxKind.PURCHASE
        val who = answer?.let { value(it, "who") }
        return TransactionEntity(
            source = MANUAL_SOURCE, kind = actual, amountMinor = amount,
            currency = answer?.let { value(it, "currency") }?.uppercase()?.takeIf { it in setOf("KZT", "USD", "EUR", "RUB") } ?: "KZT",
            merchantRaw = who, merchantKey = null, cardMask = null, occurredAt = now,
            categoryId = byName(answer?.let { value(it, "category") }, categories) { it.name }?.id,
            note = (if (understood) answer?.let { value(it, "note") } else text.trim())?.take(200),
            accountId = account?.id ?: if (understood) null else cash?.id,
            toAccountId = to?.id?.takeIf { actual.movesBetweenAccounts && it != account?.id },
        )
    }
}
