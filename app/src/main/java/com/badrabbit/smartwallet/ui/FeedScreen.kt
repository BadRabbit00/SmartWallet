package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

@Composable
fun ServiceCard(s: ServiceState, batteryPromptShown: Boolean, onOpenAccess: () -> Unit, onBattery: () -> Unit, onBatteryLater: () -> Unit) {
    if (!s.accessGranted) {
        Column(
            Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.WarnC).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Нет доступа к уведомлениям", style = MaterialTheme.typography.bodyLarge, color = Eva.OnWarnC)
            Text("Без него траты не записываются. Доступ могли отозвать в настройках.", color = Eva.OnWarnC, style = MaterialTheme.typography.bodySmall)
            Button(onClick = onOpenAccess) { Text("Открыть настройки") }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().clip(Eva.RTile).background(Eva.Surf1).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(8.dp).clip(CircleShape).background(if (s.connected) Eva.Ok else Eva.WarnFill))
        Spacer(Modifier.width(10.dp))
        Text(
            (if (s.connected) "Сервис работает" else "Сервис запускается") + " · " +
                if (s.lastPushAt == 0L) "уведомлений ещё не было" else "последний пуш ${ago(s.lastPushAt, s.now)}",
            style = MaterialTheme.typography.bodySmall, color = Eva.Fg2,
        )
    }
    if (!s.batteryExempt && !batteryPromptShown) {
        Column(
            Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.Surf1).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Разреши работу в фоне", style = MaterialTheme.typography.bodyLarge)
            Text("Иначе система может усыпить сервис, и часть оплат потеряется.", color = Eva.Fg2, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onBattery) { Text("Разрешить") }
                TextButton(onClick = onBatteryLater) { Text("Позже") }
            }
        }
    }
}

@Composable
fun FeedScreen(vm: WalletViewModel, service: ServiceState, onOpenAccess: () -> Unit, onBattery: () -> Unit) {
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    var card by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var openId by remember { mutableStateOf<Long?>(null) }

    val cards = remember(rows) { rows.mapNotNull { it.tx.cardMask }.distinct().sorted() }
    val shown = remember(rows, card, categoryId) {
        rows.filter { (card == null || it.tx.cardMask == card) && (categoryId == null || it.tx.categoryId == categoryId) }
    }
    val days = remember(shown) { shown.groupBy { dayOf(it.tx.occurredAt) }.toList() }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Лента", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ServiceCard(service, settings.batteryPromptShown, onOpenAccess, onBattery) { vm.settings.setBatteryPromptShown() }
            }
        }
        if (cards.isNotEmpty() || categories.isNotEmpty()) item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EvaChip("Все", card == null && categoryId == null, { card = null; categoryId = null })
                for (c in cards) EvaChip("•• $c", card == c, { card = if (card == c) null else c })
                for (c in categories) EvaChip("${c.icon} ${c.name}", categoryId == c.id, { categoryId = if (categoryId == c.id) null else c.id })
            }
        }
        if (days.isEmpty()) item {
            EvaCard { EmptyState(if (rows.isEmpty()) "Операций пока нет. Они появятся после первой оплаты." else "По этому фильтру ничего нет.") }
        }
        for ((day, dayRows) in days) item(key = day.toEpochDay()) {
            // Сумма за день — по каждой валюте отдельно, только то, что считается тратой.
            val totals = dayRows.groupBy { it.tx.currency }
                .mapValues { (_, r) -> r.sumOf { SummaryCalculator.spending(it, settings.transferOutIsSpending) } }
                .filterValues { it != 0L }
            EvaCard(title = dayText(day), aside = totals.entries.joinToString(" · ") { money(it.value, it.key) }.ifEmpty { null }) {
                for (r in dayRows) TxLine(r, settings.transferOutIsSpending) { openId = r.tx.id }
            }
        }
    }

    openId?.let { id ->
        val row: TxRow? = rows.firstOrNull { it.tx.id == id }
        if (row == null) openId = null else TxSheet(row, vm, categories, rows) { openId = null }
    }
}
