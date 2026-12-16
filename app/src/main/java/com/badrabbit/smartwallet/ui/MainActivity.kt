package com.badrabbit.smartwallet.ui

import androidx.compose.ui.draw.blur
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.badrabbit.smartwallet.App
import com.badrabbit.smartwallet.service.ListenerStatus
import kotlinx.coroutines.delay

class MainActivity : FragmentActivity() {
    private val settings get() = (application as App).settings
    private var locked by mutableStateOf(true)
    private var prompting = false
    private val authenticators = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

    // Выбор места для файла уводит приложение в фон, и оно блокируется: экран настроек при этом
    // исчезает. Поэтому ответ системы принимает сама активность, а не экран.
    private val vm get() = ViewModelProvider(this)[WalletViewModel::class.java]
    private val csvSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::exportCsv) }
    private val samplesSaver =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-ndjson")) { it?.let(vm::exportRawSamples) }

    private val aiTestSaver = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { it?.let(vm::exportAiTest) }
    internal fun saveAiTest(name: String) = aiTestSaver.launch(name)
    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.importFiles(it) }
    internal fun pickReceipts() = filePicker.launch(arrayOf("application/pdf", "image/*"))
    internal fun saveCsv(name: String, days: Int?) { vm.exportDays = days; csvSaver.launch(name) }
    private val workbookSaver = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { it?.let(vm::exportWorkbook) }
    internal fun saveWorkbook(name: String, days: Int?) { vm.exportDays = days; workbookSaver.launch(name) }
    internal fun saveSamples(name: String) = samplesSaver.launch(name)

    private fun lockAvailable() =
        BiometricManager.from(this).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Содержимое не попадает в скриншоты и в список недавних приложений (спека §11).
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        locked = settings.state.value.lockEnabled && lockAvailable()

        setContent {
            EvaTheme {
                Box(Modifier.fillMaxSize().evaGround()) {
                    if (locked) LockScreen(::unlock)
                    else WalletApp(lockAvailable = lockAvailable(), onOpenAccess = ::openNotificationAccess, onBattery = ::requestBatteryExemption)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (locked) unlock()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && settings.state.value.lockEnabled && lockAvailable()) locked = true
    }

    private fun unlock() {
        if (prompting) return
        if (!lockAvailable()) { locked = false; return }
        prompting = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { prompting = false; locked = false }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { prompting = false }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Кошелёк")
                .setSubtitle("Подтверди, что это ты")
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }

    private fun openNotificationAccess() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun requestBatteryExemption() {
        settings.setBatteryPromptShown()
        runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }.onFailure { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    internal fun accessGranted() = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
    internal fun batteryExempt() = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Eva.Surf2), contentAlignment = Alignment.Center) { Sym("lock", size = 32, tint = Eva.Fg2) }
        Text("Кошелёк", style = EvaType.H1)
        Text("Заблокировано", color = Eva.Fg3)
        EvaButton("Разблокировать", onUnlock, kind = Btn.Pri, large = true)
    }
}

private enum class Tab(val title: String, val icon: String) {
    HOME("Главная", "home"),
    UNPARSED("Разбор", "fact_check"),
    SUMMARY("Итоги", "bar_chart"),
    CATEGORIES("Категории", "category"),
    SETTINGS("Настройки", "settings"),
}

/** Нижняя навигация: значок в пилюле, текущий пункт — surf-3, счётчик — акцентный значок. */
@Composable
private fun EvaNavBar(current: Tab, pending: Int, onSelect: (Tab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Eva.SurfOver).navigationBarsPadding().padding(horizontal = 4.dp, vertical = 10.dp),
    ) {
        for (t in Tab.entries) {
            val on = t == current
            Column(
                Modifier.weight(1f).clip(Eva.RTile).clickable(remember { MutableInteractionSource() }, null) { onSelect(t) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(contentAlignment = Alignment.TopEnd) {
                    Box(
                        Modifier.size(60.dp, 32.dp).clip(Eva.RPill).background(if (on) Eva.Surf3 else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) { Sym(t.icon, size = 22, tint = if (on) Eva.Fg else Eva.Fg2) }
                    if (t == Tab.UNPARSED && pending > 0) {
                        Text(
                            if (pending > 99) "99+" else "$pending",
                            Modifier.offset(x = 2.dp, y = (-4).dp).defaultMinSize(minWidth = 18.dp).clip(Eva.RPill).background(Eva.Pri).padding(horizontal = 5.dp, vertical = 1.dp),
                            color = Eva.OnPri, style = EvaType.Xs.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), textAlign = TextAlign.Center,
                        )
                    }
                }
                Text(t.title, style = EvaType.Xs.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) Eva.Fg else Eva.Fg2, maxLines = 1)
            }
        }
    }
}

/** Как экран уходит на задний план под меню «плюса»: размытие в dp и доля затемнения. */
internal object AddMenuStyle {
    var blur = 4
    var dim = 0f
}

/**
 * Кнопка «плюс» и её меню. При нажатии плюс поворачивается в крестик, над ним по очереди
 * появляются маленькие круглые кнопки со значком и подписью рядом. Экран под меню
 * размывается, яркость не меняется: подписи читаются, потому что мелкий текст ленты пропадает.
 */
@Composable
private fun AddMenu(open: Boolean, onToggle: () -> Unit, items: List<Triple<String, String, () -> Unit>>) {
    val turn by animateFloatAsState(if (open) 45f else 0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), label = "plus")
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        items.forEachIndexed { i, (icon, label, onClick) ->
            AnimatedVisibility(
                visible = open,
                enter = fadeIn(tween(160, delayMillis = (items.lastIndex - i) * 45)) + scaleIn(tween(200, delayMillis = (items.lastIndex - i) * 45), initialScale = .6f),
                exit = fadeOut(tween(90)) + scaleOut(tween(90), targetScale = .6f),
            ) {
                Row(
                    Modifier.clip(Eva.RPill).clickable(onClick = onClick).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(label, Modifier.padding(start = 14.dp), style = EvaType.LMedium, color = Eva.Fg)
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Eva.Pri), contentAlignment = Alignment.Center) {
                        Sym(icon, size = 20, tint = Eva.OnPri)
                    }
                }
            }
        }
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(Eva.Pri).clickable(onClick = onToggle),
            contentAlignment = Alignment.Center,
        ) { Sym("add", Modifier.rotate(turn), size = 28, tint = Eva.OnPri, description = if (open) "Закрыть" else "Добавить") }
    }
}

@Composable
private fun WalletApp(lockAvailable: Boolean, onOpenAccess: () -> Unit, onBattery: () -> Unit) {
    val vm: WalletViewModel = viewModel()
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var adding by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<com.badrabbit.smartwallet.data.TransactionEntity?>(null) }
    var showFeed by rememberSaveable { mutableStateOf(false) }
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    val categories by vm.categories.collectAsStateWithLifecycle()
    val failed by vm.failedRaws.collectAsStateWithLifecycle()
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val state by vm.settings.state.collectAsStateWithLifecycle()
    val connected by ListenerStatus.connected.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val pending = failed.size + rows.count { it.category == null && it.tx.kind.needsCategory }

    // Состояние сервиса перепроверяем при возврате в приложение и раз в полминуты.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var access by remember { mutableStateOf(activity.accessGranted()) }
    var battery by remember { mutableStateOf(activity.batteryExempt()) }
    LifecycleResumeEffect(Unit) {
        access = activity.accessGranted(); battery = activity.batteryExempt(); now = System.currentTimeMillis()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis(); access = activity.accessGranted()
        }
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.message.value = null }
    }
    val service = ServiceState(access, connected && access, state.lastPushAt, now, battery)

    // «Назад» с любой вкладки ведёт на главную, а не закрывает приложение: закрытие заперло бы его,
    // и пришлось бы заново подтверждать личность.
    androidx.activity.compose.BackHandler(enabled = addMenu || tab != Tab.HOME) { if (addMenu) addMenu = false else tab = Tab.HOME }

    Scaffold(
        containerColor = Color.Transparent,
        contentColor = Eva.Fg,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                // .toast: плашка surf-over с радиусом 20.
                Text(
                    data.visuals.message,
                    Modifier.padding(16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Eva.SurfOver)
                        .border(1.dp, Eva.Edge, RoundedCornerShape(20.dp)).padding(horizontal = 20.dp, vertical = 14.dp),
                    color = Eva.Fg,
                )
            }
        },
        floatingActionButton = {
            if (tab == Tab.HOME) {
                AddMenu(
                    open = addMenu, onToggle = { addMenu = !addMenu },
                    items = listOf(
                        Triple("auto_awesome", "ИИ") { addMenu = false; asking = true },
                        Triple("receipt_long", "Из квитанции") { addMenu = false; activity.pickReceipts() },
                        Triple("edit", "Вручную") { addMenu = false; adding = true },
                    ),
                )
            }
        },
        bottomBar = { EvaNavBar(tab, pending) { tab = it; showFeed = false; addMenu = false } },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).then(if (addMenu && AddMenuStyle.blur > 0) Modifier.blur(AddMenuStyle.blur.dp) else Modifier)) {
            when (tab) {
                Tab.HOME -> if (showFeed) FeedScreen(vm, service, onOpenAccess, onBattery) { showFeed = false }
                else HomeScreen(vm, service, onOpenAccess, onBattery) { showFeed = true }
                Tab.UNPARSED -> UnparsedScreen(vm)
                Tab.SUMMARY -> SummaryScreen(vm)
                Tab.CATEGORIES -> CategoriesScreen(vm)
                Tab.SETTINGS -> SettingsScreen(vm, service, lockAvailable, onOpenAccess, onBattery)
            }
            if (addMenu) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = AddMenuStyle.dim)).clickable { addMenu = false })
        }
    }

    if (adding) {
        TxEditor(initial = null, raw = null, categories = categories, accounts = accounts, onDismiss = { adding = false }) {
            vm.saveTransaction(it); adding = false
        }
    }
    if (asking) AiEntryDialog(vm, onDismiss = { asking = false }) { draft = it; asking = false }
    draft?.let { d ->
        TxEditor(initial = null, raw = null, categories = categories, accounts = accounts, draft = d, onDismiss = { draft = null }) {
            vm.saveTransaction(it); draft = null
        }
    }
}
