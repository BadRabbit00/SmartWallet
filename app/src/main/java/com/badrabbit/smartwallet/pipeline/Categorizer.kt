package com.badrabbit.smartwallet.pipeline

import com.badrabbit.smartwallet.data.MerchantRuleEntity
import com.badrabbit.smartwallet.domain.MatchType

/** Подбор категории по правилам: точное → prefix → regex → «Без категории» (null). Спека §8. */
object Categorizer {
    fun categorize(merchantKey: String?, rules: List<MerchantRuleEntity>): Long? {
        if (merchantKey.isNullOrEmpty()) return null
        return rules
            .sortedWith(compareBy<MerchantRuleEntity> { it.matchType.ordinal }.thenByDescending { it.priority }.thenByDescending { it.pattern.length })
            .firstOrNull { matches(it, merchantKey) }?.categoryId
    }

    fun matches(rule: MerchantRuleEntity, merchantKey: String): Boolean = when (rule.matchType) {
        MatchType.EXACT -> merchantKey.equals(rule.pattern, ignoreCase = true)
        MatchType.PREFIX -> merchantKey.startsWith(rule.pattern, ignoreCase = true)
        // Битая регулярка не должна ронять разбор — такое правило просто не срабатывает.
        MatchType.REGEX -> runCatching { Regex(rule.pattern, RegexOption.IGNORE_CASE).containsMatchIn(merchantKey) }.getOrDefault(false)
    }
}
