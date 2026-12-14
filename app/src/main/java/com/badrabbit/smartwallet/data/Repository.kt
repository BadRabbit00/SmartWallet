package com.badrabbit.smartwallet.data

import androidx.room.withTransaction
import com.badrabbit.smartwallet.domain.MatchType
import com.badrabbit.smartwallet.domain.MerchantNormalizer
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.Source
import com.badrabbit.smartwallet.pipeline.Categorizer
import com.badrabbit.smartwallet.pipeline.Export
import com.badrabbit.smartwallet.pipeline.Pipeline
import com.badrabbit.smartwallet.pipeline.TxRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.io.Writer

/** Все операции с данными для UI. Агент из «задела на потом» сможет читать transactions отсюда же. */
class Repository(private val db: AppDatabase, val settings: Settings, val pipeline: Pipeline) {
    private val txDao = db.transactionDao()
    private val rawDao = db.rawDao()
    private val categoryDao = db.categoryDao()
    private val ruleDao = db.ruleDao()

    val categories: Flow<List<CategoryEntity>> = categoryDao.observeAll()
    val rules: Flow<List<MerchantRuleEntity>> = ruleDao.observeAll()
    val failedRaws: Flow<List<RawNotificationEntity>> = rawDao.observeFailed()
    val rawCount: Flow<Int> = rawDao.observeCount()

    val transactions: Flow<List<TxRow>> = combine(txDao.observeAll(), categories) { txs, cats ->
        val byId = cats.associateBy { it.id }
        txs.map { TxRow(it, it.categoryId?.let(byId::get)) }
    }

    suspend fun seedDefaults() {
        db.withTransaction { if (categoryDao.count() == 0) categoryDao.insertAll(DEFAULT_CATEGORIES) }
    }

    /** Сохранить транзакцию, введённую или исправленную руками. [resolvesRawId] — «неразобранный» пуш, который она закрывает. */
    suspend fun saveTransaction(tx: TransactionEntity, resolvesRawId: Long? = null): Long = db.withTransaction {
        val normalized = tx.copy(
            merchantRaw = tx.merchantRaw?.trim()?.ifEmpty { null },
            merchantKey = MerchantNormalizer.key(tx.merchantRaw),
            note = tx.note?.trim()?.ifEmpty { null },
        )
        val withCategory = normalized.copy(
            categoryId = normalized.categoryId ?: Categorizer.categorize(normalized.merchantKey, ruleDao.all()),
        )
        if (tx.id == 0L) {
            val isManual = resolvesRawId == null
            val id = txDao.insert(
                withCategory.copy(
                    isManual = isManual,
                    userEdited = true,
                    source = if (isManual) Source.MANUAL.name else withCategory.source,
                    mergedSources = listOf(if (isManual) Source.MANUAL.name else withCategory.source),
                    rawIds = listOfNotNull(resolvesRawId),
                ),
            )
            resolvesRawId?.let { rawDao.setStatus(it, ParseStatus.RESOLVED) }
            id
        } else {
            txDao.update(withCategory.copy(userEdited = true))
            tx.id
        }
    }

    suspend fun deleteTransaction(tx: TransactionEntity) = txDao.delete(tx)

    suspend fun setCategory(txId: Long, categoryId: Long?) = txDao.setCategory(txId, categoryId)

    /** «Запомнить для всех покупок в X»: точное правило по merchant_key. */
    suspend fun rememberMerchant(merchantKey: String, categoryId: Long) {
        ruleDao.upsert(MerchantRuleEntity(pattern = merchantKey, matchType = MatchType.EXACT, categoryId = categoryId))
    }

    /** Применить категорию ко всем прошлым покупкам в этом магазине. Возвращает число затронутых. */
    suspend fun applyToPast(merchantKey: String, categoryId: Long): Int = txDao.setCategoryForMerchant(merchantKey, categoryId)

    /** Прогнать правила по всем транзакциям без категории. */
    suspend fun applyRulesToUncategorized(): Int = db.withTransaction {
        val rules = ruleDao.all()
        var n = 0
        for (tx in txDao.uncategorized()) {
            val categoryId = Categorizer.categorize(tx.merchantKey, rules) ?: continue
            txDao.setCategory(tx.id, categoryId)
            n++
        }
        n
    }

    suspend fun saveCategory(c: CategoryEntity) { if (c.id == 0L) categoryDao.insert(c) else categoryDao.update(c) }
    suspend fun deleteCategory(c: CategoryEntity) = categoryDao.delete(c)
    suspend fun saveRule(r: MerchantRuleEntity) { ruleDao.upsert(r) }
    suspend fun deleteRule(r: MerchantRuleEntity) = ruleDao.delete(r)

    suspend fun dismissRaw(rawId: Long) = rawDao.setStatus(rawId, ParseStatus.DISMISSED)

    suspend fun reparse(from: Long, to: Long): Int = pipeline.reparse(from, to)

    /** Политика хранения сырых пушей (спека §11): по умолчанию 90 дней. */
    suspend fun purgeOldRaw(now: Long = System.currentTimeMillis()): Int =
        rawDao.deleteOlderThan(now - settings.state.value.rawRetentionDays * 24L * 60 * 60 * 1000)

    suspend fun exportCsv(out: Writer) {
        val cats = categoryDao.all().associateBy { it.id }
        Export.writeTransactionsCsv(txDao.all().map { TxRow(it, it.categoryId?.let(cats::get)) }, out)
    }

    suspend fun exportRawSamples(out: Writer) = Export.writeRawSamples(rawDao.all(), out)
}
