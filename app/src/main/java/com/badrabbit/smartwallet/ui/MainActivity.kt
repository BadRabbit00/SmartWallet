package com.badrabbit.smartwallet.ui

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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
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
                // Surface здесь нет (фон рисуем сами), поэтому цвет текста по умолчанию задаём явно.
                CompositionLocalProvider(LocalContentColor provides Eva.Fg) {
                    Box(Modifier.fillMaxSize().evaGround()) {
                        if (locked) LockScreen(::unlock)
                        else WalletApp(lockAvailable = lockAvailable(), onOpenAccess = ::openNotificationAccess, onBattery = ::requestBatteryExemption)
                    }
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
        Text("Кошелёк", style = MaterialTheme.typography.headlineMedium)
        Text("Заблокировано", color = Eva.Fg3)
        Button(onClick = onUnlock) { Text("Разблокировать") }
    }
}

private enum class Tab(val title: String, val icon: ImageVector) {
    FEED("Лента", EvaIcons.Home),
    UNPARSED("Разбор", EvaIcons.Task),
    SUMMARY("Итоги", EvaIcons.Chart),
    CATEGORIES("Категории", EvaIcons.Filter),
    SETTINGS("Настройки", EvaIcons.Settings),
}

@Composable
private fun WalletApp(lockAvailable: Boolean, onOpenAccess: () -> Unit, onBattery: () -> Unit) {
    val vm: WalletViewModel = viewModel()
    val activity = androidx.activity.compose.LocalActivity.current as MainActivity
    var tab by rememberSaveable { mutableStateOf(Tab.FEED) }
    var adding by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    val categories by vm.categories.collectAsStateWithLifecycle()
    val failed by vm.failedRaws.collectAsStateWithLifecycle()
    val rows by vm.transactions.collectAsStateWithLifecycle()
    val state by vm.settings.state.collectAsStateWithLifecycle()
    val connected by ListenerStatus.connected.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val pending = failed.size + rows.count { it.category == null }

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

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (tab == Tab.FEED) FloatingActionButton(onClick = { adding = true }, containerColor = Eva.Pri, contentColor = Eva.OnPri) {
                Icon(EvaIcons.Plus, "Добавить трату")
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Eva.SurfOver) {
                for (t in Tab.entries) {
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = {
                            if (t == Tab.UNPARSED && pending > 0) {
                                BadgedBox(badge = { Badge(containerColor = Eva.WarnFill, contentColor = Color(0xFF1F1F1F)) { Text(if (pending > 99) "99+" else "$pending") } }) {
                                    Icon(t.icon, null, Modifier.size(22.dp))
                                }
                            } else Icon(t.icon, null, Modifier.size(22.dp))
                        },
                        label = { Text(t.title, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Eva.OnPri, selectedTextColor = Eva.Fg, indicatorColor = Eva.Pri,
                            unselectedIconColor = Eva.Fg2, unselectedTextColor = Eva.Fg3,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                Tab.FEED -> FeedScreen(vm, service, onOpenAccess, onBattery)
                Tab.UNPARSED -> UnparsedScreen(vm)
                Tab.SUMMARY -> SummaryScreen(vm)
                Tab.CATEGORIES -> CategoriesScreen(vm)
                Tab.SETTINGS -> SettingsScreen(vm, service, lockAvailable, onOpenAccess, onBattery)
            }
        }
    }

    if (adding) {
        TxEditor(initial = null, raw = null, categories = categories, onDismiss = { adding = false }) {
            vm.saveTransaction(it); adding = false
        }
    }
}
