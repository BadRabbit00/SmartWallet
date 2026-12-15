package com.badrabbit.smartwallet.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.badrabbit.smartwallet.domain.ParseStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface RawDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(raw: RawNotificationEntity): Long

    @Query("SELECT * FROM raw_notifications WHERE id = :id")
    suspend fun byId(id: Long): RawNotificationEntity?

    @Query("SELECT * FROM raw_notifications WHERE sbn_key = :key ORDER BY post_time DESC LIMIT 1")
    suspend fun latestByKey(key: String): RawNotificationEntity?

    @Query("UPDATE raw_notifications SET parse_status = :status, parser_version = :version, parse_note = :note WHERE id = :id")
    suspend fun setStatus(id: Long, status: ParseStatus, version: Int, note: String?)

    @Query("UPDATE raw_notifications SET parse_status = :status WHERE id = :id")
    suspend fun setStatus(id: Long, status: ParseStatus)

    @Query("SELECT * FROM raw_notifications WHERE parse_status = 'FAILED' ORDER BY post_time DESC")
    fun observeFailed(): Flow<List<RawNotificationEntity>>

    @Query("SELECT * FROM raw_notifications WHERE post_time BETWEEN :from AND :to ORDER BY post_time ASC, id ASC")
    suspend fun inPeriod(from: Long, to: Long): List<RawNotificationEntity>

    @Query("SELECT * FROM raw_notifications ORDER BY post_time ASC, id ASC")
    suspend fun all(): List<RawNotificationEntity>

    /** Пропущенные разбором уведомления подключённых приложений: из них можно сделать шаблон. */
    @Query("SELECT * FROM raw_notifications WHERE parse_status = 'IGNORED' AND parser_version > 0 ORDER BY post_time DESC LIMIT :limit")
    fun observeIgnored(limit: Int): Flow<List<RawNotificationEntity>>

    @Query("SELECT * FROM raw_notifications WHERE package = :packageName ORDER BY post_time DESC LIMIT :limit")
    suspend fun recentOf(packageName: String, limit: Int): List<RawNotificationEntity>

    @Query("SELECT * FROM raw_notifications WHERE package = :packageName AND parse_status IN ('FAILED', 'IGNORED') ORDER BY post_time ASC, id ASC")
    suspend fun unparsedOf(packageName: String): List<RawNotificationEntity>

    @Query("SELECT COUNT(*) FROM raw_notifications")
    fun observeCount(): Flow<Int>

    /** Неразобранные (FAILED) не удаляем: это потенциально потерянная трата. */
    @Query("DELETE FROM raw_notifications WHERE post_time < :before AND parse_status != 'FAILED'")
    suspend fun deleteOlderThan(before: Long): Int
}

@Dao
interface TransactionDao {
    @Insert
    suspend fun insert(tx: TransactionEntity): Long

    @Update
    suspend fun update(tx: TransactionEntity)

    @Delete
    suspend fun delete(tx: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun byId(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions ORDER BY occurred_at DESC, id DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY occurred_at ASC, id ASC")
    suspend fun all(): List<TransactionEntity>

    /** Кандидаты на склейку: та же сумма и валюта в окне по времени, не ручные. */
    @Query(
        "SELECT * FROM transactions WHERE amount_minor = :amount AND currency = :currency " +
            "AND occurred_at BETWEEN :from AND :to AND is_manual = 0",
    )
    suspend fun dedupCandidates(amount: Long, currency: String, from: Long, to: Long): List<TransactionEntity>

    /** Все операции на эту сумму за период, включая внесённые вручную: для сверки с выпиской. */
    @Query("SELECT * FROM transactions WHERE amount_minor = :amount AND currency = :currency AND occurred_at >= :from AND occurred_at < :to")
    suspend fun byAmountBetween(amount: Long, currency: String, from: Long, to: Long): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE raw_ids LIKE '%,' || :rawId || ',%'")
    suspend fun byRawId(rawId: Long): List<TransactionEntity>

    @Query("UPDATE transactions SET category_id = :categoryId WHERE id = :id")
    suspend fun setCategory(id: Long, categoryId: Long?)

    @Query("UPDATE transactions SET category_id = :categoryId WHERE merchant_key = :merchantKey")
    suspend fun setCategoryForMerchant(merchantKey: String, categoryId: Long): Int

    /** Счёт последней операции по этой карте — чтобы покупку из кошелька отнести к тому же банку. */
    @Query("SELECT account_id FROM transactions WHERE card_mask = :mask AND account_id IS NOT NULL ORDER BY occurred_at DESC LIMIT 1")
    suspend fun accountOfCard(mask: String): Long?

    @Query("SELECT * FROM transactions WHERE account_id IS NULL AND is_manual = 0 ORDER BY occurred_at ASC")
    suspend fun withoutAccount(): List<TransactionEntity>

    @Query("UPDATE transactions SET account_id = NULL WHERE account_id = :accountId")
    suspend fun clearAccount(accountId: Long)

    @Query("UPDATE transactions SET account_id = :accountId WHERE card_mask = :mask AND is_manual = 0")
    suspend fun setAccountForCard(mask: String, accountId: Long)

    @Query("UPDATE transactions SET plan_id = :planId WHERE id = :id")
    suspend fun setPlan(id: Long, planId: Long?)

    @Query("UPDATE transactions SET plan_id = NULL WHERE plan_id = :planId")
    suspend fun clearPlan(planId: Long)

    @Query("UPDATE transactions SET to_account_id = NULL WHERE to_account_id = :accountId")
    suspend fun clearToAccount(accountId: Long)

    @Query("SELECT * FROM transactions WHERE category_id IS NULL AND merchant_key IS NOT NULL")
    suspend fun uncategorized(): List<TransactionEntity>
}

@Dao
interface CategoryDao {
    @Insert
    suspend fun insert(category: CategoryEntity): Long

    @Insert
    suspend fun insertAll(categories: List<CategoryEntity>)

    @Update
    suspend fun update(category: CategoryEntity)

    @Delete
    suspend fun delete(category: CategoryEntity)

    @Query("SELECT * FROM categories ORDER BY id")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY id")
    suspend fun all(): List<CategoryEntity>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int
}

@Dao
interface RuleDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity): Long

    @Delete
    suspend fun delete(rule: MerchantRuleEntity)

    @Query("SELECT * FROM merchant_rules ORDER BY pattern")
    fun observeAll(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules")
    suspend fun all(): List<MerchantRuleEntity>
}

@Dao
interface AccountDao {
    @Insert
    suspend fun insert(account: AccountEntity): Long

    @Update
    suspend fun update(account: AccountEntity)

    @Delete
    suspend fun delete(account: AccountEntity)

    @Query("SELECT * FROM accounts ORDER BY kind, id")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY kind, id")
    suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun byId(id: Long): AccountEntity?
}

@Dao
interface PlanDao {
    @Insert
    suspend fun insert(plan: PlanEntity): Long

    @Update
    suspend fun update(plan: PlanEntity)

    @Delete
    suspend fun delete(plan: PlanEntity)

    @Query("SELECT * FROM plans ORDER BY type, day_of_month, due_day, id")
    fun observeAll(): Flow<List<PlanEntity>>

    @Query("SELECT * FROM plans")
    suspend fun all(): List<PlanEntity>
}

@Dao
interface CardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(card: CardEntity): Long

    @Delete
    suspend fun delete(card: CardEntity)

    @Query("DELETE FROM cards WHERE account_id = :accountId")
    suspend fun deleteForAccount(accountId: Long)

    @Query("SELECT * FROM cards ORDER BY account_id, id")
    fun observeAll(): Flow<List<CardEntity>>

    @Query("SELECT * FROM cards")
    suspend fun all(): List<CardEntity>

    @Query("SELECT * FROM cards WHERE mask = :mask")
    suspend fun byMask(mask: String): CardEntity?
}

@Dao
interface TemplateDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(template: TemplateEntity): Long

    @Delete
    suspend fun delete(template: TemplateEntity)

    @Query("SELECT * FROM templates ORDER BY package, id")
    fun observeAll(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM templates WHERE package = :packageName ORDER BY id")
    suspend fun forPackage(packageName: String): List<TemplateEntity>
}

@Dao
interface ChannelSampleDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(sample: ChannelSampleEntity): Long

    /** Оставляет в канале только [keep] самых свежих примеров. */
    @Query(
        "DELETE FROM channel_samples WHERE package = :packageName AND channel_id = :channelId AND id NOT IN " +
            "(SELECT id FROM channel_samples WHERE package = :packageName AND channel_id = :channelId ORDER BY post_time DESC, id DESC LIMIT :keep)",
    )
    suspend fun trim(packageName: String, channelId: String, keep: Int)

    @Query("DELETE FROM channel_samples WHERE package = :packageName")
    suspend fun deleteFor(packageName: String)

    @Query("SELECT * FROM channel_samples ORDER BY post_time DESC, id DESC")
    fun observeAll(): Flow<List<ChannelSampleEntity>>

    @Query("SELECT * FROM channel_samples ORDER BY post_time DESC, id DESC")
    suspend fun all(): List<ChannelSampleEntity>
}
