package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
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
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val summaries = remember(rows, period, settings.transferOutIsSpending, accounts) {
        SummaryCalculator.summarize(
            rows.filter { period.contains(it.tx.occurredAt) },
            rows.filter { previous.contains(it.tx.occurredAt) },
            settings.transferOutIsSpending,
            accountNames = accounts.associate { it.id to it.name },
        )
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item { PageTitle("Итоги") }
        item {
            EvaTabs(PeriodMode.entries, mode, { it.title }) { m ->
                mode = m
                when (m) {
                    PeriodMode.WEEK -> set(Period.week(today))
                    PeriodMode.MONTH -> set(Period.month(today))
                    PeriodMode.CUSTOM -> pickRange = true
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EvaIconButton("chevron_left", "Предыдущий период", { set(period.shift(mode, -1)) })
                Text(
                    when (mode) {
                        PeriodMode.MONTH -> monthText(period.from)
                        else -> "${shortDate(period.from)} — ${shortDate(period.to)} ${period.to.year}"
                    },
                    Modifier.weight(1f).padding(horizontal = 4.dp), style = EvaType.LMedium,
                )
                if (mode == PeriodMode.CUSTOM) EvaButton("Изменить", { pickRange = true }, kind = Btn.Text, icon = "calendar_month")
                EvaIconButton("chevron_right", "Следующий период", { set(period.shift(mode, 1)) })
            }
        }
        if (summaries.isEmpty()) item { EmptyRow("За этот период трат нет.") }
        for (s in summaries) {
            item(key = "total${s.currency}") { TotalCard(s) }
            if (s.incomeCount > 0 || s.previousIncomeMinor != 0L) item(key = "income${s.currency}") { IncomeCard(s) }
            if (s.byCategory.isNotEmpty()) item(key = "cat${s.currency}") { Breakdown("По категориям", s, s.byCategory, categories, "category") }
            if (s.byCard.isNotEmpty()) item(key = "card${s.currency}") { Breakdown("По счетам", s, s.byCard, categories, "credit_card") }
            if (s.topMerchants.isNotEmpty()) item(key = "top${s.currency}") { Breakdown("Топ трат", s, s.topMerchants, categories, "payments") }
            if (s.incomeBySender.isNotEmpty()) item(key = "in${s.currency}") { Breakdown("Поступления", s, s.incomeBySender, categories, "savings", income = true) }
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
                EvaButton("Выбрать", kind = Btn.Pri, enabled = state.selectedStartDateMillis != null, onClick = {
                    val start = day(state.selectedStartDateMillis!!)
                    set(Period(start, state.selectedEndDateMillis?.let(::day) ?: start))
                    mode = PeriodMode.CUSTOM
                    pickRange = false
                })
            },
            dismissButton = { EvaButton("Отмена", { pickRange = false }, kind = Btn.Text) },
        ) {
            DateRangePicker(state, Modifier.height(480.dp), title = { Text("Период", Modifier.padding(start = 24.dp, top = 16.dp)) })
        }
    }
}

/** Итог периода: крупная сумма, полоса долей категорий и сравнение с прошлым периодом. */
@Composable
private fun TotalCard(s: CurrencySummary) {
    val diff = s.totalMinor - s.previousTotalMinor
    EvaCard(title = "Потрачено", aside = "операций: ${s.count}") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(money(s.totalMinor, s.currency), style = EvaType.Fig)
            if (s.totalMinor > 0) {
                // Доли самых крупных категорий; остальное — пустая дорожка.
                ShareBar(s.byCategory.filter { it.amountMinor > 0 }.take(4).map { (it.amountMinor.toFloat() / s.totalMinor).coerceIn(0f, 1f) to Eva.Pri })
            }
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
                style = EvaType.S, color = Eva.Fg2,
            )
        }
    }
}

/** Поступления за период и остаток: поступило минус потрачено. */
@Composable
private fun IncomeCard(s: CurrencySummary) {
    val net = s.incomeMinor - s.totalMinor
    EvaCard(title = "Поступило", aside = "операций: ${s.incomeCount}") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("+" + money(s.incomeMinor, s.currency), style = EvaType.Fig, color = Eva.Ok)
            KeyValue("Траты за период", money(s.totalMinor, s.currency))
            KeyValue("Разница", (if (net > 0) "+" else "") + money(net, s.currency))
            if (s.previousIncomeMinor != 0L) KeyValue("В прошлом периоде поступило", money(s.previousIncomeMinor, s.currency))
        }
    }
}

@Composable
private fun Breakdown(title: String, s: CurrencySummary, slices: List<Slice>, categories: List<CategoryEntity>, icon: String, income: Boolean = false) {
    val max = slices.maxOf { it.amountMinor }.coerceAtLeast(1)
    Column {
        SegHeader(title, aside = currencySign(s.currency))
        SegList(slices) { slice ->
            val category = slice.categoryId?.let { id -> categories.firstOrNull { it.id == id } }
            when {
                category != null -> CategoryIcon(category)
                slice.key == "none" && !income -> CategoryIcon(null)
                else -> ToneIcon(icon, if (income) 3 else 0)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(slice.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    // Траты показываются с минусом; если возвратов вышло больше, чем покупок, это плюс.
                    val amount = when {
                        income -> "+" + money(slice.amountMinor, s.currency)
                        slice.amountMinor < 0 -> "+" + money(-slice.amountMinor, s.currency)
                        else -> money(-slice.amountMinor, s.currency)
                    }
                    Text(amount, style = EvaType.Num, color = if (income) Eva.Ok else Eva.Fg)
                }
                // Доля от самой большой строки; отрицательные (возвратов больше, чем покупок) — без полосы.
                val share = (slice.amountMinor.coerceAtLeast(0).toFloat() / max).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(Eva.RPill).background(Eva.Surf2)) {
                    if (share > 0f) Box(Modifier.fillMaxWidth(share).height(6.dp).clip(Eva.RPill).background(if (income) Eva.Ok else Eva.Pri))
                }
            }
        }
    }
}
