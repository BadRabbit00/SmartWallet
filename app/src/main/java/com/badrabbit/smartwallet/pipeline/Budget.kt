package com.badrabbit.smartwallet.pipeline

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Средний расход по категории за окно, приведённый к месяцу. */
data class Average(val window: Window, val monthlyMinor: Long)

enum class Window(val days: Int, val title: String) {
    WEEK(7, "неделя"), MONTH(30, "месяц"), QUARTER(91, "3 месяца"), HALF(182, "полгода"), YEAR(365, "год"),
}

/**
 * Лимиты по категориям: расход за текущий период, средние за прошлое и подсказка лимита.
 * Считается только в тенге и только то, что входит в траты. Вся арифметика целочисленная.
 */
object Budget {
    private const val DAYS_IN_MONTH_X100 = 3044L // 30,44 дня

    /** Начало текущего периода: последний день с номером [startDay], не позже сегодняшнего. */
    fun periodStart(today: LocalDate, startDay: Int): LocalDate {
        fun inMonth(d: LocalDate) = d.withDayOfMonth(minOf(startDay.coerceIn(1, 31), d.lengthOfMonth()))
        val thisMonth = inMonth(today)
        return if (thisMonth <= today) thisMonth else inMonth(today.minusMonths(1))
    }

    fun periodEnd(start: LocalDate, startDay: Int): LocalDate =
        start.plusMonths(1).let { it.withDayOfMonth(minOf(startDay.coerceIn(1, 31), it.lengthOfMonth())) }

    /** Расход по категориям с [from] включительно до [to] не включая; ключ null — без категории. */
    fun spentByCategory(rows: List<TxRow>, from: LocalDate, to: LocalDate, transferOutIsSpending: Boolean): Map<Long?, Long> {
        val a = from.atStartOfDay(ALMATY).toInstant().toEpochMilli()
        val b = to.atStartOfDay(ALMATY).toInstant().toEpochMilli()
        return rows.asSequence()
            .filter { it.tx.currency == "KZT" && it.tx.occurredAt in a until b }
            .groupBy({ it.tx.categoryId }, { SummaryCalculator.spending(it, transferOutIsSpending) })
            .mapValues { it.value.sum() }
    }

    /**
     * Средние за неделю, месяц, 3 месяца, полгода и год, приведённые к месяцу.
     * Окно длиннее, чем вся накопленная история, не показывается: среднее по нему было бы занижено.
     */
    fun averages(rows: List<TxRow>, categoryId: Long?, today: LocalDate, transferOutIsSpending: Boolean): List<Average> {
        val first = rows.minOfOrNull { it.tx.occurredAt } ?: return emptyList()
        val history = ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(first).atZone(ALMATY).toLocalDate(), today) + 1
        val end = today.plusDays(1)
        return Window.entries.filter { it.days <= history }.map { w ->
            val spent = spentByCategory(rows, end.minusDays(w.days.toLong()), end, transferOutIsSpending)[categoryId] ?: 0
            Average(w, spent * DAYS_IN_MONTH_X100 / (w.days * 100L))
        }
    }

    /**
     * Подсказка лимита: среднее за 3 месяца, если истории хватает, иначе за месяц, иначе за неделю,
     * округлённое вверх до удобного числа. null — предложить нечего.
     */
    fun suggestLimit(averages: List<Average>): Long? {
        val base = listOf(Window.QUARTER, Window.MONTH, Window.WEEK)
            .firstNotNullOfOrNull { w -> averages.firstOrNull { it.window == w } }?.monthlyMinor ?: return null
        if (base <= 0) return null
        val tenge = (base + 99) / 100
        val step = when {
            tenge < 10_000 -> 500L
            tenge < 100_000 -> 5_000L
            else -> 10_000L
        }
        return (tenge + step - 1) / step * step * 100
    }
}
