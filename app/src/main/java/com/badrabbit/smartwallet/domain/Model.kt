package com.badrabbit.smartwallet.domain

import java.time.Instant

/**
 * Вид источника — как читать его уведомления. Задаётся в настройках для каждого приложения,
 * в коде нет привязки к конкретным пакетам.
 */
enum class SourceKind(val title: String) {
    /** Банк: тип операции, сумма и магазин находятся в тексте по словам-признакам. */
    BANK("Банк"),

    /** Кошелёк: заголовок — магазин, текст начинается с суммы, слов-признаков нет. */
    WALLET("Кошелёк"),
}

const val MANUAL_SOURCE = "MANUAL"

/**
 * Квитанция, которой поделились с приложением. Это не уведомление, но идёт тем же конвейером:
 * хранится как исходник с таким «пакетом» и разбирается отдельным парсером.
 */
const val RECEIPT_PACKAGE = "receipt"
const val RECEIPT_SOURCE = "RECEIPT:$RECEIPT_PACKAGE"

/** Операция, взятая из банковской выписки, которой поделились с приложением. */
const val STATEMENT_PACKAGE = "statement"
const val STATEMENT_SOURCE = "STATEMENT:$STATEMENT_PACKAGE"

/** Ключ источника в transactions.source: вид и пакет, например «BANK:kz.kaspi.mobile». */
fun sourceKey(kind: SourceKind, packageName: String): String = "${kind.name}:$packageName"

fun packageOfKey(key: String): String? = key.substringAfter(':', "").ifEmpty { null }

/** При склейке имя магазина и маска карты берутся от банка — он обычно полнее (спека §7). */
fun isBankKey(key: String): Boolean = key.startsWith(SourceKind.BANK.name + ":")

/** Тип операции (спека §5). */
enum class TxKind(val title: String) {
    PURCHASE("Покупка"),
    FEE("Комиссия"),
    REFUND("Возврат"),
    TRANSFER_OUT("Перевод исходящий"),
    TRANSFER_IN("Перевод входящий"),
    OWN_TRANSFER("Между своими счетами"),
    /** Снятие наличных: деньги уходят со счёта в наличные, тратой не считается. */
    WITHDRAWAL("Снятие наличных"),
    CASHBACK("Кэшбэк"),
    TOPUP("Пополнение"),
    DECLINED("Отказ");

    /**
     * Вклад операции в траты: +1 — трата, -1 — вычитается (возврат), 0 — не считается.
     * Исходящий перевод считается тратой только если это включено в настройках.
     */
    fun spendingSign(transferOutIsSpending: Boolean): Int = when (this) {
        PURCHASE, FEE -> 1
        REFUND -> -1
        TRANSFER_OUT -> if (transferOutIsSpending) 1 else 0
        TRANSFER_IN, OWN_TRANSFER, WITHDRAWAL, CASHBACK, TOPUP, DECLINED -> 0
    }

    /** Поступление денег: входящий перевод, пополнение, кэшбэк. Возврат сюда не входит — он уменьшает траты. */
    val isIncome: Boolean get() = this == TRANSFER_IN || this == TOPUP || this == CASHBACK

    /** Нужна ли операции категория. Поступления, свои переводы и отказы в «Неразобранное» не попадают. */
    val needsCategory: Boolean get() = this == PURCHASE || this == FEE || this == REFUND || this == TRANSFER_OUT

    /** Как операция меняет остаток своего счёта: +1 — прибавляет, -1 — убавляет, 0 — не меняет. */
    val balanceSign: Int
        get() = when (this) {
            PURCHASE, FEE, TRANSFER_OUT, OWN_TRANSFER, WITHDRAWAL -> -1
            REFUND, TRANSFER_IN, CASHBACK, TOPUP -> 1
            DECLINED -> 0
        }

    /** Деньги переходят на другой свой счёт (в том числе в наличные). */
    val movesBetweenAccounts: Boolean get() = this == OWN_TRANSFER || this == WITHDRAWAL
}

/** Сырое уведомление в том виде, в каком его отдала система. */
data class RawNotification(
    val id: Long = 0,
    val packageName: String,
    val channelId: String?,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val subText: String?,
    val postTime: Instant,
    val sbnKey: String,
) {
    /** Самый полный текст уведомления: bigText обычно содержит text целиком. */
    val body: String
        get() = listOfNotNull(bigText, text).maxByOrNull { it.length }.orEmpty()
}

/** Результат разбора до нормализации магазина. Деньги — только целые (тиыны/центы). */
data class ParsedTx(
    val kind: TxKind,
    val amountMinor: Long,
    val currency: String,
    val merchantRaw: String?,
    val cardMask: String?,
    val occurredAt: Instant,
    /** Остаток, который банк написал в этом же уведомлении («Доступно: …»), в тенге. Нужен только для сверки. */
    val availableMinor: Long? = null,
)

sealed interface ParseResult {
    data class Parsed(val tx: ParsedTx) : ParseResult

    /** Реклама, «вход в приложение» и т.п. */
    data class Ignored(val reason: String) : ParseResult

    /** Похоже на оплату, но не разобрали — уходит на экран «Неразобранное». */
    data class Failed(val reason: String) : ParseResult
}

enum class ParseStatus { PENDING, PARSED, IGNORED, FAILED, RESOLVED, DISMISSED }

enum class MatchType { EXACT, PREFIX, REGEX }

enum class AccountKind { BANK, CASH }

/** Что записано в планах: обязательный платёж, зарплата или разовое ожидаемое поступление. */
enum class PlanType(val title: String) {
    MANDATORY("Обязательный платёж"),
    SALARY("Зарплата"),
    EXPECTED("Ожидаемое поступление");

    val isIncome: Boolean get() = this != MANDATORY
}
