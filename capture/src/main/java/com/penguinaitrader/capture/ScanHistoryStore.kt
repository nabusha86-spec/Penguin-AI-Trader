package com.penguinaitrader.capture

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ScanRecord(
    val id: Long,
    val createdAtMillis: Long,
    val durationSeconds: Int,
    val elapsedSeconds: Int,
    val frames: Int,
    val status: String,
    val pair: String,
    val market: String,
    val expiry: String,
    val errorMessage: String? = null,
)

class ScanHistoryStore(context: Context) {
    private val appContext = context.applicationContext
    private val preferences = context.applicationContext.getSharedPreferences(
        "penguin_scan_history",
        Context.MODE_PRIVATE,
    )

    suspend fun add(record: ScanRecord) = withContext(Dispatchers.IO) {
        val records = readRecords().toMutableList()
        records.add(0, record)
        val json = JSONArray()
        records.take(200).forEach {
            json.put(JSONObject().apply {
                put("id", it.id)
                put("createdAtMillis", it.createdAtMillis)
                put("durationSeconds", it.durationSeconds)
                put("elapsedSeconds", it.elapsedSeconds)
                put("frames", it.frames)
                put("status", it.status)
                put("pair", it.pair)
                put("market", it.market)
                put("expiry", it.expiry)
                put("errorMessage", it.errorMessage ?: "")
            })
        }
        preferences.edit().putString("records", json.toString()).apply()
        pruneOldFrameDirectories()
    }

    suspend fun read(): List<ScanRecord> = withContext(Dispatchers.IO) { readRecords() }

    suspend fun clear() = withContext(Dispatchers.IO) {
        preferences.edit().remove("records").apply()
    }

    private fun pruneOldFrameDirectories() {
        val scans = File(appContext.getExternalFilesDir(null), "scans")
        val directories = scans.listFiles()?.filter { it.isDirectory }?.sortedByDescending {
            it.lastModified()
        } ?: return
        var totalBytes = directories.sumOf { directorySize(it) }
        val maxBytes = 500L * 1024L * 1024L
        directories.forEachIndexed { index, directory ->
            val shouldPrune = index >= 100 || totalBytes > maxBytes
            if (shouldPrune) {
                totalBytes -= directorySize(directory)
                directory.deleteRecursively()
            }
        }
    }

    private fun directorySize(directory: File): Long =
        directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun readRecords(): List<ScanRecord> {
        val raw = preferences.getString("records", null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        ScanRecord(
                            id = item.optLong("id"),
                            createdAtMillis = item.optLong("createdAtMillis"),
                            durationSeconds = item.optInt("durationSeconds"),
                            elapsedSeconds = item.optInt("elapsedSeconds"),
                            frames = item.optInt("frames"),
                            status = item.optString("status"),
                            pair = item.optString("pair"),
                            market = item.optString("market", "REGULAR"),
                            expiry = item.optString("expiry", ""),
                            errorMessage = item.optString("errorMessage").ifBlank { null },
                        ),
                    )
                }
            }
        }.getOrElse { emptyList() }
    }
}
