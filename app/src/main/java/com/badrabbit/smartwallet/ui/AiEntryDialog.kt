package com.badrabbit.smartwallet.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.badrabbit.smartwallet.ai.AiState
import com.badrabbit.smartwallet.data.TransactionEntity
import kotlinx.coroutines.launch

/**
 * Операция словами. Модель на телефоне раскладывает фразу по полям и отдаёт черновик;
 * сохраняет его человек в обычном окне операции.
 */
@Composable
fun AiEntryDialog(vm: WalletViewModel, onDismiss: () -> Unit, onDraft: (TransactionEntity) -> Unit) {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var state by remember { mutableStateOf<AiState?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { state = vm.ai.state() }

    EvaDialog(
        "Записать словами", onDismiss,
        actions = {
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton(if (busy) "Думаю" else "Разобрать", enabled = !busy && text.isNotBlank(), kind = Btn.Pri, onClick = {
                busy = true
                note = null
                scope.launch {
                    val d = vm.draftFromText(text)
                    busy = false
                    if (d == null) note = "Не нашла сумму. Напиши её цифрами." else onDraft(d)
                }
            })
        },
    ) {
        EvaField(
            "Что произошло", text, { text = it }, singleLine = false,
            placeholder = "Потратил 1000 наличкой в магазине, купил воды",
        )
        Text(
            "Можно так: «друг закинул 10к на Kaspi», «отдал 10к наличными, а друг перевёл на Kaspi». " +
                "Я заполню поля, а ты проверишь и сохранишь.",
            style = EvaType.Xs, color = Eva.Fg3,
        )
        if (state != null && state != AiState.READY) {
            Text("Модель: ${state!!.title}. Без неё я достану только сумму, остальное заполнишь сам.", style = EvaType.Xs, color = Eva.OnWarnC)
        }
        note?.let { Text(it, color = Eva.OnWarnC) }
    }
}
