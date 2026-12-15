package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.PlanType
import com.badrabbit.smartwallet.data.RawNotificationEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.data.SourceConfig
import com.badrabbit.smartwallet.domain.MANUAL_SOURCE
import com.badrabbit.smartwallet.domain.RECEIPT_PACKAGE
import com.badrabbit.smartwallet.domain.STATEMENT_PACKAGE
import com.badrabbit.smartwallet.domain.SourceKind
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.domain.sourceKey
import com.badrabbit.smartwallet.domain.packageOfKey
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.TxRow
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset

/** Название источника для показа: метка из настроек, а если источник уже удалён — имя пакета. */
fun sourceLabel(key: String, sources: List<SourceConfig>): String {
    val pkg = packageOfKey(key) ?: return "вручную"
    if (pkg == RECEIPT_PACKAGE) return "квитанция"
    if (pkg == STATEMENT_PACKAGE) return "выписка"
    return sources.firstOrNull { it.packageName == pkg }?.label ?: pkg
}

/** Значок операции: категория, а если её нет — значок по типу (поступление, отказ, свой перевод). */
@Composable
fun TxIcon(row: TxRow, size: Int = 40) {
    val kind = row.tx.kind
    when {
        row.category != null || kind.needsCategory -> CategoryIcon(row.category, size)
        kind == TxKind.DECLINED -> ToneIcon("block", 0, size = size)
        kind.isIncome -> ToneIcon(if (kind == TxKind.CASHBACK) "redeem" else "savings", 3, size = size)
        kind == TxKind.WITHDRAWAL -> ToneIcon("payments", 0, size = size)
        else -> ToneIcon("sync_alt", 0, size = size)
    }
}

/** Значок категории в тональном кружке. Без категории — жёлтая метка: такую операцию надо разобрать. */
@Composable
fun CategoryIcon(category: CategoryEntity?, size: Int = 40) {
    if (category != null) ToneIcon(category.icon, category.color, size = size)
    else Box(Modifier.size(size.dp).clip(CircleShape).background(Eva.WarnC), contentAlignment = Alignment.Center) {
        Sym("question_mark", size = size / 2, tint = Eva.OnWarnC)
    }
}

/** Содержимое строки транзакции для сегментного списка. */
@Composable
fun RowScope.TxLine(row: TxRow, transferOutIsSpending: Boolean) {
    val tx = row.tx
    val sign = tx.kind.spendingSign(transferOutIsSpending)
    val declined = tx.kind == TxKind.DECLINED
    val plus = sign < 0 || tx.kind.isIncome
    TxIcon(row)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(tx.merchantRaw?.ifBlank { null } ?: tx.kind.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(timeText(tx.occurredAt), style = EvaType.Xs, color = Eva.Fg3)
            tx.cardMask?.let { Text("•• $it", style = EvaType.Xs, color = Eva.Fg3) }
            if (tx.kind != TxKind.PURCHASE) EvaTag(tx.kind.title, kind = if (tx.kind == TxKind.DECLINED) TagKind.Late else TagKind.Plain)
        }
    }
    Text(
        if (plus) "+" + money(tx.amountMinor, tx.currency) else money(tx.amountMinor, tx.currency),
        // Отказ: оплата не прошла, сумма зачёркнута и ни в какие итоги не входит.
        style = EvaType.Num.copy(
            fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
            textDecoration = if (declined) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
        ),
        color = when {
            plus -> Eva.Ok
            sign == 0 -> Eva.Fg3
            else -> Eva.Fg
        },
    )
}

/** Подробности транзакции: выбор категории, правка, удаление. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TxSheet(row: TxRow, vm: WalletViewModel, categories: List<CategoryEntity>, allRows: List<TxRow>, onDismiss: () -> Unit) {
    val tx = row.tx
    var editing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var rememberFor by remember { mutableStateOf<CategoryEntity?>(null) }
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val moneyState by vm.money.collectAsStateWithLifecycle()
    var purpose by remember { mutableStateOf(false) }
    val linked = moneyState.mandatory.firstOrNull { it.plan.id == tx.planId }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Eva.SurfOver,
        contentColor = Eva.Fg,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TxIcon(row, 48)
                Column {
                    Text(money(tx.amountMinor, tx.currency), style = EvaType.Fig)
                    Text(tx.merchantRaw?.ifBlank { null } ?: tx.kind.title, style = EvaType.L, color = Eva.Fg2)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EvaTag(tx.kind.title, kind = if (tx.kind == TxKind.DECLINED) TagKind.Late else TagKind.Plain)
                EvaTag("${shortDate(dayOf(tx.occurredAt))}, ${timeText(tx.occurredAt)}")
                tx.cardMask?.let { EvaTag("карта •• $it") }
                EvaTag(tx.mergedSources.joinToString(" + ") { sourceLabel(it, sources) })
                accounts.firstOrNull { it.id == tx.accountId }?.let { EvaTag("счёт: ${it.name}") }
                linked?.let { EvaTag("в счёт: ${it.plan.name}", kind = TagKind.Soon) }
                tx.merchantKey?.let { EvaTag("ключ: $it") }
            }
            tx.note?.takeIf { it.isNotBlank() }?.let { Text(it, color = Eva.Fg2, style = EvaType.S) }

            Text("Категория", style = EvaType.H2, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in categories) {
                    EvaChip(c.name, selected = c.id == tx.categoryId, icon = c.icon, onClick = {
                        vm.setCategory(tx.id, c.id)
                        // Правило предлагаем, только если магазин известен.
                        if (tx.merchantKey != null) rememberFor = c else onDismiss()
                    })
                }
                if (tx.categoryId != null) EvaChip("Убрать", selected = false, icon = "close", onClick = { vm.setCategory(tx.id, null); onDismiss() })
            }

            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                if (tx.kind.isIncome) EvaButton("Это зарплата", { vm.planFromTx(tx, PlanType.SALARY); onDismiss() }, kind = Btn.Text)
                else if (tx.kind.balanceSign < 0 && !tx.kind.movesBetweenAccounts) EvaButton("Обязательный платёж", { purpose = true }, kind = Btn.Text)
                EvaButton("Удалить", { confirmDelete = true }, kind = Btn.Text, icon = "delete")
                EvaButton("Изменить", { editing = true }, icon = "edit")
            }
        }
    }

    if (purpose) {
        EvaDialog(
            "В счёт какого платежа?", { purpose = false },
            actions = {
                if (tx.planId != null) EvaButton("Снять отметку", { vm.setPurpose(tx.id, null); purpose = false }, kind = Btn.Text)
                EvaButton("Новый из этой операции", { vm.planFromTx(tx, PlanType.MANDATORY); purpose = false; onDismiss() }, kind = Btn.Text)
            },
        ) {
            Text("Операция пойдёт в счёт выбранного платежа. Платёж можно вносить частями: он закроется, когда наберётся вся сумма.", style = EvaType.S, color = Eva.Fg2)
            PurposeList(moneyState.mandatory, tx) { vm.setPurpose(tx.id, it); purpose = false; onDismiss() }
        }
    }
    if (editing) {
        TxEditor(initial = tx, raw = null, categories = categories, accounts = accounts, onDismiss = { editing = false }) {
            vm.saveTransaction(it); editing = false; onDismiss()
        }
    }
    if (confirmDelete) {
        EvaConfirm(
            "Удалить операцию?",
            "${money(tx.amountMinor, tx.currency)} · ${tx.merchantRaw ?: tx.kind.title}. Вернуть её будет нельзя.",
            confirm = "Удалить", dismiss = "Оставить",
            onConfirm = { vm.deleteTransaction(tx); confirmDelete = false; onDismiss() },
            onDismiss = { confirmDelete = false },
        )
    }
    rememberFor?.let { category ->
        val key = tx.merchantKey!!
        val past = allRows.count { it.tx.merchantKey == key && it.tx.id != tx.id && it.tx.categoryId != category.id }
        var applyToPast by remember { mutableStateOf(true) }
        EvaDialog(
            "Запомнить для всех покупок в $key?",
            onDismiss = { rememberFor = null; onDismiss() },
            actions = {
                EvaButton("Только эту", { rememberFor = null; onDismiss() }, kind = Btn.Text)
                EvaButton("Запомнить", { vm.rememberMerchant(key, category.id, applyToPast && past > 0); rememberFor = null; onDismiss() }, kind = Btn.Pri)
            },
        ) {
            Text("Новые покупки в этом магазине сразу попадут в «${category.name}».", color = Eva.Fg2)
            if (past > 0) EvaCheck(applyToPast, "Применить к прошлым покупкам ($past)", { applyToPast = it })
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
    /** Счета для выбора. Новая ручная операция по умолчанию идёт из наличных. */
    accounts: List<AccountEntity> = emptyList(),
    /** Вид источника для пуша из «Неразобранного»; для ручной траты не нужен. */
    rawKind: SourceKind = SourceKind.BANK,
    /** Черновик новой операции: поля заполнены заранее, но запись ещё не создана. */
    draft: TransactionEntity? = null,
    onSave: (TransactionEntity) -> Unit,
) {
    val seed = initial ?: draft
    val startMs = initial?.occurredAt ?: raw?.postTime ?: System.currentTimeMillis()
    val guess = remember(raw) { raw?.toDomain()?.body?.let { AmountParser.findAll(it).firstOrNull()?.money } }
    var amount by remember { mutableStateOf(seed?.let { amountInput(it.amountMinor) } ?: guess?.let { amountInput(it.minor) } ?: "") }
    var currency by remember { mutableStateOf(seed?.currency ?: guess?.currency ?: "KZT") }
    var kind by remember { mutableStateOf(seed?.kind ?: TxKind.PURCHASE) }
    var merchant by remember { mutableStateOf(seed?.merchantRaw.orEmpty()) }
    var card by remember { mutableStateOf(seed?.cardMask.orEmpty()) }
    var day by remember { mutableStateOf(dayOf(startMs)) }
    var time by remember { mutableStateOf(timeText(startMs)) }
    var categoryId by remember { mutableStateOf(seed?.categoryId) }
    var note by remember { mutableStateOf(seed?.note.orEmpty()) }
    var pickDate by remember { mutableStateOf(false) }
    var accountId by remember {
        mutableStateOf(
            if (seed != null) seed.accountId
            else if (raw != null) accounts.firstOrNull { it.packageName == raw.packageName }?.id
            else accounts.firstOrNull { it.kind == AccountKind.CASH }?.id,
        )
    }
    var toAccountId by remember { mutableStateOf(seed?.toAccountId) }
    fun accountName(id: Long?) = accounts.firstOrNull { it.id == id }?.name

    val amountMinor = AmountParser.parseNumber(amount.trim())?.takeIf { it > 0 }
    val parsedTime = runCatching { LocalTime.parse(time.trim()) }.getOrNull()
    val cardOk = card.isEmpty() || card.length == 4
    val valid = amountMinor != null && parsedTime != null && cardOk

    EvaDialog(
        if (initial != null) "Изменить операцию" else if (draft != null) "Проверь операцию" else if (raw != null) "Внести вручную" else "Новая трата",
        onDismiss,
        actions = {
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = valid, kind = Btn.Pri, onClick = {
                val at = day.atTime(parsedTime!!).atZone(ALMATY).toInstant().toEpochMilli()
                val base = initial ?: TransactionEntity(
                    source = raw?.let { sourceKey(rawKind, it.packageName) } ?: MANUAL_SOURCE,
                    kind = kind, amountMinor = 0, currency = currency, merchantRaw = null, merchantKey = null,
                    cardMask = null, occurredAt = at, categoryId = null,
                )
                onSave(
                    base.copy(
                        kind = kind, amountMinor = amountMinor!!, currency = currency, merchantRaw = merchant,
                        cardMask = card.ifEmpty { null }, occurredAt = at, categoryId = categoryId, note = note,
                        accountId = accountId, toAccountId = toAccountId,
                    ),
                )
            })
        },
    ) {
        if (raw != null) {
            Column(Modifier.fillMaxWidth().clip(Eva.RTile).background(Eva.Surf2).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                raw.title?.let { Text(it, style = EvaType.SMedium) }
                Text(raw.toDomain().body, style = EvaType.S, color = Eva.Fg2)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EvaField(
                "Сумма", amount, { amount = it }, Modifier.weight(1f), keyboard = KeyboardType.Decimal,
                bad = amount.isNotEmpty() && amountMinor == null,
                hint = if (amount.isNotEmpty() && amountMinor == null) "Число больше нуля" else null,
            )
            EvaSelect("Валюта", currency, listOf("KZT", "USD", "EUR", "RUB"), { it }, Modifier.width(112.dp)) { currency = it }
        }
        EvaSelect("Тип операции", kind, TxKind.entries, { it.title }) { kind = it }
        if (accounts.isNotEmpty()) {
            EvaSelect("Счёт", accountId, listOf<Long?>(null) + accounts.map { it.id }, { accountName(it) ?: "Не указан" }) { accountId = it }
            if (kind.movesBetweenAccounts) {
                EvaSelect("Куда", toAccountId, listOf<Long?>(null) + accounts.map { it.id }, { accountName(it) ?: if (kind == TxKind.WITHDRAWAL) "В наличные" else "Не указано" }) { toAccountId = it }
            }
        }
        EvaField("Магазин или получатель", merchant, { merchant = it })
        EvaSelect("Категория", categoryId, listOf<Long?>(null) + categories.map { it.id }, { id ->
            categories.firstOrNull { it.id == id }?.name ?: "По правилам"
        }) { categoryId = it }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Дата", style = EvaType.S, color = Eva.Fg2)
                Row(
                    Modifier.fillMaxWidth().height(48.dp).clip(Eva.RField).background(Eva.Surf1).clickable { pickDate = true }.padding(start = 16.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(shortDate(day) + " " + day.year, Modifier.weight(1f))
                    Sym("calendar_month", tint = Eva.Fg2)
                }
            }
            EvaField("Время", time, { time = it }, Modifier.width(112.dp), bad = parsedTime == null, placeholder = "14:30")
        }
        EvaField(
            "Карта, последние 4 цифры", card, { v -> card = v.filter { it.isDigit() }.take(4) }, keyboard = KeyboardType.Number,
            bad = !cardOk, hint = if (cardOk) "Можно не заполнять" else "Нужно ровно 4 цифры",
        )
        EvaField("Заметка", note, { note = it }, singleLine = false)
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                EvaButton("Выбрать", kind = Btn.Pri, onClick = {
                    state.selectedDateMillis?.let { day = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickDate = false
                })
            },
            dismissButton = { EvaButton("Отмена", { pickDate = false }, kind = Btn.Text) },
        ) { DatePicker(state) }
    }
}
