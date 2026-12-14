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

    fun writeTransactionsCsv(rows: List<TxRow>, out: Writer) {
        out.write("﻿") // чтобы Excel понял UTF-8
        out.write("id,occurred_at,kind,amount,currency,merchant,merchant_key,card,category,source,is_manual,note\n")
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
                ).joinToString(",") { csv(it) } + "\n",
            )
        }
        out.flush()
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
