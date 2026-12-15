package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.CardEntity
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.domain.MatchType
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.TxKind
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
        pipeline = Pipeline(db) { pkg, channel -> if (pkg in whitelist) testKindOf(pkg, channel) else null }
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

    /** Карта привязана к счёту банка: по ней кошелёк и банк понимают, что речь об одних деньгах. */
    private suspend fun linkCard(mask: String, bank: String = KASPI, name: String = "Kaspi Gold") {
        val account = db.accountDao().insert(AccountEntity(name = name, kind = AccountKind.BANK, packageName = bank, product = name))
        db.cardDao().upsert(CardEntity(accountId = account, name = name, mask = mask))
    }

    /** Без привязанной карты не гадаем: оплата из кошелька и уведомление банка — два платежа. */
    @Test fun walletAndBankStaySeparateWithoutLinkedCard() = runTest {
        pipeline.ingest(raw(WALLET, "Magnum", "2 450,00 ₸ • Visa •••• 1234", at = t0, key = "w1"))
        assertEquals(IngestOutcome.PARSED, pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM", at = t0 + 40_000, key = "k1")))
        assertEquals(2, txs().size)
    }

    /** Карта привязана к другому банку: одинаковая сумма в те же минуты — всё равно разные покупки. */
    @Test fun cardOfAnotherBankDoesNotMerge() = runTest {
        linkCard("1234", bank = "kz.other.bank", name = "Другой банк")
        pipeline.ingest(raw(WALLET, "Magnum", "2 450,00 ₸ • Visa •••• 1234", at = t0, key = "w1"))
        assertEquals(IngestOutcome.PARSED, pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM", at = t0 + 40_000, key = "k1")))
        assertEquals(2, txs().size)
    }

    /** Траты по дням: день без трат — ноль, возврат уменьшает свой день, чужая валюта не считается. */
    @Test fun spendingByDay() = runTest {
        val day = 24 * 60 * 60_000L
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 000 ₸. MAGNUM", at = t0, key = "a"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 500 ₸. SMALL", at = t0 + 60_000, key = "b"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Возврат 300 ₸. SMALL", at = t0 + 120_000, key = "c"))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 700 ₸. KIOSK", at = t0 + 2 * day, key = "d"))
        val first = java.time.Instant.ofEpochMilli(t0).atZone(com.badrabbit.smartwallet.pipeline.ALMATY).toLocalDate()
        val rows = txs().map { com.badrabbit.smartwallet.pipeline.TxRow(it, null) }
        val days = com.badrabbit.smartwallet.pipeline.SummaryCalculator.byDay(rows, first.minusDays(1), first.plusDays(2), true)
        assertEquals(listOf(0L, 220_000L, 0L, 70_000L), days)
    }

    /** Каналы приложения: запись примеров, выключение канала и новый канал после «Сохранить». */
    @Test fun channelsAreLearnedAndFiltered() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val settings = com.badrabbit.smartwallet.data.Settings(context)
        // Идёт запись: каждый канал запоминается и сразу учитывается.
        assertEquals(true, settings.noteChannel(KASPI, "payments"))
        assertEquals(true, settings.noteChannel(KASPI, "promo"))
        assertEquals(true, settings.noteChannel(KASPI, null))
        assertEquals(false, settings.noteChannel("org.telegram.messenger", "messages")) // чужое приложение
        assertEquals(listOf("payments", "promo", ""), settings.source(KASPI)!!.channels)
        assertEquals(com.badrabbit.smartwallet.domain.SourceKind.BANK, settings.kindOf(KASPI, "promo"))

        settings.setChannelEnabled(KASPI, "promo", false)
        assertNull(settings.kindOf(KASPI, "promo"))
        assertEquals(com.badrabbit.smartwallet.domain.SourceKind.BANK, settings.kindOf(KASPI, "payments"))
        assertEquals(com.badrabbit.smartwallet.domain.SourceKind.BANK, settings.kindOf(KASPI, null))

        // «Сохранить»: примеры больше не пишутся; новый канал выключен и помечен, его примеры ещё копятся.
        settings.setRecording(KASPI, false)
        assertEquals(false, settings.noteChannel(KASPI, "payments"))
        assertEquals(true, settings.noteChannel(KASPI, "news"))
        assertNull(settings.kindOf(KASPI, "news"))
        assertEquals(setOf("news"), settings.source(KASPI)!!.fresh)
        assertEquals(true, settings.noteChannel(KASPI, "news"))

        // Всё это переживает перезапуск.
        val again = com.badrabbit.smartwallet.data.Settings(context).source(KASPI)!!
        assertEquals(listOf("payments", "promo", "", "news"), again.channels)
        assertEquals(setOf("promo", "news"), again.off)
        assertEquals(false, again.recording)

        // Человек посмотрел новый канал и включил: пометка снята.
        settings.setChannelEnabled(KASPI, "news", true)
        assertEquals(emptySet<String>(), settings.source(KASPI)!!.fresh)
        assertEquals(com.badrabbit.smartwallet.domain.SourceKind.BANK, settings.kindOf(KASPI, "news"))
    }

    /** В канале хранятся только последние примеры, повтор того же уведомления не дублируется. */
    @Test fun channelKeepsOnlyLastSamples() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = com.badrabbit.smartwallet.data.Repository(db, com.badrabbit.smartwallet.data.Settings(context), pipeline)
        for (i in 1..8) repo.recordSample(KASPI, "payments", "Покупка", "№$i", t0 + i)
        repo.recordSample(KASPI, "payments", "Покупка", "№8", t0 + 8)
        repo.recordSample(KASPI, "promo", "Акция", "скидки", t0)
        val all = db.channelSampleDao().all()
        assertEquals(listOf("№8", "№7", "№6", "№5", "№4"), all.filter { it.channelId == "payments" }.map { it.text })
        assertEquals(1, all.count { it.channelId == "promo" })
    }

    /** Wallet и банк склеиваются в одну транзакцию, когда карта привязана к счёту этого банка. */
    @Test fun walletAndBankMergeIntoOne() = runTest {
        linkCard("1234")
        pipeline.ingest(raw(WALLET, "Magnum", "2 450,00 ₸ • Visa •••• 1234", at = t0, key = "w1"))
        val outcome = pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка 2 450 ₸. MAGNUM CASH&CARRY ALMATY KZ", at = t0 + 40_000, key = "k1"))
        assertEquals(IngestOutcome.MERGED, outcome)
        val tx = txs().single()
        assertEquals("BANK:$KASPI", tx.source)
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
        linkCard("1234")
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
        assertEquals("BANK:$KASPI", again.source)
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
