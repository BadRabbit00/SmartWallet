package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.layout.height
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.Average
import com.badrabbit.smartwallet.pipeline.Budget
import java.time.LocalDate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.domain.MatchType

/** Значки Material Symbols, из которых выбирается значок категории. */
val CATEGORY_ICONS = listOf(
    "shopping_cart", "restaurant", "local_cafe", "local_taxi", "directions_car", "local_gas_station", "flight",
    "autorenew", "smartphone", "medication", "fitness_center", "checkroom", "home", "build", "movie", "sports_esports",
    "school", "child_care", "pets", "redeem", "savings", "payments", "account_balance", "credit_card", "sync_alt",
    "inventory_2", "category",
)

private fun matchTitle(t: MatchType) = when (t) {
    MatchType.EXACT -> "точное совпадение"
    MatchType.PREFIX -> "начинается с"
    MatchType.REGEX -> "регулярное выражение"
}

/** Полоска лимита: сколько потрачено из лимита; при превышении меняет цвет. */
@Composable
private fun LimitBar(spentMinor: Long, limitMinor: Long) {
    val over = spentMinor > limitMinor
    val part = if (limitMinor <= 0) 0f else (spentMinor.coerceAtLeast(0).toFloat() / limitMinor).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Eva.Surf3)) {
            Box(Modifier.fillMaxWidth(part).height(4.dp).clip(CircleShape).background(if (over) Eva.OnLateC else Eva.Pri))
        }
        Text(
            if (over) "${money(spentMinor, "KZT")} из ${money(limitMinor, "KZT")}, перерасход ${money(spentMinor - limitMinor, "KZT")}"
            else "${money(spentMinor, "KZT")} из ${money(limitMinor, "KZT")}, осталось ${money(limitMinor - spentMinor, "KZT")}",
            style = EvaType.Xs, color = if (over) Eva.OnLateC else Eva.Fg3,
        )
    }
}

/** Сколько правил видно на экране категорий; остальные открываются отдельным списком по «Показать ещё». */
const val RULES_SHORT = 5

/** Категории и правила «магазин → категория»: создание, правка, удаление. */
@Composable
fun CategoriesScreen(vm: WalletViewModel) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    var editCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var editRule by remember { mutableStateOf<MerchantRuleEntity?>(null) }
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val state by vm.settings.state.collectAsStateWithLifecycle()
    val today = LocalDate.now(ALMATY)
    val periodStart = Budget.periodStart(today, state.monthStartDay)
    val spent = remember(rows, periodStart, state.transferOutIsSpending) {
        Budget.spentByCategory(rows, periodStart, today.plusDays(1), state.transferOutIsSpending)
    }

    var allRules by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = allRules) { allRules = false }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item {
            if (allRules) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EvaIconButton("chevron_left", "Назад", { allRules = false })
                PageTitle("Все правила")
            } else PageTitle("Категории и правила")
        }
        if (!allRules) item {
            Column {
                SegHeader("Категории", count = categories.size.toString(), aside = "лимиты с ${shortDate(periodStart)}")
                SegList(categories, onClick = { editCategory = it }) { c ->
                    CategoryIcon(c)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        c.limitMinor?.let { limit -> LimitBar(spent[c.id] ?: 0, limit) }
                    }
                    if (c.mandatory) EvaTag("обязательная")
                    if (!c.countsAsSpending) EvaTag("не трата")
                    Sym("chevron_right", tint = Eva.Fg3)
                }
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    EvaButton("Добавить категорию", { editCategory = CategoryEntity(name = "", icon = "category", color = 0) }, icon = "add")
                }
            }
        }
        item {
            Column {
                SegHeader("Правила", count = rules.size.toString(), aside = if (!allRules && rules.size > RULES_SHORT) "показаны первые $RULES_SHORT" else "магазин → категория")
                if (rules.isEmpty()) EmptyRow("Правил пока нет. Они появляются, когда ты назначаешь категорию покупке и выбираешь «Запомнить».")
                val shown = if (allRules) rules else rules.take(RULES_SHORT)
                SegList(shown, onClick = { editRule = it }) { r ->
                    val c = categories.firstOrNull { it.id == r.categoryId }
                    CategoryIcon(c)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(r.pattern, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(matchTitle(r.matchType), style = EvaType.Xs, color = Eva.Fg3)
                    }
                    EvaTag(c?.name ?: "нет категории")
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EvaButton("Применить", { vm.applyRules() }, kind = Btn.Text)
                    if (!allRules && rules.size > RULES_SHORT) EvaButton("Показать ещё", { allRules = true })
                    EvaButton(
                        "Добавить правило", icon = "add", enabled = categories.isNotEmpty(),
                        onClick = { editRule = MerchantRuleEntity(pattern = "", matchType = MatchType.PREFIX, categoryId = categories.first().id) },
                    )
                }
            }
        }
    }

    editCategory?.let { c -> CategoryDialog(c, Budget.averages(rows, c.id, today, state.transferOutIsSpending), { editCategory = null }, { vm.saveCategory(it); editCategory = null }, { vm.deleteCategory(c); editCategory = null }) }
    editRule?.let { r -> RuleDialog(r, categories, { editRule = null }, { vm.saveRule(it); editRule = null }, { vm.deleteRule(r); editRule = null }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryDialog(initial: CategoryEntity, averages: List<Average>, onDismiss: () -> Unit, onSave: (CategoryEntity) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var icon by remember { mutableStateOf(initial.icon) }
    var tone by remember { mutableStateOf(initial.color) }
    var counts by remember { mutableStateOf(initial.countsAsSpending) }
    var mandatory by remember { mutableStateOf(initial.mandatory) }
    var confirmDelete by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(initial.limitMinor?.let { (it / 100).toString() }.orEmpty()) }
    val suggested = Budget.suggestLimit(averages)

    EvaDialog(
        if (initial.id == 0L) "Новая категория" else "Категория",
        onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", { confirmDelete = true }, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = name.isNotBlank(), kind = Btn.Pri, onClick = {
                onSave(initial.copy(name = name.trim(), icon = icon, color = tone, countsAsSpending = counts, mandatory = mandatory, limitMinor = limit.toLongOrNull()?.takeIf { it > 0 }?.times(100)))
            })
        },
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ToneIcon(icon, tone, size = 48)
            EvaField("Название", name, { name = it }, Modifier.weight(1f))
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EvaField(
                "Лимит на месяц, ₸", limit, { v -> limit = v.filter { it.isDigit() }.take(9) },
                keyboard = KeyboardType.Number, hint = "Пусто — без лимита",
            )
            if (averages.isNotEmpty()) {
                Text("Средний расход в месяц, если считать за период. Нажми, чтобы взять как лимит.", style = EvaType.Xs, color = Eva.Fg3)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (a in averages) EvaChip("${a.window.title}: ${money(a.monthlyMinor / 100 * 100, "KZT")}", false, { limit = ((a.monthlyMinor + 99) / 100).toString() })
                }
                if (suggested != null && limit.isBlank()) {
                    EvaButton("Предложить лимит: ${money(suggested, "KZT")}", { limit = (suggested / 100).toString() }, kind = Btn.Text)
                }
            } else if (initial.id != 0L) {
                Text("Средние появятся, когда накопится хотя бы неделя операций.", style = EvaType.Xs, color = Eva.Fg3)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Значок", style = EvaType.S, color = Eva.Fg2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in CATEGORY_ICONS) {
                    val on = i == icon
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(if (on) Eva.Surf3 else Eva.Surf1).clickable { icon = i },
                        contentAlignment = Alignment.Center,
                    ) { Sym(i, tint = if (on) Eva.Fg else Eva.Fg2) }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Цвет", style = EvaType.S, color = Eva.Fg2)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Eva.Tones.forEachIndexed { i, (bg, fg) ->
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(bg)
                            .border(2.dp, if (i.toLong() == tone) fg else Color.Transparent, CircleShape)
                            .clickable { tone = i.toLong() },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Считать тратой")
                Text("Выключи для переводов себе и подобного", style = EvaType.Xs, color = Eva.Fg3)
            }
            EvaToggle(counts, { counts = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Обязательная")
                Text("Её лимит (а без лимита — средний расход) откладывается и не входит в свободные деньги", style = EvaType.Xs, color = Eva.Fg3)
            }
            EvaToggle(mandatory, { mandatory = it })
        }
    }
    if (confirmDelete) {
        EvaConfirm(
            "Удалить «${initial.name}»?", "Операции останутся, но окажутся без категории. Правила этой категории удалятся.",
            confirm = "Удалить", dismiss = "Оставить", onConfirm = { confirmDelete = false; onDelete() }, onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun RuleDialog(
    initial: MerchantRuleEntity,
    categories: List<CategoryEntity>,
    onDismiss: () -> Unit,
    onSave: (MerchantRuleEntity) -> Unit,
    onDelete: () -> Unit,
) {
    var pattern by remember { mutableStateOf(initial.pattern) }
    var type by remember { mutableStateOf(initial.matchType) }
    var categoryId by remember { mutableStateOf(initial.categoryId) }
    var priority by remember { mutableStateOf(initial.priority.toString()) }
    val regexOk = type != MatchType.REGEX || runCatching { Regex(pattern) }.isSuccess

    EvaDialog(
        if (initial.id == 0L) "Новое правило" else "Правило",
        onDismiss,
        actions = {
            if (initial.id != 0L) EvaButton("Удалить", onDelete, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = pattern.isNotBlank() && regexOk, kind = Btn.Pri, onClick = {
                val p = if (type == MatchType.REGEX) pattern.trim() else pattern.trim().uppercase()
                onSave(initial.copy(pattern = p, matchType = type, categoryId = categoryId, priority = priority.toIntOrNull() ?: 0))
            })
        },
    ) {
        EvaField(
            "Магазин", pattern, { pattern = it }, bad = !regexOk,
            hint = if (regexOk) "Сравнивается с ключом магазина, например MAGNUM" else "Ошибка в регулярном выражении",
        )
        EvaSelect("Как сравнивать", type, MatchType.entries, ::matchTitle) { type = it }
        EvaSelect("Категория", categoryId, categories.map { it.id }, { id -> categories.firstOrNull { it.id == id }?.name ?: "нет" }) { categoryId = it }
        EvaField(
            "Приоритет", priority, { v -> priority = v.filter { it.isDigit() }.take(3) }, keyboard = KeyboardType.Number,
            hint = "Чем больше, тем раньше срабатывает среди правил того же вида",
        )
    }
}
