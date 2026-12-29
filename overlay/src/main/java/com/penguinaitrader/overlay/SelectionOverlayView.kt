package com.penguinaitrader.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

class SelectionOverlayView(
    context: Context,
    private val onConfirm: (Rect) -> Unit,
    private val onCancel: () -> Unit,
) : View(context) {
    private var startX = 0f
    private var startY = 0f
    private var currentX = 0f
    private var currentY = 0f
    private var dragging = false
    private val selectionPaint = Paint().apply {
        color = 0xFF20C997.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 40f
        isAntiAlias = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
        if (dragging || (currentX != startX && currentY != startY)) {
            canvas.drawRect(selectionRect(), selectionPaint)
        }
        canvas.drawText("ПАЛЬЦЕМ ВЫДЕЛИТЕ ОБЛАСТЬ ГРАФИКА", 24f, 80f, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                currentX = startX
                currentY = startY
                dragging = true
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                currentX = event.x
                currentY = event.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                currentX = event.x
                currentY = event.y
                dragging = false
                invalidate()
                return true
            }
        }
        return true
    }

    fun confirmSelection() {
        val rect = selectionRect()
        if (rect.width() < 80 || rect.height() < 80) {
            onCancel()
        } else {
            onConfirm(rect)
        }
    }

    fun cancelSelection() = onCancel()

    private fun selectionRect(): Rect = Rect(
        min(startX, currentX).toInt(),
        min(startY, currentY).toInt(),
        max(startX, currentX).toInt(),
        max(startY, currentY).toInt(),
    )
}
