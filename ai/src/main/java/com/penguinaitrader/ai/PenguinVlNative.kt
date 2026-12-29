package com.penguinaitrader.ai

internal object PenguinVlNative {
    init {
        System.loadLibrary("penguin_vl_jni")
    }

    external fun analyze(modelPath: String, imageBytes: ByteArray, prompt: String): String

    external fun runtimeDiagnostics(): String
}
