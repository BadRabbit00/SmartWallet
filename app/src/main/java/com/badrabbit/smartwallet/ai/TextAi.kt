package com.badrabbit.smartwallet.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

enum class AiState(val title: String) {
    READY("готова"),
    NEEDS_DOWNLOAD("модель ещё не скачана"),
    DOWNLOADING("модель скачивается"),
    UNAVAILABLE("на этом телефоне недоступна"),
}

/** Языковая модель, которая работает на самом телефоне. Текст уведомлений телефон не покидает. */
interface TextAi {
    suspend fun state(): AiState

    /** Просит систему скачать модель. Скачивает её системная служба, не приложение. */
    suspend fun download()

    /** Ответ модели или null, если она недоступна или отказалась. */
    suspend fun ask(prompt: String): String?
}

/** Gemini Nano через системную службу AICore. */
class NanoAi : TextAi {
    private val model: GenerativeModel? by lazy { runCatching { Generation.getClient() }.getOrNull() }

    override suspend fun state(): AiState = runCatching {
        when (model?.checkStatus()) {
            FeatureStatus.AVAILABLE -> AiState.READY
            FeatureStatus.DOWNLOADABLE -> AiState.NEEDS_DOWNLOAD
            FeatureStatus.DOWNLOADING -> AiState.DOWNLOADING
            else -> AiState.UNAVAILABLE
        }
    }.getOrDefault(AiState.UNAVAILABLE)

    override suspend fun download() {
        runCatching { model?.download()?.collect { if (it is DownloadStatus.DownloadFailed) throw it.e } }
    }

    override suspend fun ask(prompt: String): String? = runCatching {
        model?.generateContent(
            generateContentRequest(TextPart(prompt)) {
                temperature = 0f
                topK = 1
                maxOutputTokens = 256
            },
        )?.candidates?.firstOrNull()?.text
    }.getOrNull()
}
