package com.badrabbit.smartwallet

import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.ParserRegistry
import java.time.Instant

/**
 * Образцы пушей для тестов парсеров.
 *
 * ВНИМАНИЕ: пока это СИНТЕТИЧЕСКИЕ образцы, составленные по типичным формулировкам.
 * После этапа 0 (логгер, 1–2 недели) сюда добавляются реальные пуши из экспорта
 * «Образцы пушей (JSONL)». Правило из спеки: новый формат = новый образец здесь.
 */
data class Sample(
    val name: String,
    val pkg: String,
    val title: String?,
    val text: String?,
    val expect: Expect,
    val bigText: String? = null,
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
    data object Failed : Expect
}

const val WALLET = ParserRegistry.WALLET_PACKAGE
const val GMS = ParserRegistry.GMS_PACKAGE
const val KASPI = ParserRegistry.KASPI_PACKAGE
const val OTHER = "kz.example.bank"

fun raw(pkg: String, title: String?, text: String?, bigText: String? = null, at: Long = 1_765_700_000_000, key: String = "0|$pkg|1|null|10") =
    RawNotification(0, pkg, "payments", title, text, bigText, null, Instant.ofEpochMilli(at), key)

val SAMPLES = listOf(
    // --- Google Wallet ---
    Sample("wallet ru", WALLET, "Magnum Cash&Carry", "1 250,00 ₸ • Visa •••• 1234",
        Expect.Tx(TxKind.PURCHASE, 125_000, merchant = "Magnum Cash&Carry", card = "1234")),
    Sample("wallet en", WALLET, "Starbucks", "KZT1,250.00 with Mastercard ••5678",
        Expect.Tx(TxKind.PURCHASE, 125_000, merchant = "Starbucks", card = "5678")),
    Sample("wallet usd", WALLET, "Steam", "$9.99 with Visa •••• 1234",
        Expect.Tx(TxKind.PURCHASE, 999, "USD", "Steam", "1234")),
    Sample("wallet nbsp", WALLET, "Glovo", "12 450 ₸ · Visa ····1234",
        Expect.Tx(TxKind.PURCHASE, 1_245_000, merchant = "Glovo", card = "1234")),
    Sample("wallet без суммы", WALLET, "Google Wallet", "Карта готова к оплате", Expect.Ignored),
    Sample("gms оплата", GMS, "Yandex Go", "2 300 ₸ • Visa •••• 1234",
        Expect.Tx(TxKind.PURCHASE, 230_000, merchant = "Yandex Go", card = "1234")),
    Sample("gms не оплата", GMS, "Вход в аккаунт", "Новый вход на устройстве Pixel", Expect.Ignored),
    Sample("gms сумма без карты", GMS, "Google Play", "Подписка продлена: 1 990 ₸", Expect.Ignored),

    // --- Kaspi ---
    Sample("kaspi покупка", KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM CASH&CARRY ALMATY KZ. Доступно: 15 300,50 ₸",
        Expect.Tx(TxKind.PURCHASE, 245_000, merchant = "MAGNUM CASH&CARRY ALMATY KZ")),
    Sample("kaspi покупка в", KASPI, "Kaspi.kz", "Покупка в SMALL на сумму 7 890 ₸",
        Expect.Tx(TxKind.PURCHASE, 789_000, merchant = "SMALL")),
    Sample("kaspi qr", KASPI, "Kaspi QR", "Оплата 1 200 ₸ в Coffee Boom. Карта *4321",
        Expect.Tx(TxKind.PURCHASE, 120_000, merchant = "Coffee Boom", card = "4321")),
    Sample("kaspi перевод", KASPI, "Kaspi Gold", "Перевод 5 000 ₸. Получатель: Айгуль К. Доступно: 10 000 ₸",
        Expect.Tx(TxKind.TRANSFER_OUT, 500_000, merchant = "Айгуль К")),
    Sample("kaspi перевод от", KASPI, "Kaspi Gold", "Перевод от Иван И. 10 000 ₸",
        Expect.Tx(TxKind.TRANSFER_IN, 1_000_000, merchant = "Иван И")),
    Sample("kaspi пополнение", KASPI, "Kaspi Gold", "Пополнение 50 000 ₸. Доступно: 65 300 ₸",
        Expect.Tx(TxKind.TOPUP, 5_000_000)),
    Sample("kaspi возврат", KASPI, "Kaspi Gold", "Возврат 1 200 ₸. TECHNODOM. Доступно: 16 500 ₸",
        Expect.Tx(TxKind.REFUND, 120_000, merchant = "TECHNODOM")),
    Sample("kaspi между своими", KASPI, "Kaspi.kz", "Перевод между своими счетами: 20 000 ₸",
        Expect.Tx(TxKind.OWN_TRANSFER, 2_000_000)),
    Sample("kaspi отказ", KASPI, "Kaspi Gold", "Покупка 99 000 ₸ отклонена. Недостаточно средств. TECHNODOM",
        Expect.Tx(TxKind.DECLINED, 9_900_000)),
    Sample("kaspi комиссия", KASPI, "Kaspi Gold", "Комиссия 150 ₸ за перевод",
        Expect.Tx(TxKind.FEE, 15_000)),
    Sample("kaspi реклама", KASPI, "Kaspi Магазин", "Скидка до 50 000 ₸ на смартфоны. Успей купить!", Expect.Ignored),
    Sample("kaspi код", KASPI, "Kaspi.kz", "Никому не сообщайте код: 1234", Expect.Ignored),
    Sample("kaspi непонятно с суммой", KASPI, "Kaspi.kz", "Ваш лимит: 300 000 ₸", Expect.Failed),
    Sample("kaspi оплата без суммы", KASPI, "Kaspi.kz", "Оплата прошла успешно", Expect.Failed),
    Sample("kaspi bigText", KASPI, "Kaspi Gold", "Покупка 3 100 ₸…",
        Expect.Tx(TxKind.PURCHASE, 310_000, merchant = "GALMART"),
        bigText = "Покупка 3 100 ₸. GALMART. Доступно: 1 000 ₸"),

    // --- Прочие банки ---
    Sample("другой банк en", OTHER, "Bank", "Purchase USD 12.50 at AMAZON. Card *9999. Available: USD 100.00",
        Expect.Tx(TxKind.PURCHASE, 1_250, "USD", "AMAZON", "9999")),
    Sample("другой банк ru", OTHER, "Банк", "Списание 4 500,00 KZT, карта 1111, YANDEX.EDA. Остаток 20 000,00 KZT",
        Expect.Tx(TxKind.PURCHASE, 450_000, merchant = "YANDEX.EDA", card = "1111")),
)
