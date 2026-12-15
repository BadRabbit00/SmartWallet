package com.badrabbit.smartwallet.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [RawNotificationEntity::class, TransactionEntity::class, MerchantRuleEntity::class, CategoryEntity::class],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun rawDao(): RawDao
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun ruleDao(): RuleDao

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
