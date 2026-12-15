package com.badrabbit.smartwallet.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledApp(val packageName: String, val label: String)

/** Приложения с иконкой на рабочем столе: для них не нужно разрешение видеть все пакеты. */
fun installedApps(context: Context): List<InstalledApp> {
    val pm = context.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { InstalledApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

/** Отбор по названию или имени пакета. */
fun filterApps(apps: List<InstalledApp>, query: String): List<InstalledApp> {
    val q = query.trim()
    return if (q.isEmpty()) apps else apps.filter { it.label.contains(q, true) || it.packageName.contains(q, true) }
}

/** Выбор приложения из установленных, чтобы добавить его в источники. */
@Composable
fun AppPickerDialog(known: Set<String>, onDismiss: () -> Unit, onPick: (InstalledApp) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<InstalledApp>?>(null) { value = withContext(Dispatchers.IO) { installedApps(context) } }
    var query by remember { mutableStateOf("") }

    EvaDialog("Выбрать приложение", onDismiss, actions = { EvaButton("Закрыть", onDismiss, kind = Btn.Text) }) {
        EvaField("Поиск", query, { query = it }, placeholder = "Название банка")
        val list = apps
        when {
            list == null -> Text("Читаю список приложений", color = Eva.Fg3)
            else -> {
                val found = filterApps(list, query)
                if (found.isEmpty()) Text("Ничего не нашлось", color = Eva.Fg3)
                SegList(found, onClick = { if (it.packageName !in known) onPick(it) }) { app ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(app.packageName, style = EvaType.Xs, color = Eva.Fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (app.packageName in known) EvaTag("в списке")
                }
            }
        }
    }
}
