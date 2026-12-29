package com.penguinaitrader.analysis

import com.penguinaitrader.ai.PenguinVlEngine
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PenguinVlAnalysisModuleTest {
    @Test
    fun parsesValidatedBuyResponse() {
        val module = PenguinVlAnalysisModule(FakeEngine, File("unused.bin"))
        val result = module.parsePenguinResponse(
            "{\"direction\":\"BUY\",\"confidence_percent\":87.5}",
        )

        assertEquals("BUY", result.direction)
        assertEquals(87.5, result.confidencePercent)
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
        override suspend fun analyzeChart(modelFile: File, imageFile: File): String = ""
        override fun runtimeDiagnostics(): String = "{}"
    }
}
