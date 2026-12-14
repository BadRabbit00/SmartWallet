package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.RawNotificationEntity

/** «Неразобранное»: пуши, которые не удалось разобрать, и операции без категории. Цель — держать пустым. */
@Composable
fun UnparsedScreen(vm: WalletViewModel) {
    val failed by vm.failedRaws.collectAsStateWithLifecycle()
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val uncategorized = remember(rows) { rows.filter { it.category == null } }
    var resolving by remember { mutableStateOf<RawNotificationEntity?>(null) }
    var openId by remember { mutableStateOf<Long?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Неразобранное", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
        if (failed.isEmpty() && uncategorized.isEmpty()) item { EvaCard { EmptyState("Всё разобрано. Новое появится здесь.") } }

        if (failed.isNotEmpty()) item {
            Text("Не удалось разобрать · ${failed.size}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp))
        }
        items(failed, key = { "raw${it.id}" }) { raw ->
            EvaCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EvaTag(sources.firstOrNull { it.packageName == raw.packageName }?.label ?: raw.packageName)
                        EvaTag("${shortDate(dayOf(raw.postTime))}, ${timeText(raw.postTime)}")
                    }
                    raw.title?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    Text(raw.toDomain().body, style = MaterialTheme.typography.bodyMedium, color = Eva.Fg2)
                    raw.parseNote?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Eva.OnWarnC) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { resolving = raw }) { Text("Внести") }
                        TextButton(onClick = { vm.dismissRaw(raw.id) }) { Text("Это не операция") }
                    }
                }
            }
        }

        if (uncategorized.isNotEmpty()) item {
            EvaCard(title = "Без категории", aside = uncategorized.size.toString()) {
                for (r in uncategorized.take(100)) TxLine(r, settings.transferOutIsSpending) { openId = r.tx.id }
            }
        }
    }

    resolving?.let { raw ->
        TxEditor(initial = null, raw = raw, categories = categories, onDismiss = { resolving = null }) {
            vm.saveTransaction(it, resolvesRawId = raw.id); resolving = null
        }
    }
    openId?.let { id ->
        val row = rows.firstOrNull { it.tx.id == id }
        if (row == null) openId = null else TxSheet(row, vm, categories, rows) { openId = null }
    }
}
