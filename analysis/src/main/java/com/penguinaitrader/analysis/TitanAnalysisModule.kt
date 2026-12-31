package com.penguinaitrader.analysis

import kotlin.time.TimeSource

class TitanAnalysisModule(
    private val engine: TitanEngine = TitanEngine(),
) : AnalysisModule {
    override var state: AnalysisModuleState = AnalysisModuleState.READY
        private set

    override suspend fun analyze(framePaths: List<String>): AnalysisResult {
        state = AnalysisModuleState.ANALYZING
        val started = TimeSource.Monotonic.markNow()
        return try {
            val result = engine.analyzeFiles(framePaths)
            val analysis = AnalysisResult(
                direction = result.direction,
                confidencePercent = maxOf(result.buyPercent, result.sellPercent),
                buyPercent = result.buyPercent,
                sellPercent = result.sellPercent,
                trend = result.trend,
                explanation = result.explanation,
                signals = result.signals,
                receivedAtMillis = System.currentTimeMillis(),
                diagnostics = AnalysisDiagnostics(
                    elapsedMillis = started.elapsedNow().inWholeMilliseconds,
                    runtimeDiagnostics =
                        "TitanEngine/local-cv; BUY=${"%.1f".format(result.buyPercent)}; " +
                            "SELL=${"%.1f".format(result.sellPercent)}",
                ),
            )
            state = AnalysisModuleState.COMPLETED
            analysis
        } catch (error: Throwable) {
            state = AnalysisModuleState.ERROR
            throw error
        }
    }
}
