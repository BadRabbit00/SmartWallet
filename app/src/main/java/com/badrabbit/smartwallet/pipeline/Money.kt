package com.badrabbit.smartwallet.pipeline

import com.badrabbit.smartwallet.data.AccountEntity
import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.PlanEntity
import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.PlanType
import com.badrabbit.smartwallet.domain.TxKind
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Счёт с остатком, который насчитало приложение. [bankSaysMinor] — что банк написал в последнем
 * уведомлении; [discrepancyMinor] — на сколько это расходится с нашим расчётом на тот же момент
 * (плюс — в банке больше, минус — меньше, 0 — сходится или сверять не с чем).
 */
data class AccountState(
    val account: AccountEntity,
    val balanceMinor: Long?,
    val bankSaysMinor: Long? = null,
    val bankSaidAt: Long? = null,
    val discrepancyMinor: Long = 0,
)

/**
 * План на сегодня. Для обязательного платежа [open] — ещё не оплачен в этом месяце, [date] — срок.
 * Для зарплаты и ожидаемого поступления [date] — когда ждём; такие всегда [open].
 */
data class PlanState(
    val plan: PlanEntity,
    val date: LocalDate?,
    val open: Boolean,
    /** Уже внесено в этом месяце (платёж можно вносить частями). */
    val paidMinor: Long = 0,
    /** Сколько ещё отложено под этот платёж; для поступлений — сколько ждём. */
    val leftMinor: Long = plan.amountMinor,
)

/** Сколько ещё отложено под обязательную категорию до конца месяца. */
data class CategoryReserve(val category: CategoryEntity, val reserveMinor: Long)

data class MoneyState(
    val accounts: List<AccountState> = emptyList(),
    /** Все деньги, что есть фактически: счета и наличные. */
    val totalMinor: Long = 0,
    val mandatory: List<PlanState> = emptyList(),
    val categoryReserves: List<CategoryReserve> = emptyList(),
    /** Обязательное, что ещё не оплачено: эти деньги трогать нельзя. */
    val reservedMinor: Long = 0,
    /** Свободные деньги: всё, что сверх обязательного. Ниже нуля не опускаются. */
    val freeMinor: Long = 0,
    /** Сколько не хватает на обязательное, если денег меньше, чем нужно. */
    val shortfallMinor: Long = 0,
    val incomes: List<PlanState> = emptyList(),
    /** «Серые» деньги: ожидаются, но ещё не пришли. В свободные не входят. */
    val greyMinor: Long = 0,
    /** Сколько свободных денег приходится на день до ближайшего поступления. */
    val perDayMinor: Long = 0,
    val perDayUntil: LocalDate? = null,
    /** Операции без счёта: в остатках они не участвуют. */
    val unassigned: Int = 0,
)

/** Деньги: остатки по счетам, сверка с банком, обязательное, свободное и ожидаемое. Только тенге, только целые числа. */
object Money {
    private const val KZT = "KZT"

    /** Зарплата считается пришедшей, если поступление было не раньше чем за неделю до срока и не позже трёх недель после. */
    private const val EARLY_DAYS = 7L
    private const val LATE_DAYS = 21L

    /** Как операция меняет остаток счёта [accountId]. */
    fun effect(tx: TransactionEntity, accountId: Long): Long {
        if (tx.currency != KZT) return 0
        var delta = 0L
        if (tx.accountId == accountId) delta += tx.amountMinor * tx.kind.balanceSign
        if (tx.toAccountId == accountId && tx.kind.movesBetweenAccounts) delta += tx.amountMinor
        return delta
    }

    fun accountState(account: AccountEntity, txs: List<TransactionEntity>): AccountState {
        val opening = account.openingMinor ?: return AccountState(account, null)
        val own = txs.filter { it.occurredAt >= account.openingAt && (it.accountId == account.id || it.toAccountId == account.id) }
        val balance = opening + own.sumOf { effect(it, account.id) }
        val order = compareBy<TransactionEntity>({ it.occurredAt }, { it.id })
        // Сверяем с последним остатком, который написал банк: считаем наш остаток на тот же момент.
        val ref = own.filter { it.availableMinor != null && it.accountId == account.id }.maxWithOrNull(order)
            ?: return AccountState(account, balance)
        val then = opening + own.filter { order.compare(it, ref) <= 0 }.sumOf { effect(it, account.id) }
        return AccountState(account, balance, ref.availableMinor, ref.occurredAt, ref.availableMinor!! - then)
    }

    private fun dayIn(month: LocalDate, day: Int) = month.withDayOfMonth(day.coerceIn(1, month.lengthOfMonth()))
    /** Последний уже наступивший срок для числа месяца [day]. */
    fun lastDue(today: LocalDate, day: Int): LocalDate = dayIn(today, day).takeIf { it <= today } ?: dayIn(today.minusMonths(1), day)

    private fun ms(day: LocalDate) = day.atStartOfDay(ALMATY).toInstant().toEpochMilli()

    /** Обязательный платёж в текущем месяце (с числа [startDay]): срок и оплачен ли. */
    fun mandatoryState(plan: PlanEntity, txs: List<TransactionEntity>, today: LocalDate, startDay: Int): PlanState {
        val start = Budget.periodStart(today, startDay)
        val end = Budget.periodEnd(start, startDay)
        val date = plan.dayOfMonth?.let { d -> dayIn(start, d).takeIf { it >= start } ?: dayIn(start.plusMonths(1), d) }
        val marked = plan.doneDay != null && plan.doneDay >= start.toEpochDay()
        // В счёт платежа идут операции, отмеченные вручную, и покупки у того же получателя.
        // Перевод человеку сам не засчитывается: папе можно перевести и не за коммуналку.
        val paid = txs.filter { it.occurredAt >= ms(start) && it.occurredAt < ms(end) && it.currency == KZT && it.kind.balanceSign < 0 }
            .filter { it.planId == plan.id || it.planId == null && plan.merchantKey != null && it.merchantKey == plan.merchantKey && it.kind != TxKind.TRANSFER_OUT }
            .sumOf { it.amountMinor }
        // Платёж закрыт, когда внесена вся сумма; при меняющейся сумме — когда внесён нижний порог.
        val open = !marked && paid < plan.amountMinor
        return PlanState(plan, date, open, paid, if (open) (plan.targetMinor - paid).coerceAtLeast(0) else 0)
    }

    /** Ближайшее поступление, которое ещё не пришло. */
    fun incomeState(plan: PlanEntity, txs: List<TransactionEntity>, today: LocalDate): PlanState {
        val day = plan.dayOfMonth ?: return PlanState(plan, plan.dueDay?.let(LocalDate::ofEpochDay), true)
        fun arrived(due: LocalDate): Boolean {
            val from = due.minusDays(EARLY_DAYS)
            val to = due.plusDays(LATE_DAYS)
            if (plan.doneDay != null && plan.doneDay >= from.toEpochDay() && plan.doneDay < to.toEpochDay()) return true
            return plan.merchantKey != null && txs.any {
                it.merchantKey == plan.merchantKey && it.kind.isIncome && it.occurredAt >= ms(from) && it.occurredAt < ms(to)
            }
        }
        val last = lastDue(today, day)
        var due = if (today < last.plusDays(LATE_DAYS) && !arrived(last)) last else dayIn(last.plusMonths(1), day)
        if (due > last && arrived(due)) due = dayIn(due.plusMonths(1), day)
        return PlanState(plan, due, true)
    }

    fun compute(
        accounts: List<AccountEntity>,
        rows: List<TxRow>,
        categories: List<CategoryEntity>,
        plans: List<PlanEntity>,
        today: LocalDate,
        startDay: Int,
        transferOutIsSpending: Boolean,
    ): MoneyState {
        val txs = rows.map { it.tx }
        val states = accounts.map { accountState(it, txs) }
        val total = states.sumOf { it.balanceMinor ?: 0 }

        val mandatory = plans.filter { it.type == PlanType.MANDATORY }.map { mandatoryState(it, txs, today, startDay) }
            .sortedWith(compareBy({ !it.open }, { it.date }))
        val start = Budget.periodStart(today, startDay)
        val end = Budget.periodEnd(start, startDay)
        val spent = Budget.spentByCategory(rows, start, end, transferOutIsSpending)
        val reserves = categories.filter { it.mandatory }.map { c ->
            val base = c.limitMinor ?: Budget.suggestLimit(Budget.averages(rows, c.id, today, transferOutIsSpending)) ?: 0
            CategoryReserve(c, (base - (spent[c.id] ?: 0)).coerceAtLeast(0))
        }
        val reserved = mandatory.sumOf { it.leftMinor } + reserves.sumOf { it.reserveMinor }

        val incomes = plans.filter { it.type.isIncome }.map { incomeState(it, txs, today) }.sortedBy { it.date }
        val left = total - reserved
        val free = left.coerceAtLeast(0)
        // Делим свободное на дни до ближайшего поступления; если его не ждём — до конца месяца.
        val until = incomes.mapNotNull { it.date }.filter { it > today }.minOrNull() ?: end
        val days = ChronoUnit.DAYS.between(today, until).coerceAtLeast(1)

        return MoneyState(
            accounts = states,
            totalMinor = total,
            mandatory = mandatory,
            categoryReserves = reserves,
            reservedMinor = reserved,
            freeMinor = free,
            shortfallMinor = (-left).coerceAtLeast(0),
            incomes = incomes,
            greyMinor = incomes.sumOf { it.plan.amountMinor },
            perDayMinor = free / days,
            perDayUntil = until,
            unassigned = txs.count { it.accountId == null && it.currency == KZT && it.kind.balanceSign != 0 },
        )
    }
}
