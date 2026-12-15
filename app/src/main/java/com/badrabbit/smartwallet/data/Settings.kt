package com.badrabbit.smartwallet.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.badrabbit.smartwallet.domain.SourceKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Источник уведомлений из белого списка: какое приложение слушать и как читать его уведомления.
 * [channelPrefix] — необязательный фильтр канала: уведомления из других каналов этого приложения
 * отбрасываются и не сохраняются (у Google Wallet покупки идут в канале tapandpay.transactions).
 */
data class SourceConfig(
    val packageName: String,
    val label: String,
    val enabled: Boolean,
    val kind: SourceKind = SourceKind.BANK,
    val channelPrefix: String? = null,
)

/** Настройки приложения. Сами данные о тратах здесь не хранятся — только конфигурация. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _sources = MutableStateFlow(loadSources())
    val sources: StateFlow<List<SourceConfig>> = _sources.asStateFlow()

    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<State> = _state.asStateFlow()

    data class State(
        val transferOutIsSpending: Boolean,
        val lockEnabled: Boolean,
        val rawRetentionDays: Int,
        val lastPushAt: Long,
        val batteryPromptShown: Boolean,
        val debugMode: Boolean,
        /** Размечать уведомления моделью на телефоне, когда человек учит приложение новому виду. */
        val aiMarkup: Boolean,
        /** Число месяца, с которого начинается период для лимитов. */
        val monthStartDay: Int,
    )

    /**
     * Белый список: вид источника для включённого пакета (и подходящего канала) либо null.
     * Всё, для чего вернулся null, сервис отбрасывает, не сохраняя.
     */
    fun kindOf(packageName: String, channelId: String?): SourceKind? =
        _sources.value.firstOrNull { it.enabled && it.packageName == packageName }
            ?.takeIf { s -> s.channelPrefix.isNullOrEmpty() || channelId?.startsWith(s.channelPrefix) == true }
            ?.kind

    fun source(packageName: String): SourceConfig? = _sources.value.firstOrNull { it.packageName == packageName }

    /** Добавляет источник или заменяет существующий с тем же пакетом. */
    fun saveSource(config: SourceConfig) {
        val list = _sources.value
        saveSources(if (list.any { it.packageName == config.packageName }) list.map { if (it.packageName == config.packageName) config else it } else list + config)
    }

    fun setSourceEnabled(packageName: String, enabled: Boolean) {
        source(packageName)?.let { saveSource(it.copy(enabled = enabled)) }
    }

    fun removeSource(packageName: String) = saveSources(_sources.value.filterNot { it.packageName == packageName })

    fun setTransferOutIsSpending(v: Boolean) = update { putBoolean(K_TRANSFER, v) }
    fun setLockEnabled(v: Boolean) = update { putBoolean(K_LOCK, v) }
    fun setRawRetentionDays(v: Int) = update { putInt(K_RETENTION, v.coerceIn(1, 3650)) }
    fun setLastPushAt(v: Long) = update { putLong(K_LAST_PUSH, v) }
    fun setMonthStartDay(v: Int) = update { putInt(K_MONTH_START, v.coerceIn(1, 31)) }
    fun setDebugMode(v: Boolean) = update { putBoolean(K_DEBUG, v) }
    fun setAiMarkup(v: Boolean) = update { putBoolean(K_AI, v) }
    fun setBatteryPromptShown() = update { putBoolean(K_BATTERY, true) }

    private fun update(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit { block() }
        _state.value = loadState()
    }

    private fun loadState() = State(
        transferOutIsSpending = prefs.getBoolean(K_TRANSFER, true),
        lockEnabled = prefs.getBoolean(K_LOCK, true),
        rawRetentionDays = prefs.getInt(K_RETENTION, DEFAULT_RETENTION_DAYS),
        lastPushAt = prefs.getLong(K_LAST_PUSH, 0),
        batteryPromptShown = prefs.getBoolean(K_BATTERY, false),
        debugMode = prefs.getBoolean(K_DEBUG, false),
        aiMarkup = prefs.getBoolean(K_AI, false),
        monthStartDay = prefs.getInt(K_MONTH_START, 1),
    )

    private fun loadSources(): List<SourceConfig> {
        val stored = prefs.getString(K_SOURCES, null) ?: return STARTER_SOURCES
        return stored.lines().mapNotNull { line ->
            val p = line.split('\t')
            if (p.size < 3) return@mapNotNull null
            SourceConfig(
                p[0], p[1], p[2] == "1",
                kind = p.getOrNull(3)?.let { k -> SourceKind.entries.firstOrNull { it.name == k } } ?: SourceKind.BANK,
                channelPrefix = p.getOrNull(4)?.ifEmpty { null },
            )
        }
    }

    private fun saveSources(list: List<SourceConfig>) {
        fun clean(v: String) = v.replace('\t', ' ').replace('\n', ' ')
        prefs.edit {
            putString(K_SOURCES, list.joinToString("\n") {
                listOf(it.packageName, clean(it.label), if (it.enabled) "1" else "0", it.kind.name, clean(it.channelPrefix.orEmpty())).joinToString("\t")
            })
        }
        _sources.value = list
    }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 90
        private const val K_SOURCES = "sources"
        private const val K_TRANSFER = "transfer_out_is_spending"
        private const val K_LOCK = "lock_enabled"
        private const val K_RETENTION = "raw_retention_days"
        private const val K_LAST_PUSH = "last_push_at"
        private const val K_BATTERY = "battery_prompt_shown"
        private const val K_DEBUG = "debug_mode"
        private const val K_AI = "ai_markup"
        private const val K_MONTH_START = "month_start_day"

        /**
         * Стартовый набор при первой установке. Это обычные записи списка: их можно менять и удалять,
         * больше нигде в коде эти пакеты не упоминаются.
         */
        val STARTER_SOURCES = listOf(
            SourceConfig("com.google.android.apps.walletnfcrel", "Google Wallet", true, SourceKind.WALLET, "tapandpay.transactions"),
            SourceConfig("com.google.android.gms", "Google Play services (старые пуши Wallet)", true, SourceKind.WALLET, "tapandpay.transactions"),
            SourceConfig("kz.kaspi.mobile", "Kaspi.kz", true, SourceKind.BANK),
        )
    }
}
