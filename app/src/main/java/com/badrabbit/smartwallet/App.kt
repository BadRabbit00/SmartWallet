package com.badrabbit.smartwallet

import android.app.Application
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.Repository
import com.badrabbit.smartwallet.data.Settings
import com.badrabbit.smartwallet.pipeline.Pipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Ручная сборка зависимостей — без DI-фреймворка (спека §3, §12).
 * База открывается лениво: при первом обращении из сервиса или UI.
 */
open class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settings by lazy { Settings(this) }
    val database by lazy { openDatabase() }
    val pipeline by lazy { Pipeline(database, { pkg -> settings.source(pkg)?.label ?: pkg }, settings::kindOf) }
    val receiptReader by lazy { com.badrabbit.smartwallet.receipt.ReceiptReader(this) }
    val shareImport by lazy { com.badrabbit.smartwallet.receipt.ShareImport(receiptReader, pipeline) }
    /** Модель на телефоне. В тестах подменяется. */
    open val ai: com.badrabbit.smartwallet.ai.TextAi by lazy { com.badrabbit.smartwallet.ai.NanoAi(settings::aiModel) }
    val repository by lazy { Repository(database, settings, pipeline) }

    /** В тестах подменяется на базу в памяти: SQLCipher там не загрузить. */
    protected open fun openDatabase(): AppDatabase = AppDatabase.openEncrypted(this)

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            repository.seedDefaults()
            repository.purgeOldRaw()
            runCatching { com.badrabbit.smartwallet.service.Reminders.check(this@App) }
        }
        runCatching { com.badrabbit.smartwallet.service.Reminders.schedule(this) }
    }
}
