package com.badrabbit.smartwallet.ai

import com.badrabbit.smartwallet.domain.TxKind
import com.badrabbit.smartwallet.parse.AiMarkup
import com.badrabbit.smartwallet.parse.Templates
import java.io.Writer

/**
 * Проверка модели на телефоне: набор выдуманных уведомлений с заранее известным ответом.
 * Прогоняется тем же путём, что и настоящая разметка: запрос, ответ, отметки, шаблон.
 * Личных данных здесь нет, поэтому файл с результатами можно показывать кому угодно.
 */
object AiSelfTest {
    /** [kind] равен null, если это не операция. [amount] — в минимальных единицах. */
    data class Case(val text: String, val kind: TxKind?, val amount: Long = 0, val card: String? = null, val merchant: String? = null)

    data class Outcome(
        val case: Case,
        val prompt: String,
        val answer: String?,
        val millis: Long,
        val saidOperation: Boolean?,
        val gotKind: TxKind?,
        val gotAmount: Long?,
        val gotCard: String?,
        val gotMerchant: String?,
        val note: String,
    ) {
        /** Главное: реклама отличена от операции, а сумма достана верно. */
        val ok: Boolean get() = if (case.kind == null) saidOperation == false else saidOperation == true && gotAmount == case.amount
        val kindOk: Boolean get() = case.kind != null && gotKind == case.kind
        val cardOk: Boolean get() = case.card != null && gotCard == case.card
        val merchantOk: Boolean get() = case.merchant != null && gotMerchant.equals(case.merchant, ignoreCase = true)
    }

    data class Report(val state: AiState, val outcomes: List<Outcome>, val total: Int, val model: String = "") {
        val passed: Int get() = outcomes.count { it.ok }
        private fun share(of: (Case) -> Boolean, ok: (Outcome) -> Boolean) = "${outcomes.count(ok)} из ${outcomes.count { of(it.case) }}"

        fun summary(): String = if (outcomes.isEmpty()) "Модель ${state.title}, проверка не запускалась." else listOf(
            "Верно ${passed} из ${outcomes.size}",
            "вид операции ${share({ it.kind != null }, { it.kindOk })}",
            "карта ${share({ it.card != null }, { it.cardOk })}",
            "кто или где ${share({ it.merchant != null }, { it.merchantOk })}",
            "в среднем ${outcomes.sumOf { it.millis } / outcomes.size} мс на запрос",
        ).joinToString(", ")

        fun write(out: Writer) {
            out.write("Проверка модели на телефоне\n")
            if (model.isNotEmpty()) out.write("Модель: $model\n")
            out.write("${summary()}\n\n")
            out.write("Запрос к модели (текст уведомления подставляется в конец):\n${AiMarkup.prompt("<текст>")}\n")
            outcomes.forEachIndexed { i, o ->
                out.write("\n=== ${i + 1}. ${if (o.ok) "ВЕРНО" else "ОШИБКА"} (${o.millis} мс) ===\n")
                out.write("Уведомление:\n${o.case.text}\n")
                out.write("Ждали: ${o.case.kind?.name ?: "не операция"}")
                if (o.case.kind != null) out.write(", сумма ${o.case.amount}, карта ${o.case.card ?: "нет"}, кто или где ${o.case.merchant ?: "нет"}")
                out.write("\nОтвет модели:\n${o.answer ?: "нет ответа"}\n")
                out.write("Поняли: ${when (o.saidOperation) { null -> "ответ не разобран"; false -> "не операция"; true -> "операция ${o.gotKind?.name}" }}")
                if (o.saidOperation == true) out.write(", сумма ${o.gotAmount ?: "нет"}, карта ${o.gotCard ?: "нет"}, кто или где ${o.gotMerchant ?: "нет"}")
                out.write("\n${o.note}\n")
            }
            out.flush()
        }
    }

    val cases: List<Case> = listOf(
        Case("Kaspi Gold\nПокупка: 2 450 ₸\nMAGNUM CASH&CARRY\nДоступно: 215 300 ₸", TxKind.PURCHASE, 245_000, merchant = "MAGNUM CASH&CARRY"),
        Case("Kaspi Gold\nПополнение: 40 000 ₸\nАйгуль К.", TxKind.TOPUP, 4_000_000, merchant = "Айгуль К."),
        Case("Kaspi Gold\nПеревод: 15 000 ₸\nДаурен С.\nДоступно: 198 000 ₸", TxKind.TRANSFER_OUT, 1_500_000, merchant = "Даурен С."),
        Case("Kaspi Gold\nВозврат суммы: 1 200 ₸\nTECHNODOM\nДоступно: 199 200 ₸", TxKind.REFUND, 120_000, merchant = "TECHNODOM"),
        Case("Kaspi Gold\nСнятие: 20 000 ₸\nATM 0456 ALMATY\nДоступно: 81 000 ₸", TxKind.WITHDRAWAL, 2_000_000),
        Case("Magnum\n12 450,00 ₸ с карты Freedom Gold ••2158", TxKind.PURCHASE, 1_245_000, card = "2158", merchant = "Magnum"),
        Case("Steam\n$9.99 with Visa •••• 1234", TxKind.PURCHASE, 999, card = "1234", merchant = "Steam"),
        Case("Freedom Bank\nОплата 8 712,00 KZT. ALMATUSHKA. Карта *2158. Доступно 41 288,00 KZT", TxKind.PURCHASE, 871_200, card = "2158", merchant = "ALMATUSHKA"),
        Case("Freedom Bank\nЗачисление 150 000,00 KZT на карту *7741. Доступно 191 288,00 KZT", TxKind.TRANSFER_IN, 15_000_000, card = "7741"),
        Case("Halyk\nPokupka 3 990 KZT, KOFEINYA 12, karta *4410, ostatok 56 010 KZT", TxKind.PURCHASE, 399_000, card = "4410", merchant = "KOFEINYA 12"),
        Case("Банк\n-1 250,50 USD MARKET ONLINE. Доступно 45 000,00 USD", TxKind.PURCHASE, 125_050, merchant = "MARKET ONLINE"),
        Case("Банк\n+3 000 KZT от ТОО Ромашка. Баланс 48 000 KZT", TxKind.TOPUP, 300_000, merchant = "ТОО Ромашка"),
        Case("Kaspi Bonus\nНачислено 150 Б за покупку в ROMASHKA", TxKind.CASHBACK, 15_000, merchant = "ROMASHKA"),
        Case("Банк\nКомиссия за перевод 200 ₸. Карта *4410", TxKind.FEE, 20_000, card = "4410"),
        Case("Банк\nОтказ. Недостаточно средств. Покупка 74 990 ₸ в SULPAK, карта *4410", TxKind.DECLINED, 7_499_000, card = "4410", merchant = "SULPAK"),
        Case("Jusan\nСписание 5 600 тг. YANDEX GO. Карта **9034. Остаток 12 400 тг", TxKind.PURCHASE, 560_000, card = "9034", merchant = "YANDEX GO"),
        Case("Банк\nВам перевели 25 000 ₸ от Марат Б. на карту *9034", TxKind.TRANSFER_IN, 2_500_000, card = "9034", merchant = "Марат Б."),
        Case("Банк\nПеревод 7 500 ₸ клиенту Алия Н. с карты *9034 выполнен", TxKind.TRANSFER_OUT, 750_000, card = "9034", merchant = "Алия Н."),
        Case("Банк\nКэшбэк 345 ₸ за покупки в ноябре зачислен", TxKind.CASHBACK, 34_500),
        Case("Банк\nPurchase 19.90 EUR BOOKING.COM card *4410", TxKind.PURCHASE, 1_990, card = "4410", merchant = "BOOKING.COM"),
        Case("Kaspi.kz\nРассрочка 0-0-12 на смартфоны до конца недели. Успейте оформить", null),
        Case("Банк\nКредит до 5 000 000 ₸ без залога. Одобрение за 5 минут", null),
        Case("Банк\nКод подтверждения: 482913. Никому не сообщайте", null),
        Case("Банк\nВход в приложение выполнен с нового устройства", null),
        Case("Kaspi.kz\nВаш заказ доставлен. Оцените покупку", null),
        Case("Банк\nНапоминаем: платёж по кредиту 34 500 ₸ до 20 декабря", null),
        Case("Банк\nДепозит под 17% годовых. Откройте за минуту в приложении", null),
        Case("Kaspi.kz\nОплата прошла успешно", null),
    )

    /** Прогоняет один случай. Сбой модели — это тоже результат, а не исключение. */
    suspend fun run(ai: TextAi, case: Case): Outcome {
        val prompt = AiMarkup.prompt(case.text)
        val started = System.nanoTime()
        val answer = ai.ask(prompt)
        val millis = (System.nanoTime() - started) / 1_000_000
        val guess = answer?.let { AiMarkup.parse(case.text, it) }
        val extracted = guess?.takeIf { it.isOperation }?.let { Templates.compile(case.text, it.marks)?.extract(case.text) }
        val note = when {
            answer == null -> "Модель не ответила."
            guess == null -> "В ответе нет поля type."
            guess.isOperation && guess.marks.isEmpty() -> "Сумма из ответа не нашлась в тексте дословно."
            guess.isOperation && extracted == null -> "По отметкам не собрался шаблон."
            else -> "Отметки: " + guess.marks.joinToString("; ") { "${it.field.title} «${case.text.substring(it.start, it.end)}»" }.ifEmpty { "нет" }
        }
        return Outcome(
            case, prompt, answer, millis, guess?.isOperation, guess?.kind,
            extracted?.amountMinor, extracted?.card, extracted?.merchant, note,
        )
    }
}
