package com.badrabbit.smartwallet.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.badrabbit.smartwallet.App
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.pipeline.PlanState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** «Внесено 20 000 ₸ из 45 000 ₸» — сколько уже ушло в счёт платежа в этом месяце. */
fun planProgress(p: PlanState): String {
    val target = money(p.plan.targetMinor / 100 * 100, "KZT")
    return if (p.paidMinor > 0) "внесено ${money(p.paidMinor / 100 * 100, "KZT")} из $target" else target
}

/**
 * Список обязательных платежей для выбора: в счёт какого из них прошла операция.
 * Первыми идут ещё не закрытые, а среди них — те, где получатель тот же.
 */
@Composable
fun PurposeList(plans: List<PlanState>, tx: TransactionEntity, onPick: (Long) -> Unit) {
    val sorted = plans.sortedWith(compareBy({ !it.open }, { it.plan.merchantKey == null || it.plan.merchantKey != tx.merchantKey }))
    if (sorted.isEmpty()) Text("Обязательных платежей пока нет. Их можно добавить на экране «Деньги».", color = Eva.Fg2)
    SegList(sorted, onClick = { onPick(it.plan.id) }) { p ->
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.plan.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(planProgress(p), style = EvaType.Xs, color = Eva.Fg3)
        }
        if (p.plan.id == tx.planId) Sym("check", tint = Eva.Ok) else if (!p.open) EvaTag("оплачено")
    }
}

/**
 * Окно поверх экрана: открывается из уведомления «Это обязательный платёж?» по кнопке «Да».
 * Показывает только список платежей; выбрал — операция засчитана, окно закрылось.
 */
class PurposeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        val app = application as App
        val txId = intent.getLongExtra(EXTRA_TX, 0)
        getSystemService(android.app.NotificationManager::class.java).cancel(notificationId(txId))

        var tx by mutableStateOf<TransactionEntity?>(null)
        var plans by mutableStateOf<List<PlanState>>(emptyList())
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { app.repository.transaction(txId) to app.repository.moneyNow().mandatory }
            if (loaded.first == null) finish() else { tx = loaded.first; plans = loaded.second }
        }

        setContent {
            EvaTheme {
                // Затемнение вокруг: нажатие мимо окна закрывает его.
                Box(
                    Modifier.fillMaxSize().background(Eva.Scrim).clickable(remember { MutableInteractionSource() }, null) { finish() }.padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val t = tx ?: return@Box
                    Column(
                        Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.SurfOver).border(1.dp, Eva.Edge, Eva.RCard)
                            .clickable(remember { MutableInteractionSource() }, null) { }.padding(Eva.Pad).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("В счёт какого платежа?", style = EvaType.Dialog)
                            Text("${money(t.amountMinor, t.currency)} · ${t.merchantRaw ?: t.kind.title}", color = Eva.Fg2)
                        }
                        PurposeList(plans, t) { planId ->
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) { app.repository.setPurpose(t.id, planId) }
                                finish()
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            EvaButton("Не обязательный", { finish() }, kind = Btn.Text)
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_TX = "tx"
        fun notificationId(txId: Long) = ("purpose:$txId").hashCode()
    }
}
