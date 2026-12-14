package com.badrabbit.smartwallet.ui

import com.badrabbit.smartwallet.pipeline.ALMATY
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val RU = Locale.forLanguageTag("ru")
private val dayFmt = DateTimeFormatter.ofPattern("d MMMM, EEEE", RU)
private val shortFmt = DateTimeFormatter.ofPattern("d MMM", RU)
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", RU)
private val monthFmt = DateTimeFormatter.ofPattern("LLLL yyyy", RU)

fun currencySign(currency: String) = when (currency) {
    "KZT" -> "₸"
    "USD" -> "$"
    "EUR" -> "€"
    "RUB" -> "₽"
    else -> currency
}

/** 125050, KZT → «1 250,50 ₸». Копейки показываются, только если они есть. Без Double. */
fun money(minor: Long, currency: String): String {
    val a = abs(minor)
    val whole = (a / 100).toString().reversed().chunked(3).joinToString(" ").reversed()
    val frac = (a % 100).let { if (it == 0L) "" else "," + it.toString().padStart(2, '0') }
    return "${if (minor < 0) "−" else ""}$whole$frac ${currencySign(currency)}"
}

/** Сумма для поля ввода: «1250,50». */
fun amountInput(minor: Long): String = "${minor / 100}" + (minor % 100).let { if (it == 0L) "" else "," + it.toString().padStart(2, '0') }

fun zoned(epochMs: Long): ZonedDateTime = Instant.ofEpochMilli(epochMs).atZone(ALMATY)
fun dayOf(epochMs: Long): LocalDate = zoned(epochMs).toLocalDate()
fun timeText(epochMs: Long): String = timeFmt.format(zoned(epochMs))
fun dayText(day: LocalDate): String = dayFmt.format(day)
fun shortDate(day: LocalDate): String = shortFmt.format(day)
fun monthText(day: LocalDate): String = monthFmt.format(day).replaceFirstChar { it.titlecase(RU) }
fun startOfDayMs(day: LocalDate): Long = day.atStartOfDay(ALMATY).toInstant().toEpochMilli()

/** «только что», «5 мин назад», «3 ч назад», «2 дн назад». */
fun ago(fromMs: Long, nowMs: Long): String {
    val min = (nowMs - fromMs) / 60_000
    return when {
        min < 1 -> "только что"
        min < 60 -> "$min мин назад"
        min < 60 * 24 -> "${min / 60} ч назад"
        else -> "${min / (60 * 24)} дн назад"
    }
}
