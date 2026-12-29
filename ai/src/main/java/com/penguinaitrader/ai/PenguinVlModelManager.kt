package com.penguinaitrader.ai

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlin.coroutines.coroutineContext

data class ModelDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
) {
    val percent: Int
        get() = if (totalBytes <= 0) 0 else
            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
}

class PenguinVlModelManager(
    private val modelsDirectory: File,
) {
    val modelFile: File = File(modelsDirectory, MODEL_FILE_NAME)
    private val checksumFile: File = File(modelsDirectory, "$MODEL_FILE_NAME.sha256")

    fun isInstalled(): Boolean =
        modelFile.isFile &&
            modelFile.length() == ChatLlmPenguinVlEngine.MODEL_SIZE &&
            checksumFile.isFile &&
            checksumFile.readText().trim() == MODEL_SHA256

    fun download(): Flow<ModelDownloadProgress> = flow {
        modelsDirectory.mkdirs()
        val tempFile = File(modelsDirectory, "$MODEL_FILE_NAME.part")

        var downloaded = if (tempFile.isFile) tempFile.length() else 0L
        if (downloaded > ChatLlmPenguinVlEngine.MODEL_SIZE) {
            tempFile.delete()
            downloaded = 0L
        }

        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            if (downloaded > 0) {
                setRequestProperty("Range", "bytes=$downloaded-")
            }
        }
        connection.connect()
        val responseCode = connection.responseCode
        require(responseCode == HttpURLConnection.HTTP_OK ||
            responseCode == HttpURLConnection.HTTP_PARTIAL) {
            "Не удалось загрузить Penguin-VL-2B: HTTP $responseCode"
        }

        val append = responseCode == HttpURLConnection.HTTP_PARTIAL
        val total = if (append) {
            downloaded + (connection.contentLengthLong.takeIf { it >= 0 } ?: 0)
        } else {
            downloaded = 0L
            connection.contentLengthLong
        }
        require(total == ChatLlmPenguinVlEngine.MODEL_SIZE) {
            "Сервер вернул неподдерживаемый размер модели: $total"
        }

        connection.inputStream.use { input ->
            FileOutputStream(tempFile, append).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    downloaded += count
                    emit(ModelDownloadProgress(downloaded, total))
                }
            }
        }

        require(downloaded == ChatLlmPenguinVlEngine.MODEL_SIZE) {
            "Загрузка прервана: $downloaded из ${ChatLlmPenguinVlEngine.MODEL_SIZE} байт"
        }
        val sha256 = sha256(tempFile)
        require(sha256 == MODEL_SHA256) {
            "SHA-256 модели не совпадает: $sha256"
        }
        if (modelFile.exists()) modelFile.delete()
        require(tempFile.renameTo(modelFile)) { "Не удалось установить файл модели" }
        checksumFile.writeText(MODEL_SHA256)
    }.flowOn(Dispatchers.IO)

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    companion object {
        private const val MODEL_FILE_NAME = "penguin-vl-2b.bin"
        private const val MODEL_SHA256 =
            "a31e15ebb42f6da740e898ea613274d5d68ce04f637d25c2cdbdbed6c3d166f5"
        private const val MODEL_URL =
            "https://modelscope.cn/api/v1/models/judd2024/chatllm_quantized_hunyuan/" +
                "repo?Revision=master&FilePath=penguin-vl-2b.bin"
    }
}
