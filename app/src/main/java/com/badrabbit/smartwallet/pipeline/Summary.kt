package com.badrabbit.smartwallet.pipeline

import com.badrabbit.smartwallet.data.CategoryEntity
import com.badrabbit.smartwallet.data.TransactionEntity

/** Транзакция вместе со своей категорией. */
data class TxRow(val tx: TransactionEntity, val category: CategoryEntity?)

data class Slice(val key: String, val label: String, val amountMinor: Long, val categoryId: Long? = null)

data class CurrencySummary(
    val currency: String,
    val totalMinor: Long,
    val previousTotalMinor: Long,
    val byCategory: List<Slice>,
    val byCard: List<Slice>,
    val topMerchants: List<Slice>,
    val count: Int,
    /** Поступления: входящие переводы, пополнения, кэшбэк. */
    val incomeMinor: Long = 0,
    val previousIncomeMinor: Long = 0,
    val incomeBySender: List<Slice> = emptyList(),
    val incomeCount: Int = 0,
)

/** Итоги за период (спека §9). Вся арифметика — в целых числах. */
object SummaryCalculator {
    const val NO_CATEGORY = "Без категории"
    const val NO_CARD = "Без счёта"

    /**
     * Вклад операции в траты со знаком: покупка +, возврат −, остальное 0.
     * Категория с выключенным «считать тратой» обнуляет вклад.
     */
    fun spending(row: TxRow, transferOutIsSpending: Boolean): Long {
        if (row.category?.countsAsSpending == false) return 0
        return row.tx.amountMinor * row.tx.kind.spendingSign(transferOutIsSpending)
    }

    /**
     * Траты в тенге по дням с [from] по [to] включительно. Возврат уменьшает траты своего дня,
     * но ниже нуля день не опускается: столбик не может быть отрицательным.
     */
    fun byDay(rows: List<TxRow>, from: java.time.LocalDate, to: java.time.LocalDate, transferOutIsSpending: Boolean): List<Long> {
        val sums = HashMap<java.time.LocalDate, Long>()
        for (r in rows) {
            if (r.tx.currency != "KZT") continue
            val day = java.time.Instant.ofEpochMilli(r.tx.occurredAt).atZone(ALMATY).toLocalDate()
            if (day < from || day > to) continue
            sums.merge(day, spending(r, transferOutIsSpending), Long::plus)
        }
        return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.map { (sums[it] ?: 0).coerceAtLeast(0) }.toList()
    }

    /** Поступление по операции: сумма для входящего перевода, пополнения и кэшбэка, иначе 0. Отказы не считаются нигде. */
    fun income(row: TxRow): Long = if (row.tx.kind.isIncome) row.tx.amountMinor else 0

    fun summarize(
        current: List<TxRow>,
        previous: List<TxRow>,
        transferOutIsSpending: Boolean,
        topN: Int = 10,
        /** Названия счетов по id. Банк часто не пишет номер карты, поэтому разбивка идёт по счёту, а карта — запасной вариант. */
        accountNames: Map<Long, String> = emptyMap(),
    ): List<CurrencySummary> {
        val prevTotals = previous.groupBy { it.tx.currency }
            .mapValues { (_, rows) -> rows.sumOf { spending(it, transferOutIsSpending) } }
        val prevIncome = previous.groupBy { it.tx.currency }.mapValues { (_, rows) -> rows.sumOf(::income) }
        val byCurrency = current.groupBy { it.tx.currency }
            .filterValues { rows -> rows.any { spending(it, transferOutIsSpending) != 0L || income(it) != 0L } }
        return (byCurrency.keys + prevTotals.filterValues { it != 0L }.keys).distinct().map { currency ->
            val incomes = byCurrency[currency].orEmpty().filter { income(it) != 0L }
            val rows = byCurrency[currency].orEmpty()
                .map { it to spending(it, transferOutIsSpending) }
                .filter { it.second != 0L }

            fun slices(keyOf: (TxRow) -> Triple<String, String, Long?>) = rows
                .groupBy({ keyOf(it.first) }, { it.second })
                .map { (k, amounts) -> Slice(k.first, k.second, amounts.sum(), k.third) }
                .sortedByDescending { it.amountMinor }

            CurrencySummary(
                currency = currency,
                totalMinor = rows.sumOf { it.second },
                previousTotalMinor = prevTotals[currency] ?: 0,
                byCategory = slices { r ->
                    val c = r.category
                    if (c == null) Triple("none", NO_CATEGORY, null) else Triple("c${c.id}", c.name, c.id)
                },
                byCard = slices { r ->
                    val account = r.tx.accountId?.let { id -> accountNames[id]?.let { Triple("a$id", it, null) } }
                    account ?: r.tx.cardMask?.let { Triple(it, "•••• $it", null) } ?: Triple("none", NO_CARD, null)
                },
                topMerchants = slices { r ->
                    val name = r.tx.merchantKey ?: r.tx.merchantRaw ?: "—"
                    Triple(name, name, null)
                }.take(topN),
                count = rows.size,
                incomeMinor = incomes.sumOf(::income),
                previousIncomeMinor = prevIncome[currency] ?: 0,
                incomeBySender = incomes
                    .groupBy { it.tx.merchantRaw?.ifBlank { null } ?: it.tx.kind.title }
                    .map { (name, list) -> Slice(name, name, list.sumOf(::income)) }
                    .sortedByDescending { it.amountMinor }.take(topN),
                incomeCount = incomes.size,
            )
        }.sortedWith(compareByDescending<CurrencySummary> { it.currency == "KZT" }.thenByDescending { it.totalMinor })
    }
}
