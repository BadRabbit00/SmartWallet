package com.badrabbit.smartwallet.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.Settings
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.service.Discovery
import java.time.LocalDate

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (hint != null) Text(hint, style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: WalletViewModel, service: ServiceState, lockAvailable: Boolean, onOpenAccess: () -> Unit, onBattery: () -> Unit) {
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val state by vm.settings.state.collectAsStateWithLifecycle()
    val rawCount by vm.rawCount.collectAsStateWithLifecycle()
    val discoveryUntil by Discovery.until.collectAsStateWithLifecycle()
    val seen by Discovery.seen.collectAsStateWithLifecycle()
    val discovering = discoveryUntil > service.now
    var retention by remember(state.rawRetentionDays) { mutableStateOf(state.rawRetentionDays.toString()) }
    var confirmReparse by remember { mutableStateOf<Int?>(null) }
    val today = remember { LocalDate.now(ALMATY) }

    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::exportCsv) }
    val samples = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { it?.let(vm::exportRawSamples) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Настройки", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }

        item {
            EvaCard(title = "Сервис") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        when {
                            !service.accessGranted -> "Нет доступа к уведомлениям — траты не записываются."
                            service.connected -> "Работает. " + if (service.lastPushAt == 0L) "Уведомлений ещё не было." else "Последний пуш ${ago(service.lastPushAt, service.now)}."
                            else -> "Доступ выдан, сервис запускается."
                        },
                        color = if (service.accessGranted) Eva.Fg2 else Eva.OnWarnC,
                    )
                    Text(
                        if (service.batteryExempt) "Работа в фоне разрешена." else "Система может усыпить сервис: работа в фоне не разрешена.",
                        style = MaterialTheme.typography.bodySmall, color = Eva.Fg3,
                    )
                    Text(
                        "Пуши банков можно сделать беззвучными, но не блокируй их: заблокированные сервис не увидит.",
                        style = MaterialTheme.typography.bodySmall, color = Eva.Fg3,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onOpenAccess) { Text("Доступ к уведомлениям") }
                        if (!service.batteryExempt) TextButton(onClick = onBattery) { Text("Разрешить фон") }
                    }
                }
            }
        }

        item {
            EvaCard(title = "Источники", aside = "белый список") {
                for (s in sources) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(s.packageName, style = MaterialTheme.typography.labelMedium, color = Eva.Fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (Settings.DEFAULT_SOURCES.none { it.packageName == s.packageName }) {
                            TextButton(onClick = { vm.settings.removeSource(s.packageName) }) { Text("Убрать") }
                        }
                        Switch(s.enabled, { vm.settings.setSourceEnabled(s.packageName, it) })
                    }
                }
                Text(
                    "Уведомления остальных приложений отбрасываются сразу и нигде не сохраняются.",
                    Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = Eva.Fg3,
                )
            }
        }

        item {
            EvaCard(title = "Найти приложение банка") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "На 10 минут покажу уведомления всех приложений — соверши оплату и добавь нужное в источники. " +
                            "Этот список живёт только в памяти и на диск не пишется.",
                        style = MaterialTheme.typography.bodySmall, color = Eva.Fg3,
                    )
                    if (discovering) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            EvaTag("осталось ${((discoveryUntil - service.now) / 60_000 + 1)} мин", bg = Eva.WarnC, fg = Eva.OnWarnC)
                            TextButton(onClick = { Discovery.stop() }) { Text("Остановить") }
                        }
                    } else {
                        FilledTonalButton(enabled = service.accessGranted, onClick = { Discovery.start() }) { Text("Показать всё за 10 минут") }
                    }
                }
                if (discovering) {
                    if (seen.isEmpty()) EmptyState("Жду уведомлений…")
                    for (n in seen.distinctBy { it.packageName to it.title to it.text }.take(40)) {
                        val known = sources.any { it.packageName == n.packageName }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(n.packageName, style = MaterialTheme.typography.labelMedium, color = Eva.PriText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(n.title, n.text).joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                n.channelId?.let { Text("канал: $it", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3) }
                            }
                            if (known) EvaTag("в списке") else TextButton(onClick = { vm.settings.addSource(n.packageName, n.packageName.substringAfterLast('.')) }) { Text("Добавить") }
                        }
                    }
                }
            }
        }

        item {
            EvaCard(title = "Учёт") {
                SwitchRow("Исходящие переводы — это траты", "Отдельный перевод можно исключить, сменив его тип на «Между своими счетами»", state.transferOutIsSpending) {
                    vm.settings.setTransferOutIsSpending(it)
                }
            }
        }

        item {
            EvaCard(title = "Безопасность") {
                SwitchRow(
                    "Блокировка при открытии",
                    if (lockAvailable) "Отпечаток, лицо или код телефона" else "Недоступна: на телефоне не настроена блокировка экрана",
                    state.lockEnabled && lockAvailable, enabled = lockAvailable,
                ) { vm.settings.setLockEnabled(it) }
                Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Хранить исходные уведомления, дней")
                        Text("Сейчас в базе: $rawCount. Сами операции хранятся бессрочно.", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
                    }
                    OutlinedTextField(
                        retention,
                        { v ->
                            retention = v.filter { it.isDigit() }.take(4)
                            retention.toIntOrNull()?.takeIf { it > 0 }?.let { vm.settings.setRawRetentionDays(it) }
                        },
                        Modifier.width(88.dp), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                TextButton(onClick = { vm.purgeRaw() }, Modifier.padding(horizontal = 8.dp)) { Text("Удалить старые сейчас") }
                Text(
                    "У приложения нет доступа в интернет. База зашифрована, ключ хранится в защищённом хранилище телефона, в резервные копии она не попадает.",
                    Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall, color = Eva.Fg3,
                )
            }
        }

        item {
            EvaCard(title = "Данные") {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { csv.launch("wallet-$today.csv") }) { Text("Экспорт в CSV") }
                        TextButton(onClick = { samples.launch("push-samples-$today.jsonl") }) { Text("Образцы пушей") }
                    }
                    Text("Образцы пушей — исходные уведомления для доработки разбора. Файл содержит суммы и названия магазинов.", style = MaterialTheme.typography.bodySmall, color = Eva.Fg3)
                    Text("Перепарсить уведомления", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                    Text("Нужно после обновления правил разбора. Ручные правки и категории сохранятся.", style = MaterialTheme.typography.bodySmall, color = Eva.Fg3)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (d in listOf(7, 30, 90)) FilledTonalButton(onClick = { confirmReparse = d }) { Text("$d дней") }
                        TextButton(onClick = { confirmReparse = 0 }) { Text("Всё") }
                    }
                }
            }
        }
    }

    confirmReparse?.let { days ->
        AlertDialog(
            onDismissRequest = { confirmReparse = null },
            title = { Text("Перепарсить ${if (days == 0) "все уведомления" else "за $days дней"}?") },
            text = { Text("Автоматические операции за этот период будут собраны заново из исходных уведомлений.") },
            confirmButton = {
                Button(onClick = {
                    val now = System.currentTimeMillis()
                    vm.reparse(if (days == 0) 0 else now - days * 24L * 60 * 60 * 1000, now)
                    confirmReparse = null
                }) { Text("Перепарсить") }
            },
            dismissButton = { TextButton(onClick = { confirmReparse = null }) { Text("Отмена") } },
        )
    }
}
