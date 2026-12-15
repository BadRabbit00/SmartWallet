package com.badrabbit.smartwallet.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Журнал режима отладки (только бета-сборка, включается в настройках).
 * Живёт в памяти процесса и на диск не пишется. Тексты уведомлений сюда не попадают:
 * только имя приложения, канал и то, что с уведомлением сделал конвейер.
 */
object DebugLog {
    data class Entry(val at: Long, val text: String)

    private const val LIMIT = 200

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    fun add(text: String, now: Long = System.currentTimeMillis()) {
        _entries.update { (listOf(Entry(now, text)) + it).take(LIMIT) }
    }

    fun clear() {
        _entries.value = emptyList()
    }
}
