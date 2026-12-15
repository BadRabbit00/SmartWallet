package com.badrabbit.smartwallet.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.ai.AiState
import com.badrabbit.smartwallet.data.RawNotificationEntity
import com.badrabbit.smartwallet.data.TemplateEntity
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.AiMarkup
import com.badrabbit.smartwallet.parse.Extracted
import com.badrabbit.smartwallet.parse.Field
import com.badrabbit.smartwallet.parse.Templates
import kotlinx.coroutines.launch

/** Что шаблон достал из уведомления, одной строкой. */
fun extractedText(kind: TxKind, e: Extracted): String = listOfNotNull(
    kind.title,
    (when (e.sign) { 1 -> "+"; -1 -> "−"; else -> "" }) + money(e.amountMinor, e.currency ?: "KZT"),
    e.card?.let { "карта $it" },
    e.merchant,
    e.availableMinor?.let { "остаток ${money(it, "KZT")}" },
).joinToString(" · ")

/**
 * Обучение разбору по образцу. Текст уведомления разбит на блоки; человек выбирает, что отмечает
 * (сумму, валюту, карту), и нажимает на блоки. Всё неотмеченное — постоянный текст этого вида
 * уведомлений. Внизу сразу видно, что получится и к скольким сохранённым уведомлениям это подходит.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TemplateDialog(vm: WalletViewModel, raw: RawNotificationEntity, existing: TemplateEntity? = null, onDismiss: () -> Unit) {
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val text = remember(raw.id, existing?.id) { existing?.sample ?: Templates.textOf(raw.toDomain()) }
    val blocks = remember(text) { Templates.blocks(text) }
    val fields = remember(text) {
        mutableStateMapOf<Int, Field>().apply { existing?.let { putAll(Templates.fieldsOf(blocks, Templates.decode(it.marks))) } }
    }
    var brush by remember { mutableStateOf<Field?>(Field.AMOUNT) }
    var kind by remember { mutableStateOf(existing?.kind ?: TxKind.PURCHASE) }
    var recent by remember { mutableStateOf<List<RawNotificationEntity>>(emptyList()) }
    var aiBusy by remember { mutableStateOf(false) }
    var aiNote by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun askAi() = scope.launch {
        aiBusy = true
        aiNote = null
        val guess = if (vm.ai.state() == AiState.READY) vm.ai.ask(AiMarkup.prompt(text))?.let { AiMarkup.parse(text, it) } else null
        when {
            guess == null -> aiNote = "Модель не ответила. Отметь блоки сам."
            !guess.isOperation -> aiNote = "Модель считает, что это не операция, а реклама или служебное сообщение."
            guess.marks.isEmpty() -> aiNote = "Модель не нашла сумму в тексте. Отметь блоки сам."
            else -> {
                fields.clear()
                fields.putAll(Templates.fieldsOf(blocks, guess.marks))
                guess.kind?.let { kind = it }
                aiNote = "Разметила модель. Проверь и поправь, если что-то не так."
            }
        }
        aiBusy = false
    }

    // Разметка включена в целом и не выключена для этого приложения.
    val aiOn = settings.aiMarkup && vm.settings.source(raw.packageName)?.ai != false
    LaunchedEffect(raw.packageName) { recent = vm.recentRaws(raw.packageName) }
    LaunchedEffect(text) { if (aiOn && existing == null) askAi() }

    val marks = Templates.marksOf(blocks, fields)
    val compiled = remember(marks) { Templates.compile(text, marks) }
    val own = compiled?.extract(text)
    val others = remember(compiled, recent) {
        recent.filter { it.id != raw.id }.map { it to compiled?.extract(Templates.textOf(it.toDomain())) }
    }

    EvaDialog(
        if (existing == null) "Научить разбирать" else "Шаблон разбора", onDismiss,
        actions = {
            if (aiOn) EvaButton(if (aiBusy) "Думает" else "Спросить ИИ", { askAi() }, kind = Btn.Text, enabled = !aiBusy)
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = own != null, kind = Btn.Pri, onClick = {
                vm.saveTemplate(
                    TemplateEntity(
                        id = existing?.id ?: 0, packageName = existing?.packageName ?: raw.packageName, kind = kind, sample = text,
                        marks = Templates.encode(marks), createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    ),
                )
                onDismiss()
            })
        },
    ) {
        Text("Выбери, что отмечаешь, и нажимай на блоки. Неотмеченное считается постоянным текстом.", style = EvaType.S, color = Eva.Fg2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in Field.entries) EvaChip(f.title, brush == f, { brush = f })
            EvaChip("Стереть", brush == null, { brush = null }, icon = "close")
        }
        FlowRow(
            Modifier.fillMaxWidth().clip(Eva.RChip).background(Eva.Surf1).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            blocks.forEachIndexed { i, b ->
                if (i > 0 && '\n' in text.substring(blocks[i - 1].end, b.start)) Spacer(Modifier.fillMaxWidth())
                val f = fields[i]
                val (bg, fg) = if (f == null) Eva.Surf2 to Eva.Fg else Eva.tone(f.ordinal + 1L)
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(bg)
                        .clickable { if (brush == null || fields[i] == brush) fields.remove(i) else fields[i] = brush!! }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) { Text(b.text, color = fg) }
            }
        }
        if (fields.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in fields.values.distinct().sortedBy { it.ordinal }) {
                val (bg, fg) = Eva.tone(f.ordinal + 1L)
                Box(Modifier.clip(Eva.RPill).background(bg).padding(horizontal = 10.dp, vertical = 3.dp)) { Text(f.title, style = EvaType.Xs, color = fg) }
            }
        }
        aiNote?.let { Text(it, style = EvaType.Xs, color = Eva.Fg3) }
        EvaSelect("Что это за операция", kind, TxKind.entries, { it.title }) { kind = it }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Что получится", style = EvaType.S, color = Eva.Fg2)
            when {
                Field.AMOUNT !in fields.values -> Text("Отметь сумму — без неё шаблон не сохранить.", color = Eva.Fg3)
                own == null -> Text("Сумма отмечена неверно: в этих блоках нет числа.", color = Eva.OnWarnC)
                else -> Text(extractedText(Templates.toTx(kind, own, raw.toDomain()).kind, own))
            }
        }
        if (own != null && others.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val hit = others.filter { it.second != null }
            Text("Подходит ещё к ${hit.size} из ${others.size} сохранённых уведомлений этого приложения", style = EvaType.S, color = Eva.Fg2)
            for ((r, e) in hit.take(4)) {
                Column(Modifier.fillMaxWidth().clip(Eva.RChip).background(Eva.Surf1).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(Templates.textOf(r.toDomain()).replace('\n', ' '), style = EvaType.Xs, color = Eva.Fg3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(extractedText(Templates.toTx(kind, e!!, r.toDomain()).kind, e), style = EvaType.S)
                }
            }
            if (hit.isEmpty()) Text("Если уведомления такого вида были, отметь то, что в них меняется: имя, магазин, дату.", style = EvaType.Xs, color = Eva.Fg3)
        }
    }
}
