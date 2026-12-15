package com.badrabbit.smartwallet.domain

/**
 * merchant_raw → merchant_key (спека §6): верхний регистр, без номеров терминалов,
 * города/страны и организационно-правовых форм. По ключу матчатся правила категорий.
 */
object MerchantNormalizer {
    private val legalForms = setOf("ТОО", "TOO", "LLP", "ИП", "IP", "АО", "AO", "JSC", "LLC", "ООО", "OOO", "LTD", "INC", "ЖШС", "ЖК")
    private val countries = setOf("KZ", "KAZ", "KAZAKHSTAN", "КАЗАХСТАН", "RU", "RUS", "US", "USA", "GB", "GBR", "NL", "IE", "DE", "TR", "AE", "CY", "LU", "SG")
    private val cities = setOf(
        "ALMATY", "АЛМАТЫ", "ASTANA", "АСТАНА", "NUR-SULTAN", "НУР-СУЛТАН", "SHYMKENT", "ШЫМКЕНТ",
        "KARAGANDA", "КАРАГАНДА", "KARAGANDY", "AKTOBE", "АКТОБЕ", "AKTAU", "АКТАУ", "ATYRAU", "АТЫРАУ",
        "PAVLODAR", "ПАВЛОДАР", "KOSTANAY", "КОСТАНАЙ", "TARAZ", "ТАРАЗ", "ORAL", "URALSK", "УРАЛЬСК",
        "SEMEY", "СЕМЕЙ", "KYZYLORDA", "КЫЗЫЛОРДА", "TALDYKORGAN", "ТАЛДЫКОРГАН", "TURKISTAN", "ТУРКЕСТАН",
        "PETROPAVLOVSK", "ПЕТРОПАВЛОВСК", "KOKSHETAU", "КОКШЕТАУ", "UST-KAMENOGORSK", "УСТЬ-КАМЕНОГОРСК", "OSKEMEN",
    )
    private val terminal = Regex("^[#*№]?\\d{3,}$|^[*#]\\w+$|^\\w*\\d{5,}\\w*$")
    private val quotes = Regex("[\"'«»“”„`]")
    private val spaces = Regex("\\s+")

    fun key(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val tokens = raw.uppercase().replace(quotes, " ").trim().split(spaces).filter { it.isNotEmpty() }.toMutableList()
        if (tokens.isEmpty()) return null
        val original = tokens.joinToString(" ")

        fun isNoise(t: String): Boolean {
            val bare = t.trim(',', '.', ';', ':', '/', '-')
            return bare.isEmpty() || bare in legalForms || bare in countries || bare in cities || terminal.matches(bare)
        }
        // Хвосты снимаем с конца, пока они «шумовые»; правовую форму — ещё и с начала.
        while (tokens.size > 1 && isNoise(tokens.last())) tokens.removeAt(tokens.lastIndex)
        while (tokens.size > 1 && tokens.first().trim(',', '.') in legalForms) tokens.removeAt(0)

        val result = tokens.joinToString(" ").trim(',', '.', ';', ':', '/', '-', ' ')
        return result.ifEmpty { original }
    }
}
