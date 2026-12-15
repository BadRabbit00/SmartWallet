package com.badrabbit.smartwallet.statement

import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.AmountParser
import java.time.LocalDate

/** Строка выписки: дата без времени, сумма без знака, направление, вид операции и детали. */
data class StatementRow(
    val date: LocalDate,
    val amountMinor: Long,
    val currency: String,
    val incoming: Boolean,
    val operation: String,
    val details: String,
) {
    /**
     * Вид операции по слову из колонки «Операция» и знаку суммы.
     * null — слово незнакомое: такая строка не записывается, а считается пропущенной.
     */
    val kind: TxKind?
        get() = when (operation.lowercase()) {
            "покупка", "оплата", "платеж", "платёж" -> if (incoming) TxKind.REFUND else TxKind.PURCHASE
            "перевод" -> if (incoming) TxKind.TRANSFER_IN else TxKind.TRANSFER_OUT
            "пополнение" -> if (PERSON.matches(details)) TxKind.TRANSFER_IN else TxKind.TOPUP
            "возврат" -> TxKind.REFUND
            "снятие" -> TxKind.OWN_TRANSFER
            "комиссия" -> TxKind.FEE
            "разное" -> if (incoming) TxKind.TOPUP else TxKind.FEE
            else -> null
        }

    private companion object {
        /** «Имя Ф.» — так выписка записывает людей; всё остальное считается организацией или способом пополнения. */
        val PERSON = Regex("""\p{Lu}[\p{L}'-]+ \p{Lu}\.""")
    }
}

/**
 * Разбор текста банковской выписки, которой поделились с приложением.
 * Ожидается таблица, где каждая операция — одна строка вида
 * «15.12.26   - 200,00 ₸   Перевод   Имя Ф.»: дата, сумма со знаком и валютой, вид, детали.
 * Всё остальное в документе (шапка, итоги, сумма в валюте покупки в скобках, подвал) пропускается.
 */
object StatementParser {
    private val row = Regex(
        """^(\d{2})\.(\d{2})\.(\d{2}|\d{4})\s+([+\-−–])\s*(\d[\d  ]*(?:[.,]\d{1,2})?)\s*(₸|[A-Z]{3})\s+(\p{L}+)\s+(\S.*)$""",
    )

    fun parse(text: String): List<StatementRow> = text.lineSequence().mapNotNull { line ->
        val m = row.find(line.trim()) ?: return@mapNotNull null
        val (d, mo, y, sign, number, currency, operation, details) = m.destructured
        val date = runCatching { LocalDate.of(if (y.length == 2) 2000 + y.toInt() else y.toInt(), mo.toInt(), d.toInt()) }.getOrNull()
            ?: return@mapNotNull null
        val minor = AmountParser.parseNumber(number)?.takeIf { it > 0 } ?: return@mapNotNull null
        StatementRow(date, minor, if (currency == "₸") "KZT" else currency, incoming = sign == "+", operation, details.trim().replace(Regex("\\s+"), " "))
    }.toList()
}
