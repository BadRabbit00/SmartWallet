package com.badrabbit.smartwallet.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.badrabbit.smartwallet.App
import com.badrabbit.smartwallet.R
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.MoneyState
import com.badrabbit.smartwallet.ui.MainActivity
import com.badrabbit.smartwallet.ui.discrepancyText
import com.badrabbit.smartwallet.ui.money
import com.badrabbit.smartwallet.ui.shortDate
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Что приложение хочет сказать: [key] не даёт повторять одно и то же. */
data class Reminder(val key: String, val title: String, val text: String)

/**
 * Напоминания: расхождение с банком и обязательные платежи, до срока которых три дня и меньше.
 * Проверка идёт после каждого пойманного уведомления, при запуске и раз в день по будильнику.
 */
object Reminders {
    const val DAYS_BEFORE = 3L
    private const val CHANNEL = "reminders"
    private const val PREFS = "reminders"

    /** Список напоминаний на сегодня — чистая функция, проверяется тестами. */
    fun due(state: MoneyState, today: LocalDate): List<Reminder> = buildList {
        for (a in state.accounts) if (a.discrepancyMinor != 0L) {
            add(Reminder("d:${a.account.id}:${a.bankSaidAt}", "Расхождение с банком", discrepancyText(a.account.name, a.discrepancyMinor)))
        }
        for (p in state.mandatory) {
            val date = p.date ?: continue
            val days = ChronoUnit.DAYS.between(today, date)
            if (!p.open || days > DAYS_BEFORE) continue
            val whenText = when {
                days < 0 -> "срок был ${shortDate(date)}"
                days == 0L -> "сегодня"
                else -> "через $days дн, ${shortDate(date)}"
            }
            add(Reminder("p:${p.plan.id}:${date.toEpochDay()}:$today", "Обязательный платёж: ${p.plan.name}", "${money(p.leftMinor, "KZT")} — $whenText"))
        }
    }

    fun allowed(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Посчитать и показать то, чего ещё не показывали. */
    suspend fun check(app: App) {
        if (!allowed(app)) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now(ALMATY)
        val list = due(app.repository.moneyNow(today), today)
        val shown = prefs.getStringSet("shown", emptySet()).orEmpty()
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        for (r in list) if (r.key !in shown) {
            manager.notify(
                r.key.hashCode(),
                NotificationCompat.Builder(app, CHANNEL)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(r.title).setContentText(r.text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(r.text))
                    // На экране блокировки суммы не показываются.
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(open).setAutoCancel(true)
                    .build(),
            )
        }
        // Помним только то, что актуально сейчас: список не растёт.
        prefs.edit { putStringSet("shown", list.map { it.key }.toSet()) }
    }

    /**
     * После исходящего перевода спрашиваем, не обязательный ли это платёж. Кнопка «Да» открывает
     * окно со списком платежей, «Нет» убирает вопрос. Не спрашиваем, если всё обязательное уже оплачено.
     */
    suspend fun askPurpose(app: App, txId: Long) {
        if (!allowed(app)) return
        val tx = app.repository.transaction(txId) ?: return
        if (tx.kind != com.badrabbit.smartwallet.domain.TxKind.TRANSFER_OUT || tx.planId != null) return
        if (app.repository.moneyNow().mandatory.none { it.open }) return
        val id = com.badrabbit.smartwallet.ui.PurposeActivity.notificationId(txId)
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Напоминания", NotificationManager.IMPORTANCE_DEFAULT))
        val pick = PendingIntent.getActivity(
            app, id,
            Intent(app, com.badrabbit.smartwallet.ui.PurposeActivity::class.java)
                .putExtra(com.badrabbit.smartwallet.ui.PurposeActivity.EXTRA_TX, txId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val no = PendingIntent.getBroadcast(
            app, id, Intent(app, ReminderReceiver::class.java).setAction(ReminderReceiver.DISMISS).putExtra(ReminderReceiver.EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = "${money(tx.amountMinor, tx.currency)} — ${tx.merchantRaw ?: "перевод"}"
        manager.notify(
            id,
            NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Это обязательный платёж?").setContentText(text)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(pick).setAutoCancel(true)
                .addAction(0, "Да", pick).addAction(0, "Нет", no)
                .build(),
        )
    }

    /** Ежедневная проверка. Будильник неточный: системе решать, когда именно разбудить. */
    fun schedule(context: Context) {
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        context.getSystemService(AlarmManager::class.java)
            .setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + AlarmManager.INTERVAL_HALF_DAY, AlarmManager.INTERVAL_DAY, intent)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    companion object {
        const val DISMISS = "com.badrabbit.smartwallet.DISMISS"
        const val EXTRA_ID = "id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == DISMISS) {
            context.getSystemService(NotificationManager::class.java).cancel(intent.getIntExtra(EXTRA_ID, 0))
            return
        }
        val app = context.applicationContext as? App ?: return
        val pending = goAsync()
        app.scope.launch {
            runCatching { Reminders.check(app) }
            pending.finish()
        }
    }
}
