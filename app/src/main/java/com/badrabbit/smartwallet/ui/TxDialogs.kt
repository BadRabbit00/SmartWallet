package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.RawNotificationEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.Source
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.domain.sourceOfKey
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.TxRow
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset

fun sourceLabel(key: String): String = when (sourceOfKey(key)) {
    Source.GOOGLE_WALLET -> "Google Wallet"
    Source.KASPI -> "Kaspi"
    Source.OTHER_BANK -> key.substringAfter(':', "банк")
    Source.MANUAL -> "вручную"
}

@Composable
fun CategoryDot(category: CategoryEntity?, size: Int = 40) {
    Box(
        // Без категории — заметная жёлтая метка: такие операции надо разобрать.
        Modifier.size(size.dp).clip(CircleShape).background(category?.let { Color(it.color).copy(alpha = .28f) } ?: Eva.WarnC),
        contentAlignment = Alignment.Center,
    ) {
        Text(category?.icon ?: "?", color = if (category == null) Eva.OnWarnC else Color.Unspecified)
    }
}

/** Строка транзакции в списках. */
@Composable
fun TxLine(row: TxRow, transferOutIsSpending: Boolean, onClick: () -> Unit) {
    val tx = row.tx
    val sign = tx.kind.spendingSign(transferOutIsSpending)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryDot(row.category)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                tx.merchantRaw ?: tx.kind.title,
                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(timeText(tx.occurredAt), style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
                if (tx.kind != TxKind.PURCHASE) {
                    val late = tx.kind == TxKind.DECLINED
                    EvaTag(tx.kind.title, bg = if (late) Eva.LateC else Eva.Surf2, fg = if (late) Eva.OnLateC else Eva.Fg2)
                }
                tx.cardMask?.let { Text("•• $it", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3) }
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            when {
                sign < 0 -> "+" + money(tx.amountMinor, tx.currency)
                else -> money(tx.amountMinor, tx.currency)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = when {
                sign < 0 -> Eva.Ok
                sign == 0 -> Eva.Fg3
                else -> Eva.Fg
            },
        )
    }
}

/** Подробности транзакции: выбор категории, правка, удаление. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TxSheet(row: TxRow, vm: WalletViewModel, categories: List<CategoryEntity>, allRows: List<TxRow>, onDismiss: () -> Unit) {
    val tx = row.tx
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var rememberFor by remember { mutableStateOf<CategoryEntity?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Eva.SurfOver,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(money(tx.amountMinor, tx.currency), style = MaterialTheme.typography.displaySmall)
            Text(tx.merchantRaw ?: tx.kind.title, style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EvaTag(tx.kind.title)
                EvaTag("${shortDate(dayOf(tx.occurredAt))}, ${timeText(tx.occurredAt)}")
                tx.cardMask?.let { EvaTag("карта •• $it") }
                EvaTag(tx.mergedSources.joinToString(" + ") { sourceLabel(it) })
                tx.merchantKey?.let { EvaTag("ключ: $it") }
            }
            tx.note?.let { Text(it, color = Eva.Fg2, style = MaterialTheme.typography.bodySmall) }

            Text("Категория", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in categories) {
                    EvaChip("${c.icon} ${c.name}", selected = c.id == tx.categoryId, onClick = {
                        vm.setCategory(tx.id, c.id)
                        // Правило предлагаем, только если магазин известен.
                        if (tx.merchantKey != null) rememberFor = c else onDismiss()
                    })
                }
                if (tx.categoryId != null) EvaChip("Убрать", selected = false, onClick = { vm.setCategory(tx.id, null); onDismiss() })
            }

            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { editing = true }) {
                    Icon(EvaIcons.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Изменить")
                }
                TextButton(onClick = { confirmDelete = true }) {
                    Icon(EvaIcons.Trash, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Удалить")
                }
            }
        }
    }

    if (editing) {
        TxEditor(initial = tx, raw = null, categories = categories, onDismiss = { editing = false }) {
            vm.saveTransaction(it); editing = false; onDismiss()
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить операцию?") },
            text = { Text("${money(tx.amountMinor, tx.currency)} · ${tx.merchantRaw ?: tx.kind.title}. Вернуть её будет нельзя.") },
            confirmButton = { Button(onClick = { vm.deleteTransaction(tx); confirmDelete = false; onDismiss() }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Оставить") } },
        )
    }
    rememberFor?.let { category ->
        val key = tx.merchantKey!!
        val past = allRows.count { it.tx.merchantKey == key && it.tx.id != tx.id && it.tx.categoryId != category.id }
        var applyToPast by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { rememberFor = null; onDismiss() },
            title = { Text("Запомнить для всех покупок в $key?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Новые покупки в этом магазине сразу попадут в «${category.name}».")
                    if (past > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { applyToPast = !applyToPast }) {
                            Checkbox(applyToPast, { applyToPast = it })
                            Text("Применить к прошлым покупкам ($past)")
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { vm.rememberMerchant(key, category.id, applyToPast && past > 0); rememberFor = null; onDismiss() }) { Text("Запомнить") }
            },
            dismissButton = { TextButton(onClick = { rememberFor = null; onDismiss() }) { Text("Только эту") } },
        )
    }
}

/** Простой выпадающий список в виде поля. */
@Composable
fun <T> Picker(label: String, value: T, options: List<T>, text: (T) -> String, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().clip(Eva.RField).background(Eva.Surf2).clickable { open = true }.padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
            Text(text(value), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(open, { open = false }, containerColor = Eva.SurfOver) {
            for (o in options) DropdownMenuItem(text = { Text(text(o)) }, onClick = { onPick(o); open = false })
        }
    }
}

/**
 * Ввод и правка операции: ручная трата (наличные), исправление разобранной
 * или закрытие «неразобранного» пуша ([raw]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxEditor(
    initial: TransactionEntity?,
    raw: RawNotificationEntity?,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (TransactionEntity) -> Unit,
) {
    val startMs = initial?.occurredAt ?: raw?.postTime ?: System.currentTimeMillis()
    val guess = remember(raw) { raw?.toDomain()?.body?.let { AmountParser.findAll(it).firstOrNull()?.money } }
    var amount by remember { mutableStateOf(initial?.let { amountInput(it.amountMinor) } ?: guess?.let { amountInput(it.minor) } ?: "") }
    var currency by remember { mutableStateOf(initial?.currency ?: guess?.currency ?: "KZT") }
    var kind by remember { mutableStateOf(initial?.kind ?: TxKind.PURCHASE) }
    var merchant by remember { mutableStateOf(initial?.merchantRaw.orEmpty()) }
    var card by remember { mutableStateOf(initial?.cardMask.orEmpty()) }
    var day by remember { mutableStateOf(dayOf(startMs)) }
    var time by remember { mutableStateOf(timeText(startMs)) }
    var categoryId by remember { mutableStateOf(initial?.categoryId) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    var pickDate by remember { mutableStateOf(false) }

    val amountMinor = AmountParser.parseNumber(amount.trim())?.takeIf { it > 0 }
    val parsedTime = runCatching { LocalTime.parse(time.trim()) }.getOrNull()
    val cardOk = card.isEmpty() || card.length == 4

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial != null) "Изменить операцию" else if (raw != null) "Внести вручную" else "Новая трата") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (raw != null) {
                    Column(Modifier.fillMaxWidth().clip(Eva.RTile).background(Eva.Surf2).padding(12.dp)) {
                        raw.title?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
                        Text(raw.toDomain().body, style = MaterialTheme.typography.bodySmall, color = Eva.Fg2)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        amount, { amount = it }, Modifier.weight(1f), label = { Text("Сумма") }, singleLine = true,
                        isError = amount.isNotEmpty() && amountMinor == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    Picker("Валюта", currency, listOf("KZT", "USD", "EUR", "RUB"), { it }, Modifier.width(96.dp)) { currency = it }
                }
                Picker("Тип операции", kind, TxKind.entries, { it.title }) { kind = it }
                OutlinedTextField(merchant, { merchant = it }, Modifier.fillMaxWidth(), label = { Text("Магазин или получатель") }, singleLine = true)
                Picker("Категория", categoryId, listOf<Long?>(null) + categories.map { it.id }, { id ->
                    categories.firstOrNull { it.id == id }?.let { "${it.icon} ${it.name}" } ?: "По правилам"
                }) { categoryId = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(
                        Modifier.weight(1f).clip(Eva.RField).background(Eva.Surf2).clickable { pickDate = true }.padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text("Дата", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
                        Text(shortDate(day) + " " + day.year, style = MaterialTheme.typography.bodyLarge)
                    }
                    OutlinedTextField(
                        time, { time = it }, Modifier.width(110.dp), label = { Text("Время") }, singleLine = true,
                        isError = parsedTime == null, placeholder = { Text("14:30") },
                    )
                }
                OutlinedTextField(
                    card, { v -> card = v.filter { it.isDigit() }.take(4) }, Modifier.fillMaxWidth(),
                    label = { Text("Карта, последние 4 цифры") }, singleLine = true, isError = !cardOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Заметка") })
            }
        },
        confirmButton = {
            Button(
                enabled = amountMinor != null && parsedTime != null && cardOk,
                onClick = {
                    val at = day.atTime(parsedTime!!).atZone(ALMATY).toInstant().toEpochMilli()
                    val base = initial ?: TransactionEntity(
                        source = raw?.let { com.badrabbit.smartwallet.domain.sourceKey(com.badrabbit.smartwallet.parse.ParserRegistry.sourceOf(it.packageName), it.packageName) }
                            ?: Source.MANUAL.name,
                        kind = kind, amountMinor = 0, currency = currency, merchantRaw = null, merchantKey = null,
                        cardMask = null, occurredAt = at, categoryId = null,
                    )
                    onSave(
                        base.copy(
                            kind = kind, amountMinor = amountMinor!!, currency = currency, merchantRaw = merchant,
                            cardMask = card.ifEmpty { null }, occurredAt = at, categoryId = categoryId, note = note,
                        ),
                    )
                },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickDate = false
                }) { Text("Выбрать") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Отмена") } },
        ) { DatePicker(state) }
    }
    Spacer(Modifier.height(0.dp))
}
