package com.penguinaitrader.analysis

import com.penguinaitrader.ai.PenguinVlEngine
import java.io.File
import kotlin.time.TimeSource

class PenguinVlAnalysisModule(
    private val engine: PenguinVlEngine,
    private val modelFile: File,
) : AnalysisModule {
    private val primaryPrompt = """
        Проанализируй ТОЛЬКО переданный скриншот чистой области японского свечного графика.
        Определи направление движения цены по последовательности свечей, локальным максимумам и минимумам,
        импульсу и возможному развороту.
        Верни строго один JSON-объект без markdown:
        {"direction":"BUY|SELL","confidence_percent":число от 0 до 100,"explanation":"краткое обоснование на русском"}
        direction обязан быть одним из BUY или SELL. Не используй HOLD, WAIT, NO SIGNAL и не выдумывай данные.
    """.trimIndent()

    private val mandatoryChoicePrompt = """
        Ответ предыдущего анализа был неоднозначным. Используя ТО ЖЕ переданное изображение,
        обязательно выбери ровно одно направление: BUY или SELL.
        Верни только один JSON-обект:
        {"direction":"BUY|SELL","confidence_percent":число от 0 до 100,"explanation":"краткое обоснование на русском"}
    """.trimIndent()

    override var state: AnalysisModuleState = AnalysisModuleState.NOT_CONFIGURED
        private set

    override suspend fun analyze(framePaths: List<String>): AnalysisResult {
        val frames = framePaths.map(::File).filter { it.isFile && it.length() > 0 }
        require(frames.isNotEmpty()) { "Нет реальных кадров графика для анализа" }
        require(modelFile.isFile) { "Модель Penguin-VL-2B не установлена" }

        state = AnalysisModuleState.ANALYZING
        val started = TimeSource.Monotonic.markNow()
        return try {
            val image = frames.last()
            val raw = engine.analyzeChart(modelFile, image, primaryPrompt)
            val result = try {
                parsePenguinResponse(raw)
            } catch (_: Throwable) {
                val retryRaw = engine.analyzeChart(modelFile, image, mandatoryChoicePrompt)
                parsePenguinResponse(retryRaw)
            }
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
        val explicitDirection = Regex(
            """"direction"\s*:\s*"?(BUY|SELL)"?""",
            RegexOption.IGNORE_CASE,
        ).find(raw)?.groupValues?.get(1)?.uppercase()
        val buyCount = Regex("""(?<![A-Z0-9])BUY(?![A-Z0-9])""", RegexOption.IGNORE_CASE)
            .findAll(raw).count()
        val sellCount = Regex("""(?<![A-Z0-9])SELL(?![A-Z0-9])""", RegexOption.IGNORE_CASE)
            .findAll(raw).count()
        require(explicitDirection != null || buyCount > 0 || sellCount > 0) {
            "Penguin-VL не вернула направление BUY или SELL"
        }
        if (explicitDirection == null) {
            require(buyCount == 0 || sellCount == 0) {
                "Penguin-VL вернула неоднозначное направление"
            }
        }
        val direction = explicitDirection ?: if (buyCount > 0) "BUY" else "SELL"
        val confidence = Regex(
            """(?:"confidence_percent"|"confidence"|confidence|уверенность)[^0-9]{0,20}([0-9]+(?:[.,][0-9]+)?)""",
            RegexOption.IGNORE_CASE,
        ).find(raw)
            ?.groupValues
            ?.get(1)
            ?.replace(',', '.')
            ?.toDoubleOrNull()
            ?: throw IllegalArgumentException("Penguin-VL вернула неверный процент уверенности")
        require(confidence in 0.0..100.0) {
            "Процент уверенности Penguin-VL выходит за диапазон 0..100"
        }
        val explanation = Regex(
            """"(?:explanation|reason|rationale)"\s*:\s*"([^"]+)"""",
            RegexOption.IGNORE_CASE,
        ).find(raw)
            ?.groupValues
            ?.get(1)
            ?.replace("\\n", " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: raw
                .replace(Regex("""```(?:json)?""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .takeIf { it.isNotBlank() && it.length <= 240 }
            ?: throw IllegalArgumentException("Penguin-VL не вернула обоснование")

        return AnalysisResult(
            direction = direction,
            confidencePercent = confidence,
            explanation = explanation,
            receivedAtMillis = System.currentTimeMillis(),
        )
    }
}
