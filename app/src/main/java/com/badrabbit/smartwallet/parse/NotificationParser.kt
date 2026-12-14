package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.Source

interface NotificationParser {
    val source: Source

    /** Увеличивать при любом изменении логики разбора: по версии находятся сырые пуши для перепарсинга. */
    val version: Int

    fun canHandle(n: RawNotification): Boolean

    fun parse(n: RawNotification): ParseResult
}

/** Набор парсеров. Порядок важен: первый подошедший забирает уведомление. */
class ParserRegistry(private val parsers: List<NotificationParser>) {
    fun find(n: RawNotification): NotificationParser? = parsers.firstOrNull { it.canHandle(n) }

    companion object {
        const val WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"
        const val GMS_PACKAGE = "com.google.android.gms"
        const val KASPI_PACKAGE = "kz.kaspi.mobile"

        fun default() = ParserRegistry(listOf(WalletParser(), KaspiParser(), GenericBankParser()))

        fun sourceOf(packageName: String): Source = when (packageName) {
            WALLET_PACKAGE, GMS_PACKAGE -> Source.GOOGLE_WALLET
            KASPI_PACKAGE -> Source.KASPI
            else -> Source.OTHER_BANK
        }
    }
}
