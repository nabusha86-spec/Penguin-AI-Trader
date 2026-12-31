package com.penguinaitrader.analysis

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class TitanCandle(
    val frameIndex: Int,
    val centerX: Float,
    val wickTop: Float,
    val bodyTop: Float,
    val bodyBottom: Float,
    val wickBottom: Float,
    val bullish: Boolean,
)

data class TitanAnalysis(
    val direction: String,
    val buyPercent: Double,
    val sellPercent: Double,
    val trend: String,
    val explanation: String,
    val signals: List<String>,
)

class TitanEngine {
    fun analyzeFiles(framePaths: List<String>): TitanAnalysis {
        require(framePaths.isNotEmpty()) { "Нет реальных кадров графика для анализа" }
        val frames = framePaths.mapIndexed { index, path ->
            val file = File(path)
            require(file.isFile && file.length() > 0) { "Кадр недоступен: $path" }
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                ?: throw IllegalArgumentException("Не удалось декодировать кадр: $path")
            try {
                val scaled = scaleForAnalysis(bitmap)
                try {
                    DetectFrame(scaled, index).candles
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
            } finally {
                bitmap.recycle()
            }
        }
        val candles = deduplicate(frames)
        require(candles.isNotEmpty()) {
            "На выбранной области не распознаны японские свечи"
        }
        return score(candles)
    }

    private fun scaleForAnalysis(bitmap: Bitmap): Bitmap {
        val maxWidth = 900
        val maxHeight = 700
        val scale = min(1.0f, min(maxWidth.toFloat() / bitmap.width, maxHeight.toFloat() / bitmap.height))
        if (scale >= 1.0f) return bitmap
        val width = max(1, (bitmap.width * scale).toInt())
        val height = max(1, (bitmap.height * scale).toInt())
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }

    private fun deduplicate(frames: List<List<TitanCandle>>): List<TitanCandle> {
        val result = mutableListOf<TitanCandle>()
        frames.forEach { frame ->
            frame.forSortedCandles().forEach { candle ->
                val duplicate = result.lastOrNull { previous ->
                    abs(previous.centerX - candle.centerX) <= candle.frameWidth() * 0.025f &&
                        abs(previous.wickTop - candle.wickTop) <= candle.frameHeight() * 0.03f &&
                        abs(previous.wickBottom - candle.wickBottom) <= candle.frameHeight() * 0.03f &&
                        previous.bullish == candle.bullish
                }
                if (duplicate == null) result += candle
            }
        }
        return result
    }

    private fun score(candles: List<TitanCandle>): TitanAnalysis {
        val ordered = candles.sortedWith(compareBy<TitanCandle> { it.frameIndex }.thenBy { it.centerX })
        val closes = ordered.map {
            val closeY = if (it.bullish) it.bodyTop else it.bodyBottom
            -closeY.toDouble()
        }
        val frameHeight = ordered.maxOf { it.frameHeight() }
        val slope = regressionSlope(closes)
        val trendStrength = abs(slope) / max(1f, frameHeight)
        val trend = when {
            trendStrength < 0.004f -> "боковое движение"
            slope > 0 -> "восходящий тренд"
            else -> "нисходящий тренд"
        }

        val latest = ordered.takeLast(min(5, ordered.size))
        val previous = ordered.take(max(0, ordered.size - latest.size))
        val latestClose = closes.last()
        val priorClose = if (previous.isNotEmpty()) closes[previous.lastIndex] else latestClose
        val momentum = latestClose - priorClose
        val support = ordered.maxOf { it.wickBottom }
        val resistance = ordered.minOf { it.wickTop }
        val supportDistance = abs(latestClose + support)
        val resistanceDistance = abs(latestClose + resistance)
        val lowerShadowRatio = shadowRatio(latest.last(), upper = false)
        val upperShadowRatio = shadowRatio(latest.last(), upper = true)
        val bullishCount = latest.count { it.bullish }
        val bearishCount = latest.size - bullishCount
        val signals = mutableListOf<String>()
        var buyScore = 50.0
        var sellScore = 50.0

        if (slope > 0) {
            buyScore += min(18.0, trendStrength * 900.0)
            signals += "Восходящий наклон подтверждается последовательностью закрытий"
        } else if (slope < 0) {
            sellScore += min(18.0, trendStrength * 900.0)
            signals += "Нисходящий наклон подтверждается последовательностью закрытий"
        } else {
            signals += "Цены находятся в боковом диапазоне"
        }

        if (momentum > frameHeight * 0.02f) {
            buyScore += 8.0
            signals += "Последний импульс направлен вверх"
        } else if (momentum < -frameHeight * 0.02f) {
            sellScore += 8.0
            signals += "Последний импульс направлен вниз"
        }

        if (bullishCount > bearishCount) {
            buyScore += (bullishCount - bearishCount) * 2.5
            signals += "Бычьи свечи преобладают в последних кадрах"
        } else if (bearishCount > bullishCount) {
            sellScore += (bearishCount - bullishCount) * 2.5
            signals += "Медвежьи свечи преобладают в последних кадрах"
        }

        if (lowerShadowRatio >= 1.5f && latest.last().bullish) {
            buyScore += 7.0
            signals += "Длинная нижняя тень показывает отскок покупателей"
        }
        if (upperShadowRatio >= 1.5f && !latest.last().bullish) {
            sellScore += 7.0
            signals += "Длинная верхняя тень показывает давление продавцов"
        }
        if (supportDistance <= frameHeight * 0.08f && lowerShadowRatio >= 1.2f) {
            buyScore += 9.0
            signals += "Цена взаимодействует с локальной поддержкой"
        }
        if (resistanceDistance <= frameHeight * 0.08f && upperShadowRatio >= 1.2f) {
            sellScore += 9.0
            signals += "Цена взаимодействует с локальным сопротивлением"
        }
        if (detectEngulfing(ordered)) {
            val bullishEngulfing = ordered.last().bullish
            if (bullishEngulfing) {
                buyScore += 8.0
                signals += "Обнаружено бычье поглощение"
            } else {
                sellScore += 8.0
                signals += "Обнаружено медвежье поглощение"
            }
        }

        val total = buyScore + sellScore
        var buyPercent = (buyScore / total * 100.0)
        var sellPercent = 100.0 - buyPercent
        buyPercent = buyPercent.coerceIn(50.0, 90.0)
        sellPercent = 100.0 - buyPercent
        if (sellScore > buyScore) {
            val sell = (sellScore / total * 100.0).coerceIn(50.0, 90.0)
            sellPercent = sell
            buyPercent = 100.0 - sell
        }
        val direction = if (buyPercent >= sellPercent) "BUY" else "SELL"
        val explanation = buildExplanation(direction, trend, signals)
        return TitanAnalysis(direction, buyPercent, sellPercent, trend, explanation, signals)
    }

    private fun buildExplanation(direction: String, trend: String, signals: List<String>): String =
        if (direction == "BUY") {
            "BUY. $trend. ${signals.firstOrNull() ?: "Структура свечей поддерживает продолжение вверх"}."
        } else {
            "SELL. $trend. ${signals.firstOrNull() ?: "Структура свечей поддерживает продолжение вниз"}."
        }

    private fun detectEngulfing(candles: List<TitanCandle>): Boolean {
        if (candles.size < 2) return false
        val previous = candles[candles.lastIndex - 1]
        val latest = candles.last()
        val previousBody = abs(previous.bodyBottom - previous.bodyTop)
        val latestBody = abs(latest.bodyBottom - latest.bodyTop)
        return latestBody > previousBody * 1.15f &&
            latest.bullish != previous.bullish &&
            latest.bodyTop <= previous.bodyTop &&
            latest.bodyBottom >= previous.bodyBottom
    }

    private fun shadowRatio(candle: TitanCandle, upper: Boolean): Float {
        val body = max(1f, abs(candle.bodyBottom - candle.bodyTop))
        return if (upper) (candle.bodyTop - candle.wickTop) / body
        else (candle.wickBottom - candle.bodyBottom) / body
    }

    private fun regressionSlope(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val xMean = (values.lastIndex / 2.0)
        val yMean = values.average()
        val numerator = values.indices.sumOf { (it - xMean) * (values[it] - yMean) }
        val denominator = values.indices.sumOf { (it - xMean).pow(2) }
        return if (denominator == 0.0) 0.0 else numerator / denominator
    }

    private inner class DetectFrame(
        private val bitmap: Bitmap,
        private val frameIndex: Int,
    ) {
        val candles: List<TitanCandle>

        init {
            candles = detect()
        }

        private fun detect(): List<TitanCandle> {
            val width = bitmap.width
            val height = bitmap.height
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val classes = Array(width) { ByteArray(height) }
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val color = pixels[y * width + x]
                    val r = Color.red(color)
                    val g = Color.green(color)
                    val b = Color.blue(color)
                    classes[x][y] = when {
                        g > 70 && g - r > 22 && g - b > 18 -> 1
                        r > 70 && r - g > 22 && r - b > 18 -> -1
                        else -> 0
                    }
                }
            }
            val xCounts = IntArray(width)
            for (x in 0 until width) {
                xCounts[x] = classes[x].count { it != 0.toByte() }
            }
            val xClusters = mutableListOf<IntRange>()
            var start = -1
            var previous = -1
            for (x in xCounts.indices) {
                val active = xCounts[x] >= 3
                if (active && start < 0) start = x
                if (active) previous = x
                if (!active && start >= 0) {
                    if (x - previous <= 3) continue
                    xClusters += start..previous
                    start = -1
                    previous = -1
                }
            }
            if (start >= 0) xClusters += start..previous

            return xClusters.mapNotNull { range ->
                val candleWidth = range.last - range.first + 1
                if (candleWidth < 2 || candleWidth > width * 0.12f) return@mapNotNull null
                val yCounts = IntArray(height)
                for (x in range) {
                    for (y in 0 until height) {
                        if (classes[x][y] != 0.toByte()) yCounts[y]++
                    }
                }
                val denseThreshold = max(2, (candleWidth * 0.32f).toInt())
                val dense = yCounts.indices.filter { yCounts[it] >= denseThreshold }
                val colored = yCounts.indices.filter { yCounts[it] > 0 }
                if (colored.isEmpty()) return@mapNotNull null
                val bodyTop = dense.firstOrNull()?.toFloat() ?: colored.first().toFloat()
                val bodyBottom = dense.lastOrNull()?.toFloat() ?: colored.last().toFloat()
                val wickTop = colored.first().toFloat()
                val wickBottom = colored.last().toFloat()
                val candleHeight = wickBottom - wickTop
                if (candleHeight < 3f || candleHeight > height * 0.65f) return@mapNotNull null
                val xCenter = (range.first + range.last) / 2f
                val centerX = (range.first + range.last) / 2
                val bullish = classes[centerX][
                    ((bodyTop + bodyBottom) / 2f).toInt().coerceIn(0, height - 1)
                ] > 0
                TitanCandle(
                    frameIndex = frameIndex,
                    centerX = xCenter,
                    wickTop = wickTop,
                    bodyTop = bodyTop,
                    bodyBottom = bodyBottom,
                    wickBottom = wickBottom,
                    bullish = bullish,
                ).withFrameSize(width, height)
            }
        }
    }

    private data class FrameMeta(val width: Int, val height: Int)

    private fun TitanCandle.frameWidth(): Float = 1f
    private fun TitanCandle.frameHeight(): Float = 1f
    private fun TitanCandle.withFrameSize(width: Int, height: Int): TitanCandle =
        this.copy(centerX = centerX / width, wickTop = wickTop / height,
            bodyTop = bodyTop / height, bodyBottom = bodyBottom / height,
            wickBottom = wickBottom / height)

    private fun List<TitanCandle>.forSortedCandles(): List<TitanCandle> = sortedBy { it.centerX }
}
