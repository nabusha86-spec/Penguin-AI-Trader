package com.penguinaitrader.analysis

import com.penguinaitrader.ai.PenguinVlEngine
import java.io.File
import kotlin.time.TimeSource

class PenguinVlAnalysisModule(
    private val engine: PenguinVlEngine,
    private val modelFile: File,
) : AnalysisModule {
    override var state: AnalysisModuleState = AnalysisModuleState.NOT_CONFIGURED
        private set

    override suspend fun analyze(framePaths: List<String>): AnalysisResult {
        val frames = framePaths.map(::File).filter { it.isFile && it.length() > 0 }
        require(frames.isNotEmpty()) { "Нет реальных кадров графика для анализа" }
        require(modelFile.isFile) { "Модель Penguin-VL-2B не установлена" }

        state = AnalysisModuleState.ANALYZING
        val started = TimeSource.Monotonic.markNow()
        return try {
            val raw = engine.analyzeChart(modelFile, frames.last())
            val result = parsePenguinResponse(raw)
            result.diagnostics = AnalysisDiagnostics(
                elapsedMillis = started.elapsedNow().inWholeMilliseconds,
                runtimeDiagnostics = engine.runtimeDiagnostics(),
            )
            state = AnalysisModuleState.COMPLETED
            result
        } catch (error: Throwable) {
            state = AnalysisModuleState.ERROR
            throw error
        }
    }

    internal fun parsePenguinResponse(raw: String): AnalysisResult {
        val json = raw.substringAfter('{', missingDelimiterValue = "")
            .let { candidate ->
                if (candidate.isEmpty()) "" else "{$candidate"
            }
            .substringBeforeLast('}', missingDelimiterValue = "")
            .let { candidate ->
                if (candidate.isEmpty()) "" else "$candidate}"
            }
        val direction = Regex("\"direction\"\\s*:\\s*\"(BUY|SELL)\"")
            .find(json)
            ?.groupValues
            ?.get(1)
            ?: throw IllegalArgumentException("Penguin-VL вернула неизвестное направление")
        val confidence = Regex("\"confidence_percent\"\\s*:\\s*(\\d+(?:\\.\\d+)?)")
            .find(json)
            ?.groupValues
            ?.get(1)
            ?.toDoubleOrNull()
            ?: throw IllegalArgumentException("Penguin-VL вернула неверный процент уверенности")
        require(confidence in 0.0..100.0) {
            "Процент уверенности Penguin-VL выходит за диапазон 0..100"
        }

        return AnalysisResult(
            direction = direction,
            confidencePercent = confidence,
            receivedAtMillis = System.currentTimeMillis(),
        )
    }
}
