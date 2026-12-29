package com.penguinaitrader.ai

import java.io.File

/**
 * Contract for the only permitted model family.
 */
interface PenguinVlEngine {
    suspend fun analyzeChart(modelFile: File, imageFile: File, prompt: String): String
    fun runtimeDiagnostics(): String
}

class ChatLlmPenguinVlEngine : PenguinVlEngine {
    override fun runtimeDiagnostics(): String = PenguinVlNative.runtimeDiagnostics()

    override suspend fun analyzeChart(modelFile: File, imageFile: File, prompt: String): String {
        require(modelFile.isFile) { "Файл модели Penguin-VL-2B не найден: ${modelFile.absolutePath}" }
        require(modelFile.length() == MODEL_SIZE) {
            "Неверный размер модели Penguin-VL-2B: ${modelFile.length()} байт"
        }
        require(imageFile.isFile) { "Изображение графика не найдено: ${imageFile.absolutePath}" }
        require(prompt.isNotBlank()) { "Промпт анализа не может быть пустым" }

        return PenguinVlNative.analyze(
            modelFile.absolutePath,
            imageFile.readBytes(),
            prompt,
        )
    }

    companion object {
        const val MODEL_SIZE = 2_308_878_176L
    }
}
