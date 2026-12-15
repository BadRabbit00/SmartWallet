package com.badrabbit.smartwallet.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.badrabbit.smartwallet.service.Reminders
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.PlanEntity
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.PlanType
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.AccountState
import com.badrabbit.smartwallet.pipeline.MoneyState
import com.badrabbit.smartwallet.pipeline.PlanState
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private fun tenge(minor: Long) = money(minor / 100 * 100, "KZT")

/** Текст расхождения с банком — один и тот же на экране и в уведомлении. */
fun discrepancyText(bank: String, minor: Long): String =
    "Похоже, вы забыли отметить " + (if (minor < 0) "траты" else "поступления") +
        ": расхождение с фактическим счётом в банке $bank — ${money(kotlin.math.abs(minor), "KZT")}."

/** Сводка о деньгах в начале ленты: свободные и ожидаемые. Нажатие открывает экран «Деньги». */
@Composable
fun MoneyCard(state: MoneyState, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.Surf1).clickable(onClick = onOpen).padding(Eva.Pad),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Свободные деньги", Modifier.weight(1f), style = EvaType.S, color = Eva.Fg2)
            Sym("chevron_right", tint = Eva.Fg3)
        }
        Text(tenge(state.freeMinor), style = EvaType.Fig)
        if (state.shortfallMinor > 0) Text("Не хватает на обязательные: ${tenge(state.shortfallMinor)}", style = EvaType.S, color = Eva.OnLateC)
        else if (state.freeMinor > 0 && state.perDayUntil != null) Text("${tenge(state.perDayMinor)} в день до ${shortDate(state.perDayUntil)}", style = EvaType.S, color = Eva.Fg2)
        if (state.greyMinor > 0) Text("Ожидается ещё ${tenge(state.greyMinor)}", style = EvaType.S, color = Eva.Fg3)
        if (state.accounts.any { it.discrepancyMinor != 0L }) EvaTag("есть расхождение с банком", kind = TagKind.Soon)
    }
}

private fun dueTag(date: LocalDate?, today: LocalDate): Pair<String, TagKind>? {
    date ?: return null
    val days = ChronoUnit.DAYS.between(today, date)
    return when {
        days < 0 -> "срок был ${shortDate(date)}" to TagKind.Late
        days == 0L -> "сегодня" to TagKind.Soon
        days <= 3 -> "через $days дн" to TagKind.Soon
        else -> shortDate(date) to TagKind.Plain
    }
}

/** Экран «Деньги»: счета и наличные, обязательные платежи, свободные и ожидаемые деньги. */
@Composable
fun MoneyScreen(vm: WalletViewModel, onBack: () -> Unit) {
    val state by vm.money.collectAsStateWithLifecycle()
    val today = LocalDate.now(ALMATY)
    var editAccount by remember { mutableStateOf<AccountState?>(null) }
    var editPlan by remember { mutableStateOf<PlanEntity?>(null) }
    var receive by remember { mutableStateOf<PlanEntity?>(null) }
    BackHandler(onBack = onBack)
    val context = androidx.compose.ui.platform.LocalContext.current
    var canNotify by remember { mutableStateOf(Reminders.allowed(context)) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EvaIconButton("chevron_left", "Назад", onBack)
                PageTitle("Деньги")
            }
        }
        item {
            EvaCard {
                Text("Свободные деньги", style = EvaType.S, color = Eva.Fg2)
                Text(tenge(state.freeMinor), Modifier.padding(top = 4.dp, bottom = 12.dp), style = EvaType.Fig)
                KeyValue("Всего на счетах и наличными", tenge(state.totalMinor))
                KeyValue("Обязательные, ещё не оплачены", tenge(state.reservedMinor))
                if (state.shortfallMinor > 0) Text(
                    "На обязательные не хватает ${tenge(state.shortfallMinor)}, поэтому свободных денег нет.",
                    Modifier.padding(top = 8.dp), style = EvaType.S, color = Eva.OnLateC,
                ) else if (state.freeMinor > 0 && state.perDayUntil != null) {
                    KeyValue("Можно тратить в день до ${shortDate(state.perDayUntil!!)}", tenge(state.perDayMinor))
                }
                if (state.greyMinor > 0) KeyValue("Ожидается, ещё не пришло", tenge(state.greyMinor))
            }
        }
        if (!canNotify) item {
            EvaBanner("Напоминания выключены", "Разреши уведомления, и приложение напомнит за 3 дня до срока обязательного платежа и скажет о расхождении с банком.") {
                EvaButton("Разрешить", { askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }, kind = Btn.WarnPri)
            }
        }
        for (a in state.accounts.filter { it.discrepancyMinor != 0L }) item(key = "d${a.account.id}") {
            EvaBanner(
                "Расхождение: ${a.account.name}",
                discrepancyText(a.account.name, a.discrepancyMinor) +
                    " Банк писал ${tenge(a.bankSaysMinor ?: 0)} (${shortDate(dayOf(a.bankSaidAt ?: 0))}, ${timeText(a.bankSaidAt ?: 0)}). " +
                    "Добавь пропущенное квитанцией, выпиской или вручную с нужным временем — либо прими остаток банка.",
            ) { EvaButton("Принять остаток банка", { vm.acceptBankBalance(a.account.id) }, kind = Btn.WarnPri) }
        }
        item {
            Column {
                SegHeader("Счета и наличные", aside = if (state.unassigned > 0) "операций без счёта: ${state.unassigned}" else null)
                SegList(state.accounts, onClick = { editAccount = it }) { a ->
                    ToneIcon(if (a.account.kind == AccountKind.CASH) "payments" else "account_balance", if (a.account.kind == AccountKind.CASH) 3 else 4)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(a.account.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (a.balanceMinor == null) Text("Остаток не задан — нажми, чтобы указать", style = EvaType.Xs, color = Eva.OnWarnC)
                    }
                    a.balanceMinor?.let { Text(tenge(it), style = EvaType.Num) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    EvaButton("Добавить счёт", { editAccount = AccountState(AccountEntity(name = "", kind = AccountKind.BANK), null) }, icon = "add")
                }
            }
        }
        item {
            Column {
                SegHeader("Обязательные платежи", aside = "эти деньги не свободные")
                if (state.mandatory.isEmpty() && state.categoryReserves.isEmpty()) {
                    EmptyRow("Пока пусто. Добавь платёж здесь, отметь операцию в ленте как обязательную или включи «Обязательная» у категории.")
                }
                PlanRows(state.mandatory, today, { editPlan = it.plan }) { p ->
                    if (p.open) EvaButton("Оплачено", { vm.markPlanDone(p.plan, null) }, kind = Btn.Text)
                    else EvaTag("оплачено")
                }
                if (state.categoryReserves.isNotEmpty()) {
                    Column(Modifier.padding(top = 3.dp)) {
                        SegList(state.categoryReserves) { r ->
                            CategoryIcon(r.category)
                            Column(Modifier.weight(1f)) {
                                Text(r.category.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("обязательная категория, осталось до конца месяца", style = EvaType.Xs, color = Eva.Fg3)
                            }
                            Text(tenge(r.reserveMinor), style = EvaType.Num)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    EvaButton("Добавить платёж", { editPlan = PlanEntity(type = PlanType.MANDATORY, name = "", amountMinor = 0) }, icon = "add")
                }
            }
        }
        item {
            Column {
                SegHeader("Ожидаемые деньги", aside = "ещё не пришли")
                if (state.incomes.isEmpty()) EmptyRow("Сюда добавляются зарплаты и то, что тебе обещали вернуть. В свободные деньги они попадут, когда придут.")
                PlanRows(state.incomes, today, { editPlan = it.plan }) { p -> EvaButton("Получено", { receive = p.plan }, kind = Btn.Text) }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                    EvaButton("Зарплата", { editPlan = PlanEntity(type = PlanType.SALARY, name = "Зарплата", amountMinor = 0, dayOfMonth = 5) }, icon = "add")
                    EvaButton("Обещанные деньги", { editPlan = PlanEntity(type = PlanType.EXPECTED, name = "", amountMinor = 0, dueDay = today.plusDays(7).toEpochDay()) }, icon = "add")
                }
            }
        }
    }

    editAccount?.let { a ->
        AccountDialog(a, { editAccount = null }, { acc, balance -> vm.saveAccount(acc, balance); editAccount = null }, { vm.deleteAccount(a.account); editAccount = null })
    }
    editPlan?.let { p -> PlanDialog(p, today, { editPlan = null }, { vm.savePlan(it); editPlan = null }, { vm.deletePlan(p); editPlan = null }) }
    receive?.let { p ->
        var target by remember { mutableStateOf<Long?>(null) }
        EvaDialog(
            "Получено: ${p.name}", { receive = null },
            actions = {
                EvaButton("Отмена", { receive = null }, kind = Btn.Text)
                EvaButton("Готово", { vm.markPlanDone(p, target); receive = null }, kind = Btn.Pri)
            },
        ) {
            Text("Если деньги пришли на счёт и банк прислал уведомление, они уже посчитаны. Если отдали наличными — выбери «Наличные», и ${tenge(p.amountMinor)} запишутся туда.", color = Eva.Fg2)
            EvaSelect("Записать поступление", target, listOf<Long?>(null) + state.accounts.map { it.account.id }, { id ->
                state.accounts.firstOrNull { it.account.id == id }?.account?.name ?: "Не записывать, уже учтено"
            }) { target = it }
        }
    }
}

@Composable
private fun PlanRows(items: List<PlanState>, today: LocalDate, onClick: (PlanState) -> Unit, action: @Composable (PlanState) -> Unit) {
    SegList(items, onClick = onClick) { p ->
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(p.plan.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tenge(p.plan.amountMinor), style = EvaType.Num, color = if (p.plan.type.isIncome) Eva.Fg3 else Eva.Fg2)
                if (p.open) dueTag(p.date, today)?.let { (text, kind) -> EvaTag(text, kind = kind) }
            }
        }
        action(p)
    }
}

@Composable
private fun AccountDialog(state: AccountState, onDismiss: () -> Unit, onSave: (AccountEntity, Long?) -> Unit, onDelete: () -> Unit) {
    val initial = state.account
    var name by remember { mutableStateOf(initial.name) }
    var balance by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val entered = AmountParser.parseNumber(balance.trim())
    val balanceOk = balance.isBlank() || entered != null

    EvaDialog(
        if (initial.id == 0L) "Новый счёт" else "Счёт", onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", { confirmDelete = true }, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = name.isNotBlank() && balanceOk, kind = Btn.Pri, onClick = {
                onSave(initial.copy(name = name.trim()), if (initial.id == 0L) entered ?: 0 else entered)
            })
        },
    ) {
        EvaField("Название", name, { name = it })
        EvaField(
            "Сколько на нём сейчас, ₸", balance, { balance = it }, keyboard = KeyboardType.Decimal, bad = !balanceOk,
            placeholder = state.balanceMinor?.let { amountInput(it) },
            hint = if (initial.id == 0L) "С этой суммы приложение начнёт считать само" else "Пусто — оставить как есть. Новая сумма заменит расчёт: дальше считаем от неё",
        )
        if (initial.kind == AccountKind.BANK && initial.id != 0L) {
            Text("Остаток приложение считает само по операциям. То, что пишет банк, используется только для сверки.", style = EvaType.Xs, color = Eva.Fg3)
        }
    }
    if (confirmDelete) {
        EvaConfirm(
            "Удалить «${initial.name}»?", "Операции останутся в ленте, но окажутся без счёта.",
            confirm = "Удалить", dismiss = "Оставить", onConfirm = { confirmDelete = false; onDelete() }, onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun PlanDialog(initial: PlanEntity, today: LocalDate, onDismiss: () -> Unit, onSave: (PlanEntity) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var amount by remember { mutableStateOf(if (initial.amountMinor > 0) amountInput(initial.amountMinor) else "") }
    var day by remember { mutableStateOf(initial.dayOfMonth?.toString().orEmpty()) }
    var inDays by remember { mutableStateOf(initial.dueDay?.let { (it - today.toEpochDay()).coerceAtLeast(0).toString() }.orEmpty()) }
    var who by remember { mutableStateOf(initial.merchantKey.orEmpty()) }
    val amountMinor = AmountParser.parseNumber(amount.trim())?.takeIf { it > 0 }
    val once = initial.type == PlanType.EXPECTED
    val dayNum = day.toIntOrNull()?.takeIf { it in 1..31 }
    val dayOk = if (once) inDays.toLongOrNull() != null else if (initial.type == PlanType.SALARY) dayNum != null else day.isBlank() || dayNum != null

    EvaDialog(
        initial.type.title, onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", onDelete, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = name.isNotBlank() && amountMinor != null && dayOk, kind = Btn.Pri, onClick = {
                onSave(
                    initial.copy(
                        name = name, amountMinor = amountMinor!!, dayOfMonth = if (once) null else dayNum,
                        dueDay = if (once) today.toEpochDay() + inDays.toLong() else null, merchantKey = who.ifBlank { null },
                    ),
                )
            })
        },
    ) {
        EvaField(if (once) "Кто и за что" else "Название", name, { name = it }, placeholder = if (once) "Вернут долг" else null)
        EvaField("Сумма, ₸", amount, { amount = it }, keyboard = KeyboardType.Decimal, bad = amount.isNotEmpty() && amountMinor == null)
        if (once) {
            EvaField(
                "Через сколько дней ждём", inDays, { v -> inDays = v.filter { it.isDigit() }.take(3) }, keyboard = KeyboardType.Number, bad = !dayOk,
                hint = inDays.toLongOrNull()?.let { "до ${shortDate(today.plusDays(it))}" },
            )
        } else {
            EvaField(
                "Число месяца", day, { v -> day = v.filter { it.isDigit() }.take(2) }, keyboard = KeyboardType.Number, bad = !dayOk,
                hint = if (initial.type == PlanType.SALARY) "Когда обычно приходит" else "Срок оплаты. За 3 дня придёт напоминание. Можно не указывать",
            )
            EvaField(
                if (initial.type == PlanType.SALARY) "От кого приходит" else "Кому платим", who, { who = it },
                hint = "Как в ленте. Тогда приложение само заметит, что " + (if (initial.type == PlanType.SALARY) "зарплата пришла" else "платёж прошёл") + ". Можно не заполнять",
            )
        }
    }
}
