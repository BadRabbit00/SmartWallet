package com.badrabbit.smartwallet.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.data.ChannelSampleEntity
import com.badrabbit.smartwallet.data.Settings
import com.badrabbit.smartwallet.data.SourceConfig

/** Имя канала для показа. Красивого названия из настроек телефона приложению не видно — только техническое. */
fun channelTitle(channelId: String) = channelId.ifEmpty { "без канала" }

/** Строка под названием приложения: что сейчас происходит с его каналами. */
fun sourceStatus(s: SourceConfig): String = when {
    !s.enabled -> "Выключено"
    s.fresh.isNotEmpty() -> "Появился новый канал: посмотри, нужен ли он"
    s.recording -> "Идёт запись примеров · каналов: ${s.channels.size}"
    else -> "Сохранено · учитывается каналов: ${s.channels.count { it !in s.off }} из ${s.channels.size}"
}

/**
 * Приложение-источник. Раскрывается в список каналов: у каждого выключатель и последнее уведомление,
 * нажатие открывает все его примеры. «Сохранить» (или долгое нажатие на приложение) заканчивает запись примеров.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun AppCard(
    s: SourceConfig, samples: List<ChannelSampleEntity>, open: Boolean, aiOn: Boolean, settings: Settings,
    onToggle: () -> Unit, onEdit: () -> Unit, onChannel: (String) -> Unit,
) {
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "expand")
    Column(Modifier.fillMaxWidth().clip(Eva.RCard).background(Eva.Surf1)) {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onToggle, onLongClick = { if (s.recording) settings.setRecording(s.packageName, false) })
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AnyIcon(APP_ICON + s.packageName, fallback = "smartphone")
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(s.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sourceStatus(s), style = EvaType.Xs, color = if (s.enabled && (s.recording || s.fresh.isNotEmpty())) Eva.OnWarnC else Eva.Fg3)
            }
            EvaToggle(s.enabled, { settings.setSourceEnabled(s.packageName, it) })
            Sym("expand_more", Modifier.rotate(turn), tint = Eva.Fg2, description = if (open) "Свернуть" else "Показать каналы")
        }
        if (open) Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                if (s.channels.isEmpty()) "Пока ни одного уведомления. Каналы появятся здесь сами, как только приложение что-нибудь пришлёт."
                else "Каналы, в которые приложение уже что-то присылало. Выключи те, где не операции.",
                Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = EvaType.Xs, color = Eva.Fg3,
            )
            for (c in s.channels) {
                val on = c !in s.off
                val last = samples.firstOrNull { it.channelId == c }
                Row(
                    Modifier.fillMaxWidth().clip(Eva.RField).background(Eva.Surf2).clickable { onChannel(c) }.padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(channelTitle(c), Modifier.weight(1f, fill = false), style = EvaType.M.copy(fontFamily = FontFamily.Monospace), color = if (on) Eva.Fg else Eva.Fg3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (c in s.fresh) EvaTag("новый", kind = TagKind.Soon)
                        }
                        Text(
                            last?.let { listOfNotNull(it.title, it.text).joinToString(": ").replace('\n', ' ') }?.ifBlank { null } ?: "примеров нет",
                            style = EvaType.Xs, color = Eva.Fg3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Sym("chevron_right", tint = Eva.Fg3)
                    EvaToggle(on, { settings.setChannelEnabled(s.packageName, c, it) })
                }
            }
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Размечать с помощью ИИ")
                    if (!aiOn) Text("Сначала включи разметку ИИ ниже, в «Шаблонах разбора»", style = EvaType.Xs, color = Eva.Fg3)
                }
                EvaToggle(s.ai && aiOn, { settings.setSourceAi(s.packageName, it) }, enabled = aiOn)
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                EvaButton("Изменить", onEdit, kind = Btn.Text, icon = "edit")
                if (s.recording) EvaButton("Сохранить и больше не записывать", { settings.setRecording(s.packageName, false) }, kind = Btn.Pri)
                else EvaButton("Снова записывать примеры", { settings.setRecording(s.packageName, true) })
            }
        }
    }
}

/** Канал приложения: выключатель и последние уведомления из него. */
@Composable
fun ChannelScreen(vm: WalletViewModel, packageName: String, channelId: String, onBack: () -> Unit) {
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val all by vm.channelSamples.collectAsStateWithLifecycle()
    val source = sources.firstOrNull { it.packageName == packageName }
    val samples = all.filter { it.packageName == packageName && it.channelId == channelId }
    BackHandler(onBack = onBack)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                EvaIconButton("chevron_left", "Назад", onBack)
                Column(Modifier.padding(start = 4.dp)) {
                    Text(source?.label ?: packageName, style = EvaType.Xs, color = Eva.Fg3)
                    Text(channelTitle(channelId), style = EvaType.Dialog.copy(fontFamily = FontFamily.Monospace), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (source != null) item {
            SegRow(0, 1) {
                Column(Modifier.weight(1f)) {
                    Text("Учитывать этот канал")
                    Text("Выключенный канал не участвует в разборе, его уведомления не сохраняются", style = EvaType.Xs, color = Eva.Fg3)
                }
                EvaToggle(channelId !in source.off, { vm.settings.setChannelEnabled(packageName, channelId, it) })
            }
        }
        item {
            Column {
                SegHeader("Последние уведомления", aside = "хранится не больше ${com.badrabbit.smartwallet.data.Repository.SAMPLES_PER_CHANNEL}")
                if (samples.isEmpty()) EmptyRow("Примеров нет: запись закончена или канал ещё ничего не присылал.")
                SegList(samples) { n ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(n.title?.ifBlank { null } ?: "без заголовка", Modifier.weight(1f), style = EvaType.MMedium)
                            Text("${shortDate(dayOf(n.postTime))}, ${timeText(n.postTime)}", style = EvaType.Xs, color = Eva.Fg3)
                        }
                        n.text?.ifBlank { null }?.let { Text(it, style = EvaType.M, color = Eva.Fg2) }
                    }
                }
            }
        }
    }
}
