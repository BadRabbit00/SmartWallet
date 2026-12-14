package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParsedTx
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.Source
import com.badrabbit.smartwallet.domain.TxKind

/**
 * Google Wallet. Формат подтверждён образцами из открытых проектов (см. README):
 * заголовок — магазин, текст — сумма и название карты: «8,83 $ с карты Venmo»,
 * «1 023,37 грн – PUMB Visa ••7343», «$123.45 with Amex •••• 1234». Слов «покупка» или «оплата» нет,
 * последних цифр карты может не быть. Канал покупок — tapandpay.transactions*.
 * Раньше такие пуши слал Google Play services — оттуда берём только канал покупок или явную оплату картой.
 */
class WalletParser : NotificationParser {
    override val source = Source.GOOGLE_WALLET
    override val version = 2

    private val cardMask = Regex("[•*·●]{2,}\\s?(\\d{4})(?!\\d)")
    private val refund = Regex("возврат|refund", RegexOption.IGNORE_CASE)
    private val declined = Regex("отклон|отказ|не удалось|declined|not completed", RegexOption.IGNORE_CASE)
    private val appTitle = Regex("^google (wallet|pay|кошел[её]к)$", RegexOption.IGNORE_CASE)

    override fun canHandle(n: RawNotification) =
        n.packageName == ParserRegistry.WALLET_PACKAGE || n.packageName == ParserRegistry.GMS_PACKAGE

    override fun parse(n: RawNotification): ParseResult {
        val body = n.body
        val title = n.title?.trim().orEmpty()
        val all = "$title\n$body"
        val mask = cardMask.find(all)?.groupValues?.get(1)
        val amount = AmountParser.findAll(body).firstOrNull()
        val purchaseChannel = n.channelId?.startsWith(PURCHASE_CHANNEL) == true

        // Вне канала покупок (акции, карты лояльности, Play) верим только явной оплате: сумма и маска карты.
        if (!purchaseChannel && (n.packageName == ParserRegistry.GMS_PACKAGE || n.channelId != null) && (amount == null || mask == null)) {
            return ParseResult.Ignored("не уведомление о покупке")
        }
        if (amount == null) {
            return if (purchaseChannel) ParseResult.Failed("канал покупок, но сумма не найдена") else ParseResult.Ignored("нет суммы")
        }
        val merchant = title.takeIf { it.length >= 2 && !appTitle.matches(it) && AmountParser.findAll(it).isEmpty() }
        val kind = when {
            declined.containsMatchIn(all) -> TxKind.DECLINED
            refund.containsMatchIn(all) -> TxKind.REFUND
            else -> TxKind.PURCHASE
        }
        return ParseResult.Parsed(
            ParsedTx(kind, amount.money.minor, amount.money.currency, merchant, mask, n.postTime),
        )
    }

    companion object {
        const val PURCHASE_CHANNEL = "tapandpay.transactions"
    }
}

/**
 * Kaspi.kz. Формат подтверждён опубликованными образцами (см. README): заголовок — продукт («Kaspi Gold»),
 * текст — «Тип: сумма [магазин или человек] Доступно: остаток», строки могут разделяться переносами.
 * Всё, что в эту схему не укладывается, уходит в общий разбор по ключевым словам.
 */
class KaspiParser : NotificationParser {
    override val source = Source.KASPI
    override val version = 2

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val op = rx("(Покупка|Перевод|Пополнение|Толықтыру|Снятие|Комиссия|Оплата|Возврат суммы|Отмена покупк[аи]|Внесено|Попытка оплаты)\\s*:\\s*")
    private val noise = rx("напоминаем|квитанция оплачена|покажите qr|начислено\\s*:|перевод поступил|погашен|сч[её]т полностью оплачен|никому не|код\\s*:\\s*\\d")
    private val stop = rx("доступно|комиссия\\s*:|лимит\\s*:|:\\s")
    private val notPerson = rx("^(?:в|с|со|на|через)\\s|kaspi|банкомат|терминал")

    override fun canHandle(n: RawNotification) = n.packageName == ParserRegistry.KASPI_PACKAGE

    override fun parse(n: RawNotification): ParseResult {
        val text = n.body.replace(Regex("\\s+"), " ").trim()
        val m = op.find(text)
        if (m == null) return if (noise.containsMatchIn("${n.title} $text")) ParseResult.Ignored("служебное сообщение Kaspi") else BankText.parse(n)

        val rest = text.substring(m.range.last + 1)
        val amount = AmountParser.findAll(rest).firstOrNull()?.takeIf { it.range.first == 0 }
            ?: return ParseResult.Failed("Kaspi: после «${m.groupValues[1]}:» нет суммы")
        if (amount.money.minor <= 0) return ParseResult.Ignored("нулевая сумма")
        val tail = rest.substring(amount.range.last + 1).trim()
        val who = (stop.find(tail)?.let { tail.substring(0, it.range.first) } ?: tail).trim().trim(',', '.', ';').ifEmpty { null }?.take(80)

        val word = m.groupValues[1].lowercase()
        val kind = when {
            word.startsWith("попытка") -> TxKind.DECLINED
            word.startsWith("покупка") -> TxKind.PURCHASE
            word.startsWith("перевод") -> TxKind.TRANSFER_OUT
            word.startsWith("возврат") || word.startsWith("отмена") -> TxKind.REFUND
            word.startsWith("комиссия") -> TxKind.FEE
            word.startsWith("оплата") -> if (who?.contains("обслуживание", ignoreCase = true) == true) TxKind.FEE else TxKind.PURCHASE
            // Снятие наличных и погашение Kaspi Red — деньги остаются своими; наличные траты вносятся вручную.
            word.startsWith("снятие") || word.startsWith("внесено") -> TxKind.OWN_TRANSFER
            // «Пополнение: 40 000 ₸ Гүлнұр А.» — входящий перевод от человека; «В Kaspi Терминале» — пополнение.
            else -> if (who != null && !notPerson.containsMatchIn(who)) TxKind.TRANSFER_IN else TxKind.TOPUP
        }
        return ParseResult.Parsed(ParsedTx(kind, amount.money.minor, amount.money.currency, who, null, n.postTime))
    }
}

/** Любой другой банк, добавленный в источники вручную. */
class GenericBankParser : NotificationParser {
    override val source = Source.OTHER_BANK
    override val version = 2

    override fun canHandle(n: RawNotification) = true

    override fun parse(n: RawNotification): ParseResult = BankText.parse(n)
}
