package com.badrabbit.smartwallet.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.badrabbit.smartwallet.parse.ParserRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Источник уведомлений из белого списка. */
data class SourceConfig(val packageName: String, val label: String, val enabled: Boolean)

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
    )

    /** Белый список: только включённые пакеты. Всё остальное сервис отбрасывает, не сохраняя. */
    fun isWhitelisted(packageName: String): Boolean =
        _sources.value.any { it.enabled && it.packageName == packageName }

    fun setSourceEnabled(packageName: String, enabled: Boolean) =
        saveSources(_sources.value.map { if (it.packageName == packageName) it.copy(enabled = enabled) else it })

    fun addSource(packageName: String, label: String) {
        if (_sources.value.any { it.packageName == packageName }) setSourceEnabled(packageName, true)
        else saveSources(_sources.value + SourceConfig(packageName, label, true))
    }

    fun removeSource(packageName: String) = saveSources(_sources.value.filterNot { it.packageName == packageName })

    fun setTransferOutIsSpending(v: Boolean) = update { putBoolean(K_TRANSFER, v) }
    fun setLockEnabled(v: Boolean) = update { putBoolean(K_LOCK, v) }
    fun setRawRetentionDays(v: Int) = update { putInt(K_RETENTION, v.coerceIn(1, 3650)) }
    fun setLastPushAt(v: Long) = update { putLong(K_LAST_PUSH, v) }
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
    )

    private fun loadSources(): List<SourceConfig> {
        val stored = prefs.getString(K_SOURCES, null) ?: return DEFAULT_SOURCES
        return stored.lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size == 3) SourceConfig(parts[0], parts[1], parts[2] == "1") else null
        }
    }

    private fun saveSources(list: List<SourceConfig>) {
        prefs.edit {
            putString(K_SOURCES, list.joinToString("\n") { "${it.packageName}\t${it.label.replace('\t', ' ')}\t${if (it.enabled) 1 else 0}" })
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

        val DEFAULT_SOURCES = listOf(
            SourceConfig(ParserRegistry.WALLET_PACKAGE, "Google Wallet", true),
            SourceConfig(ParserRegistry.GMS_PACKAGE, "Google Play services (пуши Wallet)", true),
            SourceConfig(ParserRegistry.KASPI_PACKAGE, "Kaspi.kz", true),
        )
    }
}
