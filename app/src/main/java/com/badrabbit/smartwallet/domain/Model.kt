package com.badrabbit.smartwallet.domain

import java.time.Instant

/** Откуда пришла операция. */
enum class Source {
    GOOGLE_WALLET,
    KASPI,
    OTHER_BANK,
    MANUAL;

    /** При склейке имя магазина и маска карты берутся от банка — он обычно полнее (спека §7). */
    val isBank: Boolean get() = this == KASPI || this == OTHER_BANK
}

/**
 * Ключ источника, который хранится в transactions.source.
 * Для «прочих банков» включает пакет, чтобы два разных банка считались разными источниками.
 */
fun sourceKey(source: Source, packageName: String): String =
    if (source == Source.OTHER_BANK) "${source.name}:$packageName" else source.name

fun sourceOfKey(key: String): Source =
    runCatching { Source.valueOf(key.substringBefore(':')) }.getOrDefault(Source.OTHER_BANK)

/** Тип операции (спека §5). */
enum class TxKind(val title: String) {
    PURCHASE("Покупка"),
    FEE("Комиссия"),
    REFUND("Возврат"),
    TRANSFER_OUT("Перевод исходящий"),
    TRANSFER_IN("Перевод входящий"),
    OWN_TRANSFER("Между своими счетами"),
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
        TRANSFER_IN, OWN_TRANSFER, CASHBACK, TOPUP, DECLINED -> 0
    }

    /** Поступление денег: входящий перевод, пополнение, кэшбэк. Возврат сюда не входит — он уменьшает траты. */
    val isIncome: Boolean get() = this == TRANSFER_IN || this == TOPUP || this == CASHBACK

    /** Нужна ли операции категория. Поступления, свои переводы и отказы в «Неразобранное» не попадают. */
    val needsCategory: Boolean get() = this == PURCHASE || this == FEE || this == REFUND || this == TRANSFER_OUT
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
