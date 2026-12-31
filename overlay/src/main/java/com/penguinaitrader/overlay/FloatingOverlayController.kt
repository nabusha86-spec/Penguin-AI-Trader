package com.penguinaitrader.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.penguinaitrader.capture.TerminalState
import com.penguinaitrader.capture.TerminalStateStore
import com.penguinaitrader.capture.TerminalStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class FloatingOverlayController(
    private val context: Context,
    private val onArea: () -> Unit,
    private val onScan: () -> Unit,
    private val onStop: () -> Unit,
) {
    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val preferences =
        context.getSharedPreferences("penguin_overlay", Context.MODE_PRIVATE)
    private var expandedView: View? = null
    private var compactView: View? = null
    private var stateJob: Job? = null
    private var compact = false
    private var x = preferences.getInt("x", 24)
    private var y = preferences.getInt("y", 180)
    private var showStatus = true

    fun show(scope: CoroutineScope) {
        if (expandedView != null || compactView != null) return
        showExpanded()
        stateJob = scope.launch(Dispatchers.Main) {
            TerminalStateStore.state.collect { update(it) }
        }
    }

    fun hide() {
        stateJob?.cancel()
        stateJob = null
        expandedView?.let { runCatching { windowManager.removeView(it) } }
        compactView?.let { runCatching { windowManager.removeView(it) } }
        expandedView = null
        compactView = null
    }

    fun minimize() {
        expandedView?.let { windowManager.removeView(it) }
        expandedView = null
        compact = true
        showCompact()
    }

    fun restore() {
        compactView?.let { windowManager.removeView(it) }
        compactView = null
        compact = false
        showExpanded()
    }

    fun isVisible(): Boolean = expandedView != null || compactView != null

    fun setStatusVisible(visible: Boolean) {
        showStatus = visible
        expandedView?.let { view ->
            val tag = view.tag as? OverlayTag
            tag?.timer?.visibility = if (visible) View.VISIBLE else View.GONE
            tag?.progress?.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    fun isOverlapping(rect: android.graphics.Rect): Boolean {
        val view = expandedView ?: compactView ?: return false
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val overlayRect = android.graphics.Rect(
            location[0],
            location[1],
            location[0] + view.width,
            location[1] + view.height,
        )
        return android.graphics.Rect.intersects(overlayRect, rect)
    }

    private fun showExpanded() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xF21B2635.toInt())
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val indicator = View(context).apply {
            setBackgroundColor(0xFF808080.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                marginEnd = dp(8)
            }
        }
        val title = TextView(context).apply {
            text = "TITAN ENGINE"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val mode = TextView(context).apply {
            text = "ГОТОВ"
            setTextColor(0xFFB7C2CE.toInt())
            textSize = 11f
        }
        titleRow.addView(indicator)
        titleRow.addView(title)
        titleRow.addView(mode)

        val timer = TextView(context).apply {
            text = "Терминал готов"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        }
        val progress = ProgressBar(
            context,
            null,
            android.R.attr.progressBarStyleHorizontal,
        ).apply {
            max = 100
            progress = 0
        }
        val signal = TextView(context).apply {
            text = ""
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 24f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(2))
            visibility = View.GONE
        }
        val explanation = TextView(context).apply {
            text = ""
            setTextColor(0xFFDDE6EF.toInt())
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(2), dp(4), dp(8))
            visibility = View.GONE
        }
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val area = overlayButton("ОБЛАСТЬ") { onArea() }
        val scan = overlayButton("СКАН") { onScan() }
        val stop = overlayButton("СТОП") { onStop() }
        val minimize = overlayButton("СВЕРНУТЬ") { minimize() }
        buttons.addView(area)
        buttons.addView(scan)
        buttons.addView(stop)
        buttons.addView(minimize)
        root.addView(titleRow)
        root.addView(timer)
        root.addView(progress)
        root.addView(signal)
        root.addView(explanation)
        root.addView(buttons)
        root.tag = OverlayTag(indicator, mode, timer, progress, signal, explanation, scan)

        val params = overlayParams(dp(280), WindowManager.LayoutParams.WRAP_CONTENT)
        params.gravity = Gravity.TOP or Gravity.START
        params.x = x
        params.y = y
        makeDraggable(root, params)
        windowManager.addView(root, params)
        expandedView = root
    }

    private fun showCompact() {
        val icon = TextView(context).apply {
            text = "P"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xFF20C997.toInt())
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setOnClickListener { restore() }
        }
        val params = overlayParams(dp(56), dp(56))
        params.gravity = Gravity.TOP or Gravity.START
        params.x = x
        params.y = y
        makeDraggable(icon, params)
        windowManager.addView(icon, params)
        compactView = icon
    }

    private fun update(state: TerminalState) {
        val root = expandedView ?: return
        val tag = root.tag as? OverlayTag ?: return
        val color = when (state.status) {
            TerminalStatus.READY, TerminalStatus.COMPLETED -> 0xFF20C997.toInt()
            TerminalStatus.STARTING,
            TerminalStatus.WAITING_OVERLAY_PERMISSION,
            TerminalStatus.WAITING_SCREEN_CAPTURE,
            TerminalStatus.SELECTING_AREA -> 0xFFFFC107.toInt()
            TerminalStatus.ERROR -> 0xFFFF5252.toInt()
            TerminalStatus.STOPPED -> 0xFF808080.toInt()
            TerminalStatus.SCANNING -> 0xFFFFC107.toInt()
        }
        tag.indicator.setBackgroundColor(color)
        tag.mode.text = when (state.status) {
            TerminalStatus.SCANNING -> "СКАНИРОВАНИЕ"
            TerminalStatus.COMPLETED -> "КАДРЫ СОБРАНЫ"
            TerminalStatus.ERROR -> "ОШИБКА"
            else -> state.status.name
        }
        tag.timer.text = if (state.status == TerminalStatus.SCANNING) {
            "Выбранная область: ${state.framesCaptured} кадр"
        } else {
            state.message
        }
        val direction = state.signalDirection
        if (direction == "BUY" || direction == "SELL") {
            tag.signal.visibility = View.VISIBLE
            tag.explanation.visibility = View.VISIBLE
            tag.signal.text = "$direction • ${"%.1f".format(state.signalConfidencePercent ?: 0.0)}%"
            tag.signal.setTextColor(
                if (direction == "BUY") 0xFF20C997.toInt() else 0xFFFF5252.toInt()
            )
            tag.explanation.text = state.signalExplanation.orEmpty()
        } else {
            tag.signal.visibility = View.GONE
            tag.explanation.visibility = View.GONE
        }
        val duration = state.scanDurationSeconds.coerceAtLeast(1)
        tag.progress.progress =
            ((duration - state.secondsRemaining).coerceIn(0, duration) * 100 / duration)
        tag.scan.isEnabled = state.status == TerminalStatus.READY ||
            state.status == TerminalStatus.COMPLETED ||
            state.status == TerminalStatus.ERROR
    }

    private fun overlayButton(label: String, action: () -> Unit): Button =
        Button(context).apply {
            text = label
            textSize = 9f
            setPadding(dp(3), dp(8), dp(3), dp(8))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            )
        }

    private fun overlayParams(width: Int, height: Int) =
        WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )

    private fun makeDraggable(view: View, params: WindowManager.LayoutParams) {
        var lastX = 0
        var lastY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = params.x
                    lastY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val displayWidth = context.resources.displayMetrics.widthPixels
                    val displayHeight = context.resources.displayMetrics.heightPixels
                    params.x = (lastX + (event.rawX - touchX).toInt())
                        .coerceIn(0, (displayWidth - view.width).coerceAtLeast(0))
                    params.y = (lastY + (event.rawY - touchY).toInt())
                        .coerceIn(0, (displayHeight - view.height).coerceAtLeast(0))
                    windowManager.updateViewLayout(view, params)
                    x = params.x
                    y = params.y
                    preferences.edit().putInt("x", x).putInt("y", y).apply()
                }
                MotionEvent.ACTION_UP -> if (view is TextView && view.text == "P") view.performClick()
            }
            false
        }
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private data class OverlayTag(
        val indicator: View,
        val mode: TextView,
        val timer: TextView,
        val progress: ProgressBar,
        val signal: TextView,
        val explanation: TextView,
        val scan: Button,
    )
}
