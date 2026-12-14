package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.domain.MatchType

private val palette = listOf(
    0xFF2E7D32, 0xFFEF6C00, 0xFFF9A825, 0xFF6A1B9A, 0xFF1565C0, 0xFFC62828,
    0xFFAD1457, 0xFF4E342E, 0xFF00838F, 0xFF455A64, 0xFF757575, 0xFFE57368,
)

private fun matchTitle(t: MatchType) = when (t) {
    MatchType.EXACT -> "точное совпадение"
    MatchType.PREFIX -> "начинается с"
    MatchType.REGEX -> "регулярное выражение"
}

/** Категории и правила «магазин → категория»: создание, правка, удаление. */
@Composable
fun CategoriesScreen(vm: WalletViewModel) {
    val categories by vm.categories.collectAsStateWithLifecycle()
    val rules by vm.rules.collectAsStateWithLifecycle()
    var editCategory by remember { mutableStateOf<CategoryEntity?>(null) }
    var editRule by remember { mutableStateOf<MerchantRuleEntity?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Категории и правила", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) }
        item {
            EvaCard(title = "Категории", aside = categories.size.toString()) {
                for (c in categories) {
                    Row(
                        Modifier.fillMaxWidth().clickable { editCategory = c }.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryDot(c, 36)
                        Spacer(Modifier.width(12.dp))
                        Text(c.name, Modifier.weight(1f))
                        if (!c.countsAsSpending) EvaTag("не трата")
                    }
                }
                FilledTonalButton(onClick = { editCategory = CategoryEntity(name = "", icon = "📦", color = palette.last()) }, Modifier.padding(start = 20.dp, top = 8.dp)) {
                    Text("Добавить категорию")
                }
            }
        }
        item {
            EvaCard(title = "Правила", aside = rules.size.toString()) {
                if (rules.isEmpty()) {
                    Text(
                        "Правил пока нет. Они появляются, когда ты назначаешь категорию покупке и выбираешь «Запомнить».",
                        Modifier.padding(horizontal = 20.dp), color = Eva.Fg3, style = MaterialTheme.typography.bodySmall,
                    )
                }
                for (r in rules) {
                    val c = categories.firstOrNull { it.id == r.categoryId }
                    Row(
                        Modifier.fillMaxWidth().clickable { editRule = r }.padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(r.pattern, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(matchTitle(r.matchType), style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
                        }
                        Text("→ ${c?.icon.orEmpty()} ${c?.name.orEmpty()}", color = Eva.Fg2, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(Modifier.padding(start = 20.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        enabled = categories.isNotEmpty(),
                        onClick = { editRule = MerchantRuleEntity(pattern = "", matchType = MatchType.PREFIX, categoryId = categories.first().id) },
                    ) { Text("Добавить правило") }
                    TextButton(onClick = { vm.applyRules() }) { Text("Применить к операциям") }
                }
            }
        }
    }

    editCategory?.let { c -> CategoryDialog(c, { editCategory = null }, { vm.saveCategory(it); editCategory = null }, { vm.deleteCategory(c); editCategory = null }) }
    editRule?.let { r -> RuleDialog(r, categories, { editRule = null }, { vm.saveRule(it); editRule = null }, { vm.deleteRule(r); editRule = null }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryDialog(initial: CategoryEntity, onDismiss: () -> Unit, onSave: (CategoryEntity) -> Unit, onDelete: () -> Unit) {
    var name by remember { mutableStateOf(initial.name) }
    var icon by remember { mutableStateOf(initial.icon) }
    var color by remember { mutableStateOf(initial.color) }
    var counts by remember { mutableStateOf(initial.countsAsSpending) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "Новая категория" else "Категория") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(icon, { icon = it.take(4) }, Modifier.width(84.dp), label = { Text("Значок") }, singleLine = true)
                    OutlinedTextField(name, { name = it }, Modifier.weight(1f), label = { Text("Название") }, singleLine = true)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (p in palette) {
                        Spacer(
                            Modifier.size(32.dp).clip(CircleShape).background(Color(p))
                                .border(2.dp, if (p == color) Eva.Fg else Color.Transparent, CircleShape)
                                .clickable { color = p },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Считать тратой")
                        Text("Выключи для переводов себе и подобного", style = MaterialTheme.typography.labelMedium, color = Eva.Fg3)
                    }
                    Switch(counts, { counts = it })
                }
                if (initial.id != 0L) TextButton(onClick = { confirmDelete = true }) { Text("Удалить категорию") }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = {
                onSave(initial.copy(name = name.trim(), icon = icon.trim().ifEmpty { "📦" }, color = color, countsAsSpending = counts))
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить «${initial.name}»?") },
            text = { Text("Операции останутся, но окажутся без категории. Правила этой категории удалятся.") },
            confirmButton = { Button(onClick = { confirmDelete = false; onDelete() }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Оставить") } },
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id == 0L) "Новое правило" else "Правило") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    pattern, { pattern = it }, Modifier.fillMaxWidth(), label = { Text("Магазин") }, singleLine = true, isError = !regexOk,
                    supportingText = { Text(if (regexOk) "Сравнивается с ключом магазина, например MAGNUM" else "Ошибка в регулярном выражении") },
                )
                Picker("Как сравнивать", type, MatchType.entries, ::matchTitle) { type = it }
                Picker("Категория", categoryId, categories.map { it.id }, { id -> categories.firstOrNull { it.id == id }?.let { "${it.icon} ${it.name}" } ?: "—" }) { categoryId = it }
                OutlinedTextField(
                    priority, { v -> priority = v.filter { it.isDigit() }.take(3) }, Modifier.fillMaxWidth(), label = { Text("Приоритет") }, singleLine = true,
                    supportingText = { Text("Чем больше, тем раньше срабатывает среди правил того же вида") },
                )
                if (initial.id != 0L) TextButton(onClick = onDelete) { Text("Удалить правило") }
            }
        },
        confirmButton = {
            Button(enabled = pattern.isNotBlank() && regexOk, onClick = {
                val p = if (type == MatchType.REGEX) pattern.trim() else pattern.trim().uppercase()
                onSave(initial.copy(pattern = p, matchType = type, categoryId = categoryId, priority = priority.toIntOrNull() ?: 0))
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
