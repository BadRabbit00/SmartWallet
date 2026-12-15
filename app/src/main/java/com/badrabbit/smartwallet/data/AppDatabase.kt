package com.badrabbit.smartwallet.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        RawNotificationEntity::class, TransactionEntity::class, MerchantRuleEntity::class, CategoryEntity::class,
        AccountEntity::class, PlanEntity::class, CardEntity::class, TemplateEntity::class, ChannelSampleEntity::class,
    ],
    version = 6,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun rawDao(): RawDao
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun ruleDao(): RuleDao
    abstract fun accountDao(): AccountDao
    abstract fun planDao(): PlanDao
    abstract fun cardDao(): CardDao
    abstract fun templateDao(): TemplateDao
    abstract fun channelSampleDao(): ChannelSampleDao

    companion object {
        const val NAME = "smartwallet.db"

        /** Версия 2: лимит и признак «обязательная» у категории. */
        val MIGRATIONS = arrayOf<androidx.room.migration.Migration>(
            object : androidx.room.migration.Migration(1, 2) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE categories ADD COLUMN limit_minor INTEGER")
                    db.execSQL("ALTER TABLE categories ADD COLUMN mandatory INTEGER NOT NULL DEFAULT 0")
                }
            },
            // Версия 3: счета, планы (обязательные платежи, зарплаты, ожидаемое) и привязка операции к счёту.
            object : androidx.room.migration.Migration(2, 3) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `accounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `kind` TEXT NOT NULL, `package` TEXT, `product` TEXT, `opening_minor` INTEGER, `opening_at` INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `plans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `type` TEXT NOT NULL, `name` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `day_of_month` INTEGER, `due_day` INTEGER, `merchant_key` TEXT, `account_id` INTEGER, `done_day` INTEGER)")
                    db.execSQL("ALTER TABLE transactions ADD COLUMN account_id INTEGER")
                    db.execSQL("ALTER TABLE transactions ADD COLUMN to_account_id INTEGER")
                    db.execSQL("ALTER TABLE transactions ADD COLUMN available_minor INTEGER")
                }
            },
            // Версия 4: карты, номер счёта, оплата обязательного платежа частями и платежи с меняющейся суммой.
            object : androidx.room.migration.Migration(3, 4) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE accounts ADD COLUMN iban TEXT")
                    db.execSQL("ALTER TABLE transactions ADD COLUMN plan_id INTEGER")
                    db.execSQL("ALTER TABLE plans ADD COLUMN variable INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE plans ADD COLUMN max_minor INTEGER")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `cards` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account_id` INTEGER NOT NULL, `name` TEXT NOT NULL, `mask` TEXT NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_cards_account_id` ON `cards` (`account_id`)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_cards_mask` ON `cards` (`mask`)")
                }
            },
            // Версия 5: шаблоны разбора уведомлений, собранные по образцу.
            object : androidx.room.migration.Migration(4, 5) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `templates` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `package` TEXT NOT NULL, `kind` TEXT NOT NULL, `sample` TEXT NOT NULL, `marks` TEXT NOT NULL, `created_at` INTEGER NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_templates_package` ON `templates` (`package`)")
                }
            },
            // Версия 6: значки счетов и платежей, примеры уведомлений по каналам.
            object : androidx.room.migration.Migration(5, 6) {
                override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE accounts ADD COLUMN icon TEXT")
                    db.execSQL("ALTER TABLE plans ADD COLUMN icon TEXT")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `channel_samples` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `package` TEXT NOT NULL, `channel_id` TEXT NOT NULL, `title` TEXT, `text` TEXT, `post_time` INTEGER NOT NULL)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_channel_samples_package_channel_id_post_time` ON `channel_samples` (`package`, `channel_id`, `post_time`)")
                }
            },
        )

        /** Шифрованная база: SQLCipher, ключ лежит в Android Keystore (спека §11). */
        fun openEncrypted(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(DbKey.getOrCreate(context))
            return Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .openHelperFactory(factory)
                .addMigrations(*MIGRATIONS)
                .build()
        }
    }
}

/** Стартовый набор категорий (спека §8). */
val DEFAULT_CATEGORIES = listOf(
    CategoryEntity(name = "Продукты", icon = "shopping_cart", color = 3),
    CategoryEntity(name = "Кафе и рестораны", icon = "restaurant", color = 5),
    CategoryEntity(name = "Такси и транспорт", icon = "local_taxi", color = 7),
    CategoryEntity(name = "Подписки", icon = "autorenew", color = 2),
    CategoryEntity(name = "Связь", icon = "smartphone", color = 4),
    CategoryEntity(name = "Здоровье", icon = "medication", color = 6),
    CategoryEntity(name = "Одежда", icon = "checkroom", color = 1),
    CategoryEntity(name = "Дом", icon = "home", color = 5),
    CategoryEntity(name = "Развлечения", icon = "movie", color = 2),
    CategoryEntity(name = "Переводы", icon = "sync_alt", color = 0),
    CategoryEntity(name = "Прочее", icon = "inventory_2", color = 0),
)
