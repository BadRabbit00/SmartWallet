package com.badrabbit.smartwallet.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import com.badrabbit.smartwallet.domain.AccountKind
import com.badrabbit.smartwallet.domain.MatchType
import com.badrabbit.smartwallet.domain.PlanType
import com.badrabbit.smartwallet.domain.ParseStatus
import com.badrabbit.smartwallet.domain.RawNotification
import com.badrabbit.smartwallet.domain.TxKind
import java.time.Instant

/** Исходник уведомления. Позволяет перепарсить старое после фикса парсера. */
@Entity(
    tableName = "raw_notifications",
    indices = [Index(value = ["sbn_key", "post_time"], unique = true), Index("post_time"), Index("parse_status")],
)
data class RawNotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "package") val packageName: String,
    @ColumnInfo(name = "channel_id") val channelId: String?,
    val title: String?,
    val text: String?,
    @ColumnInfo(name = "big_text") val bigText: String?,
    @ColumnInfo(name = "sub_text") val subText: String?,
    /** UTC, миллисекунды эпохи. */
    @ColumnInfo(name = "post_time") val postTime: Long,
    @ColumnInfo(name = "sbn_key") val sbnKey: String,
    @ColumnInfo(name = "parse_status") val parseStatus: ParseStatus = ParseStatus.PENDING,
    @ColumnInfo(name = "parser_version") val parserVersion: Int = 0,
    @ColumnInfo(name = "parse_note") val parseNote: String? = null,
) {
    fun toDomain() = RawNotification(
        id, packageName, channelId, title, text, bigText, subText, Instant.ofEpochMilli(postTime), sbnKey,
    )
}

/** Нормализованная операция. */
@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [Index("occurred_at"), Index("merchant_key"), Index("category_id"), Index(value = ["amount_minor", "currency"])],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Ссылки на raw_notifications; при склейке источников их несколько. */
    @ColumnInfo(name = "raw_ids") val rawIds: List<Long> = emptyList(),
    /** Основной источник (см. sourceKey). */
    val source: String,
    /** Все источники, из которых склеена операция. */
    @ColumnInfo(name = "merged_sources") val mergedSources: List<String> = listOf(source),
    val kind: TxKind,
    /** Сумма в минимальных единицах (тиыны/центы). Всегда положительная; знак определяется kind. */
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
    @ColumnInfo(name = "merchant_raw") val merchantRaw: String?,
    @ColumnInfo(name = "merchant_key") val merchantKey: String?,
    /** Только последние 4 цифры. */
    @ColumnInfo(name = "card_mask") val cardMask: String?,
    /** UTC, миллисекунды эпохи. */
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "is_manual") val isManual: Boolean = false,
    /** Пользователь правил поля руками — перепарсинг такую запись не трогает. */
    @ColumnInfo(name = "user_edited") val userEdited: Boolean = false,
    val note: String? = null,
    /** Счёт, по которому прошла операция; null — счёт не определён. */
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    /** Куда ушли деньги при снятии наличных и переводе между своими счетами. */
    @ColumnInfo(name = "to_account_id") val toAccountId: Long? = null,
    /** Остаток из уведомления банка сразу после операции — только для сверки. */
    @ColumnInfo(name = "available_minor") val availableMinor: Long? = null,
    /** Обязательный платёж, в счёт которого прошла эта операция. Один платёж можно вносить частями. */
    @ColumnInfo(name = "plan_id") val planId: Long? = null,
)

/** Счёт в банке или наличные. Остаток приложение считает само: начальная сумма плюс операции после неё. */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: AccountKind,
    /** Приложение-источник, чьи операции идут на этот счёт. */
    @ColumnInfo(name = "package") val packageName: String? = null,
    /**
     * Продукт банка из заголовка уведомления («Kaspi Gold», «Kaspi Red»): у каждого свой остаток,
     * поэтому и счёт свой. null — банк продукты в заголовке не называет.
     */
    val product: String? = null,
    /** Номер счёта (ИИК). Нужен только для отчётности, можно не заполнять. */
    val iban: String? = null,
    /** Сколько было на счёте в момент [openingAt]; null — ещё неизвестно. */
    @ColumnInfo(name = "opening_minor") val openingMinor: Long? = null,
    @ColumnInfo(name = "opening_at") val openingAt: Long = 0,
    /** Значок на плитке: имя значка из набора либо «app:пакет» — значок приложения с телефона. null — по умолчанию. */
    val icon: String? = null,
)

/**
 * Карта: по ней операция находит свой счёт. Кошелёк пишет последние цифры карты, банк — название
 * («Kaspi Gold»); карта знает и то и другое. На одном счёте может быть несколько карт.
 */
@Entity(tableName = "cards", indices = [Index("account_id"), Index(value = ["mask"], unique = true)])
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "account_id") val accountId: Long,
    val name: String,
    /** Последние 4 цифры. */
    val mask: String,
)

/**
 * Шаблон разбора: образец уведомления и отметки на нём (где сумма, валюта, карта).
 * По нему разбираются все уведомления того же вида от этого приложения.
 */
@Entity(tableName = "templates", indices = [Index("package")])
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "package") val packageName: String,
    /** Что это за операция, если в тексте нет знака. */
    val kind: TxKind,
    val sample: String,
    /** Отметки в виде «ПОЛЕ:начало:конец» через запятую. */
    val marks: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Пример уведомления из канала приложения. Хранятся только последние несколько на канал:
 * по ним человек понимает, что это за канал, и решает, учитывать ли его.
 */
@Entity(
    tableName = "channel_samples",
    indices = [Index(value = ["package", "channel_id", "post_time"], unique = true)],
)
data class ChannelSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "package") val packageName: String,
    /** Пустая строка — приложение канал не указало. */
    @ColumnInfo(name = "channel_id") val channelId: String,
    val title: String?,
    val text: String?,
    @ColumnInfo(name = "post_time") val postTime: Long,
)

/** Обязательный платёж, зарплата или ожидаемое поступление. */
@Entity(tableName = "plans")
data class PlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: PlanType,
    val name: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    /** Число месяца для того, что повторяется каждый месяц. */
    @ColumnInfo(name = "day_of_month") val dayOfMonth: Int? = null,
    /** Дата разового поступления (дни от начала эпохи). */
    @ColumnInfo(name = "due_day") val dueDay: Long? = null,
    /** Магазин или отправитель: по нему приложение само замечает, что платёж прошёл или зарплата пришла. */
    @ColumnInfo(name = "merchant_key") val merchantKey: String? = null,
    @ColumnInfo(name = "account_id") val accountId: Long? = null,
    /** День, когда отметили вручную «оплачено» или «получено». */
    @ColumnInfo(name = "done_day") val doneDay: Long? = null,
    /**
     * Сумма меняется от месяца к месяцу (коммуналка). Тогда [amountMinor] — нижний порог,
     * [maxMinor] — верхний, если он известен.
     */
    @ColumnInfo(defaultValue = "0") val variable: Boolean = false,
    @ColumnInfo(name = "max_minor") val maxMinor: Long? = null,
    /** Значок на плитке платежа; null — по умолчанию. */
    val icon: String? = null,
) {
    /** Сколько откладывать, пока не оплачено: верхний порог, а если его нет — нижний. */
    val targetMinor: Long get() = if (variable) maxMinor ?: amountMinor else amountMinor
}

/** «Магазин → категория». */
@Entity(
    tableName = "merchant_rules",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["category_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("category_id"), Index(value = ["pattern", "match_type"], unique = true)],
)
data class MerchantRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    @ColumnInfo(name = "match_type") val matchType: MatchType,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    val priority: Int = 0,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** Имя значка Material Symbols, например shopping_cart. */
    val icon: String,
    /** Номер тональной пары в палитре Eva (0 — нейтральная). */
    val color: Long,
    @ColumnInfo(name = "counts_as_spending") val countsAsSpending: Boolean = true,
    /** Лимит расходов на период (месяц) в тиынах; null — лимита нет. */
    @ColumnInfo(name = "limit_minor") val limitMinor: Long? = null,
    /** Обязательная категория: её деньги не считаются свободными. */
    @ColumnInfo(defaultValue = "0") val mandatory: Boolean = false,
)

class Converters {
    @TypeConverter fun kindToString(v: TxKind): String = v.name
    @TypeConverter fun stringToKind(v: String): TxKind = TxKind.valueOf(v)
    @TypeConverter fun statusToString(v: ParseStatus): String = v.name
    @TypeConverter fun stringToStatus(v: String): ParseStatus = ParseStatus.valueOf(v)
    @TypeConverter fun matchToString(v: MatchType): String = v.name
    @TypeConverter fun stringToMatch(v: String): MatchType = MatchType.valueOf(v)
    @TypeConverter fun accountKindToString(v: AccountKind): String = v.name
    @TypeConverter fun stringToAccountKind(v: String): AccountKind = AccountKind.valueOf(v)
    @TypeConverter fun planTypeToString(v: PlanType): String = v.name
    @TypeConverter fun stringToPlanType(v: String): PlanType = PlanType.valueOf(v)

    /** Список id хранится как ",1,2," — так его можно искать через LIKE '%,5,%'. */
    @TypeConverter fun idsToString(v: List<Long>): String = if (v.isEmpty()) "" else v.joinToString(",", ",", ",")
    @TypeConverter fun stringToIds(v: String): List<Long> = v.split(',').mapNotNull { it.toLongOrNull() }

    @TypeConverter fun stringsToString(v: List<String>): String = v.joinToString("|")
    @TypeConverter fun stringToStrings(v: String): List<String> = v.split('|').filter { it.isNotEmpty() }
}
