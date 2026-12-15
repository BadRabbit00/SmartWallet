package com.badrabbit.smartwallet

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import com.badrabbit.smartwallet.data.AppDatabase
import com.badrabbit.smartwallet.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

class TestApp : App() {
    override fun onCreate() {
        super.onCreate()
        settings.setLockEnabled(false) // биометрии в тестовой среде нет
    }

    override val ai = object : com.badrabbit.smartwallet.ai.TextAi {
        override suspend fun state() = com.badrabbit.smartwallet.ai.AiState.UNAVAILABLE
        override suspend fun download() = Unit
        override suspend fun ask(prompt: String): String? = null
    }

    override fun openDatabase(): AppDatabase =
        Room.inMemoryDatabaseBuilder(this, AppDatabase::class.java).allowMainThreadQueries().build()
}

/**
 * Дымовой тест: приложение запускается, все пять экранов открываются на живых данных,
 * прошедших через настоящий конвейер. Заодно сохраняет снимки экранов в build/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppSmokeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun seed() = runBlocking {
        val app = rule.activity.application as App
        app.repository.seedDefaults()
        val now = System.currentTimeMillis()
        val min = 60_000L
        val day = 24 * 60 * min
        var k = 0
        suspend fun push(pkg: String, title: String, text: String, at: Long) =
            app.pipeline.ingest(raw(pkg, title, text, at = at, key = "k${k++}"))

        // Карта привязана к счёту банка заранее: без этого оплата из кошелька и уведомление банка не склеятся.
        val gold = app.database.accountDao().insert(
            com.badrabbit.smartwallet.data.AccountEntity(name = "Kaspi Gold", kind = com.badrabbit.smartwallet.domain.AccountKind.BANK, packageName = KASPI, product = "Kaspi Gold"),
        )
        app.database.cardDao().upsert(com.badrabbit.smartwallet.data.CardEntity(accountId = gold, name = "Kaspi Gold", mask = "1234"))
        // Каналы приложения с примерами: один с операциями, один с рекламой.
        for ((channel, title, text) in listOf(
            Triple("payments", "Покупка", "12 450 ₸ MAGNUM. Доступно: 215 300 ₸"),
            Triple("payments", "Пополнение", "40 000 ₸"),
            Triple("promo", "Скидки недели", "До 30% на технику"),
        )) {
            app.settings.noteChannel(KASPI, channel)
            app.repository.recordSample(KASPI, channel, title, text, now - (k++) * min)
        }
        app.settings.setChannelEnabled(KASPI, "promo", false)
        // У остальных запись ещё идёт, у этого уже закончена: по строке состояния его и находим.
        app.settings.setRecording(KASPI, false)
        push(WALLET, "Magnum", "12 450,00 ₸ с карты Kaspi Gold ••1234", now - 30 * min)
        push(KASPI, "Kaspi Gold", "Покупка: 12 450 ₸ MAGNUM CASH&CARRY ALMATY KZ Доступно: 215 300 ₸", now - 36 * min)
        push(KASPI, "Kaspi Gold", "Пополнение: 40 000 ₸ Гүлнұр А.", now - 2 * 60 * min)
        push(KASPI, "Kaspi Gold", "Покупка: 2 300 ₸ YANDEX GO Доступно: 213 000 ₸", now - 3 * 60 * min)
        push(KASPI, "Kaspi Gold", "Покупка: 4 800 ₸ Coffee Boom Доступно: 208 200 ₸", now - 5 * 60 * min)
        push(KASPI, "Kaspi Gold", "Превышен лимит на покупки и переводы в интернете. Попытка оплаты: 174,17 USD TRELLO.COM* ATLASSIAN Лимит: 25 000 ₸", now - 6 * 60 * min)
        push(KASPI, "Kaspi Gold", "Перевод: 15 000 ₸ Айгуль К. Доступно: 198 000 ₸", now - day - 2 * 60 * min)
        push(KASPI, "Kaspi Gold", "Возврат суммы: 1 200 ₸ TECHNODOM Доступно: 199 200 ₸", now - day - 4 * 60 * min)
        push(KASPI, "Kaspi Gold", "Покупка: 38 990 ₸ TECHNODOM ASTANA KZ Доступно: 160 210 ₸", now - 2 * day)
        push(WALLET, "Steam", "$9.99 with Visa •••• 1234", now - 2 * day - 60 * min)
        push(KASPI, "Kaspi.kz", "Оплата прошла успешно", now - 10 * min)
        push(KASPI, "Kaspi Bonus", "Начислено 150 Б за покупку в ROMASHKA", now - 12 * min)
        push(KASPI, "Kaspi Gold", "Покупка: 21 700 ₸ MAGNUM CASH&CARRY ALMATY KZ", now - 40 * day)

        val cats = app.database.categoryDao().all().associateBy { it.name }
        app.repository.rememberMerchant("MAGNUM CASH&CARRY", cats.getValue("Продукты").id)
        app.repository.rememberMerchant("YANDEX GO", cats.getValue("Такси и транспорт").id)
        app.repository.rememberMerchant("COFFEE BOOM", cats.getValue("Кафе и рестораны").id)
        app.repository.rememberMerchant("TECHNODOM", cats.getValue("Дом").id)
        app.repository.rememberMerchant("STEAM", cats.getValue("Развлечения").id)
        app.repository.rememberMerchant("KIOSK", cats.getValue("Прочее").id)
        app.repository.applyRulesToUncategorized()
        // Лимиты: один с запасом, один превышенный.
        app.repository.saveCategory(cats.getValue("Продукты").copy(limitMinor = 8_000_000))
        app.repository.saveCategory(cats.getValue("Кафе и рестораны").copy(limitMinor = 300_000))
        // Деньги: наличные, обязательные платежи и ожидаемые поступления.
        val today = java.time.LocalDate.now(com.badrabbit.smartwallet.pipeline.ALMATY)
        fun plan(type: com.badrabbit.smartwallet.domain.PlanType, name: String, tenge: Long, day: Int? = null, due: Long? = null) =
            com.badrabbit.smartwallet.data.PlanEntity(type = type, name = name, amountMinor = tenge * 100, dayOfMonth = day, dueDay = due)
        app.repository.saveAccount(app.database.accountDao().all().first { it.kind == com.badrabbit.smartwallet.domain.AccountKind.CASH }, 1_500_000)
        app.repository.savePlan(plan(com.badrabbit.smartwallet.domain.PlanType.MANDATORY, "Коммуналка", 32_000, day = today.plusDays(2).dayOfMonth))
        app.repository.savePlan(plan(com.badrabbit.smartwallet.domain.PlanType.MANDATORY, "Связь", 5_000, day = today.plusDays(12).dayOfMonth))
        app.repository.savePlan(plan(com.badrabbit.smartwallet.domain.PlanType.SALARY, "Зарплата, вторая", 180_000, day = today.plusDays(5).dayOfMonth))
        app.repository.savePlan(plan(com.badrabbit.smartwallet.domain.PlanType.EXPECTED, "Вернут долг", 20_000, due = today.plusDays(9).toEpochDay()))
    }

    /** Файл сохраняет сама активность: экран настроек к этому моменту уже скрыт блокировкой. */
    @Test fun samplesAreWrittenAfterThePickerReturns() {
        seed()
        val activity = rule.activity
        val shadow = org.robolectric.Shadows.shadowOf(activity)
        rule.runOnUiThread { activity.saveSamples("push-samples.jsonl") }
        val request = shadow.nextStartedActivityForResult
        val uri = android.net.Uri.parse("content://test/push-samples.jsonl")
        val out = java.io.ByteArrayOutputStream()
        org.robolectric.Shadows.shadowOf(activity.contentResolver).registerOutputStream(uri, out)
        rule.runOnUiThread {
            shadow.receiveResult(request.intent, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
        }
        val deadline = System.currentTimeMillis() + 10_000
        while (out.size() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(50)
        val lines = out.toString(Charsets.UTF_8).trim().lines()
        org.junit.Assert.assertTrue("файл пустой", lines.size >= 3)
        org.junit.Assert.assertTrue(lines.all { it.startsWith("{\"package\":") && it.endsWith("}") })
    }

    @Test fun allScreensOpenWithRealData() {
        seed()
        rule.onNodeWithText("Всего на счетах и наличными").assertExists()
        rule.onNodeWithText("Траты по дням").assertExists()
        shot("1-home")
        // Плюс раскрывает три способа добавить операцию.
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Добавить")).performClick()
        rule.onNodeWithText("Вручную").assertExists()
        rule.onNodeWithText("Из квитанции").assertExists()
        shot("1-add-menu")
        rule.onNodeWithText("ИИ").performClick()
        rule.onNodeWithText("Записать словами").assertExists()
        shot("1-add-ai")
        rule.onNodeWithText("Отмена").performClick()
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Добавить")).assertExists()

        val page = androidx.compose.ui.test.hasTestTag("home")
        rule.onNode(page).performScrollToNode(androidx.compose.ui.test.hasText("Обязательные платежи"))
        rule.onNodeWithText("Счета и наличные").assertExists()
        rule.onNodeWithText("Коммуналка").assertExists()
        shot("1-home-accounts")
        rule.onNode(page).performScrollToNode(androidx.compose.ui.test.hasText("Вся лента"))
        shot("1-home-plans")
        // Лента теперь отдельный экран: вход с главной, выход стрелкой назад.
        rule.onNodeWithText("Вся лента").performClick()
        rule.onNodeWithText("Лента").assertExists()
        rule.onAllNodesWithText("MAGNUM CASH&CARRY ALMATY KZ").onFirst().assertExists()
        shot("2-feed")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Назад")).performClick()
        rule.onNodeWithText("Всего на счетах и наличными").assertExists()

        // Диалог ввода траты здесь не открываем: поле ввода в нём мигает курсором,
        // и тестовая среда никогда не дожидается «покоя». Его проверять на устройстве.
        rule.onNodeWithText("Разбор").performClick()
        rule.onNodeWithText("Оплата прошла успешно").assertExists()
        shot("4-unparsed")
        // Обучение по образцу: открываем уведомление, отмечаем сумму, видим результат.
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Начислено 150 Б", substring = true))
        rule.onNode(androidx.compose.ui.test.hasText("Начислено 150 Б", substring = true)).performClick()
        rule.onNodeWithText("Научить разбирать").assertExists()
        rule.onNodeWithText("150").performClick()
        rule.onNode(androidx.compose.ui.test.hasText("Кэшбэк · 150", substring = true).or(androidx.compose.ui.test.hasText("Покупка · 150", substring = true))).assertExists()
        shot("4-teach")
        rule.onNodeWithText("Отмена").performClick()
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToIndex(0)

        rule.onNodeWithText("Итоги").performClick()
        rule.onNodeWithText("Потрачено").assertExists()
        shot("5-summary")
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("Топ трат"))
        shot("5-summary-top")

        rule.onNodeWithText("Категории").performClick()
        rule.onNodeWithText("Категории и правила").assertExists()
        shot("6-categories")
        // Правил больше пяти: остальные открываются отдельным списком.
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("Показать ещё"))
        shot("6-rules-short")
        rule.onNodeWithText("Показать ещё").performClick()
        rule.onNodeWithText("Все правила").assertExists()
        shot("6-rules-all")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Назад")).performClick()
        rule.onNodeWithText("Категории и правила").assertExists()

        rule.onNodeWithText("Настройки").performClick()
        rule.onNodeWithText("Сервис").assertExists()
        shot("7-settings")
        rule.onNodeWithText("Банки и карты").performClick()
        rule.onAllNodesWithText("Kaspi Gold").onFirst().assertExists()
        shot("7-settings-banks")
        // Приложение раскрывается в список каналов; канал открывает свои последние уведомления.
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("Сохранено", substring = true))
        rule.onNode(androidx.compose.ui.test.hasText("Сохранено", substring = true)).performClick()
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("Снова записывать примеры"))
        rule.onNodeWithText("payments").assertExists()
        rule.onNodeWithText("promo").assertExists()
        shot("7-settings-channels")
        rule.onNodeWithText("payments").performClick()
        rule.onNodeWithText("Последние уведомления").assertExists()
        rule.onNodeWithText("12 450 ₸ MAGNUM. Доступно: 215 300 ₸").assertExists()
        shot("7-settings-channel")
        rule.onNode(androidx.compose.ui.test.hasContentDescription("Назад")).performClick()
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Выбрать приложение"))
        rule.onNodeWithText("Выбрать приложение").performClick()
        rule.onNodeWithText("Поиск").assertExists()
        shot("7-settings-app-picker")
        rule.onNodeWithText("Закрыть").performClick()
        rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToIndex(0)
        rule.onNodeWithText("Данные").performClick()

        // Режим отладки есть только в бета-сборке; локальная сборка по умолчанию бета.
        (androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>() as App).settings.setDebugMode(true)
        com.badrabbit.smartwallet.service.DebugLog.add("kz.kaspi.mobile, канал не указан: записано как операция")
        com.badrabbit.smartwallet.service.DebugLog.add("org.telegram.messenger, канал messages: нет среди источников, отброшено")
        rule.onNode(androidx.compose.ui.test.hasScrollAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Очистить"))
        rule.onNodeWithText("Режим отладки").assertExists()
        shot("8-debug")
        (androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>() as App).settings.setDebugMode(false)
        com.badrabbit.smartwallet.service.DebugLog.clear()

        // Шторка операции — последним шагом: закрывать её в тестовой среде незачем.
        rule.onNodeWithText("Главная").performClick()
        rule.onNode(page).performScrollToNode(androidx.compose.ui.test.hasText("Вся лента"))
        rule.onAllNodesWithText("MAGNUM CASH&CARRY ALMATY KZ").onFirst().performClick()
        rule.onNodeWithText("Категория").assertExists()
        shot("2-transaction")
    }
}
