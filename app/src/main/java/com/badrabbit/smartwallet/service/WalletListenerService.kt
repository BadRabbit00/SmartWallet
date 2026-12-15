package com.badrabbit.smartwallet.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.badrabbit.smartwallet.App
import com.badrabbit.smartwallet.BuildConfig
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

/** Уведомление, увиденное в режиме поиска. Живёт только в памяти. */
data class SeenNotification(val packageName: String, val channelId: String?, val title: String?, val text: String?, val at: Long)

/**
 * Режим «показать всё за 10 минут» (спека §2): помогает найти имя пакета банка.
 * Ничего не пишет на диск — список хранится в памяти процесса и стирается по истечении срока.
 */
object Discovery {
    const val DURATION_MS = 10 * 60 * 1000L
    private const val LIMIT = 200

    private val _until = MutableStateFlow(0L)
    val until: StateFlow<Long> = _until.asStateFlow()
    private val _seen = MutableStateFlow<List<SeenNotification>>(emptyList())
    val seen: StateFlow<List<SeenNotification>> = _seen.asStateFlow()

    fun start(now: Long = System.currentTimeMillis()) {
        _seen.value = emptyList()
        _until.value = now + DURATION_MS
    }

    fun stop() {
        _until.value = 0
        _seen.value = emptyList()
    }

    fun offer(n: SeenNotification) {
        when {
            _until.value == 0L -> return
            n.at > _until.value -> stop()
            else -> _seen.update { (listOf(n) + it).take(LIMIT) }
        }
    }
}

/** Состояние сервиса для индикатора «сервис жив» (спека §10). */
object ListenerStatus {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    internal fun set(v: Boolean) { _connected.value = v }
}

class WalletListenerService : NotificationListenerService() {
    private val app get() = application as App

    /** Пишет в журнал только в бета-сборке и только при включённом режиме отладки. */
    private inline fun debug(text: () -> String) {
        if (BuildConfig.BETA && app.settings.state.value.debugMode) DebugLog.add(text())
    }

    override fun onListenerConnected() {
        ListenerStatus.set(true)
        debug { "Сервис подключён" }
        // Подбираем то, что пришло, пока сервис не работал. Идемпотентность защищает от дублей.
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        active.forEach(::handle)
        app.scope.launch { runCatching { app.repository.purgeOldRaw() } }
    }

    override fun onListenerDisconnected() {
        ListenerStatus.set(false)
        debug { "Сервис отключён системой" }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn?.let(::handle)
    }

    private fun handle(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return
        val n = sbn.notification ?: return
        val extras = n.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

        Discovery.offer(SeenNotification(pkg, n.channelId, title, text, System.currentTimeMillis()))

        // Примеры по каналам: по ним человек потом решает, какие каналы приложения учитывать.
        val summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (!summary && app.settings.noteChannel(pkg, n.channelId)) {
            val body = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: text
            app.scope.launch { runCatching { app.repository.recordSample(pkg, n.channelId.orEmpty(), title, body, sbn.postTime) } }
        }

        // SourceFilter: чужие уведомления (переписки и т.д.) отбрасываются здесь и нигде не хранятся.
        if (app.settings.kindOf(pkg, n.channelId) == null) {
            debug { "$pkg, канал ${n.channelId ?: "не указан"}: нет среди источников, отброшено" }
            return
        }
        // Сводка группы дублирует дочерние уведомления.
        if (summary) {
            debug { "$pkg: сводка группы, пропущено" }
            return
        }

        val raw = RawNotification(
            packageName = pkg,
            channelId = n.channelId,
            title = title,
            text = text,
            bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            postTime = Instant.ofEpochMilli(sbn.postTime),
            sbnKey = sbn.key,
        )
        app.settings.setLastPushAt(System.currentTimeMillis())
        app.scope.launch {
            val stored = runCatching { app.pipeline.ingestWithTx(raw) }
            val result = stored.map { it.first }
            if (result.getOrNull() == IngestOutcome.PARSED || result.getOrNull() == IngestOutcome.MERGED) runCatching { Reminders.check(app) }
            // Новый перевод: спросить, не обязательный ли это платёж.
            if (result.getOrNull() == IngestOutcome.PARSED) stored.getOrNull()?.second?.let { id -> runCatching { Reminders.askPurpose(app, id) } }
            debug {
                val outcome = result.fold(::describe) { "ошибка: ${it.javaClass.simpleName}" }
                "$pkg, канал ${n.channelId ?: "не указан"}: $outcome"
            }
        }
    }

    private fun describe(outcome: IngestOutcome) = when (outcome) {
        IngestOutcome.PARSED -> "записано как операция"
        IngestOutcome.MERGED -> "склеено с уже записанной операцией"
        IngestOutcome.DUPLICATE -> "повтор, пропущено"
        IngestOutcome.IGNORED -> "не про деньги, пропущено"
        IngestOutcome.FAILED -> "не разобрано, лежит в «Неразобранном»"
        IngestOutcome.NOT_WHITELISTED -> "нет среди источников, отброшено"
    }
}
