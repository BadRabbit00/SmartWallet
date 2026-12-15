package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.Budget
import com.badrabbit.smartwallet.pipeline.TxRow
import com.badrabbit.smartwallet.pipeline.Window
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class BudgetTest {
    private val food = CategoryEntity(id = 1, name = "Еда", icon = "restaurant", color = 1)
    private val today = LocalDate.of(2026, 12, 15)

    private fun tx(daysAgo: Long, tenge: Long, kind: TxKind = TxKind.PURCHASE, category: CategoryEntity? = food, currency: String = "KZT") = TxRow(
        TransactionEntity(
            source = "BANK:x", kind = kind, amountMinor = tenge * 100, currency = currency, merchantRaw = null, merchantKey = null,
            cardMask = null, categoryId = category?.id,
            occurredAt = today.minusDays(daysAgo).atTime(10, 0).atZone(ALMATY).toInstant().toEpochMilli(),
        ),
        category,
    )

    @Test fun periodStartsOnChosenDay() {
        assertEquals(LocalDate.of(2026, 12, 1), Budget.periodStart(today, 1))
        assertEquals(LocalDate.of(2026, 12, 5), Budget.periodStart(today, 5))
        assertEquals(LocalDate.of(2026, 11, 20), Budget.periodStart(today, 20)) // 20-е ещё не наступило
        assertEquals(LocalDate.of(2026, 12, 15), Budget.periodStart(today, 15))
        // 31-го числа в феврале нет: берётся последний день месяца.
        assertEquals(LocalDate.of(2027, 2, 28), Budget.periodStart(LocalDate.of(2027, 3, 10), 31))
        assertEquals(LocalDate.of(2027, 1, 5), Budget.periodEnd(LocalDate.of(2026, 12, 5), 5))
    }

    @Test fun spentCountsOnlySpendingInTenge() {
        val rows = listOf(
            tx(0, 1_000), tx(3, 2_000), tx(1, 500, TxKind.REFUND), tx(2, 9_000, TxKind.TRANSFER_IN),
            tx(2, 7_000, TxKind.DECLINED), tx(1, 50, currency = "USD"), tx(20, 4_000), tx(1, 300, category = null),
        )
        val spent = Budget.spentByCategory(rows, Budget.periodStart(today, 1), today.plusDays(1), transferOutIsSpending = true)
        assertEquals(250_000L, spent[1L]) // 1000 + 2000 − 500 возврата; перевод, отказ, доллары и прошлый период не входят
        assertEquals(30_000L, spent[null])
    }

    @Test fun averagesAreScaledToMonthAndNeedEnoughHistory() {
        // 40 дней истории, по 1000 ₸ каждый день.
        val rows = (0L..39L).map { tx(it, 1_000) }
        val averages = Budget.averages(rows, 1, today, true)
        assertEquals(listOf(Window.WEEK, Window.MONTH), averages.map { it.window }) // окна длиннее истории не показываются
        assertEquals(3_044_000L, averages[0].monthlyMinor) // 7000 за 7 дней → 30 440 в месяц
        assertEquals(3_044_000L, averages[1].monthlyMinor)
        assertEquals(3_500_000L, Budget.suggestLimit(averages)) // вверх до 5000
        assertNull(Budget.suggestLimit(Budget.averages(rows, 99, today, true))) // в категории нет трат
        assertEquals(emptyList<Any>(), Budget.averages(emptyList(), 1, today, true))
    }

    @Test fun suggestionRounding() {
        fun s(tenge: Long) = Budget.suggestLimit(listOf(com.badrabbit.smartwallet.pipeline.Average(Window.QUARTER, tenge * 100)))
        assertEquals(450_000L, s(4_200))       // до 500
        assertEquals(8_500_000L, s(83_400))    // до 5 000
        assertEquals(15_000_000L, s(141_000))  // до 10 000
    }

    /** База первой версии открывается новой версией приложения, данные и новые поля на месте. */
    @Test fun databaseMigratesFromVersion1() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "migration-test.db"
        context.deleteDatabase(name)
        val schema = org.json.JSONObject(java.io.File("schemas/com.badrabbit.smartwallet.data.AppDatabase/1.json").readText()).getJSONObject("database")
        val v1 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name).callback(
                object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val entities = schema.getJSONArray("entities")
                        for (i in 0 until entities.length()) {
                            val e = entities.getJSONObject(i)
                            val table = e.getString("tableName")
                            db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                            val indices = e.optJSONArray("indices") ?: continue
                            for (j in 0 until indices.length()) db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                        }
                        db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                        db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '" + schema.getString("identityHash") + "')")
                        db.execSQL("INSERT INTO categories (name, icon, color, counts_as_spending) VALUES ('Еда', 'restaurant', 1, 1)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                },
            ).build(),
        )
        v1.writableDatabase.close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).addMigrations(*AppDatabase.MIGRATIONS).allowMainThreadQueries().build()
        val c = db.categoryDao().all().single()
        assertEquals("Еда", c.name)
        assertNull(c.limitMinor)
        assertEquals(false, c.mandatory)
        db.categoryDao().update(c.copy(limitMinor = 8_000_000, mandatory = true))
        assertEquals(8_000_000L, db.categoryDao().all().single().limitMinor)
        db.close()
        context.deleteDatabase(name)
    }
}
