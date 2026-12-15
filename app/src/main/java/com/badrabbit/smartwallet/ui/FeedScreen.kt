package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.pipeline.SummaryCalculator
import com.badrabbit.smartwallet.pipeline.TxRow

/** Что известно о работе сервиса — для индикатора и баннеров (спека §10). */
data class ServiceState(
    val accessGranted: Boolean,
    val connected: Boolean,
    val lastPushAt: Long,
    val now: Long,
    val batteryExempt: Boolean,
)

val PagePadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp)

/** Состояние сервиса: баннер, если доступа нет; иначе чип состояния и, один раз, просьба о работе в фоне. */
@Composable
fun ServiceStatus(s: ServiceState, batteryPromptShown: Boolean, onOpenAccess: () -> Unit, onBattery: () -> Unit, onBatteryLater: () -> Unit) {
    if (!s.accessGranted) {
        EvaBanner("Нет доступа к уведомлениям", "Без него траты не записываются. Доступ могли отозвать в настройках телефона.") {
            EvaButton("Открыть настройки", onOpenAccess, kind = Btn.WarnPri)
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        StatusChip(
            (if (s.connected) "Сервис работает" else "Сервис запускается") + " · " +
                if (s.lastPushAt == 0L) "уведомлений ещё не было" else "последний пуш ${ago(s.lastPushAt, s.now)}",
            if (s.connected) Status.Ok else Status.Warn,
        )
        if (!s.batteryExempt && !batteryPromptShown) {
            EvaBanner("Разреши работу в фоне", "Иначе система может усыпить сервис, и часть оплат потеряется.") {
                EvaButton("Позже", onBatteryLater, kind = Btn.Inherit)
                EvaButton("Разрешить", onBattery, kind = Btn.WarnPri)
            }
        }
    }
}

@Composable
fun FeedScreen(vm: WalletViewModel, service: ServiceState, onOpenAccess: () -> Unit, onBattery: () -> Unit, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    var accountId by rememberSaveable { mutableStateOf<Long?>(null) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var openId by remember { mutableStateOf<Long?>(null) }

    // Фильтр по счетам: банк не всегда пишет номер карты, а счёт у операции есть почти всегда.
    val used = remember(rows, accounts) { rows.mapNotNull { it.tx.accountId }.toSet().let { ids -> accounts.filter { it.id in ids } } }
    val shown = remember(rows, accountId, categoryId) {
        rows.filter { (accountId == null || it.tx.accountId == accountId) && (categoryId == null || it.tx.categoryId == categoryId) }
    }
    val days = remember(shown) { shown.groupBy { dayOf(it.tx.occurredAt) }.toList() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EvaIconButton("chevron_left", "Назад", onBack)
                PageTitle("Лента")
            }
        }
        item { ServiceStatus(service, settings.batteryPromptShown, onOpenAccess, onBattery) { vm.settings.setBatteryPromptShown() } }
        if (used.isNotEmpty() || categories.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EvaChip("Все", accountId == null && categoryId == null, { accountId = null; categoryId = null })
                for (a in used) EvaChip(a.name, accountId == a.id, { accountId = if (accountId == a.id) null else a.id }, icon = if (a.kind == com.badrabbit.smartwallet.domain.AccountKind.CASH) "payments" else "account_balance")
                for (c in categories) EvaChip(c.name, categoryId == c.id, { categoryId = if (categoryId == c.id) null else c.id }, icon = c.icon)
            }
        }
        if (days.isEmpty()) item {
            EmptyRow(if (rows.isEmpty()) "Операций пока нет. Они появятся после первой оплаты." else "По этому фильтру ничего нет.")
        }
        for ((day, dayRows) in days) item(key = day.toEpochDay()) {
            // Сумма за день — по каждой валюте отдельно, только то, что считается тратой.
            val totals = dayRows.groupBy { it.tx.currency }
                .mapValues { (_, r) -> r.sumOf { SummaryCalculator.spending(it, settings.transferOutIsSpending) } }
                .filterValues { it != 0L }
            val incomes = dayRows.groupBy { it.tx.currency }.mapValues { (_, r) -> r.sumOf(SummaryCalculator::income) }.filterValues { it != 0L }
            val aside = (totals.map { money(it.value, it.key) } + incomes.map { "+" + money(it.value, it.key) }).joinToString(" · ")
            Column {
                SegHeader(dayText(day), aside = aside.ifEmpty { null })
                SegList(dayRows, onClick = { openId = it.tx.id }) { TxLine(it, settings.transferOutIsSpending) }
            }
        }
    }

    openId?.let { id ->
        val row: TxRow? = rows.firstOrNull { it.tx.id == id }
        if (row == null) openId = null else TxSheet(row, vm, categories, rows) { openId = null }
    }
}
