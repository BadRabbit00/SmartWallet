package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val uncategorized = remember(rows) { rows.filter { it.category == null && it.tx.kind.needsCategory } }
    var resolving by remember { mutableStateOf<RawNotificationEntity?>(null) }
    var teaching by remember { mutableStateOf<RawNotificationEntity?>(null) }
    val ignored by vm.ignoredRaws.collectAsStateWithLifecycle()
    var openId by remember { mutableStateOf<Long?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item { PageTitle("Неразобранное") }
        if (failed.isEmpty() && uncategorized.isEmpty() && ignored.isEmpty()) item { StatusChip("Всё разобрано. Новое появится здесь.", Status.Ok) }

        if (failed.isNotEmpty()) item {
            Column {
                SegHeader("Не удалось разобрать", count = failed.size.toString())
                failed.forEachIndexed { i, raw ->
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = if (i == failed.lastIndex) 0.dp else 3.dp)
                            .clip(segShape(i, failed.size)).background(Eva.Surf1).padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EvaTag(sourceLabel("x:${raw.packageName}", sources))
                            EvaTag("${shortDate(dayOf(raw.postTime))}, ${timeText(raw.postTime)}")
                        }
                        raw.title?.let { Text(it, style = EvaType.LMedium) }
                        Text(raw.toDomain().body, color = Eva.Fg2)
                        raw.parseNote?.let { Text(it, style = EvaType.Xs, color = Eva.OnWarnC) }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                            EvaButton("Это не операция", { vm.dismissRaw(raw.id) }, kind = Btn.Text)
                            EvaButton("Научить", { teaching = raw }, kind = Btn.Text)
                            EvaButton("Внести", { resolving = raw }, kind = Btn.Pri)
                        }
                    }
                }
            }
        }

        if (ignored.isNotEmpty()) item {
            Column {
                SegHeader("Пропущено", count = ignored.size.toString(), aside = "не похоже на операцию")
                SegList(ignored, onClick = { teaching = it }) { raw ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            EvaTag(sourceLabel("x:${raw.packageName}", sources))
                            EvaTag("${shortDate(dayOf(raw.postTime))}, ${timeText(raw.postTime)}")
                        }
                        Text(
                            com.badrabbit.smartwallet.parse.Templates.textOf(raw.toDomain()).replace('\n', ' '),
                            color = Eva.Fg2, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    "Если здесь есть операция, нажми на неё и покажи, где сумма: дальше такие уведомления будут разбираться сами.",
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp), style = EvaType.Xs, color = Eva.Fg3,
                )
            }
        }

        if (uncategorized.isNotEmpty()) item {
            Column {
                SegHeader("Без категории", count = uncategorized.size.toString())
                SegList(uncategorized.take(100), onClick = { openId = it.tx.id }) { TxLine(it, settings.transferOutIsSpending) }
            }
        }
    }

    teaching?.let { raw -> TemplateDialog(vm, raw) { teaching = null } }
    resolving?.let { raw ->
        TxEditor(
            initial = null, raw = raw, categories = categories, onDismiss = { resolving = null }, accounts = accounts,
            rawKind = sources.firstOrNull { it.packageName == raw.packageName }?.kind ?: com.badrabbit.smartwallet.domain.SourceKind.BANK,
        ) {
            vm.saveTransaction(it, resolvesRawId = raw.id); resolving = null
        }
    }
    openId?.let { id ->
        val row = rows.firstOrNull { it.tx.id == id }
        if (row == null) openId = null else TxSheet(row, vm, categories, rows) { openId = null }
    }
}
