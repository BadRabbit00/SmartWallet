package com.badrabbit.smartwallet

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.PlanEntity
import com.badrabbit.smartwallet.data.Repository
import com.badrabbit.smartwallet.data.Settings
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.PlanType
import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.pipeline.ALMATY
import com.badrabbit.smartwallet.pipeline.Money
import com.badrabbit.smartwallet.pipeline.Pipeline
import com.badrabbit.smartwallet.pipeline.TxRow
import com.badrabbit.smartwallet.service.Reminders
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Деньги: остатки по счетам, сверка с банком, наличные, обязательное, свободное и ожидаемое. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class MoneyTest {
    private val today = LocalDate.of(2026, 12, 15)
    private fun at(day: LocalDate, hour: Int = 10) = day.atTime(hour, 0).atZone(ALMATY).toInstant().toEpochMilli()
    private val t0 = at(LocalDate.of(2026, 12, 1), 0)

    private val bank = AccountEntity(id = 1, name = "Kaspi.kz", kind = AccountKind.BANK, packageName = KASPI, openingMinor = 10_000_000, openingAt = t0)
    private val cash = AccountEntity(id = 2, name = "Наличные", kind = AccountKind.CASH, openingMinor = 500_000, openingAt = t0)
    private var nextId = 1L

    private fun tx(
        day: Int, tenge: Long, kind: TxKind = TxKind.PURCHASE, account: Long? = 1, to: Long? = null, available: Long? = null,
        merchant: String? = null, category: Long? = null, month: Int = 12,
    ) = TransactionEntity(
        id = nextId++, source = "BANK:$KASPI", kind = kind, amountMinor = tenge * 100, currency = "KZT", merchantRaw = merchant,
        merchantKey = merchant, cardMask = null, occurredAt = at(LocalDate.of(2026, month, day)), categoryId = category,
        accountId = account, toAccountId = to, availableMinor = available?.times(100),
    )

    private fun compute(txs: List<TransactionEntity>, plans: List<PlanEntity> = emptyList(), cats: List<CategoryEntity> = emptyList(), day: LocalDate = today) =
        Money.compute(listOf(bank, cash), txs.map { t -> TxRow(t, cats.firstOrNull { it.id == t.categoryId }) }, cats, plans, day, 1, true)

    @Test fun balanceIsCountedByTheAppAndWithdrawalMovesMoneyToCash() {
        val s = compute(
            listOf(
                tx(2, 3_000), tx(3, 20_000, TxKind.TRANSFER_IN), tx(4, 1_000, TxKind.REFUND), tx(5, 7_000, TxKind.DECLINED),
                tx(6, 10_000, TxKind.WITHDRAWAL, to = 2), tx(7, 2_000, account = 2), tx(8, 500, TxKind.FEE),
                tx(25, 9_999, month = 11), // до начальной суммы — не считается
            ),
        )
        assertEquals(10_750_000L, s.accounts[0].balanceMinor) // 100000 − 3000 + 20000 + 1000 − 10000 − 500
        assertEquals(1_300_000L, s.accounts[1].balanceMinor) // 5000 + 10000 снятых − 2000
        assertEquals(12_050_000L, s.totalMinor)
        assertEquals(0L, s.accounts[0].discrepancyMinor) // банк ничего не писал — сверять не с чем
    }

    @Test fun bankBalanceIsOnlyACheck() {
        // Банк пишет 95 000 после покупки на 3 000: значит, 2 000 где-то потеряны (оплата по QR без уведомления).
        val txs = listOf(tx(2, 3_000, available = 95_000), tx(3, 1_000))
        val a = compute(txs).accounts[0]
        assertEquals(9_600_000L, a.balanceMinor) // остаток считаем сами
        assertEquals(-200_000L, a.discrepancyMinor)
        val reminder = Reminders.due(compute(txs), today).single()
        assertTrue(reminder.text, reminder.text.contains("забыли отметить траты") && reminder.text.contains("Kaspi.kz") && reminder.text.contains(com.badrabbit.smartwallet.ui.money(200_000, "KZT")))
        // Пропущенную трату добавили задним числом — расхождение ушло.
        assertEquals(0L, compute(txs + tx(1, 2_000)).accounts[0].discrepancyMinor)
    }

    @Test fun freeMoneyIsWhatIsLeftAboveMandatory() {
        val rent = PlanEntity(id = 1, type = PlanType.MANDATORY, name = "Коммуналка", amountMinor = 3_000_000, dayOfMonth = 5, merchantKey = "ALSECO")
        val phone = PlanEntity(id = 2, type = PlanType.MANDATORY, name = "Связь", amountMinor = 500_000, dayOfMonth = 18)
        val s = compute(emptyList(), listOf(rent, phone))
        assertEquals(10_500_000L, s.totalMinor)
        assertEquals(3_500_000L, s.reservedMinor)
        assertEquals(7_000_000L, s.freeMinor)
        assertEquals(LocalDate.of(2026, 12, 18), s.mandatory.first { it.plan.id == 2L }.date)

        // Коммуналку оплатили — приложение видит это по получателю; связь отметили вручную.
        val paid = compute(listOf(tx(4, 30_000, merchant = "ALSECO")), listOf(rent, phone.copy(doneDay = today.toEpochDay())))
        assertEquals(0L, paid.reservedMinor)
        assertEquals(7_500_000L, paid.freeMinor)
        // В новом месяце обязательные снова откладываются.
        assertEquals(3_500_000L, compute(listOf(tx(4, 30_000, merchant = "ALSECO")), listOf(rent, phone.copy(doneDay = today.toEpochDay())), day = LocalDate.of(2027, 1, 2)).reservedMinor)
    }

    @Test fun mandatoryPaymentIsPaidInPartsAndCanVary() {
        // Постоянный платёж на 160 000 вносится частями по 40 000: откладывается остаток.
        val food = PlanEntity(id = 1, type = PlanType.MANDATORY, name = "Заказ продуктов", amountMinor = 16_000_000, merchantKey = "МАМА")
        fun part(day: Int, plan: Long? = 1) = tx(day, 40_000, TxKind.TRANSFER_OUT, merchant = "МАМА").copy(planId = plan)
        // Перевод тому же человеку без отметки в счёт платежа не идёт.
        assertEquals(16_000_000L, compute(listOf(part(2, plan = null)), listOf(food)).reservedMinor)
        val two = compute(listOf(part(2), part(9)), listOf(food))
        assertEquals(8_000_000L, two.reservedMinor)
        assertEquals(8_000_000L, two.mandatory.single().paidMinor)
        assertTrue(two.mandatory.single().open)
        val all = compute(listOf(part(2), part(9), part(12), part(14)), listOf(food))
        assertEquals(0L, all.reservedMinor)
        assertEquals(false, all.mandatory.single().open)

        // Меняющийся платёж: от 35 000 до 45 000. Откладывается верхний порог, закрывается на нижнем.
        val rent = PlanEntity(id = 2, type = PlanType.MANDATORY, name = "Коммуналка", amountMinor = 3_500_000, variable = true, maxMinor = 4_500_000)
        fun dad(tenge: Long) = tx(3, tenge, TxKind.TRANSFER_OUT, merchant = "ПАПА").copy(planId = 2)
        assertEquals(4_500_000L, compute(emptyList(), listOf(rent)).reservedMinor)
        assertEquals(2_500_000L, compute(listOf(dad(20_000)), listOf(rent)).reservedMinor)
        assertEquals(0L, compute(listOf(dad(20_000), dad(20_000)), listOf(rent)).reservedMinor) // 40 000 ≥ «от» — оплачено
        // Без верхнего порога откладывается нижний.
        assertEquals(3_500_000L, compute(emptyList(), listOf(rent.copy(maxMinor = null))).reservedMinor)
    }

    @Test fun noFreeMoneyWhenMandatoryIsBigger() {
        val s = compute(emptyList(), listOf(PlanEntity(id = 1, type = PlanType.MANDATORY, name = "Ипотека", amountMinor = 15_000_000)))
        assertEquals(0L, s.freeMinor)
        assertEquals(4_500_000L, s.shortfallMinor)
        assertEquals(0L, s.perDayMinor)
    }

    @Test fun mandatoryCategoryReservesItsLimit() {
        val food = CategoryEntity(id = 7, name = "Продукты", icon = "shopping_cart", color = 1, limitMinor = 8_000_000, mandatory = true)
        val s = compute(listOf(tx(3, 30_000, category = 7)), cats = listOf(food))
        assertEquals(5_000_000L, s.categoryReserves.single().reserveMinor) // 80 000 − 30 000 потраченных
        assertEquals(10_500_000L - 3_000_000 - 5_000_000, s.freeMinor)
    }

    @Test fun reminderComesThreeDaysBeforeDueDate() {
        val phone = PlanEntity(id = 2, type = PlanType.MANDATORY, name = "Связь", amountMinor = 500_000, dayOfMonth = 18)
        assertEquals(1, Reminders.due(compute(emptyList(), listOf(phone)), today).size) // 15-е, срок 18-го
        assertEquals(0, Reminders.due(compute(emptyList(), listOf(phone), day = today.minusDays(1)), today.minusDays(1)).size)
        assertEquals(0, Reminders.due(compute(emptyList(), listOf(phone.copy(doneDay = today.toEpochDay()))), today).size)
    }

    @Test fun expectedMoneyIsGreyAndNotFree() {
        val first = PlanEntity(id = 1, type = PlanType.SALARY, name = "Работа", amountMinor = 30_000_000, dayOfMonth = 5, merchantKey = "ТОО РОМАШКА")
        val second = PlanEntity(id = 2, type = PlanType.SALARY, name = "Подработка", amountMinor = 10_000_000, dayOfMonth = 10)
        val debt = PlanEntity(id = 3, type = PlanType.EXPECTED, name = "Вернут долг", amountMinor = 2_000_000, dueDay = today.plusDays(4).toEpochDay())
        // Первая зарплата пришла 4-го, вторая ещё нет.
        val s = compute(listOf(tx(4, 300_000, TxKind.TOPUP, merchant = "ТОО РОМАШКА")), listOf(first, second, debt))
        val dates = s.incomes.associate { it.plan.id to it.date }
        assertEquals(LocalDate.of(2027, 1, 5), dates[1L]) // следующая
        assertEquals(LocalDate.of(2026, 12, 10), dates[2L]) // опаздывает
        assertEquals(today.plusDays(4), dates[3L])
        assertEquals(42_000_000L, s.greyMinor)
        assertEquals(s.totalMinor, s.freeMinor) // серые деньги в свободные не входят
        assertEquals(today.plusDays(4), s.perDayUntil)
        assertEquals(s.freeMinor / 4, s.perDayMinor)
        // Вторую отметили полученной — теперь ждём январскую.
        val next = compute(emptyList(), listOf(second.copy(doneDay = today.toEpochDay())))
        assertEquals(LocalDate.of(2027, 1, 10), next.incomes.single().date)
    }

    /** Конвейер: счёт банка создаётся сам, первый остаток берётся из «Доступно», снятие уходит в наличные. */
    @Test fun pipelineAssignsAccountsAndSeedsBalanceFromBank() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val pipeline = Pipeline(db, { "Kaspi.kz" }, ::testKindOf)
        val repo = Repository(db, Settings(context), pipeline)
        val now = 1_765_700_000_000
        repo.seedDefaults(now - 1)

        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка: 1 000 ₸ без остатка", at = now, key = "a"))
        var kaspi = db.accountDao().all().single { it.kind == AccountKind.BANK }
        assertEquals("Kaspi Gold", kaspi.name) // счёт называется как продукт в заголовке уведомления
        assertNull(kaspi.openingMinor) // остаток пока неизвестен
        // Карта привязана к счёту: только так оплата из кошелька склеивается с уведомлением банка.
        db.cardDao().upsert(com.badrabbit.smartwallet.data.CardEntity(accountId = kaspi.id, name = "Kaspi Gold", mask = "1234"))

        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка: 12 450 ₸ MAGNUM Доступно: 215 300 ₸", at = now + 60_000, key = "b"))
        pipeline.ingest(raw(WALLET, "Magnum", "12 450,00 ₸ с карты Kaspi Gold ••1234", at = now + 120_000, key = "c", channel = PURCHASES))
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Снятие: 20 000 ₸ Банкомат Доступно: 195 300 ₸", at = now + 180_000, key = "d"))
        pipeline.ingest(raw(WALLET, "Coffee", "1 300,00 ₸ с карты Kaspi Gold ••1234", at = now + 40 * 60_000, key = "e", channel = PURCHASES))

        val txs = db.transactionDao().all()
        assertEquals(4, txs.size) // покупка из кошелька склеилась с банковской
        assertTrue(txs.all { it.accountId == kaspi.id }) // кошелёк без банка — по той же карте
        val cashId = db.accountDao().all().single { it.kind == AccountKind.CASH }.id
        assertEquals(cashId, txs.single { it.kind == TxKind.WITHDRAWAL }.toAccountId)

        val state = repo.moneyNow()
        assertEquals(19_400_000L, state.accounts.first { it.account.id == kaspi.id }.balanceMinor) // 195 300 − 1 300
        assertEquals(2_000_000L, state.accounts.first { it.account.id == cashId }.balanceMinor)
        assertEquals(0L, state.accounts.first { it.account.id == kaspi.id }.discrepancyMinor)

        // Банк сообщает остаток меньше расчётного: видно расхождение; принимаем остаток банка.
        pipeline.ingest(raw(KASPI, "Kaspi Gold", "Покупка: 700 ₸ KIOSK Доступно: 190 000 ₸", at = now + 60 * 60_000, key = "f"))
        assertEquals(-330_000L, repo.moneyNow().accounts.first { it.account.id == kaspi.id }.discrepancyMinor)
        repo.acceptBankBalance(kaspi.id)
        kaspi = db.accountDao().byId(kaspi.id)!!
        val after = repo.moneyNow().accounts.first { it.account.id == kaspi.id }
        assertEquals(19_000_000L, after.balanceMinor)
        assertEquals(0L, after.discrepancyMinor)

        // У другого продукта того же банка свой остаток и свой счёт: сверка Gold от него не страдает.
        pipeline.ingest(raw(KASPI, "Kaspi Red", "Покупка: 5 000 ₸ SHOP Доступно: 45 000 ₸", at = now + 70 * 60_000, key = "g"))
        val red = db.accountDao().all().single { it.product == "Kaspi Red" }
        assertEquals(4_500_000L, repo.moneyNow().accounts.first { it.account.id == red.id }.balanceMinor)
        assertEquals(0L, repo.moneyNow().accounts.first { it.account.id == kaspi.id }.discrepancyMinor)

        // Карта запомнилась сама, когда уведомление кошелька склеилось с банковским.
        assertEquals(kaspi.id, db.cardDao().byMask("1234")!!.accountId)
        // Вторая карта заведена вручную на другой счёт: оплата через кошелёк по ней идёт туда,
        // и банковское уведомление без названия продукта склеивается с ней, а не плодит новый счёт.
        repo.saveCard(com.badrabbit.smartwallet.data.CardEntity(accountId = red.id, name = "Kaspi Red", mask = "7777"))
        pipeline.ingest(raw(WALLET, "Shop", "900,00 ₸ с карты ••7777", at = now + 80 * 60_000, key = "h", channel = PURCHASES))
        assertEquals(red.id, db.transactionDao().all().last().accountId)

        // Зарплата наличными: «Получено» с записью в наличные.
        repo.savePlan(PlanEntity(type = PlanType.SALARY, name = "Подработка", amountMinor = 5_000_000, dayOfMonth = 10))
        repo.markPlanDone(db.planDao().all().single(), cashId)
        assertEquals(7_000_000L, repo.moneyNow().accounts.first { it.account.id == cashId }.balanceMinor)
        db.close()
    }
}
