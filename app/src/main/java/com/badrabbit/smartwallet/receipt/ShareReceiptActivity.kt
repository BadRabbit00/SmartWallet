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
import com.badrabbit.smartwallet.service.DebugLog
import kotlinx.coroutines.launch

/**
 * Пункт «Кошелёк» в системном меню «Поделиться». Принимает квитанции и выписки (PDF или картинки,
 * один файл или несколько), записывает операции и закрывается, показав сообщение о результате.
 * Своего экрана нет: данные приложения здесь не показываются, поэтому и блокировка не нужна.
 */
class ShareReceiptActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = sharedUris(intent)
        if (uris.isEmpty()) {
            done("В «Поделиться» не пришёл файл")
            return
        }
        Toast.makeText(this, if (uris.size == 1) "Читаю файл…" else "Читаю файлы: ${uris.size}…", Toast.LENGTH_SHORT).show()
        val app = application as App
        lifecycleScope.launch {
            val results = uris.map { app.shareImport.import(it) }
            if (BuildConfig.BETA && app.settings.state.value.debugMode) {
                results.forEach { DebugLog.add("из «Поделиться»: " + describe(it)) }
            }
            done(describe(results))
        }
    }

    private fun sharedUris(intent: Intent?): List<Uri> {
        val fromExtra = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> return emptyList()
        }
        if (fromExtra.isNotEmpty()) return fromExtra.take(MAX_FILES)
        val clip = intent.clipData ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.take(MAX_FILES)
    }

    private fun done(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private companion object {
        const val MAX_FILES = 50
    }
}
