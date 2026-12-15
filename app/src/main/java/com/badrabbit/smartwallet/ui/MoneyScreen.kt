package com.badrabbit.smartwallet.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.badrabbit.smartwallet.service.Reminders
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import com.badrabbit.smartwallet.pipeline.SummaryCalculator
import com.badrabbit.smartwallet.pipeline.TxRow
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

/** Форма плитки в сетке из [cols] столбцов: у всей сетки крупные внешние углы, внутри — мелкие. */
fun gridShape(index: Int, count: Int, cols: Int): Shape {
    val rows = (count + cols - 1) / cols
    val row = index / cols
    val col = index % cols
    val big = 24.dp
    val small = 8.dp
    val last = index == count - 1
    return RoundedCornerShape(
        topStart = if (row == 0 && col == 0) big else small,
        topEnd = if (row == 0 && (col == cols - 1 || last)) big else small,
        bottomEnd = if (last || (row == rows - 1 && col == cols - 1)) big else small,
        bottomStart = if (row == rows - 1 && col == 0) big else small,
    )
}

/** Форма плитки в ряду: крупные углы слева у первой и справа у последней. */
fun rowShape(index: Int, count: Int): Shape {
    val left = if (index == 0) 24.dp else 8.dp
    val right = if (index == count - 1) 24.dp else 8.dp
    return RoundedCornerShape(topStart = left, topEnd = right, bottomEnd = right, bottomStart = left)
}

/** Стеклянная плитка: значок, сумма и подписи под ней. */
@Composable
private fun Tile(shape: Shape, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, icon: @Composable () -> Unit, amount: String, amountColor: Color = Eva.Fg, name: String, note: String? = null, noteColor: Color = Eva.Fg3) {
    Column(
        modifier.clip(shape).background(Eva.Surf2).border(1.dp, Eva.Edge, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 6.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        icon()
        Text(amount, style = EvaType.Num.copy(fontWeight = FontWeight.Medium), color = amountColor, maxLines = 1)
        Text(name, style = EvaType.Xs, color = Eva.Fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note != null) Text(note, style = EvaType.Xs, color = noteColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SectionHeader(title: String, aside: String? = null, addLabel: String? = null, onAdd: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = EvaType.H2)
        Spacer(Modifier.weight(1f))
        if (aside != null) Text(aside, style = EvaType.Xs, color = Eva.Fg3, maxLines = 1)
        if (addLabel != null) EvaIconButton("add", addLabel, onAdd)
    }
}

/** Траты по дням: неделя с понедельника по воскресенье или календарный месяц. */
@Composable
private fun SpendChart(rows: List<TxRow>, transferOutIsSpending: Boolean, today: LocalDate) {
    var month by rememberSaveable { mutableStateOf(false) }
    var anchorDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    val anchor = LocalDate.ofEpochDay(anchorDay)
    val mode = if (month) PeriodMode.MONTH else PeriodMode.WEEK
    val period = if (month) Period.month(anchor) else Period.week(anchor)
    val days = remember(rows, period, transferOutIsSpending) { SummaryCalculator.byDay(rows, period.from, period.to, transferOutIsSpending) }
    val max = (days.maxOrNull() ?: 0).coerceAtLeast(1)
    val current = period.contains(startOfDayMs(today))

    Column(Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.Surf1).padding(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Траты по дням", Modifier.weight(1f).padding(start = 4.dp), style = EvaType.H2)
            EvaTabs(listOf(false, true), month, { if (it) "Месяц" else "Неделя" }) { month = it; anchorDay = today.toEpochDay() }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            EvaIconButton("chevron_left", "Раньше", { anchorDay = period.shift(mode, -1).from.toEpochDay() })
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(if (month) monthText(period.from) else "${shortDate(period.from)} — ${shortDate(period.to)}", style = EvaType.S, color = Eva.Fg2)
                Text(tenge(days.sum()), style = EvaType.Dialog.copy(fontFeatureSettings = "tnum"))
            }
            // Вперёд дальше текущего периода листать некуда.
            if (!current) EvaIconButton("chevron_right", "Позже", { anchorDay = period.shift(mode, 1).from.toEpochDay() })
        }
        val gap = if (month) 3.dp else 10.dp
        Row(Modifier.fillMaxWidth().height(132.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(gap)) {
            days.forEachIndexed { i, v ->
                val day = period.from.plusDays(i.toLong())
                val future = day > today
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom)) {
                    if (!month && v > 0) Text(wholeTenge(v), style = EvaType.Xs.copy(fontSize = 10.sp), color = Eva.Fg2, maxLines = 1, softWrap = false)
                    Box(
                        Modifier.fillMaxWidth().widthIn(max = 30.dp)
                            .height(if (v > 0) (100f * v / max).coerceAtLeast(4f).dp else 3.dp)
                            .clip(RoundedCornerShape(6.dp, 6.dp, 2.dp, 2.dp))
                            .background(if (v == 0L) Eva.Surf3.copy(alpha = if (future) .5f else 1f) else if (day == today) Eva.PriText else Eva.Pri.copy(alpha = .75f)),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            days.forEachIndexed { i, _ ->
                val day = period.from.plusDays(i.toLong())
                val label = if (month) (if (i == 0 || (i + 1) % 5 == 0) "${i + 1}" else "") else WEEKDAYS[i]
                Text(label, Modifier.weight(1f), style = EvaType.Xs.copy(fontSize = 11.sp), color = if (day == today) Eva.Fg else Eva.Fg3, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
            }
        }
    }
}

private val WEEKDAYS = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")

/** «12 400» — целые тенге без знака валюты, для подписи над столбиком. */
private fun wholeTenge(minor: Long) = (minor / 100).toString().reversed().chunked(3).joinToString(" ").reversed()

/**
 * Главный экран: сколько всего денег и сколько из них свободно, траты по дням, счета,
 * обязательные платежи, ожидаемые деньги и последние операции.
 */
@Composable
fun HomeScreen(vm: WalletViewModel, service: ServiceState, onOpenAccess: () -> Unit, onBattery: () -> Unit, onFeed: () -> Unit) {
    val state by vm.money.collectAsStateWithLifecycle()
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val cards by vm.cards.collectAsStateWithLifecycle()
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val today = LocalDate.now(ALMATY)
    var editAccount by remember { mutableStateOf<AccountState?>(null) }
    var editPlan by remember { mutableStateOf<PlanEntity?>(null) }
    var receive by remember { mutableStateOf<PlanEntity?>(null) }
    var openId by remember { mutableStateOf<Long?>(null) }
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val banks = sources.filter { it.kind == com.badrabbit.smartwallet.domain.SourceKind.BANK }
    val context = androidx.compose.ui.platform.LocalContext.current
    var canNotify by remember { mutableStateOf(Reminders.allowed(context)) }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
    // Карты из уведомлений кошелька, которые ещё не привязаны к счёту: без привязки оплата и уведомление банка не склеиваются.
    val unlinked = remember(rows, cards) {
        val known = cards.map { it.mask }.toSet()
        rows.asSequence().filter { it.tx.source.startsWith("WALLET:") }.mapNotNull { it.tx.cardMask }.filter { it !in known }.distinct().take(3).toList()
    }

    LazyColumn(Modifier.fillMaxSize().testTag("home"), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item { PageTitle("Кошелёк") }
        if (!service.accessGranted || (!service.batteryExempt && !settings.batteryPromptShown)) item {
            ServiceStatus(service, settings.batteryPromptShown, onOpenAccess, onBattery) { vm.settings.setBatteryPromptShown() }
        }
        item {
            Column(Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.Surf1).padding(Eva.Pad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Всего на счетах и наличными", style = EvaType.S, color = Eva.Fg2)
                    Text(tenge(state.totalMinor), style = EvaType.Fig)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Eva.Edge))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Свободные деньги", Modifier.weight(1f), style = EvaType.M, color = Eva.Fg2)
                    Text(tenge(state.freeMinor), style = EvaType.Dialog.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Medium), color = Eva.PriText)
                }
                Column {
                    KeyValue("Обязательное ещё не оплачено", tenge(state.reservedMinor))
                    if (state.shortfallMinor > 0) Text(
                        "На обязательные не хватает ${tenge(state.shortfallMinor)}, поэтому свободных денег нет.",
                        Modifier.padding(top = 4.dp), style = EvaType.S, color = Eva.OnLateC,
                    ) else if (state.freeMinor > 0 && state.perDayUntil != null) {
                        KeyValue("Можно тратить в день до ${shortDate(state.perDayUntil!!)}", tenge(state.perDayMinor))
                    }
                }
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
        if (unlinked.isNotEmpty()) item {
            EvaBanner(
                if (unlinked.size == 1) "Карта •• ${unlinked[0]} не привязана к банку" else "Карты не привязаны к банку: " + unlinked.joinToString { "•• $it" },
                "Пока карта не привязана, оплата ею и уведомление банка записываются как два платежа. Привязать можно в Настройках, вкладка «Банки».",
            ) {}
        }
        item { SpendChart(rows, settings.transferOutIsSpending, today) }
        item {
            Column {
                SectionHeader(
                    "Счета и наличные", aside = if (state.unassigned > 0) "без счёта: ${state.unassigned}" else null, addLabel = "Добавить счёт",
                    onAdd = { editAccount = AccountState(AccountEntity(name = "", kind = AccountKind.BANK, packageName = banks.firstOrNull()?.packageName), null) },
                )
                val pages = state.accounts.chunked(6)
                val pager = rememberPagerState { pages.size }
                HorizontalPager(pager, pageSpacing = 12.dp, verticalAlignment = Alignment.Top) { page ->
                    val items = pages[page]
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (line in items.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (a in line) {
                                val acc = a.account
                                Tile(
                                    gridShape(items.indexOf(a), items.size, 3), Modifier.weight(1f), onClick = { editAccount = a },
                                    icon = { AnyIcon(accountIcon(acc.icon, acc.kind, acc.packageName), tone = if (acc.kind == AccountKind.CASH) 3 else 4) },
                                    amount = a.balanceMinor?.let(::tenge) ?: "задать", amountColor = if (a.balanceMinor == null) Eva.OnWarnC else Eva.Fg,
                                    name = acc.name,
                                )
                            }
                            repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (pages.size > 1) Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    repeat(pages.size) { i -> Box(Modifier.size(6.dp).clip(CircleShape).background(if (i == pager.currentPage) Eva.Fg2 else Eva.Surf3)) }
                }
            }
        }
        item {
            Column {
                SectionHeader("Обязательные платежи", addLabel = "Добавить платёж", onAdd = { editPlan = PlanEntity(type = PlanType.MANDATORY, name = "", amountMinor = 0) })
                val count = state.mandatory.size + state.categoryReserves.size
                if (count == 0) EmptyRow("Пока пусто. Добавь платёж плюсом справа, отметь операцию в ленте как обязательную или включи «Обязательная» у категории.")
                else BoxWithConstraints {
                    val width = (maxWidth - 8.dp) / 3
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(state.mandatory, key = { _, p -> "p${p.plan.id}" }) { i, p ->
                            val due = if (p.open) dueTag(p.date, today) else null
                            Tile(
                                rowShape(i, count), Modifier.width(width), onClick = { editPlan = p.plan },
                                icon = {
                                    if (p.open) ToneIcon(p.plan.icon ?: DEFAULT_PLAN_ICON, 0)
                                    else Box(Modifier.size(40.dp).clip(CircleShape).background(Eva.Ok.copy(alpha = .16f)), contentAlignment = Alignment.Center) { Sym("check", tint = Eva.Ok) }
                                },
                                amount = (if (p.open && p.plan.variable && p.plan.maxMinor == null && p.paidMinor == 0L) "от " else "") + tenge(if (p.open) p.leftMinor else p.plan.amountMinor),
                                amountColor = if (p.open) Eva.Fg else Eva.Fg3,
                                name = p.plan.name,
                                note = if (!p.open) "оплачено" else due?.first ?: "без срока",
                                noteColor = when { !p.open -> Eva.Ok; due?.second == TagKind.Late -> Eva.OnLateC; due?.second == TagKind.Soon -> Eva.OnWarnC; else -> Eva.Fg3 },
                            )
                        }
                        itemsIndexed(state.categoryReserves, key = { _, r -> "c${r.category.id}" }) { i, r ->
                            Tile(
                                rowShape(state.mandatory.size + i, count), Modifier.width(width),
                                icon = { CategoryIcon(r.category) }, amount = tenge(r.reserveMinor), name = r.category.name, note = "категория",
                            )
                        }
                    }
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
        item {
            Column {
                SegHeader("Последние операции")
                val last = rows.take(3)
                if (last.isEmpty()) SegRow(0, 2) { Text("Операций пока нет. Они появятся после первой оплаты.", color = Eva.Fg2) }
                last.forEachIndexed { i, r -> SegRow(i, last.size + 1, onClick = { openId = r.tx.id }) { TxLine(r, settings.transferOutIsSpending) } }
                val n = last.size.coerceAtLeast(1)
                SegRow(n, n + 1, onClick = onFeed) {
                    Sym("receipt_long", tint = Eva.PriText)
                    Text("Вся лента", Modifier.weight(1f), style = EvaType.LMedium, color = Eva.PriText)
                    Sym("chevron_right", tint = Eva.PriText)
                }
            }
        }
    }

    editAccount?.let { a ->
        AccountDialog(a, banks, { editAccount = null }, { acc, balance -> vm.saveAccount(acc, balance); editAccount = null }, { vm.deleteAccount(a.account); editAccount = null })
    }
    editPlan?.let { p ->
        val open = state.mandatory.firstOrNull { it.plan.id == p.id }?.open == true
        PlanDialog(
            p, today, { editPlan = null }, { vm.savePlan(it); editPlan = null }, { vm.deletePlan(p); editPlan = null },
            onDone = if (p.id != 0L && open) ({ vm.markPlanDone(p, null); editPlan = null }) else null,
        )
    }
    openId?.let { id ->
        val row = rows.firstOrNull { it.tx.id == id }
        if (row == null) openId = null else TxSheet(row, vm, categories, rows) { openId = null }
    }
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
                Text(if (p.plan.type.isIncome) tenge(p.plan.amountMinor) else planProgress(p), style = EvaType.Num, color = if (p.plan.type.isIncome) Eva.Fg3 else Eva.Fg2)
                if (p.open) dueTag(p.date, today)?.let { (text, kind) -> EvaTag(text, kind = kind) }
            }
        }
        action(p)
    }
}

@Composable
private fun PlanDialog(initial: PlanEntity, today: LocalDate, onDismiss: () -> Unit, onSave: (PlanEntity) -> Unit, onDelete: () -> Unit, onDone: (() -> Unit)? = null) {
    var icon by remember { mutableStateOf(initial.icon) }
    var name by remember { mutableStateOf(initial.name) }
    var amount by remember { mutableStateOf(if (initial.amountMinor > 0) amountInput(initial.amountMinor) else "") }
    var day by remember { mutableStateOf(initial.dayOfMonth?.toString().orEmpty()) }
    var inDays by remember { mutableStateOf(initial.dueDay?.let { (it - today.toEpochDay()).coerceAtLeast(0).toString() }.orEmpty()) }
    var who by remember { mutableStateOf(initial.merchantKey.orEmpty()) }
    val amountMinor = AmountParser.parseNumber(amount.trim())?.takeIf { it > 0 }
    var variable by remember { mutableStateOf(initial.variable) }
    var max by remember { mutableStateOf(initial.maxMinor?.let { amountInput(it) }.orEmpty()) }
    val maxMinor = AmountParser.parseNumber(max.trim())
    val maxOk = !variable || max.isBlank() || (maxMinor != null && amountMinor != null && maxMinor >= amountMinor)
    val mandatory = initial.type == PlanType.MANDATORY
    val once = initial.type == PlanType.EXPECTED
    val dayNum = day.toIntOrNull()?.takeIf { it in 1..31 }
    val dayOk = if (once) inDays.toLongOrNull() != null else if (initial.type == PlanType.SALARY) dayNum != null else day.isBlank() || dayNum != null

    EvaDialog(
        initial.type.title, onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", onDelete, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = name.isNotBlank() && amountMinor != null && dayOk && maxOk, kind = Btn.Pri, onClick = {
                onSave(
                    initial.copy(
                        name = name, amountMinor = amountMinor!!, dayOfMonth = if (once) null else dayNum,
                        dueDay = if (once) today.toEpochDay() + inDays.toLong() else null, merchantKey = who.ifBlank { null },
                        variable = mandatory && variable, maxMinor = maxMinor.takeIf { mandatory && variable && max.isNotBlank() }, icon = icon,
                    ),
                )
            })
        },
    ) {
        EvaField(if (once) "Кто и за что" else "Название", name, { name = it }, placeholder = if (once) "Вернут долг" else null)
        if (mandatory) IconField(icon ?: DEFAULT_PLAN_ICON, withApps = false) { icon = it }
        if (onDone != null) EvaButton("Отметить оплаченным", onDone, icon = "check")
        if (mandatory) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Сумма меняется")
                    Text("Как коммуналка: каждый месяц по-разному", style = EvaType.Xs, color = Eva.Fg3)
                }
                EvaToggle(variable, { variable = it })
            }
        }
        if (mandatory && variable) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EvaField("От, ₸", amount, { amount = it }, Modifier.weight(1f), keyboard = KeyboardType.Decimal, bad = amount.isNotEmpty() && amountMinor == null)
                EvaField("До, ₸", max, { max = it }, Modifier.weight(1f), keyboard = KeyboardType.Decimal, bad = !maxOk)
            }
            Text("Пока платёж не внесён, откладывается «до», а если оно не указано — «от». Платёж закрывается, когда внесено не меньше «от».", style = EvaType.Xs, color = Eva.Fg3)
        } else {
            EvaField("Сумма, ₸", amount, { amount = it }, keyboard = KeyboardType.Decimal, bad = amount.isNotEmpty() && amountMinor == null)
        }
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
                hint = if (initial.type == PlanType.SALARY) "Как в ленте. Тогда приложение само заметит, что зарплата пришла. Можно не заполнять"
                else "Как в ленте. Покупки у этого получателя засчитаются сами; перевод человеку — только когда отметишь его сам. Можно не заполнять",
            )
        }
    }
}
