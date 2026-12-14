package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.Source
import com.badrabbit.smartwallet.domain.TxKind

/**
 * Google Wallet: заголовок — магазин, текст — «1 250,00 ₸ • Visa •••• 1234» / «KZT1,250.00 with Visa ••1234».
 * Пуш может приходить и от Google Play services — там берём только то, что точно похоже на оплату.
 */
class WalletParser : NotificationParser {
    override val source = Source.GOOGLE_WALLET
    override val version = 1

    private val cardMask = Regex("[•*·●]{2,}\\s?(\\d{4})(?!\\d)")
    private val refund = Regex("возврат|refund", RegexOption.IGNORE_CASE)
    private val declined = Regex("отклон|отказ|не удалось|declined|not completed", RegexOption.IGNORE_CASE)
    private val payment = Regex("оплачен|оплата на|покупк|плат[её]ж|\\bpaid\\b|purchase", RegexOption.IGNORE_CASE)
    private val appTitle = Regex("^google (wallet|pay|кошел[её]к)$", RegexOption.IGNORE_CASE)
    private val atMerchant = Regex("(?:\\bat|\\bв магазине|\\bв)\\s+([^.,•\\n]{2,60})", RegexOption.IGNORE_CASE)

    override fun canHandle(n: RawNotification) =
        n.packageName == ParserRegistry.WALLET_PACKAGE || n.packageName == ParserRegistry.GMS_PACKAGE

    override fun parse(n: RawNotification): ParseResult {
        val body = n.body
        val title = n.title?.trim().orEmpty()
        val all = "$title\n$body"
        val mask = cardMask.find(all)?.groupValues?.get(1)
        val amount = AmountParser.findAll(body).firstOrNull() ?: AmountParser.findAll(title).firstOrNull()

        if (n.packageName == ParserRegistry.GMS_PACKAGE && (amount == null || mask == null)) {
            return ParseResult.Ignored("Play services: не похоже на оплату картой")
        }
        if (amount == null) {
            return if (payment.containsMatchIn(all)) ParseResult.Failed("похоже на оплату, но сумма не найдена")
            else ParseResult.Ignored("нет суммы")
        }
        val titleIsMerchant = title.length >= 2 && !appTitle.matches(title) && AmountParser.findAll(title).isEmpty()
        val merchant = if (titleIsMerchant) title else atMerchant.find(body)?.groupValues?.get(1)?.trim()
        val kind = when {
            declined.containsMatchIn(all) -> TxKind.DECLINED
            refund.containsMatchIn(all) -> TxKind.REFUND
            else -> TxKind.PURCHASE
        }
        return ParseResult.Parsed(
            ParsedTx(kind, amount.money.minor, amount.money.currency, merchant, mask, n.postTime),
        )
    }
}

/** Kaspi.kz: покупки, переводы, пополнения, возвраты — по ключевым словам. */
class KaspiParser : NotificationParser {
    override val source = Source.KASPI
    override val version = 1

    override fun canHandle(n: RawNotification) = n.packageName == ParserRegistry.KASPI_PACKAGE

    override fun parse(n: RawNotification): ParseResult = BankText.parse(n)
}

/** Любой другой банк, добавленный в источники вручную. */
class GenericBankParser : NotificationParser {
    override val source = Source.OTHER_BANK
    override val version = 1

    override fun canHandle(n: RawNotification) = true

    override fun parse(n: RawNotification): ParseResult = BankText.parse(n)
}
