package com.badrabbit.smartwallet.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig

enum class AiState(val title: String) {
    READY("готова"),
    NEEDS_DOWNLOAD("модель ещё не скачана"),
    DOWNLOADING("модель скачивается"),
    UNAVAILABLE("на этом телефоне недоступна"),
}

/**
 * Какую из моделей телефона спрашивать. Система даёт две на выбор, умную и быструю,
 * и у каждой бывает новая пробная версия. Какая лучше размечает, показывает проверка.
 */
enum class AiModel(val title: String, internal val stage: Int, internal val preference: Int) {
    FULL("Умная", ModelReleaseStage.STABLE, ModelPreference.FULL),
    FAST("Быстрая", ModelReleaseStage.STABLE, ModelPreference.FAST),
    PREVIEW_FULL("Умная, пробная версия", ModelReleaseStage.PREVIEW, ModelPreference.FULL),
    PREVIEW_FAST("Быстрая, пробная версия", ModelReleaseStage.PREVIEW, ModelPreference.FAST),
}

/** Языковая модель, которая работает на самом телефоне. Текст уведомлений телефон не покидает. */
interface TextAi {
    suspend fun state(): AiState

    /** Просит систему скачать модель. Скачивает её системная служба, не приложение. */
    suspend fun download()

    /** Ответ модели или null, если она недоступна или отказалась. */
    suspend fun ask(prompt: String): String?

    /** Как модель называет себя сама и сколько текста принимает. Для отчёта проверки. */
    suspend fun describe(): String? = null
}

/**
 * Модель телефона через системную службу AICore. [choice] читается при каждом обращении.
 * Пробная версия есть не на каждом телефоне: если её нет, отвечает обычная умная.
 */
class NanoAi(private val choice: () -> AiModel = { AiModel.PREVIEW_FULL }) : TextAi {
    private val clients = HashMap<AiModel, GenerativeModel?>()
    private val missing = HashSet<AiModel>()

    private fun client(m: AiModel): GenerativeModel? = synchronized(clients) {
        clients.getOrPut(m) {
            runCatching {
                Generation.getClient(generationConfig { modelConfig = modelConfig { releaseStage = m.stage; preference = m.preference } })
            }.getOrNull()
        }
    }

    private suspend fun status(m: AiModel): Int? = runCatching { client(m)?.checkStatus() }.getOrNull()

    /** Выбранная модель, а если её на телефоне нет — обычная умная. */
    private suspend fun actual(): AiModel {
        val m = choice()
        if (m == AiModel.FULL) return m
        if (synchronized(clients) { m in missing }) return AiModel.FULL
        val s = status(m)
        if (s == FeatureStatus.AVAILABLE || s == FeatureStatus.DOWNLOADABLE || s == FeatureStatus.DOWNLOADING) return m
        synchronized(clients) { missing += m }
        return AiModel.FULL
    }

    override suspend fun state(): AiState = when (status(actual())) {
        FeatureStatus.AVAILABLE -> AiState.READY
        FeatureStatus.DOWNLOADABLE -> AiState.NEEDS_DOWNLOAD
        FeatureStatus.DOWNLOADING -> AiState.DOWNLOADING
        else -> AiState.UNAVAILABLE
    }

    override suspend fun download() {
        runCatching { client(actual())?.download()?.collect { if (it is DownloadStatus.DownloadFailed) throw it.e } }
    }

    override suspend fun ask(prompt: String): String? = runCatching {
        client(actual())?.generateContent(
            generateContentRequest(TextPart(prompt)) {
                temperature = 0f
                topK = 1
                maxOutputTokens = 256
            },
        )?.candidates?.firstOrNull()?.text
    }.getOrNull()

    override suspend fun describe(): String? {
        val used = actual()
        val m = client(used) ?: return null
        val name = runCatching { m.getBaseModelName() }.getOrNull()?.ifBlank { null }
        val limit = runCatching { m.getTokenLimit() }.getOrNull()
        return listOfNotNull(
            "отвечала «${used.title}»".takeIf { used != choice() }, name, limit?.let { "принимает до $it токенов" },
        ).joinToString(", ").ifEmpty { null }
    }
}
