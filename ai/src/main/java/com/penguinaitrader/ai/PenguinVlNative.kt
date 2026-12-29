package com.penguinaitrader.ai

internal object PenguinVlNative {
    init {
        System.loadLibrary("penguin_vl_jni")
    }

    external fun analyze(modelPath: String, imagePath: String, prompt: String): String

    external fun runtimeDiagnostics(): String
}
