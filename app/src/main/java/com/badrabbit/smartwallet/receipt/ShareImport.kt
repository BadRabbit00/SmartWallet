package com.badrabbit.smartwallet.receipt

import android.net.Uri
import com.badrabbit.smartwallet.pipeline.IngestOutcome
import com.badrabbit.smartwallet.pipeline.Pipeline
import com.badrabbit.smartwallet.pipeline.StatementResult
import com.badrabbit.smartwallet.statement.StatementParser

/** Что получилось из файла, которым поделились с приложением. */
sealed interface ShareResult {
    data class Statement(val result: StatementResult) : ShareResult
    data class Receipt(val outcome: IngestOutcome) : ShareResult
    data object Unreadable : ShareResult
}

/**
 * Разбор файла из «Поделиться». Сначала пробуем прочитать PDF как текст: если в нём есть строки
 * выписки, это выписка. Иначе считаем файл квитанцией и распознаём текст с картинки.
 */
class ShareImport(private val reader: ReceiptReader, private val pipeline: Pipeline) {
    suspend fun import(uri: Uri): ShareResult {
        val pdf = reader.pdfText(uri)
        val rows = pdf?.let(StatementParser::parse).orEmpty()
        if (rows.isNotEmpty()) return ShareResult.Statement(pipeline.importStatement(rows, pdf))
        val text = reader.read(uri) ?: return ShareResult.Unreadable
        return runCatching { ShareResult.Receipt(pipeline.ingestReceipt(text)) }.getOrDefault(ShareResult.Unreadable)
    }
}

/** Короткое сообщение о результате для одного или нескольких файлов. */
fun describe(results: List<ShareResult>): String {
    results.singleOrNull()?.let { return describe(it) }
    val added = results.sumOf { r ->
        when (r) {
            is ShareResult.Statement -> r.result.added
            is ShareResult.Receipt -> if (r.outcome == IngestOutcome.PARSED) 1 else 0
            ShareResult.Unreadable -> 0
        }
    }
    val unclear = results.count { it == ShareResult.Unreadable || (it is ShareResult.Receipt && it.outcome == IngestOutcome.FAILED) }
    return buildString {
        append("Файлов: ${results.size}. Добавлено операций: $added")
        if (unclear > 0) append(". Не разобрано файлов: $unclear")
    }
}

fun describe(result: ShareResult): String = when (result) {
    is ShareResult.Statement -> with(result.result) {
        buildString {
            append("Выписка: добавлено $added, уже было $existing")
            if (skipped > 0) append(", не понято строк: $skipped")
        }
    }
    is ShareResult.Receipt -> when (result.outcome) {
        IngestOutcome.PARSED -> "Квитанция добавлена в ленту"
        IngestOutcome.MERGED -> "Эта операция уже была в ленте, квитанция к ней приложена"
        IngestOutcome.DUPLICATE -> "Эта квитанция уже добавлена"
        IngestOutcome.FAILED -> "Квитанцию не удалось разобрать, она лежит в «Разборе»"
        IngestOutcome.IGNORED -> "В квитанции нет завершённой операции"
        IngestOutcome.NOT_WHITELISTED -> "Файл не принят"
    }
    ShareResult.Unreadable -> "Не удалось прочитать файл"
}
