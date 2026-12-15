package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.RECEIPT_PACKAGE
import com.badrabbit.smartwallet.domain.RECEIPT_SOURCE
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import com.badrabbit.smartwallet.pipeline.Pipeline
import com.badrabbit.smartwallet.receipt.ReceiptParser
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Квитанции. [TRANSFER] — текст, который распознавание выдало на настоящей квитанции Kaspi
 * (перевод клиенту Kaspi), слово в слово, вместе с огрехами: «Т» вместо знака тенге,
 * латинская «H» в имени, «OT» вместо «0 ₸». Имена и номер квитанции заменены на вымышленные.
 * Остальные тексты составлены по её образцу.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class ReceiptTest {
    private lateinit var db: AppDatabase
    private lateinit var pipeline: Pipeline

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        pipeline = Pipeline(db) { pkg, channel -> testKindOf(pkg, channel) }
    }

    @After fun tearDown() = db.close()

    private fun parse(text: String) = ReceiptParser.parse(raw(RECEIPT_PACKAGE, null, text))

    @Test fun realTransferReceipt() {
        val tx = (parse(TRANSFER) as ParseResult.Parsed).tx
        assertEquals(TxKind.TRANSFER_OUT, tx.kind)
        assertEquals(20_000L, tx.amountMinor)
        assertEquals("KZT", tx.currency)
        assertEquals("Айдар Н.", tx.merchantRaw) // латинская H исправлена на русскую
        assertEquals(LocalDateTime.of(2026, 12, 15, 17, 13).atZone(ALMATY).toInstant(), tx.occurredAt)
        assertEquals("123456789012345678", ReceiptParser.receiptNumber(TRANSFER))
    }

    @Test fun paymentWithSpacesAndTiyn() {
        val tx = (parse(TRANSFER.replace("Перевод успешно совершен", "Платеж успешно совершен").replace("200 T", "12 450,50 T").replace("Айдар H.", "MAGNUM CASH&CARRY")) as ParseResult.Parsed).tx
        assertEquals(TxKind.PURCHASE, tx.kind)
        assertEquals(1_245_050L, tx.amountMinor)
        assertEquals("MAGNUM CASH&CARRY", tx.merchantRaw) // латинское название не трогаем
    }

    @Test fun ownTransferIsNotSpending() {
        val tx = (parse(TRANSFER.replace("клиенту Kaspi", "между своими счетами")) as ParseResult.Parsed).tx
        assertEquals(TxKind.OWN_TRANSFER, tx.kind)
    }

    @Test fun declinedReceiptIsIgnoredAndJunkFails() {
        assertTrue(parse("Перевод не совершен\n200 T\nАйдар Н.") is ParseResult.Ignored)
        assertTrue(parse("Привет\nэто просто картинка") is ParseResult.Failed)
        assertTrue(parse("Перевод успешно совершен\nАйдар Н.") is ParseResult.Failed) // суммы нет
        assertTrue(parse("") is ParseResult.Failed)
    }

    @Test fun sharedTwiceIsStoredOnce() = runTest {
        assertEquals(IngestOutcome.PARSED, pipeline.ingestReceipt(TRANSFER, now = 1))
        assertEquals(IngestOutcome.DUPLICATE, pipeline.ingestReceipt(TRANSFER, now = 999_999_999))
        val tx = db.transactionDao().all().single()
        assertEquals(RECEIPT_SOURCE, tx.source)
        assertEquals(20_000L, tx.amountMinor)
    }

    @Test fun unreadableReceiptGoesToUnparsed() = runTest {
        assertEquals(IngestOutcome.FAILED, pipeline.ingestReceipt("какой-то текст без суммы"))
        assertEquals(ParseStatus.FAILED, db.rawDao().all().single().parseStatus)
        assertTrue(db.transactionDao().all().isEmpty())
    }

    /** Покупка пришла уведомлением, а потом той же покупкой поделились квитанцией: запись одна. */
    @Test fun receiptMergesWithNotificationOfSamePurchase() = runTest {
        val at = LocalDateTime.of(2026, 12, 15, 17, 13).atZone(ALMATY).toInstant().toEpochMilli()
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 200 ₸. MAGNUM CASH&CARRY ALMATY KZ", at = at + 20_000, key = "k1"))
        val receipt = TRANSFER.replace("Перевод успешно совершен", "Покупка успешно совершена").replace("Айдар H.", "MAGNUM")
        assertEquals(IngestOutcome.MERGED, pipeline.ingestReceipt(receipt))
        assertEquals(1, db.transactionDao().all().size)
    }

    /** После правки разбора квитанции перечитываются из сохранённого текста, как и уведомления. */
    @Test fun reparseKeepsReceipt() = runTest {
        pipeline.ingestReceipt(TRANSFER, now = 5_000)
        pipeline.reparse(0, 10_000)
        assertEquals(TxKind.TRANSFER_OUT, db.transactionDao().all().single().kind)
    }

    companion object {
        val TRANSFER = """
            ©

            Перевод успешно совершен

            200 T

            Айдар H.

            Тип перевода

            Перевод

            клиенту Kaspi

            № квитанции

            123456789012345678

            Дата и время

            15.12.2026 17:13

            по Астане

            Комиссия

            OT

            Отправитель

            Иванов И.И.

            Откуда

            Kaspi Gold
        """.trimIndent()
    }
}
