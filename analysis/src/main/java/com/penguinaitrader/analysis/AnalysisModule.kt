package com.penguinaitrader.analysis

enum class AnalysisModuleState {
    NOT_CONFIGURED,
    LOADING,
    READY,
    ANALYZING,
    COMPLETED,
    ERROR,
}

data class AnalysisResult(
    val direction: String? = null,
    val confidencePercent: Double? = null,
    val buyPercent: Double? = null,
    val sellPercent: Double? = null,
    val trend: String? = null,
    val explanation: String? = null,
    val signals: List<String> = emptyList(),
    val receivedAtMillis: Long? = null,
    var diagnostics: AnalysisDiagnostics? = null,
)

data class AnalysisDiagnostics(
    val elapsedMillis: Long,
    val runtimeDiagnostics: String,
)

interface AnalysisModule {
    val state: AnalysisModuleState

    suspend fun analyze(framePaths: List<String>): AnalysisResult
}

class NotConfiguredAnalysisModule : AnalysisModule {
    override val state: AnalysisModuleState = AnalysisModuleState.NOT_CONFIGURED

    override suspend fun analyze(framePaths: List<String>): AnalysisResult =
        throw IllegalStateException("МОДУЛЬ АНАЛИЗА НЕ НАСТРОЕН")
}
