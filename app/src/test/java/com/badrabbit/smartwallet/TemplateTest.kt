package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.TemplateEntity
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.AiMarkup
import com.badrabbit.smartwallet.parse.Field
import com.badrabbit.smartwallet.parse.Mark
import com.badrabbit.smartwallet.parse.Templates
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import com.badrabbit.smartwallet.pipeline.Pipeline
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Разбор по образцу: отметки на блоках, шаблон из них и разметка моделью. Данные выдуманные. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TemplateTest {
    /** Отмечает первое вхождение каждого куска. */
    private fun marks(text: String, vararg parts: Pair<Field, String>): List<Mark> {
        val blocks = Templates.blocks(text)
        val fields = HashMap<Int, Field>()
        for ((field, part) in parts) {
            val at = text.indexOf(part)
            check(at >= 0) { part }
            blocks.forEachIndexed { i, b -> if (b.start < at + part.length && b.end > at) fields[i] = field }
        }
        return Templates.marksOf(blocks, fields)
    }

    @Test fun numberWithThousandsIsOneBlock() {
        val blocks = Templates.blocks("Покупка: 8 712,00 ₸ ••2158")
        assertEquals(listOf("Покупка", ":", "8 712,00", "₸", "•", "•", "2158"), blocks.map { it.text })
    }

    @Test fun templateFromOneSampleReadsTheOthers() {
        val sample = "Мой банк\nПополнение: 200 ₸\nИван П."
        val t = Templates.compile(sample, marks(sample, Field.AMOUNT to "200", Field.CURRENCY to "₸", Field.MERCHANT to "Иван П."))!!
        val own = t.extract(sample)!!
        assertEquals(20_000L, own.amountMinor)
        assertEquals("KZT", own.currency)
        assertEquals("Иван П.", own.merchant)

        val other = t.extract("Мой банк\nПополнение: 10 000 ₸\nАйгуль Серикова")!!
        assertEquals(1_000_000L, other.amountMinor)
        assertEquals("Айгуль Серикова", other.merchant)
        // Другой вид уведомления под шаблон не подходит.
        assertNull(t.extract("Мой банк\nПокупка: 200 ₸\nМагазин"))
        assertNull(t.extract("Мой банк\nКредит до 5 000 000 ₸ без залога"))
    }

    @Test fun unmarkedWordsStayFixedAndNumbersMayChange() {
        val sample = "Оплата 1 250,50 KZT. Карта *1234. 12.11.2026 14:05"
        val t = Templates.compile(sample, marks(sample, Field.AMOUNT to "1 250,50", Field.CURRENCY to "KZT", Field.CARD to "1234"))!!
        val e = t.extract("Оплата 990 KZT. Карта *5678. 03.12.2026 09:41")!!
        assertEquals(99_000L, e.amountMinor)
        assertEquals("5678", e.card)
        assertNull(t.extract("Возврат 990 KZT. Карта *5678. 03.12.2026 09:41"))
    }

    @Test fun signInTextDecidesIncomeOrExpense() {
        val sample = "-1 250,50 USD MARKET. Доступно 45 000,00"
        val t = Templates.compile(
            sample,
            marks(sample, Field.SIGN to "-", Field.AMOUNT to "1 250,50", Field.CURRENCY to "USD", Field.MERCHANT to "MARKET", Field.AVAILABLE to "45 000,00"),
        )!!
        val n = raw("kz.bank.demo", "Банк", sample)
        val spent = Templates.toTx(TxKind.PURCHASE, t.extract(sample)!!, n)
        assertEquals(TxKind.PURCHASE, spent.kind)
        assertEquals("USD", spent.currency)
        assertNull("остаток считается только в тенге", spent.availableMinor)

        val got = Templates.toTx(TxKind.PURCHASE, t.extract("+3 000 USD ZARPLATA LLP. Доступно 48 000,00")!!, n)
        assertEquals(TxKind.TOPUP, got.kind)
        assertEquals(300_000L, got.amountMinor)
        assertEquals("ZARPLATA LLP", got.merchantRaw)
    }

    @Test fun unknownCurrencyIsKeptAsWritten() {
        val sample = "Начислено 150 Б за покупку"
        val t = Templates.compile(sample, marks(sample, Field.AMOUNT to "150", Field.CURRENCY to "Б"))!!
        assertEquals("Б", t.extract("Начислено 2 300 Б за покупку")!!.currency)
    }

    @Test fun noAmountNoTemplateAndMarksSurviveStorage() {
        val sample = "Оплата 500 ₸ Магазин"
        assertNull(Templates.compile(sample, marks(sample, Field.MERCHANT to "Магазин")))
        val m = marks(sample, Field.AMOUNT to "500", Field.CURRENCY to "₸", Field.SKIP to "Магазин")
        assertEquals(m, Templates.decode(Templates.encode(m)))
        assertNotNull(Templates.compile(sample, m)!!.extract("Оплата 700 ₸ Аптека на углу"))
    }

    @Test fun modelAnswerBecomesMarksOnlyForTextThatIsThere() {
        val text = "Банк\nПокупка 4 990 ₸ в KOFEINYA. Карта *4321. Остаток 20 010 ₸"
        val guess = AiMarkup.parse(
            text,
            """Вот ответ: {"type": "purchase", "sign": "", "amount": "4 990", "currency": "₸", "card": "4321", "merchant": "KOFEINYA", "balance": "20 010"}""",
        )!!
        assertTrue(guess.isOperation)
        assertEquals(TxKind.PURCHASE, guess.kind)
        val e = Templates.compile(text, guess.marks)!!.extract(text)!!
        assertEquals(499_000L, e.amountMinor)
        assertEquals("4321", e.card)
        assertEquals("KOFEINYA", e.merchant)
        assertEquals(2_001_000L, e.availableMinor)

        // Сумму, которой нет в тексте, модель навязать не может.
        val invented = AiMarkup.parse(text, """{"type":"purchase","amount":"5 000","currency":"₸"}""")!!
        assertTrue(invented.marks.isEmpty())
        assertFalse(AiMarkup.parse(text, """{"type":"advertisement","amount":""}""")!!.isOperation)
        assertNull(AiMarkup.parse(text, "не знаю"))
    }

    /** Ответы настоящей модели с телефона (проверка от 16.12.2026): на них разбор раньше спотыкался. */
    @Test fun realModelAnswersAreForgiven() {
        fun run(text: String, answer: String) = AiMarkup.parse(text, answer)!!.let { g -> g to Templates.compile(text, g.marks)?.extract(text) }

        // Остаток вместе с валютой.
        val kaspi = "Kaspi Gold\nПокупка: 2 450 ₸\nMAGNUM CASH&CARRY\nДоступно: 215 300 ₸"
        run(kaspi, """{"type":"purchase","sign":"","amount":"2 450","currency":"₸","card":"","merchant":"MAGNUM CASH&CARRY","balance":"215 300 ₸"}""").let { (g, e) ->
            assertEquals(TxKind.PURCHASE, g.kind)
            assertEquals(245_000L, e!!.amountMinor)
            assertEquals(21_530_000L, e.availableMinor)
            assertEquals("MAGNUM CASH&CARRY", e.merchant)
        }
        // Вид операции модель путает, словарь знает.
        run("Kaspi Gold\nПеревод: 15 000 ₸\nДаурен С.\nДоступно: 198 000 ₸",
            """{"type":"transfer_in","amount":"15 000","currency":"₸","merchant":"Даурен С.","balance":"198 000 ₸"}""").let { (g, e) ->
            assertEquals(TxKind.TRANSFER_OUT, g.kind)
            assertEquals(1_500_000L, e!!.amountMinor)
        }
        run("Jusan\nСписание 5 600 тг. YANDEX GO. Карта **9034. Остаток 12 400 тг",
            """{"type":"withdrawal","sign":"-","amount":"5 600","currency":"тг","card":"9034","merchant":"YANDEX GO","balance":"12 400 тг"}""").let { (g, e) ->
            assertEquals(TxKind.PURCHASE, g.kind)
            assertEquals(560_000L, e!!.amountMinor)
            assertEquals("9034", e.card)
            assertEquals("YANDEX GO", e.merchant)
        }
        // «Другое», но с суммой и картой или знаком — это операция; карта берётся цифрами.
        run("Magnum\n12 450,00 ₸ с карты Freedom Gold ••2158",
            """{"type":"other","amount":"12 450,00","currency":"₸","card":"Freedom Gold","merchant":"Magnum","balance":""}""").let { (g, e) ->
            assertEquals(TxKind.PURCHASE, g.kind)
            assertEquals(1_245_000L, e!!.amountMinor)
            assertEquals("2158", e.card)
            assertEquals("Magnum", e.merchant)
        }
        run("Банк\n-1 250,50 USD MARKET ONLINE. Доступно 45 000,00 USD",
            """{"type":"other","sign":"-","amount":"1 250,50","currency":"USD","merchant":"MARKET ONLINE","balance":"45 000,00"}""").let { (g, e) ->
            assertEquals(TxKind.PURCHASE, g.kind)
            assertEquals(125_050L, e!!.amountMinor)
            assertEquals(-1, e.sign)
        }
        // Вид назван, а суммы нет — это не операция.
        assertFalse(AiMarkup.parse("Kaspi.kz\nОплата прошла успешно", """{"type":"purchase","amount":"","merchant":"Kaspi.kz"}""")!!.isOperation)
        assertFalse(AiMarkup.parse("Kaspi.kz\nВаш заказ доставлен. Оцените покупку", """{"type":"purchase","amount":"Ваш заказ","merchant":"Ваш заказ"}""")!!.isOperation)
        assertFalse(AiMarkup.parse("Банк\nНапоминаем: платёж по кредиту 34 500 ₸ до 20 декабря",
            """{"type":"purchase","amount":"34 500","currency":"₸","merchant":"кредиту"}""")!!.isOperation)
        // Цифры рядом с банкоматом — не карта.
        run("Kaspi Gold\nСнятие: 20 000 ₸\nATM 0456 ALMATY\nДоступно: 81 000 ₸",
            """{"type":"withdrawal","sign":"+","amount":"20 000","currency":"₸","card":"0456","merchant":"ATM","balance":"81 000"}""").let { (g, e) ->
            assertEquals(TxKind.WITHDRAWAL, g.kind)
            assertEquals(2_000_000L, e!!.amountMinor)
            assertNull(e.card)
            assertNull(e.sign)
        }
        // Напоминание с суммой, но без знака и карты, операцией не становится.
        assertFalse(AiMarkup.parse("Банк\nНапоминаем: платёж по кредиту 34 500 ₸ до 20 декабря",
            """{"type":"other","amount":"34 500","currency":"₸","merchant":"кредиту"}""")!!.isOperation)
    }

    /** Шаблон работает в конвейере: поднимает пропущенное и разбирает новое. */
    @Test fun savedTemplateParsesOldAndNewNotifications() = runTest {
        val pkg = "kz.bank.demo"
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
        val pipeline = Pipeline(db) { p, _ -> if (p == pkg) com.badrabbit.smartwallet.domain.SourceKind.BANK else null }
        val t0 = 1_765_700_000_000
        val first = "Списано 150 Б, магазин ROMASHKA"
        assertTrue(pipeline.ingest(raw(pkg, "Счёт", first, at = t0, key = "a")) in setOf(IngestOutcome.IGNORED, IngestOutcome.FAILED))

        val sample = "Счёт\n$first"
        db.templateDao().upsert(
            TemplateEntity(
                packageName = pkg, kind = TxKind.PURCHASE, sample = sample, createdAt = t0,
                marks = Templates.encode(marks(sample, Field.AMOUNT to "150", Field.CURRENCY to "Б", Field.MERCHANT to "ROMASHKA")),
            ),
        )
        assertEquals(1, pipeline.retryUnparsed(pkg))
        assertEquals(IngestOutcome.PARSED, pipeline.ingest(raw(pkg, "Счёт", "Списано 80 Б, магазин VASILEK", at = t0 + 600_000, key = "b")))
        val txs = db.transactionDao().all()
        assertEquals(listOf(15_000L, 8_000L), txs.map { it.amountMinor })
        assertEquals(listOf("Б", "Б"), txs.map { it.currency })
        assertTrue(db.rawDao().all().all { it.parseStatus == ParseStatus.PARSED })
        db.close()
    }

    /** Набор для проверки модели решаем: безошибочная модель получает в нём полный балл. */
    @Test fun selfTestCasesArePassableByAPerfectModel() = runTest {
        val test = com.badrabbit.smartwallet.ai.AiSelfTest
        val names = mapOf(
            TxKind.PURCHASE to "purchase", TxKind.TOPUP to "top_up", TxKind.TRANSFER_OUT to "transfer_out", TxKind.TRANSFER_IN to "transfer_in",
            TxKind.REFUND to "refund", TxKind.CASHBACK to "cashback", TxKind.WITHDRAWAL to "withdrawal", TxKind.FEE to "fee", TxKind.DECLINED to "declined",
        )
        var current = test.cases.first()
        val perfect = object : com.badrabbit.smartwallet.ai.TextAi {
            override suspend fun state() = com.badrabbit.smartwallet.ai.AiState.READY
            override suspend fun download() = Unit
            override suspend fun ask(prompt: String): String {
                val c = current
                if (c.kind == null) return """{"type":"advertisement"}"""
                val amount = Templates.blocks(c.text).first { it.isNumber && com.badrabbit.smartwallet.parse.AmountParser.parseNumber(it.text) == c.amount }.text
                return """{"type":"${names.getValue(c.kind!!)}","amount":"$amount","card":"${c.card.orEmpty()}","merchant":"${c.merchant.orEmpty()}"}"""
            }
        }
        assertTrue(test.cases.size in 20..30)
        val outcomes = test.cases.map { current = it; test.run(perfect, it) }
        for (o in outcomes) {
            assertTrue("${o.case.text} :: ${o.note}", o.ok)
            if (o.case.kind != null) assertTrue(o.case.text, o.kindOk)
            if (o.case.card != null) assertTrue("${o.case.text} :: карта ${o.gotCard}", o.cardOk)
            if (o.case.merchant != null) assertTrue("${o.case.text} :: ${o.gotMerchant}", o.merchantOk)
        }
        val report = com.badrabbit.smartwallet.ai.AiSelfTest.Report(com.badrabbit.smartwallet.ai.AiState.READY, outcomes, test.cases.size)
        assertEquals(outcomes.size, report.passed)
        val text = java.io.StringWriter().also { report.write(it) }.toString()
        assertTrue(text.contains("Ответ модели:") && text.contains("Запрос к модели"))
    }

    /** Операция словами: ответ модели сверяется со списками счетов и категорий. */
    @Test fun spokenNoteBecomesADraft() {
        val entry = com.badrabbit.smartwallet.parse.AiEntry
        val cash = com.badrabbit.smartwallet.data.AccountEntity(id = 1, name = "Наличные", kind = com.badrabbit.smartwallet.domain.AccountKind.CASH)
        val gold = com.badrabbit.smartwallet.data.AccountEntity(id = 2, name = "Kaspi Gold", kind = com.badrabbit.smartwallet.domain.AccountKind.BANK)
        val food = com.badrabbit.smartwallet.data.CategoryEntity(id = 7, name = "Продукты", icon = "shopping_cart", color = 3)
        val accounts = listOf(cash, gold)
        val cats = listOf(food)

        assertEquals(1_000_000L, entry.quickAmount("друг закинул 10к"))
        assertEquals(150_000L, entry.quickAmount("такси 1,5 тыс"))
        assertEquals(100_000L, entry.quickAmount("потратил 1 000 тенге"))
        assertNull(entry.quickAmount("купил воды"))

        val prompt = entry.prompt("купил воды за 1000", accounts, cats)
        assertTrue(prompt.contains("Наличные (cash)") && prompt.contains("Kaspi Gold") && prompt.contains("Продукты"))

        val bought = entry.draft(
            "потратил 1000 тенге наличкой в магазине, купил воды",
            """{"type":"purchase","amount":"1000","currency":"KZT","account":"Наличные (cash)","to_account":"","who":"магазин","category":"Продукты","note":"вода"}""",
            accounts, cats, 5L,
        )!!
        assertEquals(TxKind.PURCHASE, bought.kind)
        assertEquals(100_000L, bought.amountMinor)
        assertEquals(1L, bought.accountId)
        assertEquals(7L, bought.categoryId)
        assertEquals("вода", bought.note)
        assertEquals(0L, bought.id)

        // Отдал наличные, получил на карту: деньги перешли между своими счетами.
        val swapped = entry.draft(
            "отдал 10к наличной, а друг на каспи закинул",
            """{"type": "own_transfer", "amount": 10000, "account": "Наличные", "to_account": "kaspi gold", "who": "друг"}""",
            accounts, cats, 5L,
        )!!
        assertEquals(TxKind.OWN_TRANSFER, swapped.kind)
        assertEquals(1_000_000L, swapped.amountMinor)
        assertEquals(1L, swapped.accountId)
        assertEquals(2L, swapped.toAccountId)

        // Счёт, которого нет в списке, не подставляется; у покупки нет счёта «куда».
        val unknown = entry.draft("кофе 800", """{"type":"purchase","amount":"800","account":"Сбер","to_account":"Kaspi Gold"}""", accounts, cats, 5L)!!
        assertNull(unknown.accountId)
        assertNull(unknown.toAccountId)

        // Модель молчит: остаётся сумма из текста, сам текст уходит в заметку, счёт — наличные.
        val silent = entry.draft("друг закинул 10к", null, accounts, cats, 5L)!!
        assertEquals(1_000_000L, silent.amountMinor)
        assertEquals("друг закинул 10к", silent.note)
        assertEquals(1L, silent.accountId)
        assertNull(entry.draft("купил воды", "ничего", accounts, cats, 5L))
    }
}
