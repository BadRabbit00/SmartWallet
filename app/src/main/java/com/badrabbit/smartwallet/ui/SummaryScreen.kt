package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.CurrencySummary
import com.badrabbit.smartwallet.pipeline.Slice
import com.badrabbit.smartwallet.pipeline.SummaryCalculator
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class PeriodMode(val title: String) { WEEK("Неделя"), MONTH("Месяц"), CUSTOM("Свой") }

/** Период [from; to] включительно и предыдущий период той же длины. */
data class Period(val from: LocalDate, val to: LocalDate) {
    val days: Long get() = ChronoUnit.DAYS.between(from, to) + 1
    fun contains(epochMs: Long) = dayOf(epochMs).let { it >= from && it <= to }

    companion object {
        fun week(anchor: LocalDate) = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).let { Period(it, it.plusDays(6)) }
        fun month(anchor: LocalDate) = Period(anchor.withDayOfMonth(1), anchor.with(TemporalAdjusters.lastDayOfMonth()))
    }
}

fun Period.shift(mode: PeriodMode, step: Int): Period = when (mode) {
    PeriodMode.WEEK -> Period.week(from.plusWeeks(step.toLong()))
    PeriodMode.MONTH -> Period.month(from.plusMonths(step.toLong()))
    PeriodMode.CUSTOM -> Period(from.plusDays(days * step), to.plusDays(days * step))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SummaryScreen(vm: WalletViewModel) {
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now(ALMATY) }
    var mode by rememberSaveable { mutableStateOf(PeriodMode.MONTH) }
    var fromDay by rememberSaveable { mutableStateOf(Period.month(today).from.toEpochDay()) }
    var toDay by rememberSaveable { mutableStateOf(Period.month(today).to.toEpochDay()) }
    var pickRange by remember { mutableStateOf(false) }
    val period = Period(LocalDate.ofEpochDay(fromDay), LocalDate.ofEpochDay(toDay))
    fun set(p: Period) { fromDay = p.from.toEpochDay(); toDay = p.to.toEpochDay() }

    val previous = period.shift(mode, -1)
    val summaries = remember(rows, period, settings.transferOutIsSpending) {
        SummaryCalculator.summarize(
            rows.filter { period.contains(it.tx.occurredAt) },
            rows.filter { previous.contains(it.tx.occurredAt) },
            settings.transferOutIsSpending,
        )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Итоги", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in PeriodMode.entries) EvaChip(m.title, mode == m, {
                    mode = m
                    when (m) {
                        PeriodMode.WEEK -> set(Period.week(today))
                        PeriodMode.MONTH -> set(Period.month(today))
                        PeriodMode.CUSTOM -> pickRange = true
                    }
                })
            }
        }
        item {
            Row(Modifier.fillMaxWidth().clip(Eva.RTile).background(Eva.Surf1), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { set(period.shift(mode, -1)) }) { Icon(EvaIcons.Left, "Предыдущий период") }
                Text(
                    when (mode) {
                        PeriodMode.MONTH -> monthText(period.from)
                        else -> "${shortDate(period.from)} — ${shortDate(period.to)} ${period.to.year}"
                    },
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                )
                if (mode == PeriodMode.CUSTOM) TextButton(onClick = { pickRange = true }) { Text("Изменить") }
                IconButton(onClick = { set(period.shift(mode, 1)) }) { Icon(EvaIcons.Right, "Следующий период") }
            }
        }
        if (summaries.isEmpty()) item { EvaCard { EmptyState("За этот период трат нет.") } }
        for (s in summaries) {
            item(key = "total${s.currency}") { TotalCard(s) }
            if (s.byCategory.isNotEmpty()) item(key = "cat${s.currency}") { Breakdown("По категориям", s, s.byCategory, categories) }
            if (s.byCard.isNotEmpty()) item(key = "card${s.currency}") { Breakdown("По картам", s, s.byCard, categories) }
            if (s.topMerchants.isNotEmpty()) item(key = "top${s.currency}") { Breakdown("Топ магазинов", s, s.topMerchants, categories) }
        }
    }

    if (pickRange) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = period.from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            initialSelectedEndDateMillis = period.to.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
        DatePickerDialog(
            onDismissRequest = { pickRange = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedStartDateMillis != null,
                    onClick = {
                        val start = day(state.selectedStartDateMillis!!)
                        set(Period(start, state.selectedEndDateMillis?.let(::day) ?: start))
                        mode = PeriodMode.CUSTOM
                        pickRange = false
                    },
                ) { Text("Выбрать") }
            },
            dismissButton = { TextButton(onClick = { pickRange = false }) { Text("Отмена") } },
        ) {
            DateRangePicker(state, Modifier.height(480.dp), title = { Text("Период", Modifier.padding(start = 24.dp, top = 16.dp)) })
        }
    }
}

@Composable
private fun TotalCard(s: CurrencySummary) {
    EvaCard {
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Потрачено", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
            Text(money(s.totalMinor, s.currency), style = MaterialTheme.typography.displaySmall)
            val diff = s.totalMinor - s.previousTotalMinor
            Text(
                when {
                    s.previousTotalMinor == 0L -> "В прошлом периоде трат не было"
                    diff == 0L -> "Столько же, сколько в прошлом периоде"
                    else -> {
                        // Проценты считаем в целых числах.
                        val pct = kotlin.math.abs(diff) * 100 / kotlin.math.abs(s.previousTotalMinor)
                        "На ${money(kotlin.math.abs(diff), s.currency)} (${pct}%) ${if (diff > 0) "больше" else "меньше"}, чем в прошлом периоде"
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (diff > 0 && s.previousTotalMinor != 0L) Eva.OnLateC else Eva.Fg2,
            )
            Text("Операций: ${s.count}", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
        }
    }
}

@Composable
private fun Breakdown(title: String, s: CurrencySummary, slices: List<Slice>, categories: List<CategoryEntity>) {
    val max = slices.maxOf { it.amountMinor }.coerceAtLeast(1)
    EvaCard(title = title, aside = currencySign(s.currency)) {
        for (slice in slices) {
            val color = slice.categoryId?.let { id -> categories.firstOrNull { it.id == id }?.let { Color(it.color) } } ?: Eva.Pri
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row {
                    Text(slice.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(money(slice.amountMinor, s.currency), style = MaterialTheme.typography.bodyMedium)
                }
                // Доля от самой большой строки; отрицательные (возвратов больше, чем покупок) — без полосы.
                val share = (slice.amountMinor.coerceAtLeast(0).toFloat() / max).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(Eva.RPill).background(Eva.Surf2)) {
                    if (share > 0f) Box(Modifier.fillMaxWidth(share).height(6.dp).clip(Eva.RPill).background(color))
                }
            }
        }
    }
}
