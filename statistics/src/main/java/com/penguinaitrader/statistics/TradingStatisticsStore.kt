package com.penguinaitrader.statistics

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TradingStatistics(
    val buy: Int = 0,
    val sell: Int = 0,
    val win: Int = 0,
    val loss: Int = 0,
    val netResult: Double = 0.0,
) {
    val successRate: Double
        get() = if (win + loss == 0) 0.0 else win * 100.0 / (win + loss)
}

class TradingStatisticsStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("penguin_statistics", Context.MODE_PRIVATE)

    suspend fun read(): TradingStatistics = withContext(Dispatchers.IO) {
        TradingStatistics(
            buy = preferences.getInt("buy", 0),
            sell = preferences.getInt("sell", 0),
            win = preferences.getInt("win", 0),
            loss = preferences.getInt("loss", 0),
            netResult = preferences.getFloat("netResult", 0f).toDouble(),
        )
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        preferences.edit().clear().apply()
    }

    suspend fun recordResult(
        direction: String,
        win: Boolean?,
        netResult: Double,
    ) = withContext(Dispatchers.IO) {
        preferences.edit()
            .putInt(
                "buy",
                preferences.getInt("buy", 0) + if (direction == "BUY") 1 else 0,
            )
            .putInt(
                "sell",
                preferences.getInt("sell", 0) + if (direction == "SELL") 1 else 0,
            )
            .putInt("win", preferences.getInt("win", 0) + if (win == true) 1 else 0)
            .putInt("loss", preferences.getInt("loss", 0) + if (win == false) 1 else 0)
            .putFloat(
                "netResult",
                (preferences.getFloat("netResult", 0f) + netResult).toFloat(),
            )
            .apply()
    }
}

data class TradeRecord(
    val id: Long,
    val createdAtMillis: Long,
    val pair: String,
    val market: String,
    val direction: String?,
)

class TradeHistoryStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("penguin_trade_history", Context.MODE_PRIVATE)

    suspend fun read(): List<TradeRecord> = withContext(Dispatchers.IO) {
        preferences.getStringSet("records", emptySet())
            .orEmpty()
            .mapNotNull { raw ->
                runCatching {
                    val parts = raw.split("|")
                    TradeRecord(
                        id = parts[0].toLong(),
                        createdAtMillis = parts[1].toLong(),
                        pair = parts[2],
                        market = parts[3],
                        direction = parts.getOrNull(4)?.ifBlank { null },
                    )
                }.getOrNull()
            }
            .sortedByDescending { it.createdAtMillis }
    }
}
