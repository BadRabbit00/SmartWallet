package com.badrabbit.smartwallet.receipt

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.badrabbit.smartwallet.App
import com.badrabbit.smartwallet.BuildConfig
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import com.badrabbit.smartwallet.service.DebugLog
import kotlinx.coroutines.launch

/**
 * Пункт «Кошелёк» в системном меню «Поделиться». Принимает квитанцию (PDF или картинку),
 * читает её, записывает операцию и закрывается, показав короткое сообщение о результате.
 * Своего экрана нет: данные приложения здесь не показываются, поэтому и блокировка не нужна.
 */
class ShareReceiptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = sharedUri(intent)
        if (uri == null) {
            done("В «Поделиться» не пришёл файл")
            return
        }
        Toast.makeText(this, "Читаю квитанцию…", Toast.LENGTH_SHORT).show()
        val app = application as App
        lifecycleScope.launch {
            val text = app.receiptReader.read(uri)
            val outcome = text?.let { t -> runCatching { app.pipeline.ingestReceipt(t) }.getOrNull() }
            if (BuildConfig.BETA && app.settings.state.value.debugMode) {
                DebugLog.add("квитанция: " + (outcome?.let(::describe) ?: "файл не прочитан"))
            }
            done(outcome?.let(::describe) ?: "Не удалось прочитать файл квитанции")
        }
    }

    private fun sharedUri(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_SEND) return null
        return IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    private fun describe(outcome: IngestOutcome) = when (outcome) {
        IngestOutcome.PARSED -> "Квитанция добавлена в ленту"
        IngestOutcome.MERGED -> "Эта операция уже была в ленте, квитанция к ней приложена"
        IngestOutcome.DUPLICATE -> "Эта квитанция уже добавлена"
        IngestOutcome.FAILED -> "Квитанцию не удалось разобрать, она лежит в «Разборе»"
        IngestOutcome.IGNORED -> "В квитанции нет завершённой операции"
        IngestOutcome.NOT_WHITELISTED -> "Квитанция не принята"
    }

    private fun done(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }
}
