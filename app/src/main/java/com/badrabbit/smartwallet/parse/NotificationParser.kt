package com.badrabbit.smartwallet.parse

import com.badrabbit.smartwallet.domain.ParseResult
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.SourceKind

interface NotificationParser {
    /** Увеличивать при любом изменении логики разбора: по версии находятся сырые пуши для перепарсинга. */
    val version: Int

    fun parse(n: RawNotification): ParseResult
}

/** Парсер выбирается по виду источника из настроек, а не по имени пакета. */
object Parsers {
    private val bank = BankParser()
    private val wallet = WalletParser()

    fun forKind(kind: SourceKind): NotificationParser = when (kind) {
        SourceKind.BANK -> bank
        SourceKind.WALLET -> wallet
    }
}
