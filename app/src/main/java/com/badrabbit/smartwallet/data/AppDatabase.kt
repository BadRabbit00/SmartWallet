package com.badrabbit.smartwallet.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [RawNotificationEntity::class, TransactionEntity::class, MerchantRuleEntity::class, CategoryEntity::class],
    version = 1,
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

        /** Шифрованная база: SQLCipher, ключ лежит в Android Keystore (спека §11). */
        fun openEncrypted(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(DbKey.getOrCreate(context))
            return Room.databaseBuilder(context, AppDatabase::class.java, NAME)
                .openHelperFactory(factory)
                .build()
        }
    }
}

/** Стартовый набор категорий (спека §8). */
val DEFAULT_CATEGORIES = listOf(
    CategoryEntity(name = "Продукты", icon = "🛒", color = 0xFF2E7D32),
    CategoryEntity(name = "Кафе и рестораны", icon = "🍽️", color = 0xFFEF6C00),
    CategoryEntity(name = "Такси и транспорт", icon = "🚕", color = 0xFFF9A825),
    CategoryEntity(name = "Подписки", icon = "🔁", color = 0xFF6A1B9A),
    CategoryEntity(name = "Связь", icon = "📱", color = 0xFF1565C0),
    CategoryEntity(name = "Здоровье", icon = "💊", color = 0xFFC62828),
    CategoryEntity(name = "Одежда", icon = "👕", color = 0xFFAD1457),
    CategoryEntity(name = "Дом", icon = "🏠", color = 0xFF8D6E63),
    CategoryEntity(name = "Развлечения", icon = "🎬", color = 0xFF00838F),
    CategoryEntity(name = "Переводы", icon = "💸", color = 0xFF455A64),
    CategoryEntity(name = "Прочее", icon = "📦", color = 0xFF757575),
)
