package com.badrabbit.smartwallet.pipeline

import com.badrabbit.smartwallet.data.TransactionEntity
import com.badrabbit.smartwallet.domain.STATEMENT_SOURCE
import com.badrabbit.smartwallet.domain.isBankKey
import kotlin.math.abs

/**
 * Склейка одной покупки, пришедшей из двух источников (Wallet + банк). Спека §7.
 * Одинаковые сумма и валюта, |Δt| ≤ 15 мин, разные источники → одна транзакция.
 * В спеке окно было 3 минуты, но по опубликованным наблюдениям пуш Wallet приходит
 * на несколько минут позже банковского (замерено 7,6 мин), поэтому окно расширено.
 * Два пуша от одного источника не склеиваются: это могут быть две одинаковые покупки подряд.
 */
object Deduplicator {
    const val WINDOW_MS = 15 * 60 * 1000L

    fun findTarget(new: TransactionEntity, candidates: List<TransactionEntity>): TransactionEntity? = candidates
        .filter { c ->
            !c.isManual &&
                c.source != STATEMENT_SOURCE && // у строки выписки нет времени, только дата
                c.amountMinor == new.amountMinor &&
                c.currency == new.currency &&
                c.kind == new.kind &&
                abs(c.occurredAt - new.occurredAt) <= WINDOW_MS &&
                new.source !in c.mergedSources
        }
        .minByOrNull { abs(it.occurredAt - new.occurredAt) }

    /** Имя магазина и маска карты — от банка (обычно полнее), время — самое раннее. */
    fun merge(existing: TransactionEntity, new: TransactionEntity): TransactionEntity {
        val newWins = isBankKey(new.source) && !isBankKey(existing.source)
        val primary = if (newWins) new else existing
        val secondary = if (newWins) existing else new
        val merchantFromPrimary = primary.merchantKey != null
        return existing.copy(
            rawIds = (existing.rawIds + new.rawIds).distinct(),
            source = primary.source,
            mergedSources = (existing.mergedSources + new.mergedSources).distinct(),
            merchantRaw = if (merchantFromPrimary) primary.merchantRaw else secondary.merchantRaw,
            merchantKey = if (merchantFromPrimary) primary.merchantKey else secondary.merchantKey,
            cardMask = primary.cardMask ?: secondary.cardMask,
            occurredAt = minOf(existing.occurredAt, new.occurredAt),
            accountId = primary.accountId ?: secondary.accountId,
            toAccountId = primary.toAccountId ?: secondary.toAccountId,
            availableMinor = primary.availableMinor ?: secondary.availableMinor,
            planId = existing.planId ?: new.planId,
        )
    }
}
