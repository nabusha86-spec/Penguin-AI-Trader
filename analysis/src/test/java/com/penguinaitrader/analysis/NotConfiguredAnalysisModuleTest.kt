package com.penguinaitrader.analysis

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NotConfiguredAnalysisModuleTest {
    @Test
    fun moduleIsExplicitlyNotConfigured() {
        val module = NotConfiguredAnalysisModule()

        assertEquals(AnalysisModuleState.NOT_CONFIGURED, module.state)
    }

    @Test
    fun analyzeDoesNotReturnFakeResult() {
        val module = NotConfiguredAnalysisModule()

        assertThrows(IllegalStateException::class.java) {
            runBlocking { module.analyze(listOf("frame.png")) }
        }
    }
}
