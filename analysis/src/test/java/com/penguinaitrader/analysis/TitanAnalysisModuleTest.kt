package com.penguinaitrader.analysis

import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TitanAnalysisModuleTest {
    @Test
    fun rejectsMissingFrames() {
        val module = TitanAnalysisModule()
        assertFailsWith<IllegalArgumentException> {
            runBlocking { module.analyze(emptyList()) }
        }
    }

    @Test
    fun engineHasNoExternalModelDependency() {
        val source = File("src/main/java/com/penguinaitrader/analysis/TitanEngine.kt")
            .readText()
        assertTrue("TitanEngine" in source)
        assertTrue("BitmapFactory" in source)
        assertTrue("Penguin" !in source)
        assertTrue("ChatLlm" !in source)
    }

    @Test
    fun scanConfigurationContainsRequiredOptions() {
        val source = File("../ui/src/main/java/com/penguinaitrader/ui/MainActivity.kt")
            .readText()
        assertTrue("listOf(\"5\", \"10\", \"15\", \"20\")" in source)
        assertTrue("listOf(\"5\", \"10\", \"20\")" in source)
    }
}
