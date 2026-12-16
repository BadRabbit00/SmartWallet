package com.badrabbit.smartwallet.pipeline

import com.badrabbit.smartwallet.data.RawNotificationEntity
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

val ALMATY: ZoneId = ZoneId.of("Asia/Almaty")

/** Экспорт. Вызывается только по явному действию пользователя (спека §11). */
object Export {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** "125050" → "1250.50" — без Double. */
    fun plainAmount(minor: Long): String {
        val sign = if (minor < 0) "-" else ""
        val abs = kotlin.math.abs(minor)
        return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }

    private fun csv(v: String?): String {
        val s = v.orEmpty()
        return if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' || it == ';' }) "\"${s.replace("\"", "\"\"")}\"" else s
    }

    /** [accounts] — названия счетов по id: с ними видно, куда записана операция и откуда перевод. */
    fun writeTransactionsCsv(rows: List<TxRow>, out: Writer, accounts: Map<Long, String> = emptyMap()) {
        out.write("﻿") // чтобы Excel понял UTF-8
        out.write("id,occurred_at,kind,amount,currency,merchant,merchant_key,card,category,source,is_manual,note,account,to_account,bank_balance\n")
        for (r in rows) {
            val t = r.tx
            out.write(
                listOf(
                    t.id.toString(),
                    stamp.format(Instant.ofEpochMilli(t.occurredAt).atZone(ALMATY)),
                    t.kind.name.lowercase(),
                    plainAmount(t.amountMinor),
                    t.currency,
                    t.merchantRaw,
                    t.merchantKey,
                    t.cardMask,
                    r.category?.name,
                    t.mergedSources.joinToString("+"),
                    if (t.isManual) "1" else "0",
                    t.note,
                    t.accountId?.let(accounts::get),
                    t.toAccountId?.let(accounts::get),
                    t.availableMinor?.let(::plainAmount),
                ).joinToString(",") { csv(it) } + "\n",
            )
        }
        out.flush()
    }

    private val statusTitle = mapOf(
        com.badrabbit.smartwallet.domain.ParseStatus.PENDING to "Ждёт разбора",
        com.badrabbit.smartwallet.domain.ParseStatus.PARSED to "Записано",
        com.badrabbit.smartwallet.domain.ParseStatus.IGNORED to "Пропущено: не операция",
        com.badrabbit.smartwallet.domain.ParseStatus.FAILED to "Не разобрано",
        com.badrabbit.smartwallet.domain.ParseStatus.RESOLVED to "Разобрано вручную",
        com.badrabbit.smartwallet.domain.ParseStatus.DISMISSED to "Отклонено вручную",
    )

    private fun time(at: Long): String = stamp.format(Instant.ofEpochMilli(at).atZone(ALMATY))

    /** Сумма со знаком: минус — деньги ушли со счёта, плюс — пришли. Отказ остаётся без знака. */
    private fun signed(t: com.badrabbit.smartwallet.data.TransactionEntity): Xlsx.Num =
        Xlsx.Num(plainAmount(if (t.kind.balanceSign < 0) -t.amountMinor else t.amountMinor))

    /**
     * Выгрузка ленты в Excel двумя листами. «Выписка» — операции, как в выписке банка.
     * «Уведомления» — каждое пришедшее уведомление и то, чем оно стало в приложении,
     * чтобы искать пропущенные и неверно записанные платежи.
     */
    fun writeWorkbook(
        rows: List<TxRow>,
        raws: List<RawNotificationEntity>,
        accounts: Map<Long, String>,
        appName: (String) -> String,
        out: java.io.OutputStream,
    ) {
        val statement = Xlsx.Sheet(
            "Выписка",
            listOf("№", "Дата", "Операция", "Сумма", "Валюта", "Кто или где", "Карта", "Счёт", "На счёт", "Категория", "Источник", "Вручную", "Заметка", "Остаток от банка"),
            rows.map { r ->
                val t = r.tx
                listOf(
                    t.id, time(t.occurredAt), t.kind.title, signed(t), t.currency, t.merchantRaw, t.cardMask,
                    t.accountId?.let(accounts::get), t.toAccountId?.let(accounts::get), r.category?.name,
                    t.mergedSources.joinToString(" + ") { s -> appName(s.substringAfter(':')) },
                    if (t.isManual) "да" else null, t.note, t.availableMinor?.let { Xlsx.Num(plainAmount(it)) },
                )
            },
            listOf(6, 19, 22, 13, 8, 30, 8, 18, 18, 20, 24, 9, 24, 16),
        )
        val byRaw = HashMap<Long, TxRow>()
        for (r in rows) for (id in r.tx.rawIds) byRaw[id] = r
        val notifications = Xlsx.Sheet(
            "Уведомления",
            listOf("Пришло", "Приложение", "Заголовок", "Текст", "Что с ним стало", "Пояснение", "№ операции", "Операция", "Сумма", "Валюта", "Кто или где", "Счёт", "Категория"),
            raws.map { n ->
                val r = byRaw[n.id]
                val t = r?.tx
                listOf(
                    time(n.postTime), appName(n.packageName), n.title, n.bigText ?: n.text, statusTitle[n.parseStatus], n.parseNote,
                    t?.id, t?.kind?.title, t?.let(::signed), t?.currency, t?.merchantRaw, t?.accountId?.let(accounts::get), r?.category?.name,
                )
            },
            listOf(19, 18, 22, 60, 24, 30, 10, 22, 13, 8, 30, 18, 20),
        )
        Xlsx.write(listOf(statement, notifications), out)
    }

    private fun json(v: String?): String = if (v == null) "null" else buildString {
        append('"')
        for (ch in v) when {
            ch == '"' -> append("\\\"")
            ch == '\\' -> append("\\\\")
            ch == '\n' -> append("\\n")
            ch == '\r' -> append("\\r")
            ch == '\t' -> append("\\t")
            ch < ' ' -> append("\\u%04x".format(ch.code))
            else -> append(ch)
        }
        append('"')
    }

    /** Образцы пушей для написания парсеров и тестов (этап 0): по одному JSON-объекту на строку. */
    fun writeRawSamples(raws: List<RawNotificationEntity>, out: Writer) {
        for (r in raws) {
            out.write(
                "{\"package\":${json(r.packageName)},\"channel_id\":${json(r.channelId)},\"title\":${json(r.title)}," +
                    "\"text\":${json(r.text)},\"big_text\":${json(r.bigText)},\"sub_text\":${json(r.subText)}," +
                    "\"post_time\":${json(Instant.ofEpochMilli(r.postTime).toString())},\"key\":${json(r.sbnKey)}," +
                    "\"parse_status\":${json(r.parseStatus.name)},\"parse_note\":${json(r.parseNote)}}\n",
            )
        }
        out.flush()
    }
}
