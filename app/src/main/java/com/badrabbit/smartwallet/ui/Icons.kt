package com.badrabbit.smartwallet.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.badrabbit.smartwallet.domain.AccountKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Значок «app:пакет» — значок приложения с телефона; всё остальное — имя значка из набора. */
const val APP_ICON = "app:"

/** Значок счёта, если человек его не выбирал: у банка — значок его приложения, у наличных — купюры. */
fun accountIcon(icon: String?, kind: AccountKind, packageName: String?): String = icon ?: when {
    kind == AccountKind.CASH -> "payments"
    packageName != null -> APP_ICON + packageName
    else -> "account_balance"
}

const val DEFAULT_PLAN_ICON = "receipt_long"

private val appIcons = HashMap<String, ImageBitmap?>()

/** Значок установленного приложения; null — приложения на телефоне нет. */
fun appIcon(context: Context, packageName: String): ImageBitmap? = synchronized(appIcons) {
    appIcons.getOrPut(packageName) {
        runCatching { context.packageManager.getApplicationIcon(packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
}

/** Значок в кружке: приложение с телефона или значок из набора. [fallback] — если приложения нет. */
@Composable
fun AnyIcon(icon: String, modifier: Modifier = Modifier, size: Int = 40, tone: Long = 0, fallback: String = "account_balance") {
    if (icon.startsWith(APP_ICON)) {
        val context = LocalContext.current
        val bitmap = remember(icon) { appIcon(context, icon.removePrefix(APP_ICON)) }
        if (bitmap != null) Image(bitmap, null, modifier.size(size.dp).clip(CircleShape))
        else ToneIcon(fallback, tone, modifier, size)
    } else ToneIcon(icon, tone, modifier, size)
}

/** Значки, из которых выбирают для счёта и платежа. */
val PICK_ICONS = listOf(
    "account_balance", "payments", "credit_card", "savings", "home", "smartphone", "fitness_center", "directions_car",
    "school", "child_care", "medication", "pets", "shopping_cart", "restaurant", "local_gas_station", "flight", "movie",
    "redeem", "checkroom", "autorenew", "receipt_long", "sports_esports", "local_cafe", "local_taxi",
)

/**
 * Выбор значка: свёрнут в одну строку с текущим значком, по нажатию раскрывается.
 * [withApps] — показать ещё и значки приложений с телефона (для счетов).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IconField(current: String, withApps: Boolean, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.clip(Eva.RField).clickable { open = !open },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AnyIcon(current, size = 44)
            Column(Modifier.weight(1f)) {
                Text("Значок")
                Text(if (open) "Выбери из списка" else "Нажми, чтобы сменить", style = EvaType.Xs, color = Eva.Fg3)
            }
            Sym("expand_more", tint = Eva.Fg3)
        }
        if (open) {
            if (withApps) {
                val context = LocalContext.current
                val apps by produceState<List<InstalledApp>>(emptyList()) { value = withContext(Dispatchers.IO) { installedApps(context) } }
                Text("Значок приложения с телефона", style = EvaType.S, color = Eva.Fg2)
                if (apps.isEmpty()) Text("Читаю список приложений", style = EvaType.Xs, color = Eva.Fg3)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(apps, key = { it.packageName }) { app ->
                        val spec = APP_ICON + app.packageName
                        Column(
                            Modifier.width(68.dp).clip(Eva.RField).background(if (spec == current) Eva.Surf3 else Color.Transparent)
                                .clickable { onPick(spec); open = false },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AnyIcon(spec, Modifier, size = 44, fallback = "smartphone")
                            Text(app.label, style = EvaType.Xs, color = Eva.Fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Text("Значок из набора", style = EvaType.S, color = Eva.Fg2)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in PICK_ICONS) {
                    val on = i == current
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(if (on) Eva.Surf3 else Eva.Surf1)
                            .border(1.dp, if (on) Eva.Fg3 else Color.Transparent, CircleShape).clickable { onPick(i); open = false },
                        contentAlignment = Alignment.Center,
                    ) { Sym(i, tint = if (on) Eva.Fg else Eva.Fg2, description = i) }
                }
            }
        }
    }
}
