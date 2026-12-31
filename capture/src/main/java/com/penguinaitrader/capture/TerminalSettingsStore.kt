package com.penguinaitrader.capture

import android.content.Context
import android.graphics.Rect
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.terminalDataStore by preferencesDataStore("penguin_terminal_settings")

data class TerminalSettings(
    val pair: String = "EUR/USD",
    val market: String = "REGULAR",
    val expiry: String = "1 минута",
    val scanDuration: Int = 20,
    val frameCount: Int = 10,
    val soundsEnabled: Boolean = true,
    val showOverlayStatus: Boolean = true,
    val overlayAlwaysVisible: Boolean = true,
)

class TerminalSettingsStore(context: Context) {
    private val dataStore = context.applicationContext.terminalDataStore

    val settings: Flow<TerminalSettings> = dataStore.data.map { preferences ->
        TerminalSettings(
            pair = preferences[Keys.PAIR] ?: "EUR/USD",
            market = preferences[Keys.MARKET] ?: "REGULAR",
            expiry = preferences[Keys.EXPIRY] ?: "1 минута",
            scanDuration = preferences[Keys.SCAN_DURATION] ?: 20,
            frameCount = preferences[Keys.FRAME_COUNT] ?: 10,
            soundsEnabled = preferences[Keys.SOUNDS] ?: true,
            showOverlayStatus = preferences[Keys.OVERLAY_STATUS] ?: true,
            overlayAlwaysVisible = preferences[Keys.OVERLAY_ALWAYS_VISIBLE] ?: true,
        )
    }

    suspend fun updatePair(pair: String) = dataStore.edit { it[Keys.PAIR] = pair }
    suspend fun updateMarket(market: String) = dataStore.edit { it[Keys.MARKET] = market }
    suspend fun updateExpiry(expiry: String) = dataStore.edit { it[Keys.EXPIRY] = expiry }
    suspend fun updateScanDuration(seconds: Int) = dataStore.edit { it[Keys.SCAN_DURATION] = seconds }
    suspend fun updateFrameCount(count: Int) = dataStore.edit { it[Keys.FRAME_COUNT] = count }
    suspend fun updateSounds(enabled: Boolean) = dataStore.edit { it[Keys.SOUNDS] = enabled }
    suspend fun updateOverlayStatus(enabled: Boolean) =
        dataStore.edit { it[Keys.OVERLAY_STATUS] = enabled }
    suspend fun updateOverlayAlwaysVisible(enabled: Boolean) =
        dataStore.edit { it[Keys.OVERLAY_ALWAYS_VISIBLE] = enabled }
    suspend fun saveArea(area: Rect) = dataStore.edit {
        it[Keys.AREA_LEFT] = area.left
        it[Keys.AREA_TOP] = area.top
        it[Keys.AREA_RIGHT] = area.right
        it[Keys.AREA_BOTTOM] = area.bottom
    }

    suspend fun loadArea(): Rect? = dataStore.data.map { preferences ->
        val left = preferences[Keys.AREA_LEFT]
        val top = preferences[Keys.AREA_TOP]
        val right = preferences[Keys.AREA_RIGHT]
        val bottom = preferences[Keys.AREA_BOTTOM]
        if (left == null || top == null || right == null || bottom == null) {
            null
        } else {
            Rect(left, top, right, bottom)
        }
    }.first()

    private object Keys {
        val PAIR = stringPreferencesKey("pair")
        val MARKET = stringPreferencesKey("market")
        val EXPIRY = stringPreferencesKey("expiry")
        val SCAN_DURATION = intPreferencesKey("scan_duration")
        val FRAME_COUNT = intPreferencesKey("frame_count")
        val SOUNDS = booleanPreferencesKey("sounds")
        val OVERLAY_STATUS = booleanPreferencesKey("overlay_status")
        val OVERLAY_ALWAYS_VISIBLE = booleanPreferencesKey("overlay_always_visible")
        val AREA_LEFT = intPreferencesKey("area_left")
        val AREA_TOP = intPreferencesKey("area_top")
        val AREA_RIGHT = intPreferencesKey("area_right")
        val AREA_BOTTOM = intPreferencesKey("area_bottom")
    }
}
