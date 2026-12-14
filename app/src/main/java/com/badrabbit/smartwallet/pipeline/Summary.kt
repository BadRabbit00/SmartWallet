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
)

/** Итоги за период (спека §9). Вся арифметика — в целых числах. */
object SummaryCalculator {
    const val NO_CATEGORY = "Без категории"
    const val NO_CARD = "Без карты"

    /**
     * Вклад операции в траты со знаком: покупка +, возврат −, остальное 0.
     * Категория с выключенным «считать тратой» обнуляет вклад.
     */
    fun spending(row: TxRow, transferOutIsSpending: Boolean): Long {
        if (row.category?.countsAsSpending == false) return 0
        return row.tx.amountMinor * row.tx.kind.spendingSign(transferOutIsSpending)
    }

    fun summarize(
        current: List<TxRow>,
        previous: List<TxRow>,
        transferOutIsSpending: Boolean,
        topN: Int = 10,
    ): List<CurrencySummary> {
        val prevTotals = previous.groupBy { it.tx.currency }
            .mapValues { (_, rows) -> rows.sumOf { spending(it, transferOutIsSpending) } }
        val byCurrency = current.groupBy { it.tx.currency }
        return (byCurrency.keys + prevTotals.filterValues { it != 0L }.keys).distinct().map { currency ->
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
                    if (c == null) Triple("none", NO_CATEGORY, null) else Triple("c${c.id}", "${c.icon} ${c.name}", c.id)
                },
                byCard = slices { r -> r.tx.cardMask?.let { Triple(it, "•••• $it", null) } ?: Triple("none", NO_CARD, null) },
                topMerchants = slices { r ->
                    val name = r.tx.merchantKey ?: r.tx.merchantRaw ?: "—"
                    Triple(name, name, null)
                }.take(topN),
                count = rows.size,
            )
        }.sortedWith(compareByDescending<CurrencySummary> { it.currency == "KZT" }.thenByDescending { it.totalMinor })
    }
}
