package com.badrabbit.smartwallet.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.badrabbit.smartwallet.App
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.pipeline.TxRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class WalletViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as App).repository
    val settings = repo.settings

    private fun <T> kotlinx.coroutines.flow.Flow<T>.state(initial: T): StateFlow<T> =
        flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Eagerly, initial)

    val transactions = repo.transactions.state(emptyList())
    val categories = repo.categories.state(emptyList())
    val rules = repo.rules.state(emptyList())
    val failedRaws = repo.failedRaws.state(emptyList())
    val rawCount = repo.rawCount.state(0)
    val ignoredRaws = repo.ignoredRaws.state(emptyList())
    val templates = repo.templates.state(emptyList())
    val ai = (app as App).ai
    val channelSamples = repo.channelSamples.state(emptyList())
    fun removeSource(packageName: String) = io { repo.removeSource(packageName); null }

    fun saveTemplate(t: com.badrabbit.smartwallet.data.TemplateEntity) = io {
        val n = repo.saveTemplate(t)
        if (n > 0) "Шаблон сохранён, разобрано уведомлений: $n" else "Шаблон сохранён"
    }
    fun deleteTemplate(t: com.badrabbit.smartwallet.data.TemplateEntity) = io("Шаблон удалён") { repo.deleteTemplate(t); null }
    suspend fun recentRaws(packageName: String) = kotlinx.coroutines.withContext(Dispatchers.IO) { repo.recentRaws(packageName) }
    val accounts = repo.accounts.state(emptyList())
    val cards = repo.cards.state(emptyList())
    fun saveCard(c: com.badrabbit.smartwallet.data.CardEntity) = io { repo.saveCard(c); null }
    fun deleteCard(c: com.badrabbit.smartwallet.data.CardEntity) = io { repo.deleteCard(c); null }
    val money = repo.money.state(com.badrabbit.smartwallet.pipeline.MoneyState())

    /** Короткое сообщение для показа внизу экрана. */
    val message = MutableStateFlow<String?>(null)

    private fun io(done: String? = null, block: suspend () -> String?) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { block() }
                .onSuccess { message.value = it ?: done ?: message.value }
                .onFailure { message.value = "Не получилось: ${it.message ?: it.javaClass.simpleName}" }
        }
    }

    fun saveTransaction(tx: TransactionEntity, resolvesRawId: Long? = null) = io { repo.saveTransaction(tx, resolvesRawId); null }
    fun deleteTransaction(tx: TransactionEntity) = io("Удалено") { repo.deleteTransaction(tx); null }
    fun setCategory(txId: Long, categoryId: Long?) = io { repo.setCategory(txId, categoryId); null }

    /** «Запомнить для всех покупок в X» и, по желанию, применить к прошлым. */
    fun rememberMerchant(merchantKey: String, categoryId: Long, applyToPast: Boolean) = io {
        repo.rememberMerchant(merchantKey, categoryId)
        if (applyToPast) "Правило сохранено, обновлено покупок: ${repo.applyToPast(merchantKey, categoryId)}" else "Правило сохранено"
    }

    fun saveAccount(a: com.badrabbit.smartwallet.data.AccountEntity, balanceMinor: Long?) = io { repo.saveAccount(a, balanceMinor); null }
    fun deleteAccount(a: com.badrabbit.smartwallet.data.AccountEntity) = io("Счёт удалён") { repo.deleteAccount(a); null }
    fun acceptBankBalance(accountId: Long) = io("Остаток банка принят") { repo.acceptBankBalance(accountId); null }
    fun savePlan(p: com.badrabbit.smartwallet.data.PlanEntity) = io { repo.savePlan(p); null }
    fun deletePlan(p: com.badrabbit.smartwallet.data.PlanEntity) = io { repo.deletePlan(p); null }
    fun markPlanDone(p: com.badrabbit.smartwallet.data.PlanEntity, toAccountId: Long?) = io { repo.markPlanDone(p, toAccountId); null }

    /** Из операции в ленте: «это зарплата» или «это обязательный платёж» — каждый месяц в то же число. */
    fun planFromTx(tx: TransactionEntity, type: com.badrabbit.smartwallet.domain.PlanType) = io(
        if (type.isIncome) "Зарплата добавлена в ожидаемые деньги" else "Добавлено в обязательные платежи",
    ) {
        repo.planFromTx(tx, type)
        null
    }

    fun setPurpose(txId: Long, planId: Long?) = io { repo.setPurpose(txId, planId); null }

    fun saveCategory(c: CategoryEntity) = io { repo.saveCategory(c); null }
    fun deleteCategory(c: CategoryEntity) = io("Категория удалена") { repo.deleteCategory(c); null }
    fun saveRule(r: MerchantRuleEntity) = io { repo.saveRule(r); null }
    fun deleteRule(r: MerchantRuleEntity) = io { repo.deleteRule(r); null }
    fun applyRules() = io { "Категория назначена: ${repo.applyRulesToUncategorized()}" }
    fun dismissRaw(rawId: Long) = io { repo.dismissRaw(rawId); null }
    fun reparse(from: Long, to: Long) = io { "Перепарсено уведомлений: ${repo.reparse(from, to)}" }
    fun purgeRaw() = io { "Удалено старых уведомлений: ${repo.purgeOldRaw()}" }

    /** За сколько дней выгружать ленту; null — всю. Живёт здесь, потому что экран настроек пропадает, пока выбирается место для файла. */
    var exportDays: Int? = null
    fun exportCsv(uri: Uri) = export(uri, "Экспорт готов") { repo.exportCsv(it, exportDays) }
    fun exportWorkbook(uri: Uri) = io("Выгрузка готова") {
        val stream = getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: error("файл недоступен")
        stream.use { repo.exportWorkbook(it, exportDays) }
        null
    }
    fun exportRawSamples(uri: Uri) = export(uri, "Образцы сохранены") { repo.exportRawSamples(it) }

    /** Проверка модели: сколько случаев пройдено и итог. Отдельной задачей, чтобы пережить блокировку экрана. */
    val aiTestProgress = MutableStateFlow<Int?>(null)
    val aiTestReport = MutableStateFlow<com.badrabbit.smartwallet.ai.AiSelfTest.Report?>(null)

    fun runAiTest() {
        if (aiTestProgress.value != null) return
        aiTestProgress.value = 0
        viewModelScope.launch(Dispatchers.IO) {
            val test = com.badrabbit.smartwallet.ai.AiSelfTest
            val state = ai.state()
            val done = ArrayList<com.badrabbit.smartwallet.ai.AiSelfTest.Outcome>()
            if (state == com.badrabbit.smartwallet.ai.AiState.READY) {
                for (c in test.cases) {
                    done += test.run(ai, c)
                    aiTestProgress.value = done.size
                }
            }
            val model = listOfNotNull(settings.aiModel().title, runCatching { ai.describe() }.getOrNull()).joinToString(", ")
            aiTestReport.value = com.badrabbit.smartwallet.ai.AiSelfTest.Report(state, done, test.cases.size, model)
            aiTestProgress.value = null
        }
    }

    fun exportAiTest(uri: Uri) = export(uri, "Результаты сохранены") { out -> aiTestReport.value?.write(out) }

    /** Квитанции и выписки, выбранные из файлов: тот же путь, что и через «Поделиться». */
    fun importFiles(uris: List<Uri>) = io {
        val app = getApplication<Application>() as App
        com.badrabbit.smartwallet.receipt.describe(uris.take(20).map { app.shareImport.import(it) })
    }

    /** Черновик операции из фразы. Ничего не сохраняет. */
    suspend fun draftFromText(text: String): TransactionEntity? = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val accounts = accounts.value
        val categories = categories.value
        val answer = if (ai.state() == com.badrabbit.smartwallet.ai.AiState.READY) {
            ai.ask(com.badrabbit.smartwallet.parse.AiEntry.prompt(text, accounts, categories))
        } else null
        com.badrabbit.smartwallet.parse.AiEntry.draft(text, answer, accounts, categories, System.currentTimeMillis())
    }

    private fun export(uri: Uri, done: String, write: suspend (java.io.Writer) -> Unit) = io(done) {
        val stream = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
            ?: error("файл недоступен")
        stream.bufferedWriter(Charsets.UTF_8).use { write(it) }
        null
    }

    /** Категория транзакции по id — для диалогов. */
    fun rowOf(txId: Long): TxRow? = transactions.value.firstOrNull { it.tx.id == txId }
}
