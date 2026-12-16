package com.badrabbit.smartwallet.ui

import com.badrabbit.smartwallet.ai.AiSelfTest
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import com.badrabbit.smartwallet.ai.AiState
import com.badrabbit.smartwallet.data.RawNotificationEntity
import com.badrabbit.smartwallet.data.TemplateEntity
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.badrabbit.smartwallet.BuildConfig
import com.badrabbit.smartwallet.data.SourceConfig
import com.badrabbit.smartwallet.domain.SourceKind
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.service.DebugLog
import com.badrabbit.smartwallet.service.Discovery
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.LocalDate

/** Заголовок и пояснение строки настроек. */
@Composable
private fun RowScope.Label(title: String, hint: String? = null) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title)
        if (hint != null) Text(hint, style = EvaType.Xs, color = Eva.Fg3)
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 10.dp, vertical = 8.dp), style = EvaType.Xs, color = Eva.Fg3)

/** Разделы настроек: вкладки сверху вместо одного длинного списка. */
private enum class SettingsTab(val title: String) { GENERAL("Общее"), BANKS("Банки и карты"), DATA("Данные") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: WalletViewModel, service: ServiceState, lockAvailable: Boolean, onOpenAccess: () -> Unit, onBattery: () -> Unit) {
    val sources by vm.settings.sources.collectAsStateWithLifecycle()
    val state by vm.settings.state.collectAsStateWithLifecycle()
    val rawCount by vm.rawCount.collectAsStateWithLifecycle()
    val discoveryUntil by Discovery.until.collectAsStateWithLifecycle()
    val seen by Discovery.seen.collectAsStateWithLifecycle()
    val debugLog by DebugLog.entries.collectAsStateWithLifecycle()
    val discovering = discoveryUntil > service.now
    var monthStart by remember(state.monthStartDay) { mutableStateOf(state.monthStartDay.toString()) }
    var retention by remember(state.rawRetentionDays) { mutableStateOf(state.rawRetentionDays.toString()) }
    var confirmReparse by remember { mutableStateOf<Int?>(null) }
    var editSource by remember { mutableStateOf<SourceConfig?>(null) }
    var pickApp by remember { mutableStateOf(false) }
    val samples by vm.channelSamples.collectAsStateWithLifecycle()
    var openApp by rememberSaveable { mutableStateOf<String?>(null) }
    var channel by remember { mutableStateOf<Pair<String, String>?>(null) }
    val templates by vm.templates.collectAsStateWithLifecycle()
    var editTemplate by remember { mutableStateOf<TemplateEntity?>(null) }
    var aiState by remember { mutableStateOf<AiState?>(null) }
    val scope = rememberCoroutineScope()
    var exportDays by rememberSaveable { mutableStateOf<Int?>(30) }
    LaunchedEffect(Unit) { aiState = vm.ai.state() }
    val aiProgress by vm.aiTestProgress.collectAsStateWithLifecycle()
    val aiReport by vm.aiTestReport.collectAsStateWithLifecycle()
    val today = remember { LocalDate.now(ALMATY) }
    var tab by rememberSaveable { mutableStateOf(SettingsTab.GENERAL) }

    val activity = androidx.activity.compose.LocalActivity.current as? MainActivity

    channel?.let { (pkg, id) ->
        ChannelScreen(vm, pkg, id) { channel = null }
        return
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PagePadding, verticalArrangement = Arrangement.spacedBy(Eva.Gap)) {
        item { PageTitle("Настройки") }
        item { EvaTabs(SettingsTab.entries, tab, { it.title }) { tab = it } }
        if (tab == SettingsTab.BANKS) item { BanksSettings(vm) }

        if (tab == SettingsTab.GENERAL) item {
            Column {
                SegHeader("Сервис")
                SegRow(0, 2) {
                    Sym(if (service.connected) "check_circle" else if (service.accessGranted) "autorenew" else "notifications_off", size = 24, tint = if (service.connected) Eva.Ok else Eva.WarnFill)
                    Label(
                        when {
                            !service.accessGranted -> "Нет доступа к уведомлениям"
                            service.connected -> "Работает"
                            else -> "Запускается"
                        },
                        when {
                            !service.accessGranted -> "Траты не записываются"
                            service.lastPushAt == 0L -> "Уведомлений ещё не было"
                            else -> "Последний пуш ${ago(service.lastPushAt, service.now)}"
                        },
                    )
                    EvaButton("Доступ", onOpenAccess)
                }
                SegRow(1, 2) {
                    Sym(if (service.batteryExempt) "check_circle" else "warning", size = 24, tint = if (service.batteryExempt) Eva.Ok else Eva.WarnFill)
                    Label("Работа в фоне", if (service.batteryExempt) "Разрешена" else "Не разрешена: система может усыпить сервис")
                    if (!service.batteryExempt) EvaButton("Разрешить", onBattery)
                }
                Note("Пуши банков можно сделать беззвучными, но не блокируй их: заблокированные сервис не увидит.")
            }
        }

        if (tab == SettingsTab.BANKS) item {
            SegHeader("Приложения", Modifier.padding(top = 8.dp), count = sources.count { it.enabled }.toString(), aside = "откуда читаем уведомления")
            if (sources.isEmpty()) EmptyRow("Приложений нет. Добавь банк кнопкой ниже.")
        }
        if (tab == SettingsTab.BANKS) for (src in sources) item(key = "app${src.packageName}") {
            AppCard(
                src, samples.filter { it.packageName == src.packageName }, open = openApp == src.packageName,
                aiOn = state.aiMarkup && aiState != AiState.UNAVAILABLE, settings = vm.settings,
                onToggle = { openApp = if (openApp == src.packageName) null else src.packageName },
                onEdit = { editSource = src }, onChannel = { channel = src.packageName to it },
            )
        }
        if (tab == SettingsTab.BANKS) item {
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    EvaButton("Выбрать приложение", { pickApp = true }, icon = "add")
                }
                Note(
                    "После добавления приложение записывает по ${com.badrabbit.smartwallet.data.Repository.SAMPLES_PER_CHANNEL} последних уведомлений на каждый канал. " +
                        "Походи с ним, потом открой каналы, выключи лишние (новости, реклама) и нажми «Сохранить». " +
                        "Уведомления остальных приложений отбрасываются сразу и нигде не сохраняются.",
                )
            }
        }

        if (tab == SettingsTab.BANKS) item {
            Column {
                SegHeader("Шаблоны разбора", count = templates.size.takeIf { it > 0 }?.toString())
                SegRow(0, templates.size + 1) {
                    Label(
                        "Размечать с помощью ИИ на телефоне",
                        "Модель сама предлагает, где в уведомлении сумма и карта. Работает на телефоне, текст никуда не уходит. " +
                            "Сейчас: ${aiState?.title ?: "проверяю"}",
                    )
                    EvaToggle(state.aiMarkup, { on ->
                        vm.settings.setAiMarkup(on)
                        if (on && aiState == AiState.NEEDS_DOWNLOAD) scope.launch { vm.ai.download(); aiState = vm.ai.state() }
                    }, enabled = aiState != null && aiState != AiState.UNAVAILABLE)
                }
                templates.forEachIndexed { i, t ->
                    SegRow(i + 1, templates.size + 1, onClick = { editTemplate = t }) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(t.sample.replace('\n', ' '), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                EvaTag(sources.firstOrNull { it.packageName == t.packageName }?.label ?: t.packageName)
                                EvaTag(t.kind.title)
                            }
                        }
                        EvaButton("Удалить", { vm.deleteTemplate(t) }, kind = Btn.Text, icon = "delete")
                    }
                }
                Note("Шаблон — это образец уведомления, на котором отмечены сумма, валюта и карта. Новый делается в «Разборе»: нажми на уведомление и отметь блоки.")
            }
        }

        if (tab == SettingsTab.BANKS) item {
            EvaCard(title = "Найти приложение банка", aside = if (discovering) "осталось ${((discoveryUntil - service.now) / 60_000 + 1)} мин" else null) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "На 10 минут покажу уведомления всех приложений — соверши оплату и добавь нужное в источники. " +
                            "Этот список живёт только в памяти и на диск не пишется.",
                        style = EvaType.S, color = Eva.Fg2,
                    )
                    if (discovering) {
                        if (seen.isEmpty()) Text("Жду уведомлений", color = Eva.Fg3)
                        for (n in seen.distinctBy { it.packageName to it.title to it.text }.take(40)) {
                            val known = sources.any { it.packageName == n.packageName }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(n.packageName, style = EvaType.Xs, color = Eva.PriText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(listOfNotNull(n.title, n.text).joinToString(" · "), style = EvaType.S, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    n.channelId?.let { Text("канал: $it", style = EvaType.Xs, color = Eva.Fg3) }
                                }
                                if (known) EvaTag("в списке")
                                else EvaButton("Добавить", { editSource = SourceConfig(n.packageName, n.packageName.substringAfterLast('.'), true) })
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (discovering) EvaButton("Остановить", { Discovery.stop() })
                        else EvaButton("Показать всё за 10 минут", { Discovery.start() }, enabled = service.accessGranted, icon = "search")
                    }
                }
            }
        }

        if (tab == SettingsTab.GENERAL) item {
            Column {
                SegHeader("Учёт")
                SegRow(0, 2) {
                    Label("Исходящие переводы — это траты", "Отдельный перевод можно исключить, сменив его тип на «Между своими счетами»")
                    EvaToggle(state.transferOutIsSpending, { vm.settings.setTransferOutIsSpending(it) })
                }
                SegRow(1, 2) {
                    EvaField(
                        "Месяц для лимитов начинается с числа", monthStart,
                        { v ->
                            monthStart = v.filter { it.isDigit() }.take(2)
                            monthStart.toIntOrNull()?.takeIf { it in 1..31 }?.let { vm.settings.setMonthStartDay(it) }
                        },
                        Modifier.weight(1f), keyboard = KeyboardType.Number,
                        hint = "Например, день зарплаты. Если в месяце такого числа нет, берётся последний день.",
                    )
                }
            }
        }

        if (tab == SettingsTab.GENERAL) item {
            Column {
                SegHeader("Безопасность")
                SegRow(0, 2) {
                    Sym("lock", size = 24, tint = Eva.Fg2)
                    Label(
                        "Блокировка при открытии",
                        if (lockAvailable) "Отпечаток, лицо или код телефона" else "Недоступна: на телефоне не настроена блокировка экрана",
                    )
                    EvaToggle(state.lockEnabled && lockAvailable, { vm.settings.setLockEnabled(it) }, enabled = lockAvailable)
                }
                SegRow(1, 2) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            EvaField(
                                "Хранить исходные уведомления, дней", retention,
                                { v ->
                                    retention = v.filter { it.isDigit() }.take(4)
                                    retention.toIntOrNull()?.takeIf { it > 0 }?.let { vm.settings.setRawRetentionDays(it) }
                                },
                                Modifier.weight(1f), keyboard = KeyboardType.Number,
                                hint = "Сейчас в базе: $rawCount. Сами операции хранятся бессрочно.",
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            EvaButton("Удалить старые сейчас", { vm.purgeRaw() }, icon = "delete")
                        }
                    }
                }
                Note("У приложения нет доступа в интернет. База зашифрована, ключ хранится в защищённом хранилище телефона, в резервные копии она не попадает.")
            }
        }

        if (tab == SettingsTab.DATA) item {
            Column {
                SegHeader("Данные")
                Column(Modifier.fillMaxWidth().clip(segShape(0, 3)).background(Eva.Surf1).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Выгрузка ленты")
                    Text(
                        "Файл Excel с двумя листами. «Выписка» — операции за срок, как в выписке банка. «Уведомления» — каждое пришедшее уведомление и чем оно стало в приложении. " +
                            "Уведомления хранятся ${state.rawRetentionDays} дней. Место выбираешь сам.",
                        style = EvaType.Xs, color = Eva.Fg3,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((title, days) in EXPORT_PERIODS) EvaChip(title, exportDays == days, { exportDays = days })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        val tag = exportDays?.let { "${it}d" } ?: "all"
                        EvaButton("Только CSV", { activity?.saveCsv("wallet-$tag-$today.csv", exportDays) }, kind = Btn.Text)
                        EvaButton("Сохранить", { activity?.saveWorkbook("wallet-$tag-$today.xlsx", exportDays) }, icon = "download")
                    }
                }
                SegRow(1, 3) {
                    Label("Образцы пушей", "Исходные уведомления для доработки разбора. В файле есть суммы и названия магазинов")
                    EvaButton("Сохранить", { activity?.saveSamples("push-samples-$today.jsonl") }, icon = "download")
                }
                SegRow(2, 3) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Перепарсить уведомления")
                        Text("Нужно после обновления правил разбора. Ручные правки и категории сохранятся.", style = EvaType.Xs, color = Eva.Fg3)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (d in listOf(7, 30, 90)) EvaChip("$d дней", false, { confirmReparse = d })
                            EvaChip("Всё", false, { confirmReparse = 0 })
                        }
                    }
                }
            }
        }

        if (BuildConfig.BETA && tab == SettingsTab.DATA) item {
            Column {
                SegHeader("Отладка", aside = "только в бета-версии")
                SegRow(0, if (state.debugMode) 2 else 1) {
                    Sym("build", size = 24, tint = Eva.Fg2)
                    Label("Режим отладки", "Показывает, какие уведомления пришли и что с ними сделано")
                    EvaToggle(state.debugMode, { vm.settings.setDebugMode(it); if (!it) DebugLog.clear() })
                }
                if (state.debugMode) SegRow(1, 2) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (debugLog.isEmpty()) Text("Пока пусто. Записи появятся с первым уведомлением.", color = Eva.Fg2)
                        for (e in debugLog.take(DEBUG_ROWS)) {
                            Column {
                                Text(DEBUG_TIME.format(Instant.ofEpochMilli(e.at).atZone(ALMATY)), style = EvaType.Xs, color = Eva.Fg3)
                                Text(e.text, style = EvaType.S)
                            }
                        }
                        if (debugLog.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            EvaButton("Очистить", { DebugLog.clear() }, icon = "delete")
                        }
                    }
                }
                Note("Журнал хранится только в памяти и пропадает при перезапуске. Тексты уведомлений в него не попадают.")
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp).clip(Eva.RCard).background(Eva.Surf1).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Проверка ИИ")
                    Text(
                        "${AiSelfTest.cases.size} выдуманных уведомлений с известным ответом: операции разных банков, реклама, коды. " +
                            "Показывает, сколько модель разметила верно. Модель сейчас: ${aiState?.title ?: "проверяю"}.",
                        style = EvaType.Xs, color = Eva.Fg3,
                    )
                    EvaSelect("Модель", state.aiModel, com.badrabbit.smartwallet.ai.AiModel.entries, { it.title }) { m ->
                        vm.settings.setAiModel(m)
                        scope.launch { aiState = vm.ai.state() }
                    }
                    Text(
                        "Выбранная модель работает везде, где приложение спрашивает ИИ. Пробная умная размечает точнее всех, но отвечает вдвое дольше. " +
                            "Если пробной версии на телефоне нет, отвечает обычная умная.",
                        style = EvaType.Xs, color = Eva.Fg3,
                    )
                    if (aiState == AiState.NEEDS_DOWNLOAD) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        EvaButton("Скачать модель", { scope.launch { vm.ai.download(); aiState = vm.ai.state() } }, kind = Btn.Text, icon = "download")
                    }
                    aiProgress?.let { Text("Проверено $it из ${AiSelfTest.cases.size}", color = Eva.Fg2) }
                    if (aiProgress == null) aiReport?.let { Text(it.summary()) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                        if (aiProgress == null && aiReport?.outcomes?.isNotEmpty() == true) {
                            EvaButton("Скачать результаты", { activity?.saveAiTest("ai-test-$today.txt") }, kind = Btn.Text, icon = "download")
                        }
                        EvaButton("Протестировать ИИ", { vm.runAiTest() }, enabled = aiProgress == null && aiState == AiState.READY, icon = "fact_check")
                    }
                }
            }
        }

        item { Note("Версия ${BuildConfig.VERSION_NAME}") }
    }

    editTemplate?.let { t ->
        val raw = RawNotificationEntity(packageName = t.packageName, channelId = null, title = null, text = t.sample, bigText = null, subText = null, postTime = t.createdAt, sbnKey = "template")
        TemplateDialog(vm, raw, existing = t) { editTemplate = null }
    }

    if (pickApp) {
        AppPickerDialog(
            known = sources.map { it.packageName }.toSet(),
            onDismiss = { pickApp = false },
            onPick = { pickApp = false; editSource = SourceConfig(it.packageName, it.label, true); openApp = it.packageName },
        )
    }

    editSource?.let { src ->
        SourceDialog(
            src, isNew = sources.none { it.packageName == src.packageName },
            onDismiss = { editSource = null },
            onSave = { vm.settings.saveSource(it); editSource = null },
            onDelete = { vm.removeSource(src.packageName); editSource = null },
        )
    }

    confirmReparse?.let { days ->
        EvaConfirm(
            "Перепарсить ${if (days == 0) "все уведомления" else "за $days дней"}?",
            "Автоматические операции за этот период будут собраны заново из исходных уведомлений.",
            confirm = "Перепарсить", dismiss = "Отмена",
            onConfirm = {
                val now = System.currentTimeMillis()
                vm.reparse(if (days == 0) 0 else now - days * 24L * 60 * 60 * 1000, now)
                confirmReparse = null
            },
            onDismiss = { confirmReparse = null },
        )
    }
}

private const val DEBUG_ROWS = 50
private val DEBUG_TIME = DateTimeFormatter.ofPattern("HH:mm:ss")

/** Источник: название, вид разбора и необязательный фильтр канала. Удалить можно любой. */
@Composable
private fun SourceDialog(initial: SourceConfig, isNew: Boolean, onDismiss: () -> Unit, onSave: (SourceConfig) -> Unit, onDelete: () -> Unit) {
    var label by remember { mutableStateOf(initial.label) }
    var kind by remember { mutableStateOf(initial.kind) }
    var channel by remember { mutableStateOf(initial.channelPrefix.orEmpty()) }

    EvaDialog(
        if (isNew) "Новый источник" else "Источник",
        onDismiss,
        actions = {
            if (!isNew) EvaButton("Удалить", onDelete, kind = Btn.Text, icon = "delete")
            EvaButton("Отмена", onDismiss, kind = Btn.Text)
            EvaButton("Сохранить", enabled = label.isNotBlank(), kind = Btn.Pri, onClick = {
                onSave(initial.copy(label = label.trim(), kind = kind, channelPrefix = channel.trim().ifEmpty { null }))
            })
        },
    ) {
        Text(initial.packageName, style = EvaType.Xs, color = Eva.Fg3)
        EvaField("Название", label, { label = it })
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Как читать уведомления", style = EvaType.S, color = Eva.Fg2)
            EvaTabs(SourceKind.entries, kind, { it.title }) { kind = it }
            Text(
                when (kind) {
                    SourceKind.BANK -> "Тип операции, сумма и магазин ищутся в тексте по словам: «Покупка», «Перевод», «Возврат»."
                    SourceKind.WALLET -> "Заголовок — магазин, текст начинается с суммы. Так пишет Google Wallet."
                },
                style = EvaType.Xs, color = Eva.Fg3,
            )
        }
        EvaField(
            "Канал уведомлений", channel, { channel = it },
            hint = "Необязательно. Если указать начало имени канала, остальные уведомления этого приложения не сохраняются. Имя канала видно в поиске приложений.",
        )
    }
}

/** Сроки выгрузки ленты: подпись и число дней, null — всё. */
private val EXPORT_PERIODS = listOf("Неделя" to 7, "Месяц" to 30, "3 месяца" to 90, "Всё" to null)
