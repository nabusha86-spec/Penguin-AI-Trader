package com.penguinaitrader.ai

import java.io.File

/**
 * Contract for the only permitted model family.
 */
interface PenguinVlEngine {
    suspend fun analyzeChart(modelFile: File, imageFile: File): String
    fun runtimeDiagnostics(): String
}

class ChatLlmPenguinVlEngine : PenguinVlEngine {
    override fun runtimeDiagnostics(): String = PenguinVlNative.runtimeDiagnostics()

    override suspend fun analyzeChart(modelFile: File, imageFile: File): String {
        require(modelFile.isFile) { "Файл модели Penguin-VL-2B не найден: ${modelFile.absolutePath}" }
        require(modelFile.length() == MODEL_SIZE) {
            "Неверный размер модели Penguin-VL-2B: ${modelFile.length()} байт"
        }
        require(imageFile.isFile) { "Изображение графика не найдено: ${imageFile.absolutePath}" }

        return PenguinVlNative.analyze(
            modelFile.absolutePath,
            imageFile.absolutePath,
            ANALYSIS_PROMPT,
        )
    }

    companion object {
        const val MODEL_SIZE = 2_308_878_176L

        private const val ANALYSIS_PROMPT =
            "Проанализируй реальный скриншот торгового графика. Верни строго один JSON-объект " +
                "без markdown и пояснений в формате " +
                "{\"direction\":\"BUY|SELL\",\"confidence_percent\":число от 0 до 100}. " +
                "direction — только BUY или SELL, confidence_percent — уверенность модели. " +
                "Не используй HOLD и не выдумывай данные."
    }
}
