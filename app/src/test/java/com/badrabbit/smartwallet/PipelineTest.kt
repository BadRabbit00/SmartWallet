package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.domain.MatchType
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.ParserRegistry
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import com.badrabbit.smartwallet.pipeline.Pipeline
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Конвейер целиком на Room in-memory (спека §12): идемпотентность, склейка, категории, перепарсинг. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class PipelineTest {
    private lateinit var db: AppDatabase
    private lateinit var pipeline: Pipeline
    private val whitelist = mutableSetOf(WALLET, KASPI)
    private val t0 = 1_765_700_000_000

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        pipeline = Pipeline(db, ParserRegistry.default()) { it in whitelist }
    }

    @After fun tearDown() = db.close()

    private suspend fun txs() = db.transactionDao().all()
    private suspend fun raws() = db.rawDao().all()

    /** Чужой пакет не сохраняется вообще. */
    @Test fun foreignPackageIsNeverStored() = runTest {
        val outcome = pipeline.ingest(raw("org.telegram.messenger", "Мама", "Переведи 5 000 ₸"))
        assertEquals(IngestOutcome.NOT_WHITELISTED, outcome)
        assertEquals(0, raws().size)
        assertEquals(0, txs().size)
    }

    /** Повтор и обновление того же уведомления не создают дубль. */
    @Test fun repeatAndRepostDoNotDuplicate() = runTest {
        val n = raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM", at = t0, key = "k1")
        assertEquals(IngestOutcome.PARSED, pipeline.ingest(n))
        assertEquals(IngestOutcome.DUPLICATE, pipeline.ingest(n)) // тот же key + postTime
        assertEquals(IngestOutcome.DUPLICATE, pipeline.ingest(n.copy(postTime = n.postTime.plusSeconds(5)))) // перепост
        assertEquals(1, raws().size)
        assertEquals(1, txs().size)
    }

    /** Wallet и банк склеиваются в одну транзакцию. */
    @Test fun walletAndBankMergeIntoOne() = runTest {
        pipeline.ingest(raw(WALLET, "Magnum", "2 450,00 ₸ • Visa •••• 1234", at = t0, key = "w1"))
        val outcome = pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM CASH&CARRY ALMATY KZ", at = t0 + 40_000, key = "k1"))
        assertEquals(IngestOutcome.MERGED, outcome)
        val tx = txs().single()
        assertEquals("KASPI", tx.source)
        assertEquals("MAGNUM CASH&CARRY", tx.merchantKey)
        assertEquals("1234", tx.cardMask)
        assertEquals(t0, tx.occurredAt)
        assertEquals(2, tx.rawIds.size)
        assertEquals(245_000L, tx.amountMinor)
    }

    /** Две одинаковые покупки подряд от одного источника остаются двумя. */
    @Test fun twoIdenticalPurchasesFromOneSourceStayTwo() = runTest {
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 500 ₸. COFFEE", at = t0, key = "k1"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 500 ₸. COFFEE", at = t0 + 30_000, key = "k2"))
        assertEquals(2, txs().size)
    }

    /** Правило категории применяется при разборе. */
    @Test fun categoryRuleAppliedOnIngest() = runTest {
        val cat = db.categoryDao().insert(CategoryEntity(name = "Продукты", icon = "shopping_cart", color = 0))
        db.ruleDao().upsert(MerchantRuleEntity(pattern = "MAGNUM", matchType = MatchType.PREFIX, categoryId = cat))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM CASH&CARRY ALMATY KZ", key = "k1"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 900 ₸. UNKNOWN SHOP", key = "k2"))
        assertEquals(listOf(cat, null), txs().sortedByDescending { it.amountMinor }.map { it.categoryId })
    }

    /** Неразобранное не теряется, реклама игнорируется. */
    @Test fun failedIsKeptAdvertIgnored() = runTest {
        assertEquals(IngestOutcome.FAILED, pipeline.ingest(raw(KASPI, "Kaspi.kz", "Оплата прошла успешно", key = "k1")))
        assertEquals(IngestOutcome.IGNORED, pipeline.ingest(raw(KASPI, "Kaspi Магазин", "Скидка до 50 000 ₸!", key = "k2")))
        assertEquals(listOf(ParseStatus.FAILED, ParseStatus.IGNORED), raws().map { it.parseStatus })
        assertEquals(1, db.rawDao().observeFailed().first().size)
        assertEquals(0, txs().size)
    }

    /** Перепарсинг пересобирает транзакции и сохраняет ручную категорию. */
    @Test fun reparseRebuildsAndKeepsManualCategory() = runTest {
        val cat = db.categoryDao().insert(CategoryEntity(name = "Продукты", icon = "shopping_cart", color = 0))
        pipeline.ingest(raw(WALLET, "Magnum", "2 450,00 ₸ • Visa •••• 1234", at = t0, key = "w1"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM", at = t0 + 40_000, key = "k1"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Возврат 300 ₸. SMALL", at = t0 + 90_000, key = "k2"))
        val merged = txs().first { it.rawIds.size == 2 }
        db.transactionDao().update(merged.copy(categoryId = cat, note = "закупка"))
        // Запись, исправленная руками, не должна измениться.
        val refund = txs().first { it.kind == TxKind.REFUND }
        db.transactionDao().update(refund.copy(kind = TxKind.PURCHASE, userEdited = true))

        // Период захватывает только пуш банка — пуш Wallet подтянется через склеенную транзакцию.
        val processed = pipeline.reparse(t0 + 30_000, t0 + 100_000)
        assertEquals(2, processed)

        val after = txs()
        assertEquals(2, after.size)
        val again = after.first { it.rawIds.size == 2 }
        assertEquals(cat, again.categoryId)
        assertEquals("закупка", again.note)
        assertEquals("KASPI", again.source)
        assertEquals(TxKind.PURCHASE, after.first { it.rawIds.size == 1 }.kind)
    }

    /** Категория удалена - транзакция остаётся без категории, правило исчезает. */
    @Test fun deletingCategoryNullsTxAndDropsRule() = runTest {
        val cat = CategoryEntity(name = "Продукты", icon = "shopping_cart", color = 0).let { it.copy(id = db.categoryDao().insert(it)) }
        db.ruleDao().upsert(MerchantRuleEntity(pattern = "MAGNUM", matchType = MatchType.EXACT, categoryId = cat.id))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM", key = "k1"))
        assertEquals(cat.id, txs().single().categoryId)
        db.categoryDao().delete(cat)
        assertNull(txs().single().categoryId)
        assertEquals(0, db.ruleDao().all().size)
    }
}
