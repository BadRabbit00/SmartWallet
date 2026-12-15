package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind

/**
 * Источник вида «кошелёк» (Google Wallet и подобные). Формат подтверждён образцами из открытых проектов
 * (см. README): заголовок — магазин, текст начинается с суммы, дальше название карты:
 * «8,83 $ с карты Venmo», «1 023,37 грн – PUMB Visa ••7343», «$123.45 with Amex •••• 1234».
 * Слов «покупка» или «оплата» нет, последних цифр карты может не быть.
 * Признак покупки — текст начинается с суммы; всё остальное (акции, подсказки) игнорируется.
 * Лишние каналы уведомлений отсекаются ещё раньше — фильтром канала в настройках источника.
 */
class WalletParser : NotificationParser {
    override val version = 4

    private val cardMask = Regex("[•*·●]{2,}\\s?(\\d{4})(?!\\d)")
    private val refund = Regex("возврат|refund", RegexOption.IGNORE_CASE)
    private val declined = Regex("отклон|отказ|не удалось|declined|not completed", RegexOption.IGNORE_CASE)

    override fun parse(n: RawNotification): ParseResult {
        val body = n.body.trim()
        val title = n.title?.trim().orEmpty()
        val amount = AmountParser.findAll(body).firstOrNull()?.takeIf { it.range.first == 0 }
            ?: return ParseResult.Ignored("текст не начинается с суммы")
        val all = "$title\n$body"
        val kind = when {
            declined.containsMatchIn(all) -> TxKind.DECLINED
            refund.containsMatchIn(all) -> TxKind.REFUND
            else -> TxKind.PURCHASE
        }
        val merchant = title.takeIf { it.length >= 2 && AmountParser.findAll(it).isEmpty() }
        return ParseResult.Parsed(
            ParsedTx(kind, amount.money.minor, amount.money.currency, merchant, cardMask.find(all)?.groupValues?.get(1), n.postTime),
        )
    }
}

/** Источник вида «банк»: любой банк, общий разбор по схеме и словам-признакам. */
class BankParser : NotificationParser {
    override val version = 4

    override fun parse(n: RawNotification): ParseResult = BankText.parse(n)
}
