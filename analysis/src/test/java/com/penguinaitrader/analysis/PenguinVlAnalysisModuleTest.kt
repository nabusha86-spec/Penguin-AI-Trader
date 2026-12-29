package com.penguinaitrader.analysis

import com.penguinaitrader.ai.PenguinVlEngine
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PenguinVlAnalysisModuleTest {
    @Test
    fun retriesAmbiguousResponseWithSameImage() {
        val model = kotlin.io.path.createTempFile("penguin-vl-", ".bin").toFile()
        val image = kotlin.io.path.createTempFile("chart-", ".png").toFile()
        image.writeBytes(byteArrayOf(1, 2, 3))
        val engine = object : PenguinVlEngine {
            var calls = 0
            override suspend fun analyzeChart(
                modelFile: File,
                imageFile: File,
                prompt: String,
            ): String {
                calls++
                assertEquals(model, modelFile)
                assertEquals(image, imageFile)
                return if (calls == 1) {
                    "Возможны BUY или SELL"
                } else {
                    "{\"direction\":\"BUY\",\"confidence_percent\":81.4,\"explanation\":\"Рост импульса\"}"
                }
            }
            override fun runtimeDiagnostics(): String = "{}"
        }
        val module = PenguinVlAnalysisModule(engine, model)

        try {
            val result = runBlocking {
                module.analyze(listOf(image.absolutePath))
            }

            assertEquals(2, engine.calls)
            assertEquals("BUY", result.direction)
            assertEquals(81.4, result.confidencePercent)
        } finally {
            model.delete()
            image.delete()
        }
    }

    @Test
    fun parsesValidatedBuyResponse() {
        val module = PenguinVlAnalysisModule(FakeEngine, File("unused.bin"))
        val result = module.parsePenguinResponse(
            "{\"direction\":\"BUY\",\"confidence_percent\":87.5,\"explanation\":\"Рост импульса\"}",
        )

        assertEquals("BUY", result.direction)
        assertEquals(87.5, result.confidencePercent)
        assertEquals("Рост импульса", result.explanation)
    }

    @Test
    fun parsesFreeFormResponseAndExtractsRationale() {
        val module = PenguinVlAnalysisModule(FakeEngine, File("unused.bin"))
        val result = module.parsePenguinResponse(
            "Анализ завершён. Направление: SELL. Уверенность: 73.2%. " +
                "Обоснование: нисходящий импульс.",
        )

        assertEquals("SELL", result.direction)
        assertEquals(73.2, result.confidencePercent)
        assertEquals(
            "Анализ завершён. Направление: SELL. Уверенность: 73.2%. " +
                "Обоснование: нисходящий импульс.",
            result.explanation,
        )
    }

    @Test
    fun rejectsMalformedOrOutOfRangeResponse() {
        val module = PenguinVlAnalysisModule(FakeEngine, File("unused.bin"))

        assertFailsWith<IllegalArgumentException> {
            module.parsePenguinResponse("{\"direction\":\"HOLD\",\"confidence_percent\":50}")
        }
        assertFailsWith<IllegalArgumentException> {
            module.parsePenguinResponse("{\"direction\":\"SELL\",\"confidence_percent\":101}")
        }
    }

    private object FakeEngine : PenguinVlEngine {
        override suspend fun analyzeChart(modelFile: File, imageFile: File, prompt: String): String = ""
        override fun runtimeDiagnostics(): String = "{}"
    }
}
