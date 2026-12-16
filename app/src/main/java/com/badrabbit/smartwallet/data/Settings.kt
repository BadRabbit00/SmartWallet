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
    /** Каналы, в которые приложение уже что-то присылало. Пустая строка — канал не указан. */
    val channels: List<String> = emptyList(),
    /** Каналы, которые человек выключил: их уведомления не разбираются. */
    val off: Set<String> = emptySet(),
    /** Каналы, появившиеся уже после «Сохранить»: выключены, пока человек на них не посмотрит. */
    val fresh: Set<String> = emptySet(),
    /** Идёт запись примеров по каналам. Выключается кнопкой «Сохранить». */
    val recording: Boolean = true,
    /** Размечать уведомления этого приложения моделью на телефоне. */
    val ai: Boolean = true,
) {
    fun accepts(channelId: String?): Boolean =
        (channelPrefix.isNullOrEmpty() || channelId?.startsWith(channelPrefix) == true) && channelId.orEmpty() !in off
}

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
        /** Какую модель телефона спрашивать. */
        val aiModel: com.badrabbit.smartwallet.ai.AiModel,
        /** Число месяца, с которого начинается период для лимитов. */
        val monthStartDay: Int,
    )

    /**
     * Белый список: вид источника для включённого пакета (и подходящего канала) либо null.
     * Всё, для чего вернулся null, сервис отбрасывает, не сохраняя.
     */
    fun kindOf(packageName: String, channelId: String?): SourceKind? =
        _sources.value.firstOrNull { it.enabled && it.packageName == packageName }?.takeIf { it.accepts(channelId) }?.kind

    /**
     * Запоминает канал, из которого пришло уведомление. Возвращает true, если его стоит сохранить
     * как пример: идёт запись либо канал появился после «Сохранить» и ждёт решения человека.
     * Такой новый канал сразу выключен: неизвестно, операции в нём или реклама.
     */
    fun noteChannel(packageName: String, channelId: String?): Boolean {
        val s = _sources.value.firstOrNull { it.enabled && it.packageName == packageName } ?: return false
        if (!s.channelPrefix.isNullOrEmpty() && channelId?.startsWith(s.channelPrefix) != true) return false
        val key = channelId.orEmpty()
        if (key in s.channels) return s.recording || key in s.fresh
        saveSource(
            if (s.recording) s.copy(channels = s.channels + key)
            else s.copy(channels = s.channels + key, off = s.off + key, fresh = s.fresh + key),
        )
        return true
    }

    /** Включает или выключает канал. Решение человека снимает с канала пометку «новый». */
    fun setChannelEnabled(packageName: String, channelId: String, enabled: Boolean) {
        source(packageName)?.let { saveSource(it.copy(off = if (enabled) it.off - channelId else it.off + channelId, fresh = it.fresh - channelId)) }
    }

    fun setRecording(packageName: String, recording: Boolean) {
        source(packageName)?.let { saveSource(it.copy(recording = recording)) }
    }

    fun setSourceAi(packageName: String, ai: Boolean) {
        source(packageName)?.let { saveSource(it.copy(ai = ai)) }
    }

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
    fun setAiModel(v: com.badrabbit.smartwallet.ai.AiModel) = update { putString(K_AI_MODEL, v.name) }
    fun aiModel(): com.badrabbit.smartwallet.ai.AiModel = prefs.getString(K_AI_MODEL, null)
        .let { n -> com.badrabbit.smartwallet.ai.AiModel.entries.firstOrNull { it.name == n } } ?: com.badrabbit.smartwallet.ai.AiModel.PREVIEW_FULL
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
        aiModel = aiModel(),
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
                channels = p.getOrNull(5)?.let(::unpack).orEmpty(),
                off = p.getOrNull(6)?.let(::unpack).orEmpty().toSet(),
                fresh = p.getOrNull(7)?.let(::unpack).orEmpty().toSet(),
                recording = p.getOrNull(8) != "0",
                ai = p.getOrNull(9) != "0",
            )
        }
    }

    // Список каналов в одной ячейке: «+» перед каждым, чтобы пустое имя канала не терялось.
    private fun pack(v: Collection<String>) = v.joinToString(SEP) { "+" + it.replace('\t', ' ').replace('\n', ' ').replace(SEP, " ") }
    private fun unpack(v: String) = if (v.isEmpty()) emptyList() else v.split(SEP).map { it.removePrefix("+") }

    private fun saveSources(list: List<SourceConfig>) {
        fun clean(v: String) = v.replace('\t', ' ').replace('\n', ' ')
        prefs.edit {
            putString(K_SOURCES, list.joinToString("\n") {
                listOf(
                    it.packageName, clean(it.label), if (it.enabled) "1" else "0", it.kind.name, clean(it.channelPrefix.orEmpty()),
                    pack(it.channels), pack(it.off), pack(it.fresh), if (it.recording) "1" else "0", if (it.ai) "1" else "0",
                ).joinToString("\t")
            })
        }
        _sources.value = list
    }

    companion object {
        const val DEFAULT_RETENTION_DAYS = 90
        private const val SEP = "\u001f"
        private const val K_SOURCES = "sources"
        private const val K_TRANSFER = "transfer_out_is_spending"
        private const val K_LOCK = "lock_enabled"
        private const val K_RETENTION = "raw_retention_days"
        private const val K_LAST_PUSH = "last_push_at"
        private const val K_BATTERY = "battery_prompt_shown"
        private const val K_DEBUG = "debug_mode"
        private const val K_AI = "ai_markup"
        private const val K_AI_MODEL = "ai_model"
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
