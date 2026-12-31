package com.penguinaitrader.capture

import android.graphics.Rect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class TerminalStatus {
    STOPPED,
    STARTING,
    WAITING_OVERLAY_PERMISSION,
    READY,
    SELECTING_AREA,
    WAITING_SCREEN_CAPTURE,
    SCANNING,
    COMPLETED,
    ERROR,
}

data class TerminalState(
    val status: TerminalStatus = TerminalStatus.STOPPED,
    val message: String = "Терминал остановлен",
    val captureDiagnostic: CaptureDiagnosticStage = CaptureDiagnosticStage.NONE,
    val secondsRemaining: Int = 0,
    val framesCaptured: Int = 0,
    val selectedArea: Rect? = null,
    val scanDurationSeconds: Int = 20,
    val frameCount: Int = 10,
    val buyPercent: Double? = null,
    val sellPercent: Double? = null,
    val analysisDirection: String? = null,
    val analysisExplanation: String? = null,
    val analysisState: AnalysisState = AnalysisState.NOT_CONFIGURED,
    val signalDirection: String? = null,
    val signalConfidencePercent: Double? = null,
    val signalExplanation: String? = null,
)

enum class CaptureDiagnosticStage {
    NONE,
    MEDIA_PROJECTION,
    IMAGE_READER,
    SURFACE,
    VIRTUAL_DISPLAY,
    FIRST_FRAME,
    READY,
}

enum class AnalysisState {
    NOT_CONFIGURED,
    LOADING,
    READY,
    ANALYZING,
    COMPLETED,
    ERROR,
}

object TerminalStateStore {
    private val mutableState = MutableStateFlow(TerminalState())
    val state: StateFlow<TerminalState> = mutableState.asStateFlow()

    fun update(transform: (TerminalState) -> TerminalState) {
        mutableState.value = transform(mutableState.value)
    }

    fun set(status: TerminalStatus, message: String) {
        update { it.copy(status = status, message = message) }
    }
}
