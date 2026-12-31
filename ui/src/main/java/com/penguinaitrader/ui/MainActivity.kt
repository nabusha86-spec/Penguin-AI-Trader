package com.penguinaitrader.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.penguinaitrader.capture.ScanHistoryStore
import com.penguinaitrader.capture.ScanRecord
import com.penguinaitrader.capture.TerminalSettings
import com.penguinaitrader.capture.TerminalSettingsStore
import com.penguinaitrader.capture.TerminalState
import com.penguinaitrader.capture.TerminalStateStore
import com.penguinaitrader.capture.TerminalStatus
import com.penguinaitrader.statistics.TradingStatistics
import com.penguinaitrader.statistics.TradingStatisticsStore
import com.penguinaitrader.statistics.TradeHistoryStore
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var settingsStore: TerminalSettingsStore
    private lateinit var historyStore: ScanHistoryStore
    private lateinit var statisticsStore: TradingStatisticsStore
    private lateinit var tradeHistoryStore: TradeHistoryStore
    private var waitingForOverlayPermission = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val screenCapturePermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode == RESULT_OK && data != null) {
                TerminalStateStore.set(TerminalStatus.STARTING, "Запуск терминала")
                startTerminalService(result.resultCode, data)
            } else {
                TerminalStateStore.set(
                    TerminalStatus.ERROR,
                    "Разрешение на захват экрана отклонено. Нажмите «Сканировать», чтобы повторить запрос",
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = TerminalSettingsStore(this)
        historyStore = ScanHistoryStore(this)
        statisticsStore = TradingStatisticsStore(this)
        tradeHistoryStore = TradeHistoryStore(this)
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        handleCaptureRequest(intent)
        setContent {
            TitanEngineTheme {
                AppNavigation(
                    context = this,
                    settingsStore = settingsStore,
                    historyStore = historyStore,
                    statisticsStore = statisticsStore,
                    tradeHistoryStore = tradeHistoryStore,
                    onStartTerminal = ::startTerminal,
                    onMinimize = { moveTaskToBack(true) },
                    onStopTerminal = ::stopTerminal,
                    onRequestCapture = ::requestCapture,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleCaptureRequest(intent)
    }

    override fun onResume() {
        super.onResume()
        if (waitingForOverlayPermission) {
            if (Settings.canDrawOverlays(this)) {
                waitingForOverlayPermission = false
                requestCapture()
            } else {
                waitingForOverlayPermission = false
                TerminalStateStore.set(
                    TerminalStatus.ERROR,
                    "Разрешение на отображение поверх приложений не получено",
                )
            }
        }
    }

    private fun handleCaptureRequest(intent: Intent?) {
        if (intent?.action != ACTION_REQUEST_CAPTURE) return
        requestCapture()
    }

    private fun startTerminal() {
        if (!Settings.canDrawOverlays(this)) {
            waitingForOverlayPermission = true
            TerminalStateStore.set(
                TerminalStatus.WAITING_OVERLAY_PERMISSION,
                "Разрешите отображение поверх других приложений",
            )
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            )
            startActivity(intent)
            return
        }
        requestCapture()
    }

    private fun startTerminalService(resultCode: Int, data: Intent) {
        val intent = Intent(this, TerminalForegroundService::class.java).apply {
            action = TerminalForegroundService.ACTION_CAPTURE_PERMISSION
            putExtra(TerminalForegroundService.EXTRA_RESULT_CODE, resultCode)
            putExtra(TerminalForegroundService.EXTRA_DATA, data)
        }
        try {
            startForegroundService(intent)
        } catch (error: Throwable) {
            android.util.Log.e("TitanEngine", "Unable to start foreground service", error)
            TerminalStateStore.set(
                TerminalStatus.ERROR,
                "Не удалось запустить торговую панель: ${error.message ?: "неизвестная ошибка"}",
            )
        }
    }

    private fun stopTerminal() {
        val intent = Intent(this, TerminalForegroundService::class.java).apply {
            action = TerminalForegroundService.ACTION_STOP
        }
        startService(intent)
    }

    private fun requestCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCapturePermission.launch(manager.createScreenCaptureIntent())
    }

    companion object {
        const val ACTION_REQUEST_CAPTURE =
            "com.penguinaitrader.action.REQUEST_CAPTURE"
    }
}

private enum class Screen {
    HOME,
    SETTINGS,
    HISTORY,
    STATISTICS,
    TRADE_HISTORY,
}

@Composable
private fun TitanEngineTheme(content: @Composable () -> Unit) {
    val darkColors = androidx.compose.material3.darkColorScheme(
        primary = Color(0xFF20C997),
        secondary = Color(0xFFFFC107),
        background = Color(0xFF07111F),
        surface = Color(0xFF152338),
        error = Color(0xFFFF5252),
        onPrimary = Color(0xFF04110D),
        onBackground = Color(0xFFF4F7FA),
        onSurface = Color(0xFFF4F7FA),
    )
    MaterialTheme(colorScheme = darkColors, content = content)
}

@Composable
private fun AppNavigation(
    context: Context,
    settingsStore: TerminalSettingsStore,
    historyStore: ScanHistoryStore,
    statisticsStore: TradingStatisticsStore,
    tradeHistoryStore: TradeHistoryStore,
    onStartTerminal: () -> Unit,
    onMinimize: () -> Unit,
    onStopTerminal: () -> Unit,
    onRequestCapture: () -> Unit,
) {
    var screen by remember { mutableStateOf(Screen.HOME) }
    val terminal by TerminalStateStore.state.collectAsState()
    val settingsFlow by settingsStore.settings.collectAsState(TerminalSettings())

    Surface(modifier = Modifier.fillMaxSize()) {
        when (screen) {
            Screen.HOME -> HomeScreen(
                terminal = terminal,
                settings = settingsFlow,
                onSettings = { screen = Screen.SETTINGS },
                onHistory = { screen = Screen.HISTORY },
                onTradeHistory = { screen = Screen.TRADE_HISTORY },
                onStatistics = { screen = Screen.STATISTICS },
                onStart = onStartTerminal,
                onMinimize = onMinimize,
                onStop = onStopTerminal,
                onRequestCapture = onRequestCapture,
                onPair = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updatePair(value) }
                },
                onMarket = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updateMarket(value) }
                },
                onExpiry = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updateExpiry(value) }
                },
                onDuration = { value ->
                    kotlinx.coroutines.MainScope().launch {
                        settingsStore.updateScanDuration(value)
                    }
                },
                onFrameCount = { value ->
                    kotlinx.coroutines.MainScope().launch {
                        settingsStore.updateFrameCount(value)
                    }
                },
            )
            Screen.SETTINGS -> SettingsScreen(
                settings = settingsFlow,
                terminal = terminal,
                context = context,
                onBack = { screen = Screen.HOME },
                onPair = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updatePair(value) }
                },
                onMarket = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updateMarket(value) }
                },
                onExpiry = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updateExpiry(value) }
                },
                onDuration = { value ->
                    kotlinx.coroutines.MainScope().launch {
                        settingsStore.updateScanDuration(value)
                    }
                },
                onFrameCount = { value ->
                    kotlinx.coroutines.MainScope().launch {
                        settingsStore.updateFrameCount(value)
                    }
                },
                onSounds = { value ->
                    kotlinx.coroutines.MainScope().launch { settingsStore.updateSounds(value) }
                },
                onOverlayStatus = { value ->
                    kotlinx.coroutines.MainScope().launch {
                        settingsStore.updateOverlayStatus(value)
                    }
                },
                onOverlayAlwaysVisible = { value ->
                    kotlinx.coroutines.MainScope().launch {
                        settingsStore.updateOverlayAlwaysVisible(value)
                    }
                },
            )
            Screen.HISTORY -> HistoryScreen(
                historyStore = historyStore,
                onBack = { screen = Screen.HOME },
            )
            Screen.TRADE_HISTORY -> TradeHistoryScreen(
                tradeHistoryStore = tradeHistoryStore,
                onBack = { screen = Screen.HOME },
            )
            Screen.STATISTICS -> StatisticsScreen(
                historyStore = historyStore,
                statisticsStore = statisticsStore,
                onBack = { screen = Screen.HOME },
            )
        }
    }
}

@Composable
private fun HomeScreen(
    terminal: TerminalState,
    settings: TerminalSettings,
    onSettings: () -> Unit,
    onHistory: () -> Unit,
    onTradeHistory: () -> Unit,
    onStatistics: () -> Unit,
    onStart: () -> Unit,
    onMinimize: () -> Unit,
    onStop: () -> Unit,
    onRequestCapture: () -> Unit,
    onPair: (String) -> Unit,
    onMarket: (String) -> Unit,
    onExpiry: (String) -> Unit,
    onDuration: (Int) -> Unit,
    onFrameCount: (Int) -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "TITAN ENGINE",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    terminal.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = statusColor(terminal.status),
                )
            }
            TextButton(onClick = onSettings) { Text("НАСТРОЙКИ") }
        }
        StatusCard(terminal)
        SelectionCard(
            pair = settings.pair,
            market = settings.market,
            expiry = settings.expiry,
            durationSeconds = settings.scanDuration,
            frameCount = settings.frameCount,
            onPair = onPair,
            onMarket = onMarket,
            onExpiry = onExpiry,
            onDuration = onDuration,
            onFrameCount = onFrameCount,
        )
        Button(
            onClick = onStart,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            enabled = terminal.status == TerminalStatus.STOPPED ||
                terminal.status == TerminalStatus.ERROR,
        ) {
            Text("ЗАПУСТИТЬ ТОРГОВЫЙ ТЕРМИНАЛ")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("СВЕРНУТЬ", onMinimize, Modifier.weight(1f))
            SecondaryButton("СТОП", onStop, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("ИСТОРИЯ", onHistory, Modifier.weight(1f))
            SecondaryButton("СТАТИСТИКА", onStatistics, Modifier.weight(1f))
        }
        SecondaryButton("ИСТОРИЯ СДЕЛОК", onTradeHistory, Modifier.fillMaxWidth())
        Text(
            "Реальный захват доступен через плавающее окно терминала.",
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF9CAFC2),
        )
    }
}

@Composable
private fun StatusCard(terminal: TerminalState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF152338)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("СОСТОЯНИЕ ТЕРМИНАЛА", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            Text(terminal.status.name, fontWeight = FontWeight.Bold, color = statusColor(terminal.status))
            if (terminal.status == TerminalStatus.SCANNING) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = {
                        val total = terminal.scanDurationSeconds.coerceAtLeast(1)
                        (total - terminal.secondsRemaining).toFloat() / total
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("${terminal.secondsRemaining} сек • кадры ${terminal.framesCaptured}")
            }
            if (terminal.analysisDirection != null && terminal.buyPercent != null &&
                terminal.sellPercent != null
            ) {
                Spacer(Modifier.height(12.dp))
                Text(
                    terminal.analysisDirection ?: "",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (terminal.analysisDirection == "BUY") Color(0xFF20C997)
                    else Color(0xFFFF5252),
                )
                Text("BUY ${"%.1f".format(terminal.buyPercent)}%")
                Text("SELL ${"%.1f".format(terminal.sellPercent)}%")
                terminal.analysisExplanation?.let { Text(it) }
            }
        }
    }
}

@Composable
private fun SelectionCard(
    pair: String,
    market: String,
    expiry: String,
    durationSeconds: Int,
    frameCount: Int,
    onPair: (String) -> Unit,
    onMarket: (String) -> Unit,
    onExpiry: (String) -> Unit,
    onDuration: (Int) -> Unit,
    onFrameCount: (Int) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF152338)),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("TITAN ENGINE", style = MaterialTheme.typography.titleMedium)
            ChoiceRow("Валютная пара", pair, listOf("EUR/USD", "GBP/USD", "USD/JPY", "AUD/USD", "BTC/USD")) {
                onPair(it)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(
                    "ОБЫЧНЫЙ",
                    { onMarket("REGULAR") },
                    Modifier.weight(1f),
                    selected = market == "REGULAR",
                )
                SecondaryButton(
                    "OTC",
                    { onMarket("OTC") },
                    Modifier.weight(1f),
                    selected = market == "OTC",
                )
            }
            ChoiceRow(
                "Экспирация",
                expiry,
                listOf("10 секунд", "15 секунд", "30 секунд", "1 минута", "2 минуты", "3 минуты", "5 минут", "10 минут", "15 минут", "30 минут", "1 час"),
            ) { onExpiry(it) }
            ChoiceRow(
                "Длительность",
                "$durationSeconds сек",
                listOf("5", "10", "15", "20"),
            ) { onDuration(it.toInt()) }
            ChoiceRow(
                "Количество кадров",
                "$frameCount",
                listOf("5", "10", "20"),
            ) { onFrameCount(it.toInt()) }
        }
    }
}

@Composable
private fun ChoiceRow(label: String, value: String, values: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { expanded = true }) { Text(value) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                values.forEach {
                    DropdownMenuItem(
                        text = { Text(it) },
                        onClick = {
                            expanded = false
                            onSelect(it)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    settings: TerminalSettings,
    terminal: TerminalState,
    context: Context,
    onBack: () -> Unit,
    onPair: (String) -> Unit,
    onMarket: (String) -> Unit,
    onExpiry: (String) -> Unit,
    onDuration: (Int) -> Unit,
    onFrameCount: (Int) -> Unit,
    onSounds: (Boolean) -> Unit,
    onOverlayStatus: (Boolean) -> Unit,
    onOverlayAlwaysVisible: (Boolean) -> Unit,
) {
    var showPermissions by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("НАСТРОЙКИ", style = MaterialTheme.typography.headlineMedium)
        SelectionCard(
            pair = settings.pair,
            market = settings.market,
            expiry = settings.expiry,
            durationSeconds = settings.scanDuration,
            frameCount = settings.frameCount,
            onPair = onPair,
            onMarket = onMarket,
            onExpiry = onExpiry,
            onDuration = onDuration,
            onFrameCount = onFrameCount,
        )
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF152338))) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Звуковые уведомления", modifier = Modifier.weight(1f))
                Switch(checked = settings.soundsEnabled, onCheckedChange = onSounds)
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF152338))) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ПЛАВАЮЩЕЕ ОКНО")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Показывать состояние", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.showOverlayStatus,
                            onCheckedChange = onOverlayStatus,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Не скрывать после сворачивания", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.overlayAlwaysVisible,
                            onCheckedChange = onOverlayAlwaysVisible,
                        )
                    }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF152338))) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("РАЗРЕШЕНИЯ ANDROID")
                Text("Overlay: ${if (Settings.canDrawOverlays(context)) "получено" else "требуется"}")
                Text("Состояние захвата: ${terminal.status}")
                Button(onClick = { showPermissions = true }) { Text("ПРОВЕРИТЬ СОСТОЯНИЕ") }
                TextButton(onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                }) { Text("ОТКРЫТЬ НАСТРОЙКИ OVERLAY") }
            }
        }
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("В ГЛАВНОЕ МЕНЮ") }
    }
    if (showPermissions) {
        AlertDialog(
            onDismissRequest = { showPermissions = false },
            confirmButton = { TextButton(onClick = { showPermissions = false }) { Text("OK") } },
            title = { Text("Разрешения") },
            text = {
                Text(
                    "Overlay: ${if (Settings.canDrawOverlays(context)) "получено" else "отсутствует"}\n" +
                        "MediaProjection запрашивается системой перед каждым новым захватом.",
                )
            },
        )
    }
}

@Composable
private fun HistoryScreen(historyStore: ScanHistoryStore, onBack: () -> Unit) {
    var records by remember { mutableStateOf(emptyList<ScanRecord>()) }
    var selected by remember { mutableStateOf<ScanRecord?>(null) }
    LaunchedEffect(Unit) { records = historyStore.read() }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("ИСТОРИЯ СКАНИРОВАНИЙ", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        if (records.isEmpty()) Text("История пустая")
        records.forEach { record ->
            Card(
                onClick = { selected = record },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF152338)),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(record.pair, fontWeight = FontWeight.Bold)
                    Text("${record.status} • ${record.frames} кадров")
                    Text(formatDate(record.createdAtMillis))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("НАЗАД") }
    }
    selected?.let { record ->
        AlertDialog(
            onDismissRequest = { selected = null },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("ЗАКРЫТЬ") } },
            title = { Text("Сканирование ${formatDate(record.createdAtMillis)}") },
            text = {
                Text(
                    "Пара: ${record.pair}\n" +
                        "Рынок: ${record.market}\n" +
                        "Экспирация: ${record.expiry}\n" +
                        "Установлено: ${record.durationSeconds} сек\n" +
                        "Фактически: ${record.elapsedSeconds} сек\n" +
                        "Кадры: ${record.frames}\n" +
                        "Статус: ${record.status}\n" +
                        "Ошибка: ${record.errorMessage ?: "нет"}",
                )
            },
        )
    }
}

@Composable
private fun TradeHistoryScreen(
    tradeHistoryStore: TradeHistoryStore,
    onBack: () -> Unit,
) {
    var records by remember {
        mutableStateOf(emptyList<com.penguinaitrader.statistics.TradeRecord>())
    }
    LaunchedEffect(Unit) { records = tradeHistoryStore.read() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("ИСТОРИЯ СДЕЛОК", style = MaterialTheme.typography.headlineMedium)
        if (records.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF152338)),
            ) {
                Text(
                    "Сделки пока не сохранены. Модуль анализа и ручная фиксация результатов ещё не настроены.",
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            records.forEach { record ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF152338)),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(record.pair, fontWeight = FontWeight.Bold)
                        Text(record.market)
                        Text(formatDate(record.createdAtMillis))
                    }
                }
            }
        }
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("НАЗАД") }
    }
}

@Composable
private fun StatisticsScreen(
    historyStore: ScanHistoryStore,
    statisticsStore: TradingStatisticsStore,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var records by remember { mutableStateOf(emptyList<ScanRecord>()) }
    var stats by remember { mutableStateOf(TradingStatistics()) }
    var confirmReset by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        records = historyStore.read()
        stats = statisticsStore.read()
    }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("СТАТИСТИКА", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        val completed = records.count { it.status == "КАДРЫ СОБРАНЫ" }
        val interrupted = records.count { it.status == "ПРЕРВАНО" }
        val items = listOf(
            "BUY" to stats.buy,
            "SELL" to stats.sell,
            "WIN" to stats.win,
            "LOSS" to stats.loss,
            "Завершённые сканирования" to completed,
            "Прерванные сканирования" to interrupted,
        )
        items.forEach {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF152338)),
            ) {
                Row(modifier = Modifier.padding(16.dp)) {
                    Text(it.first, modifier = Modifier.weight(1f))
                    Text(it.second.toString(), fontWeight = FontWeight.Bold)
                }
            }
        }
        Text("Процент успеха: ${"%.1f".format(stats.successRate)}%")
        Text("Чистый финансовый результат: ${"%.2f".format(stats.netResult)}")
        Spacer(Modifier.height(12.dp))
        Button(onClick = { confirmReset = true }) { Text("СБРОС СТАТИСТИКИ") }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onBack) { Text("НАЗАД") }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        statisticsStore.clear()
                        stats = statisticsStore.read()
                    }
                    confirmReset = false
                }) { Text("ПОДТВЕРДИТЬ") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("ОТМЕНИТЬ") }
            },
            title = { Text("Сброс статистики") },
            text = { Text("Вы действительно хотите сбросить статистику? История останется.") },
        )
    }
}

@Composable
private fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFF20C997) else Color(0xFF25394F),
        ),
    ) {
        Text(text)
    }
}

private fun statusColor(status: TerminalStatus): Color = when (status) {
    TerminalStatus.READY, TerminalStatus.COMPLETED -> Color(0xFF20C997)
    TerminalStatus.STARTING,
    TerminalStatus.WAITING_OVERLAY_PERMISSION,
    TerminalStatus.WAITING_SCREEN_CAPTURE,
    TerminalStatus.SELECTING_AREA,
    TerminalStatus.SCANNING -> Color(0xFFFFC107)
    TerminalStatus.ERROR -> Color(0xFFFF5252)
    TerminalStatus.STOPPED -> Color(0xFF808080)
}

private fun formatDate(timestamp: Long): String =
    SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
