package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.MANUAL_SOURCE
import com.badrabbit.smartwallet.domain.STATEMENT_SOURCE
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import com.badrabbit.smartwallet.pipeline.Pipeline
import com.badrabbit.smartwallet.pipeline.StatementResult
import com.badrabbit.smartwallet.receipt.ReceiptReader
import com.badrabbit.smartwallet.statement.StatementParser
import com.badrabbit.smartwallet.statement.StatementRow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Выписка. Файл statement.pdf в ресурсах тестов собран по раскладке настоящей выписки Kaspi Gold
 * (те же колонки, шапка, подвал, строка с суммой в валюте покупки), но все данные в нём вымышленные.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class StatementTest {
    private lateinit var db: AppDatabase
    private lateinit var pipeline: Pipeline

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        pipeline = Pipeline(db) { pkg, channel -> testKindOf(pkg, channel) }
    }

    @After fun tearDown() = db.close()

    private fun text(stream: java.io.InputStream) = ReceiptReader.extractPdfText(ApplicationProvider.getApplicationContext(), stream)!!
    private fun rows(): List<StatementRow> = StatementParser.parse(javaClass.getResourceAsStream("/statement.pdf")!!.use(::text))
    private suspend fun txs() = db.transactionDao().all()

    /** Весь путь: PDF → текст → строки. Шапка, итоги, подвал и сумма в валюте в строки не попадают. */
    @Test fun readsRowsFromPdf() {
        val rows = rows()
        assertEquals(11, rows.size)
        assertEquals(StatementRow(LocalDate.of(2026, 12, 15), 20_000, "KZT", false, "Перевод", "Айдар Н."), rows[0])
        assertEquals(135_429L, rows.first { it.details == "GRAB HANOI" }.amountMinor) // тенге, а не донги из скобок
        assertEquals(
            listOf(
                TxKind.TRANSFER_OUT, TxKind.TRANSFER_IN, TxKind.PURCHASE, TxKind.PURCHASE, TxKind.PURCHASE, TxKind.PURCHASE,
                TxKind.TOPUP, TxKind.PURCHASE, TxKind.TRANSFER_IN, TxKind.OWN_TRANSFER, null,
            ),
            rows.map { it.kind },
        )
    }

    @Test fun importIsIdempotent() = runTest {
        assertEquals(StatementResult(added = 10, existing = 0, skipped = 1), pipeline.importStatement(rows()))
        assertEquals(StatementResult(added = 0, existing = 10, skipped = 1), pipeline.importStatement(rows()))
        val all = txs()
        assertEquals(10, all.size)
        assertTrue(all.all { it.source == STATEMENT_SOURCE && !it.isManual })
        // Две одинаковые покупки одного дня остаются двумя, порядок дня сохранён.
        assertEquals(2, all.count { it.amountMinor == 36_000L && day(it) == LocalDate.of(2026, 12, 14) })
        assertEquals(all.size, all.map { it.occurredAt }.distinct().size)
    }

    /** То, что уже пришло уведомлением, квитанцией или внесено руками, выписка не задваивает. */
    @Test fun doesNotDuplicateWhatIsAlreadyThere() = runTest {
        val noon14 = LocalDateTime.of(2026, 12, 14, 9, 30).atZone(ALMATY).toInstant().toEpochMilli()
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка: 2 760 ₸ APTEKA ZDOROVE", at = noon14, key = "k1"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка: 360 ₸ ONAY", at = noon14 + 60_000, key = "k2")) // одна из двух за день
        db.transactionDao().insert(
            TransactionEntity(
                source = MANUAL_SOURCE, kind = TxKind.TRANSFER_OUT, amountMinor = 20_000, currency = "KZT", merchantRaw = "другу",
                merchantKey = "ДРУГУ", cardMask = null, categoryId = null, isManual = true,
                occurredAt = LocalDateTime.of(2026, 12, 15, 17, 13).atZone(ALMATY).toInstant().toEpochMilli(),
            ),
        )
        assertEquals(StatementResult(added = 7, existing = 3, skipped = 1), pipeline.importStatement(rows()))
        assertEquals(10, txs().size)
        // Входящие 200 ₸ того же дня не спутаны с исходящими 200 ₸.
        assertEquals(1, txs().count { it.amountMinor == 20_000L && it.kind == TxKind.TRANSFER_IN })
    }

    /** У строки выписки нет времени, поэтому новое уведомление с ней не склеивается. */
    @Test fun laterNotificationIsNotMergedIntoStatementRow() = runTest {
        pipeline.importStatement(rows())
        val noon = LocalDateTime.of(2026, 12, 15, 12, 0).atZone(ALMATY).toInstant().toEpochMilli()
        assertEquals(IngestOutcome.PARSED, pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка: 360 ₸ ONAY", at = noon, key = "k9")))
    }

    @Test fun notAStatement() {
        assertTrue(StatementParser.parse("Перевод успешно совершен\n200 T\nАйдар Н.").isEmpty())
        assertNull(StatementRow(LocalDate.MIN, 1, "KZT", false, "Загадка", "x").kind)
    }

    /**
     * Проверка на настоящей выписке. В репозитории её нет: путь к файлу задаётся переменной
     * окружения STATEMENT_PDF, без неё тест ничего не делает.
     */
    @Test fun realStatementIfProvided() {
        val path = System.getenv("STATEMENT_PDF") ?: return
        val rows = StatementParser.parse(File(path).inputStream().use(::text))
        println("REAL rows=${rows.size} unknown=${rows.count { it.kind == null }} kinds=${rows.groupingBy { it.kind }.eachCount()} out=${rows.filter { !it.incoming }.sumOf { it.amountMinor }} in=${rows.filter { it.incoming }.sumOf { it.amountMinor }} ops=${rows.groupingBy { it.operation + if (it.incoming) "+" else "-" }.eachCount()}")
        assertTrue(rows.isNotEmpty())
    }

    private fun day(tx: TransactionEntity) = java.time.Instant.ofEpochMilli(tx.occurredAt).atZone(ALMATY).toLocalDate()
}
