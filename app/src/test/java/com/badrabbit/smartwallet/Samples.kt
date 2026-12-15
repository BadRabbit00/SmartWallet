package com.badrabbit.smartwallet

import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.data.Settings
import com.badrabbit.smartwallet.domain.SourceKind
import java.time.Instant

/**
 * Образцы пушей для тестов парсеров.
 *
 * Два вида: «опубликованные» — дословные тексты из открытых проектов и датасета zenmoney/sms-formats
 * (источники — в README), и «синтетические» — составленные по типичным формулировкам.
 * Пушей владельца здесь ещё нет: после этапа 0 сюда добавляются реальные из экспорта «Образцы пушей».
 * Правило из спеки: новый формат = новый образец здесь.
 */
data class Sample(
    val name: String,
    val pkg: String,
    val title: String?,
    val text: String?,
    val expect: Expect,
    val bigText: String? = null,
    val channel: String? = "payments",
)

sealed interface Expect {
    data class Tx(
        val kind: TxKind,
        val amountMinor: Long,
        val currency: String = "KZT",
        val merchant: String? = null,
        val card: String? = null,
    ) : Expect

    data object Ignored : Expect

    /** Отброшено фильтром канала ещё до сохранения. */
    data object Dropped : Expect
    data object Failed : Expect
}

const val WALLET = "com.google.android.apps.walletnfcrel"
const val GMS = "com.google.android.gms"
const val KASPI = "kz.kaspi.mobile"

/**
 * Белый список как в приложении сразу после установки плюс «другой банк», добавленный вручную.
 * Тесты идут через тот же отбор по пакету и каналу, что и сервис.
 */
fun testKindOf(packageName: String, channelId: String?): SourceKind? {
    if (packageName == OTHER) return SourceKind.BANK
    val s = Settings.STARTER_SOURCES.firstOrNull { it.packageName == packageName } ?: return null
    return s.kind.takeIf { s.channelPrefix == null || channelId?.startsWith(s.channelPrefix!!) == true }
}
const val OTHER = "kz.example.bank"
const val PURCHASES = "tapandpay.transactions.low"

fun raw(
    pkg: String, title: String?, text: String?, bigText: String? = null, at: Long = 1_765_700_000_000,
    key: String = "0|$pkg|1|null|10", channel: String? = if (pkg == WALLET) PURCHASES else "payments",
) =
    RawNotification(0, pkg, channel, title, text, bigText, null, Instant.ofEpochMilli(at), key)

private fun wallet(name: String, title: String, text: String, expect: Expect, channel: String? = PURCHASES) =
    Sample(name, WALLET, title, text, expect, channel = channel)

private fun kaspi(name: String, text: String, expect: Expect, title: String = "Kaspi Gold") = Sample(name, KASPI, title, text, expect)

val SAMPLES = listOf(
    // --- Google Wallet: опубликованные образцы ---
    wallet("wallet ru без цифр карты", "SAFEWAY #1551", "8,83\u00A0$ с карты Venmo", Expect.Tx(TxKind.PURCHASE, 883, "USD", "SAFEWAY #1551")),
    wallet("wallet ru mdl", "USM CONTABILITATEA", "4 500,00 MDL с карты Visa Classic ••0354",
        Expect.Tx(TxKind.PURCHASE, 450_000, "MDL", "USM CONTABILITATEA", "0354")),
    wallet("wallet uk", "SILPO", "1\u00A0023,37\u00A0грн – PUMB Visa ••7343", Expect.Tx(TxKind.PURCHASE, 102_337, "UAH", "SILPO", "7343")),
    wallet("wallet en", "Coffee", "$123.45 with Amex •••• 1234", Expect.Tx(TxKind.PURCHASE, 12_345, "USD", "Coffee", "1234")),
    wallet("wallet es", "MERPAGO*MAXIMARKETLIM", "CLP2,400 con credito", Expect.Tx(TxKind.PURCHASE, 240_000, "CLP", "MERPAGO*MAXIMARKETLIM")),
    wallet("wallet de", "LS miro Passage Sihlqu", "CHF\u00A05.50 mit Platin MasterCard", Expect.Tx(TxKind.PURCHASE, 550, "CHF", "LS miro Passage Sihlqu")),
    // --- Google Wallet: синтетические ---
    wallet("wallet kzt", "Magnum Cash&Carry", "1 250,00 ₸ с карты Visa •••• 1234", Expect.Tx(TxKind.PURCHASE, 125_000, merchant = "Magnum Cash&Carry", card = "1234")),
    wallet("wallet чужой канал", "Google Wallet", "Карта готова к оплате", Expect.Dropped, channel = "tapandpay.other"),
    wallet("wallet акция чужой канал", "Бонус", "500 ₸ за первую оплату", Expect.Dropped, channel = "tapandpay.promo"),
    wallet("wallet не с суммы", "Google Wallet", "Получите 500 ₸ за первую оплату", Expect.Ignored),
    Sample("gms канал покупок", GMS, "Yandex Go", "2 300 ₸ с карты Kaspi Gold", Expect.Tx(TxKind.PURCHASE, 230_000, merchant = "Yandex Go"), channel = PURCHASES),
    Sample("gms не оплата", GMS, "Вход в аккаунт", "Новый вход на устройстве Pixel", Expect.Dropped),
    Sample("gms сумма в чужом канале", GMS, "Google Play", "1 990 ₸ за подписку", Expect.Dropped),

    // --- Kaspi: опубликованные образцы ---
    kaspi("kaspi покупка", "Покупка: 19 500 ₸ ASTYKZHAN-KOSTANAY LTD Доступно: 110 995,66 ₸", Expect.Tx(TxKind.PURCHASE, 1_950_000, merchant = "ASTYKZHAN-KOSTANAY LTD")),
    kaspi("kaspi покупка старая", "Покупка: 1803т Доступно: 56 033,41т", Expect.Tx(TxKind.PURCHASE, 180_300)),
    kaspi("kaspi покупка в обработке", "Банк продавца обрабатывает вашу покупку Покупка: 200 ₸ ONESHOT Доступно: 61 543,45 ₸",
        Expect.Tx(TxKind.PURCHASE, 20_000, merchant = "ONESHOT")),
    kaspi("kaspi перевод", "Перевод: 8500 ₸ Сауле Сериковна А. Доступно: 864 572,75 ₸", Expect.Tx(TxKind.TRANSFER_OUT, 850_000, merchant = "Сауле Сериковна А")),
    kaspi("kaspi входящий", "Пополнение: 40 000 ₸ Гүлнұр А.", Expect.Tx(TxKind.TRANSFER_IN, 4_000_000, merchant = "Гүлнұр А")),
    kaspi("kaspi входящий многострочный", "Пополнение: 20 000 ₸\nМаргарита Ивановна Ж.\nДоступно: 36 333,19 ₸",
        Expect.Tx(TxKind.TRANSFER_IN, 2_000_000, merchant = "Маргарита Ивановна Ж")),
    kaspi("kaspi входящий kz с комментарием", "Толықтыру: 200 000 ₸ Толғанай М.: Остальное на днях ", Expect.Tx(TxKind.TRANSFER_IN, 20_000_000, merchant = "Толғанай М")),
    kaspi("kaspi перевод поступил", "Перевод поступил", Expect.Ignored),
    kaspi("kaspi пополнение терминал", "Пополнение: 45 000т В Kaspi Терминале Доступно: 45 030,02т", Expect.Tx(TxKind.TOPUP, 4_500_000, merchant = "В Kaspi Терминале")),
    kaspi("kaspi пополнение с карты", "Пополнение: 60 000т С карты другого банка Доступно: 73 864т", Expect.Tx(TxKind.TOPUP, 6_000_000, merchant = "С карты другого банка")),
    kaspi("kaspi возврат", "Возврат суммы: 353 ₸ Магазин на Kaspi.kz Доступно: 11 632,77 ₸", Expect.Tx(TxKind.REFUND, 35_300, merchant = "Магазин на Kaspi.kz")),
    kaspi("kaspi отмена", "Отмена покупка: 19 500 ₸ ASTYKZHAN-KOSTANAY LTD Доступно: 110 995,66 ₸", Expect.Tx(TxKind.REFUND, 1_950_000, merchant = "ASTYKZHAN-KOSTANAY LTD")),
    kaspi("kaspi комиссия", "Комиссия: 1 995 ₸ За годовое обслуживание Доступно: 14 265,08 ₸", Expect.Tx(TxKind.FEE, 199_500, merchant = "За годовое обслуживание")),
    kaspi("kaspi оплата обслуживания", "Оплата: 1 995 ₸ За годовое обслуживание Доступно: 8 385 ₸", Expect.Tx(TxKind.FEE, 199_500, merchant = "За годовое обслуживание")),
    kaspi("kaspi снятие", "Снятие: 5 000 ₸ В Kaspi Банкомате", Expect.Tx(TxKind.OWN_TRANSFER, 500_000, merchant = "В Kaspi Банкомате")),
    kaspi("kaspi снятие с комиссией", "Снятие: 200 000т Банкомате ATM US Kunaeva 58 Комиссия: 1102т Доступно: 3736,56т",
        Expect.Tx(TxKind.OWN_TRANSFER, 20_000_000, merchant = "Банкомате ATM US Kunaeva 58")),
    kaspi("kaspi превышен лимит", "Превышен лимит на покупки и переводы в интернете. Попытка оплаты: 174,17 USD TRELLO.COM* ATLASSIAN Лимит: 25 000 ₸",
        Expect.Tx(TxKind.DECLINED, 17_417, "USD", "TRELLO.COM* ATLASSIAN")),
    kaspi("kaspi red внесено", "Внесено: 6 589 ₸ Доступно: 150 000 ₸", Expect.Tx(TxKind.OWN_TRANSFER, 658_900), title = "Kaspi Red"),
    kaspi("kaspi red погашение", "Задолженность частично погашена 4 888 ₸ Доступно: 205 000 ₸", Expect.Ignored, title = "Kaspi Red"),
    kaspi("kaspi red напоминание", "Напоминаем об оплате счета Сумма счета: 7765 ₸ Срок оплаты: 12 ноября", Expect.Ignored, title = "Kaspi Red"),
    kaspi("kaspi кредит", "Кредит на Покупки Платеж погашен Принято: 82 801 ₸", Expect.Ignored, title = "Kaspi Кредит"),
    kaspi("kaspi квитанция", "Квитанция оплачена", Expect.Ignored, title = "Платежи"),
    kaspi("kaspi проезд", "O-CITY. Оплата проезда по Kaspi QR Покажите QR-код контролёру", Expect.Ignored, title = "Платежи"),
    kaspi("kaspi бонусы", "Акция: 3% Начислено: 78,72 Б Доступно: 236,62 Б", Expect.Ignored, title = "Kaspi Бонус"),
    kaspi("kaspi код", "Код:1234 Вы переводите 20 000KZT. НИКОМУ НЕ ГОВОРИТЕ КОД!", Expect.Ignored, title = "Kaspi.kz"),
    // --- Kaspi: синтетические ---
    kaspi("kaspi реклама", "Скидка до 50 000 ₸ на смартфоны. Успей купить!", Expect.Ignored, title = "Kaspi Магазин"),
    kaspi("kaspi лимит", "Ваш лимит: 300 000 ₸", Expect.Ignored, title = "Kaspi.kz"),
    kaspi("kaspi непонятно с суммой", "Зарезервировано 5 000 ₸", Expect.Failed, title = "Kaspi.kz"),
    kaspi("kaspi оплата без суммы", "Оплата прошла успешно", Expect.Failed, title = "Kaspi.kz"),
    Sample("kaspi bigText", KASPI, "Kaspi Gold", "Покупка: 3 100 ₸…", Expect.Tx(TxKind.PURCHASE, 310_000, merchant = "GALMART"),
        bigText = "Покупка: 3 100 ₸ GALMART Доступно: 1 000 ₸"),

    // --- Другие банки Казахстана: опубликованные образцы ---
    Sample("halyk оплата qr", OTHER, "Halyk", "09:48 Оплата *6917 250 ₸ Платеж QR MINIMARKET LEMON MARKET. Пользуйтесь Halyk+",
        Expect.Tx(TxKind.PURCHASE, 25_000, merchant = "Платеж QR MINIMARKET LEMON MARKET", card = "6917")),
    Sample("halyk оплата", OTHER, "Halyk", "13:38 Оплата *3027 2173.00KZT KASSA 4 (AF43) MAGNUM. Доступно 10288968.81KZT.",
        Expect.Tx(TxKind.PURCHASE, 217_300, merchant = "KASSA 4 (AF43) MAGNUM", card = "3027")),
    Sample("halyk перевод", OTHER, "Halyk", "Вы перевели: 60 000.00 ₸ ОЛЬГА НИКОЛАЕВНА С..:", Expect.Tx(TxKind.TRANSFER_OUT, 6_000_000, merchant = "ОЛЬГА НИКОЛАЕВНА С")),
    Sample("halyk входящий", OTHER, "Halyk", "Вы получили перевод: 29 000.00 ₸ Елена Витальевна А.:", Expect.Tx(TxKind.TRANSFER_IN, 2_900_000, merchant = "Елена Витальевна А")),
    Sample("freedom покупка", OTHER, "Покупка Minutka cooking", "-2 600 ₸ Доступно 10 758,47 ₸ Списано с Freedom **5275",
        Expect.Tx(TxKind.PURCHASE, 260_000, merchant = "Minutka cooking", card = "5275")),
    Sample("freedom перевод", OTHER, "Перевод Абай И.", "-4 600 ₸ Доступно 4 254,45 ₸ Списано с Deposit Card **5275",
        Expect.Tx(TxKind.TRANSFER_OUT, 460_000, merchant = "Абай И", card = "5275")),
    Sample("freedom возврат", OTHER, "Возврат WILDBERRIES,ALMATYKZ", "+11 ₸ WILDBERRIES,ALMATYKZ Доступно 16 597,93 ₸ Пополнено Freedom **4208",
        Expect.Tx(TxKind.REFUND, 1_100, merchant = "WILDBERRIES,ALMATYKZ", card = "4208")),
    Sample("jusan оплата", OTHER, "Списание с карты", "Вы оплатили 2 230₸ в YANDEX.GO. Доступно 629.38₸", Expect.Tx(TxKind.PURCHASE, 223_000, merchant = "YANDEX.GO")),
    Sample("jusan входящий", OTHER, "Перевод", "Вам перевели 2 000₸ из другого банка. Доступно 870.38₸", Expect.Tx(TxKind.TRANSFER_IN, 200_000)),
    Sample("forte покупка", OTHER, "ForteApp", "Покупка: −1 220.00 ₸ YANDEX.GO Карта *9692 Остаток: Собственные 52 809.58 ₸",
        Expect.Tx(TxKind.PURCHASE, 122_000, merchant = "YANDEX.GO", card = "9692")),
    Sample("bcc отказ", OTHER, "BCC.KZ", "10798.00 KZT otklonena oplata OZON ALMATY KZ karta 4**7533 Balans 103556.94", Expect.Tx(TxKind.DECLINED, 1_079_800, card = "7533")),

    // --- Прочие банки: синтетические ---
    Sample("другой банк en", OTHER, "Bank", "Purchase USD 12.50 at AMAZON. Card *9999. Available: USD 100.00",
        Expect.Tx(TxKind.PURCHASE, 1_250, "USD", "AMAZON", "9999")),
    Sample("другой банк ru", OTHER, "Банк", "Списание 4 500,00 KZT, карта 1111, YANDEX.EDA. Остаток 20 000,00 KZT",
        Expect.Tx(TxKind.PURCHASE, 450_000, merchant = "YANDEX.EDA", card = "1111")),
)
