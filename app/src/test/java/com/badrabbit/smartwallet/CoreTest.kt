package com.badrabbit.smartwallet

import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.MatchType
import com.badrabbit.smartwallet.domain.MerchantNormalizer
import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.AmountParser
import com.badrabbit.smartwallet.parse.Money
import com.badrabbit.smartwallet.domain.SourceKind
import com.badrabbit.smartwallet.parse.Parsers
import com.badrabbit.smartwallet.pipeline.Categorizer
import com.badrabbit.smartwallet.pipeline.Deduplicator
import com.badrabbit.smartwallet.pipeline.Export
import com.badrabbit.smartwallet.pipeline.SummaryCalculator
import com.badrabbit.smartwallet.pipeline.TxRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.StringWriter

class AmountParserTest {
    private fun first(s: String) = AmountParser.findAll(s).firstOrNull()?.money

    /** Разделители тысяч и дробная часть. */
    @Test fun thousandSeparatorsAndFraction() {
        assertEquals(Money(125_000, "KZT"), first("1 250 ₸"))
        assertEquals(Money(125_050, "KZT"), first("1 250,50 ₸"))
        assertEquals(Money(125_000, "KZT"), first("1 250 ₸"))
        assertEquals(Money(125_000, "KZT"), first("KZT1,250.00"))
        assertEquals(Money(125_000, "KZT"), first("1.250,00 KZT"))
        assertEquals(Money(125_000, "KZT"), first("1,250 тг"))
        assertEquals(Money(1_250, "KZT"), first("12,5 тенге"))
        assertEquals(Money(123_456_789, "KZT"), first("1 234 567,89 ₸"))
        assertEquals(Money(245_000, "KZT"), first("2450₸"))
    }

    /** Другие валюты. */
    @Test fun otherCurrencies() {
        assertEquals(Money(999, "USD"), first("$9.99"))
        assertEquals(Money(1_250, "USD"), first("USD 12.50"))
        assertEquals(Money(1_000, "EUR"), first("10 €"))
        assertEquals(Money(50_000, "RUB"), first("500 руб."))
    }

    /** Число без валюты суммой не считается. */
    @Test fun numberWithoutCurrencyIsNotAmount() {
        assertNull(first("код 1234"))
        assertNull(first("карта 4321, 12.12.2026"))
    }

    /** Цифры карты не прилипают к сумме. */
    @Test fun cardDigitsDoNotStickToAmount() {
        assertEquals(Money(25_000, "KZT"), first("Visa 1234 250 ₸"))
    }

    /** Несколько сумм по порядку. */
    @Test fun severalAmountsInOrder() {
        val all = AmountParser.findAll("Покупка 2 450 ₸. Доступно: 15 300,50 ₸").map { it.money.minor }
        assertEquals(listOf(245_000L, 1_530_050L), all)
    }
}

class MerchantNormalizerTest {
    /** Пример из спеки. */
    @Test fun specExample() =
        assertEquals("MAGNUM CASH&CARRY", MerchantNormalizer.key("MAGNUM CASH&CARRY ALMATY KZ"))

    /** Хвосты и правовые формы. */
    @Test fun tailsAndLegalForms() {
        assertEquals("TECHNODOM", MerchantNormalizer.key("ТОО \"Technodom\" Астана"))
        assertEquals("SMALL", MerchantNormalizer.key("  small  *12345 "))
        assertEquals("COFFEE BOOM", MerchantNormalizer.key("Coffee Boom 000123456 ALMATY KAZ"))
        assertEquals("ИВАНОВ", MerchantNormalizer.key("ИП Иванов"))
        assertEquals("GLOVO", MerchantNormalizer.key("Glovo LLP"))
    }

    /** Не превращается в пустоту. */
    @Test fun neverBecomesEmpty() {
        assertEquals("ALMATY", MerchantNormalizer.key("Almaty"))
        assertNull(MerchantNormalizer.key("   "))
        assertNull(MerchantNormalizer.key(null))
    }
}

class ParsersTest {
    private fun parse(n: com.badrabbit.smartwallet.domain.RawNotification): ParseResult? =
        testKindOf(n.packageName, n.channelId)?.let { Parsers.forKind(it).parse(n) }

    /** Все образцы пушей разбираются как ожидается. */
    @Test fun allSamplesParseAsExpected() {
        val errors = SAMPLES.mapNotNull { s ->
            val result = parse(raw(s.pkg, s.title, s.text, s.bigText, channel = s.channel))
            val ok = when (val e = s.expect) {
                Expect.Dropped -> result == null
                Expect.Ignored -> result is ParseResult.Ignored
                Expect.Failed -> result is ParseResult.Failed
                is Expect.Tx -> result is ParseResult.Parsed && result.tx.let {
                    it.kind == e.kind && it.amountMinor == e.amountMinor && it.currency == e.currency &&
                        (e.merchant == null || it.merchantRaw == e.merchant) && (e.card == null || it.cardMask == e.card)
                }
            }
            if (ok) null else "${s.name}: ожидали ${s.expect}, получили $result"
        }
        if (errors.isNotEmpty()) fail(errors.joinToString("\n"))
    }

    /** Время операции берётся из уведомления. */
    @Test fun occurredAtComesFromNotification() {
        val n = raw(KASPI, "Kaspi Gold", "Покупка 100 ₸. SHOP")
        assertEquals(n.postTime, (parse(n) as ParseResult.Parsed).tx.occurredAt)
    }

    /** Один и тот же текст читается по-разному в зависимости от вида источника, а не от пакета. */
    @Test fun parserIsChosenByKindNotPackage() {
        val n = raw("any.app", "Magnum", "1 250 ₸ с карты Gold")
        assertTrue(Parsers.forKind(SourceKind.WALLET).parse(n) is ParseResult.Parsed)
        assertTrue(Parsers.forKind(SourceKind.BANK).parse(n) !is ParseResult.Parsed)
    }
}

class CategorizerTest {
    private val rules = listOf(
        MerchantRuleEntity(1, "MAGNUM", MatchType.PREFIX, categoryId = 1),
        MerchantRuleEntity(2, "MAGNUM CASH&CARRY", MatchType.EXACT, categoryId = 2),
        MerchantRuleEntity(3, "TAXI|YANDEX GO", MatchType.REGEX, categoryId = 3),
        MerchantRuleEntity(4, "([", MatchType.REGEX, categoryId = 4),
        MerchantRuleEntity(5, "MAG", MatchType.PREFIX, categoryId = 5, priority = 10),
    )

    /** Порядок - точное, префикс, регулярка, иначе без категории. */
    @Test fun orderExactPrefixRegexElseNone() {
        assertEquals(2L, Categorizer.categorize("MAGNUM CASH&CARRY", rules))
        assertEquals(5L, Categorizer.categorize("MAGNUM EXPRESS", rules)) // выше приоритет
        assertEquals(3L, Categorizer.categorize("YANDEX GO", rules))
        assertNull(Categorizer.categorize("UNKNOWN", rules))
        assertNull(Categorizer.categorize(null, rules))
    }
}

class DeduplicatorTest {
    private fun tx(source: String, at: Long, merchant: String? = null, card: String? = null, id: Long = 0, raw: Long = id) =
        TransactionEntity(
            id = id, rawIds = listOf(raw), source = source, kind = TxKind.PURCHASE, amountMinor = 125_000, currency = "KZT",
            merchantRaw = merchant, merchantKey = merchant?.uppercase(), cardMask = card, occurredAt = at, categoryId = null,
        )

    /** Банк и wallet склеиваются, поля от банка, время раннее. */
    @Test fun bankAndWalletMergeBankFieldsEarliestTime() {
        val wallet = tx("WALLET:w", 1_000_000, "Magnum", "1234", id = 1)
        val bank = tx("BANK:k", 1_060_000, "MAGNUM CASH&CARRY", null, id = 0, raw = 2)
        val target = Deduplicator.findTarget(bank, listOf(wallet))
        assertNotNull(target)
        val merged = Deduplicator.merge(target!!, bank)
        assertEquals(1L, merged.id)
        assertEquals("BANK:k", merged.source)
        assertEquals("MAGNUM CASH&CARRY", merged.merchantRaw)
        assertEquals("1234", merged.cardMask) // у банка маски нет — берём от Wallet
        assertEquals(1_000_000L, merged.occurredAt)
        assertEquals(listOf(1L, 2L), merged.rawIds)
        assertEquals(listOf("WALLET:w", "BANK:k"), merged.mergedSources)
    }

    /** Wallet после банка не затирает поля банка. */
    @Test fun walletAfterBankKeepsBankFields() {
        val bank = tx("BANK:k", 1_000_000, "MAGNUM CASH&CARRY", null, id = 1)
        val wallet = tx("WALLET:w", 1_030_000, "Magnum", "1234", raw = 2)
        val merged = Deduplicator.merge(Deduplicator.findTarget(wallet, listOf(bank))!!, wallet)
        assertEquals("BANK:k", merged.source)
        assertEquals("MAGNUM CASH&CARRY", merged.merchantRaw)
        assertEquals("1234", merged.cardMask)
    }

    /** Один источник, другое окно, другая сумма - не склеиваются. */
    @Test fun sameSourceOrOutOfWindowOrOtherAmountDoNotMerge() {
        val bank = tx("BANK:k", 1_000_000, id = 1)
        assertNull(Deduplicator.findTarget(tx("BANK:k", 1_010_000), listOf(bank)))
        assertNull(Deduplicator.findTarget(tx("WALLET:w", 1_000_000 + Deduplicator.WINDOW_MS + 1), listOf(bank)))
        assertNull(Deduplicator.findTarget(tx("WALLET:w", 1_000_000).copy(amountMinor = 1), listOf(bank)))
        assertNull(Deduplicator.findTarget(tx("WALLET:w", 1_000_000).copy(kind = TxKind.REFUND), listOf(bank)))
        assertNotNull(Deduplicator.findTarget(tx("WALLET:w", 1_000_000 + Deduplicator.WINDOW_MS), listOf(bank)))
    }

    /** Третий пуш того же источника не цепляется к уже склеенной. */
    @Test fun thirdPushOfSameSourceDoesNotAttach() {
        val merged = tx("BANK:k", 1_000_000, id = 1).copy(mergedSources = listOf("WALLET:w", "BANK:k"))
        assertNull(Deduplicator.findTarget(tx("WALLET:w", 1_010_000), listOf(merged)))
    }
}

class SummaryTest {
    private val food = CategoryEntity(1, "Продукты", "shopping_cart", 0)
    private val transfers = CategoryEntity(2, "Переводы", "sync_alt", 0, countsAsSpending = false)

    private fun row(kind: TxKind, amount: Long, cat: CategoryEntity? = null, merchant: String? = "SHOP", card: String? = "1234", cur: String = "KZT") =
        TxRow(TransactionEntity(0, emptyList(), "BANK:k", listOf("BANK:k"), kind, amount, cur, merchant, merchant, card, 0, cat?.id), cat)

    /** Что считается тратой. */
    @Test fun whatCountsAsSpending() {
        val rows = listOf(
            row(TxKind.PURCHASE, 10_000, food),
            row(TxKind.FEE, 500),
            row(TxKind.REFUND, 2_000, food),
            row(TxKind.TRANSFER_OUT, 7_000),
            row(TxKind.TRANSFER_OUT, 9_000, transfers), // категория «не трата»
            row(TxKind.TRANSFER_IN, 100_000),
            row(TxKind.CASHBACK, 300),
            row(TxKind.TOPUP, 50_000),
            row(TxKind.OWN_TRANSFER, 50_000),
            row(TxKind.DECLINED, 99_000),
        )
        val on = SummaryCalculator.summarize(rows, emptyList(), transferOutIsSpending = true).single()
        assertEquals(10_000L + 500 - 2_000 + 7_000, on.totalMinor)
        // Поступления: входящий перевод, кэшбэк и пополнение; отказ не попадает ни в траты, ни в поступления.
        assertEquals(100_000L + 300 + 50_000, on.incomeMinor)
        assertEquals(3, on.incomeCount)
        val off = SummaryCalculator.summarize(rows, emptyList(), transferOutIsSpending = false).single()
        assertEquals(10_000L + 500 - 2_000, off.totalMinor)
    }

    /** Период только с отказом и поступлением: трат ноль, отказ нигде не учтён. */
    @Test fun declinedIsNeverCounted() {
        val s = SummaryCalculator.summarize(listOf(row(TxKind.DECLINED, 99_000), row(TxKind.TRANSFER_IN, 5_000, merchant = "Иван И")), emptyList(), true).single()
        assertEquals(0L, s.totalMinor)
        assertEquals(5_000L, s.incomeMinor)
        assertEquals(listOf("Иван И" to 5_000L), s.incomeBySender.map { it.label to it.amountMinor })
        assertEquals(emptyList<Any>(), SummaryCalculator.summarize(listOf(row(TxKind.DECLINED, 99_000)), emptyList(), true))
    }

    /** Разбивки и сравнение с прошлым периодом. */
    @Test fun breakdownsAndPreviousPeriod() {
        val rows = listOf(
            row(TxKind.PURCHASE, 10_000, food, "MAGNUM", "1234"),
            row(TxKind.PURCHASE, 5_000, food, "SMALL", "5678"),
            row(TxKind.PURCHASE, 3_000, null, "MAGNUM", null),
            row(TxKind.PURCHASE, 999, null, "STEAM", "1234", "USD"),
        )
        val prev = listOf(row(TxKind.PURCHASE, 20_000, food))
        val result = SummaryCalculator.summarize(rows, prev, true)
        assertEquals(listOf("KZT", "USD"), result.map { it.currency })
        val kzt = result[0]
        assertEquals(18_000L, kzt.totalMinor)
        assertEquals(20_000L, kzt.previousTotalMinor)
        assertEquals(listOf(15_000L, 3_000L), kzt.byCategory.map { it.amountMinor })
        assertEquals(SummaryCalculator.NO_CATEGORY, kzt.byCategory[1].label)
        assertEquals(mapOf("•••• 1234" to 10_000L, "•••• 5678" to 5_000L, SummaryCalculator.NO_CARD to 3_000L), kzt.byCard.associate { it.label to it.amountMinor })
        assertEquals("MAGNUM" to 13_000L, kzt.topMerchants[0].let { it.label to it.amountMinor })
        assertEquals(999L, result[1].totalMinor)
    }
}

class ExportTest {
    /** Csv экранируется, сумма без double. */
    @Test fun csvIsEscapedAmountWithoutDouble() {
        val cat = CategoryEntity(1, "Кафе, рестораны", "restaurant", 0)
        val tx = TransactionEntity(7, listOf(1), "BANK:k", listOf("WALLET:w", "BANK:k"), TxKind.PURCHASE, 125_050, "KZT",
            "Кафе \"У дома\"", "КАФЕ У ДОМА", "1234", 1_765_700_000_000, 1, note = "обед")
        val out = StringWriter().also { Export.writeTransactionsCsv(listOf(TxRow(tx, cat)), it) }.toString()
        val line = out.lines()[1]
        assertTrue(line, line.startsWith("7,2025-12-14 "))
        assertTrue(line, line.contains(",purchase,1250.50,KZT,\"Кафе \"\"У дома\"\"\",КАФЕ У ДОМА,1234,\"Кафе, рестораны\",WALLET:w+BANK:k,0,обед"))
        assertEquals("-0.05", Export.plainAmount(-5))
    }

    /** Выгрузка в Excel: два листа, уведомление стоит рядом с операцией, которой оно стало. */
    @Test fun workbookHasStatementAndNotifications() {
        val cat = CategoryEntity(1, "Продукты", "shopping_cart", 0)
        val tx = TransactionEntity(7, listOf(11), "BANK:kz.bank", listOf("BANK:kz.bank"), TxKind.PURCHASE, 125_050, "KZT",
            "Лавка <у дома> & Ко", "ЛАВКА", "1234", 1_765_700_000_000, 1, accountId = 3, availableMinor = 9_000_000)
        val taken = com.badrabbit.smartwallet.data.RawNotificationEntity(11, "kz.bank", null, "Банк", "Покупка 1 250,50 ₸", null, null, 1_765_700_000_000, "k1",
            com.badrabbit.smartwallet.domain.ParseStatus.PARSED)
        val skipped = com.badrabbit.smartwallet.data.RawNotificationEntity(12, "kz.bank", null, "Банк", "Скидки до 50%", null, null, 1_765_700_100_000, "k2",
            com.badrabbit.smartwallet.domain.ParseStatus.IGNORED, parseNote = "реклама")
        val bytes = java.io.ByteArrayOutputStream().also {
            Export.writeWorkbook(listOf(TxRow(tx, cat)), listOf(skipped, taken), mapOf(3L to "Основной"), { "Мой банк" }, it)
        }.toByteArray()
        java.io.File("build").apply { mkdirs() }.resolve("export-sample.xlsx").writeBytes(bytes)
        val files = HashMap<String, String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) { val e = zip.nextEntry ?: break; files[e.name] = zip.readBytes().toString(Charsets.UTF_8) }
        }
        assertTrue(files.getValue("xl/workbook.xml").contains("name=\"Выписка\""))
        assertTrue(files.getValue("xl/workbook.xml").contains("name=\"Уведомления\""))
        val statement = files.getValue("xl/worksheets/sheet1.xml")
        assertTrue(statement, statement.contains("<v>-1250.50</v>"))
        assertTrue(statement, statement.contains("Лавка &lt;у дома&gt; &amp; Ко"))
        assertTrue(statement, statement.contains("Основной") && statement.contains("Мой банк") && statement.contains("<v>90000.00</v>"))
        val notes = files.getValue("xl/worksheets/sheet2.xml")
        assertTrue(notes, notes.contains("Покупка 1 250,50 ₸") && notes.contains("Записано") && notes.contains("<v>-1250.50</v>"))
        assertTrue(notes, notes.contains("Скидки до 50%") && notes.contains("Пропущено: не операция") && notes.contains("реклама"))
        // Файл должен быть правильным XML: его открывает Excel, а он ошибок не прощает.
        for ((name, body) in files) javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(body.byteInputStream()).also { assertNotNull(name, it) }
    }

    @Test fun appPickerFiltersByNameAndPackage() {
        val apps = listOf(
            com.badrabbit.smartwallet.ui.InstalledApp("kz.bank.one", "Первый банк"),
            com.badrabbit.smartwallet.ui.InstalledApp("com.example.maps", "Карты"),
        )
        org.junit.Assert.assertEquals(2, com.badrabbit.smartwallet.ui.filterApps(apps, " ").size)
        org.junit.Assert.assertEquals("kz.bank.one", com.badrabbit.smartwallet.ui.filterApps(apps, "банк").single().packageName)
        org.junit.Assert.assertEquals("Карты", com.badrabbit.smartwallet.ui.filterApps(apps, "MAPS").single().label)
    }
}
