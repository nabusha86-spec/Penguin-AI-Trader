package com.penguinaitrader.ui

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.Debug
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import androidx.core.app.NotificationCompat
import com.penguinaitrader.ai.ChatLlmPenguinVlEngine
import com.penguinaitrader.ai.PenguinVlModelManager
import com.penguinaitrader.analysis.PenguinVlAnalysisModule
import com.penguinaitrader.capture.ScanHistoryStore
import com.penguinaitrader.capture.ScanRecord
import com.penguinaitrader.capture.AnalysisState
import com.penguinaitrader.capture.CaptureDiagnosticStage
import com.penguinaitrader.capture.TerminalSettingsStore
import com.penguinaitrader.capture.TerminalState
import com.penguinaitrader.capture.TerminalStateStore
import com.penguinaitrader.capture.TerminalStatus
import com.penguinaitrader.overlay.FloatingOverlayController
import com.penguinaitrader.overlay.SelectionOverlayView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

class TerminalForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var settingsStore: TerminalSettingsStore
    private lateinit var historyStore: ScanHistoryStore
    private lateinit var mediaProjectionManager: MediaProjectionManager
    private lateinit var windowManager: WindowManager
    private var overlay: FloatingOverlayController? = null
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureSessionActive = false
    private var scanActive = false
    private var scanStartMillis = 0L
    private var scanEndMillis = 0L
    private var framesCaptured = 0
    private var captureDirectory: File? = null
    private var selectionView: View? = null
    private var settingsPair = "EUR/USD"
    private var settingsDuration = 20
    private var settingsMarket = "REGULAR"
    private var settingsExpiry = "1 минута"
    private var consecutiveFrameMisses = 0
    private var stopping = false
    private var initializationFailed = false
    private var foregroundStarted = false
    private var initialized = false
    private var projectionCallback: MediaProjection.Callback? = null
    private var capturePreparationRunnable: Runnable? = null
    private var capturePreparationDeadlineMillis = 0L
    private lateinit var modelManager: PenguinVlModelManager
    private lateinit var analysisModule: PenguinVlAnalysisModule

    override fun onCreate() {
        super.onCreate()
        stopping = false
        createNotificationChannel()
    }

    private fun initializeTerminal() {
        if (initialized) return
        initialized = true

        try {
            settingsStore = TerminalSettingsStore(this)
            historyStore = ScanHistoryStore(this)
            modelManager = PenguinVlModelManager(
                File(getExternalFilesDir(null) ?: filesDir, "models"),
            )
            analysisModule = PenguinVlAnalysisModule(
                ChatLlmPenguinVlEngine(),
                modelManager.modelFile,
            )
            mediaProjectionManager =
                getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        } catch (error: Throwable) {
            handleInitializationFailure("Не удалось подготовить терминал", error)
            return
        }

        try {
            overlay = FloatingOverlayController(
                context = this,
                onArea = ::startAreaSelection,
                onScan = ::requestScan,
                onStop = ::stopTerminal,
            )
            overlay?.show(scope)
        } catch (error: Throwable) {
            android.util.Log.e("PenguinTerminal", "FloatingOverlayController failed", error)
            overlay?.hide()
            overlay = null
            TerminalStateStore.set(
                TerminalStatus.ERROR,
                "Плавающая панель недоступна: ${error.message ?: "ошибка окна"}",
            )
        }

        scope.launch {
            settingsStore.settings.collect { settings ->
                settingsPair = settings.pair
                settingsDuration = settings.scanDuration
                settingsMarket = settings.market
                settingsExpiry = settings.expiry
                overlay?.setStatusVisible(settings.showOverlayStatus)
                TerminalStateStore.update {
                    it.copy(scanDurationSeconds = settings.scanDuration)
                }
            }
        }
        scope.launch {
            settingsStore.loadArea()?.let { area ->
                TerminalStateStore.update { it.copy(selectedArea = area) }
            }
        }
        try {
            prepareModel()
        } catch (error: Throwable) {
            android.util.Log.e("PenguinTerminal", "Model preparation failed", error)
            TerminalStateStore.set(
                TerminalStatus.ERROR,
                "Ошибка подготовки Penguin-VL-2B: ${error.message ?: "неизвестная ошибка"}",
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (initializationFailed) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> stopTerminal()
            ACTION_CAPTURE_PERMISSION -> {
                val resultCode = intent.getIntExtra(
                    EXTRA_RESULT_CODE,
                    android.app.Activity.RESULT_CANCELED,
                )
                val data: Intent? =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(EXTRA_DATA)
                    }
                if (resultCode != android.app.Activity.RESULT_OK || data == null) {
                    showError(
                        "Разрешение на захват экрана отклонено. " +
                            "Нажмите «Сканировать», чтобы повторить запрос",
                    )
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (!foregroundStarted && !startForegroundSafely()) {
                    initializationFailed = true
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                initializeTerminal()
                handleCapturePermission(resultCode, data)
            }
            ACTION_START -> showError(
                "Сначала необходимо разрешить захват экрана",
            )
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopScanInternal(
            interrupted = true,
            save = true,
            status = "ПРЕРВАНО",
            errorMessage = "Служба приложения завершена",
        )
        releaseProjection()
        overlay?.hide()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun requestScan() {
        val state = TerminalStateStore.state.value
        if (state.status == TerminalStatus.SCANNING) return
        if (state.status != TerminalStatus.READY &&
            state.status != TerminalStatus.COMPLETED &&
            state.status != TerminalStatus.ERROR
        ) {
            showError("Сначала подготовьте терминал")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            showError("Разрешение на отображение поверх приложений отсутствует")
            return
        }
        val selectedArea = state.selectedArea
        if (selectedArea == null) {
            showError("СНАЧАЛА ВЫДЕЛИТЕ ОБЛАСТЬ ГРАФИКА")
            return
        }
        if (!isAreaValid(selectedArea)) {
            TerminalStateStore.update {
                it.copy(selectedArea = null)
            }
            showError("Область устарела. Выделите область заново")
            return
        }
        if (overlay?.isOverlapping(selectedArea) == true) {
            showError("Плавающее окно перекрывает область. Переместите окно или измените область")
            return
        }
        if (projection == null || !captureSessionActive) {
            launchCapturePermissionRequest()
            return
        }
        beginScan()
    }

    private fun launchCapturePermissionRequest() {
        TerminalStateStore.set(
            TerminalStatus.WAITING_SCREEN_CAPTURE,
            "Ожидание разрешения на захват экрана",
        )
        val activityIntent = Intent(this, com.penguinaitrader.ui.MainActivity::class.java).apply {
            action = com.penguinaitrader.ui.MainActivity.ACTION_REQUEST_CAPTURE
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(activityIntent)
    }

    private fun handleCapturePermission(resultCode: Int, data: Intent?) {
        if (resultCode != android.app.Activity.RESULT_OK || data == null) {
            showError(
                "Разрешение на захват экрана не получено. " +
                    "Для сканирования графика необходимо разрешить захват экрана",
            )
            return
        }
        releaseProjection()
        setCaptureDiagnostic(
            CaptureDiagnosticStage.MEDIA_PROJECTION,
            "Разрешение получено. Получение MediaProjection",
        )
        val callback = object : MediaProjection.Callback() {
            override fun onStop() {
                captureSessionActive = false
                imageReader?.close()
                imageReader = null
                virtualDisplay?.release()
                virtualDisplay = null
                projection = null
                if (scanActive) {
                    stopScanInternal(
                        interrupted = true,
                        save = true,
                        status = "ОШИБКА",
                        errorMessage = "Сессия MediaProjection завершена системой",
                    )
                }
                if (!stopping) {
                    TerminalStateStore.set(TerminalStatus.ERROR, "Сессия захвата завершена")
                }
            }
        }
        projectionCallback = callback
        try {
            projection = mediaProjectionManager.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjectionManager вернул null")
            projection?.registerCallback(callback, Handler(Looper.getMainLooper()))
            prepareCapture()
        } catch (error: Throwable) {
            failCapturePreparation(CaptureDiagnosticStage.MEDIA_PROJECTION, error)
        }
    }

    private fun prepareCapture() {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        if (width <= 0 || height <= 0) {
            throw IllegalStateException(
                "Некорректный размер экрана: ${width}x${height}",
            )
        }
        try {
            setCaptureDiagnostic(
                CaptureDiagnosticStage.IMAGE_READER,
                "Создание ImageReader (${width}x${height})",
            )
            imageReader?.close()
            imageReader = ImageReader.newInstance(
                width,
                height,
                PixelFormat.RGBA_8888,
                2,
            )
            setCaptureDiagnostic(
                CaptureDiagnosticStage.SURFACE,
                "Получение Surface из ImageReader",
            )
            val surface = imageReader?.surface
                ?: throw IllegalStateException("ImageReader.surface вернул null")

            setCaptureDiagnostic(
                CaptureDiagnosticStage.VIRTUAL_DISPLAY,
                "Создание VirtualDisplay",
            )
            val projectionForDisplay = projection
                ?: throw IllegalStateException("MediaProjection не получен")
            virtualDisplay = projectionForDisplay.createVirtualDisplay(
                "PenguinAiTraderCapture",
                width,
                height,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface,
                null,
                null,
            )
            if (virtualDisplay == null) {
                throw IllegalStateException("createVirtualDisplay вернул null")
            }
            setCaptureDiagnostic(
                CaptureDiagnosticStage.FIRST_FRAME,
                "Ожидание первого ненулевого кадра",
            )
            waitForFirstFrame()
        } catch (error: Throwable) {
            failCapturePreparation(currentCaptureStage(), error)
        }
    }

    private fun waitForFirstFrame() {
        capturePreparationDeadlineMillis = SystemClock.elapsedRealtime() + FIRST_FRAME_TIMEOUT_MILLIS
        capturePreparationRunnable = object : Runnable {
            override fun run() {
                try {
                    val reader = imageReader
                        ?: throw IllegalStateException("ImageReader закрыт до получения кадра")
                    val image = reader.acquireLatestImage()
                    if (image == null) {
                        if (SystemClock.elapsedRealtime() >= capturePreparationDeadlineMillis) {
                            throw IllegalStateException(
                                "Первый кадр не получен за ${FIRST_FRAME_TIMEOUT_MILLIS / 1000} сек",
                            )
                        }
                        handler.postDelayed(this, FIRST_FRAME_POLL_INTERVAL_MILLIS)
                        return
                    }
                    try {
                        if (image.width <= 0 || image.height <= 0) {
                            throw IllegalStateException(
                                "Получен кадр с нулевым размером: ${image.width}x${image.height}",
                            )
                        }
                        val bitmap = image.toBitmap()
                        try {
                            if (bitmap.width != image.width || bitmap.height != image.height) {
                                throw IllegalStateException(
                                    "Неверный размер преобразованного кадра: " +
                                        "${bitmap.width}x${bitmap.height}",
                                )
                            }
                        } finally {
                            bitmap.recycle()
                        }
                    } finally {
                        image.close()
                    }
                    capturePreparationRunnable = null
                    captureSessionActive = true
                    setCaptureDiagnostic(
                        CaptureDiagnosticStage.READY,
                        "Захват готов: первый ненулевой кадр получен",
                    )
                    beginScan()
                } catch (error: Throwable) {
                    capturePreparationRunnable = null
                    failCapturePreparation(CaptureDiagnosticStage.FIRST_FRAME, error)
                }
            }
        }
        handler.post(capturePreparationRunnable!!)
    }

    private fun setCaptureDiagnostic(stage: CaptureDiagnosticStage, message: String) {
        TerminalStateStore.update {
            it.copy(
                captureDiagnostic = stage,
                message = message,
            )
        }
    }

    private fun currentCaptureStage(): CaptureDiagnosticStage =
        TerminalStateStore.state.value.captureDiagnostic

    private fun failCapturePreparation(stage: CaptureDiagnosticStage, error: Throwable) {
        capturePreparationRunnable?.let { handler.removeCallbacks(it) }
        capturePreparationRunnable = null
        releaseProjection()
        val exceptionDetails = error.toString()
        val message = "Ошибка захвата [$stage]: $exceptionDetails"
        android.util.Log.e("PenguinTerminal", message, error)
        TerminalStateStore.update {
            it.copy(
                status = TerminalStatus.ERROR,
                captureDiagnostic = stage,
                message = message,
            )
        }
    }

    private fun beginScan() {
        val area = TerminalStateStore.state.value.selectedArea ?: run {
            showError("СНАЧАЛА ВЫДЕЛИТЕ ОБЛАСТЬ ГРАФИКА")
            return
        }
        if (scanActive) return
        if (!modelManager.isInstalled()) {
            showError("Модель Penguin-VL-2B ещё устанавливается")
            return
        }
        scanStartMillis = SystemClock.elapsedRealtime()
        framesCaptured = 0
        consecutiveFrameMisses = 0
        captureDirectory = File(
            getExternalFilesDir(null) ?: filesDir,
            "scans/${System.currentTimeMillis()}",
        ).apply { mkdirs() }
        scanActive = true
        TerminalStateStore.update {
            it.copy(
                status = TerminalStatus.SCANNING,
                message = "Захват выбранной области",
                secondsRemaining = 0,
                framesCaptured = 0,
                selectedArea = area,
                signalDirection = null,
                signalConfidencePercent = null,
                signalExplanation = null,
            )
        }
        if (!captureOneFrame()) {
            finishScan(
                interrupted = true,
                status = "ОШИБКА",
                errorMessage = "Не удалось получить выбранную область графика",
            )
            return
        }
        finishScan(interrupted = false, status = "СКАНИРОВАН")
    }

    private fun captureOneFrame(): Boolean {
        val reader = imageReader ?: return false
        val area = TerminalStateStore.state.value.selectedArea ?: return false

        val image = reader.acquireLatestImage() ?: return false
        var bitmap: Bitmap? = null
        var crop: Bitmap? = null
        try {
            android.util.Log.i(
                "PenguinVlDiagnostics",
                "imageAcquired width=${image.width} height=${image.height}",
            )
            bitmap = image.toBitmap()
            crop = cropBitmap(bitmap, area)
            android.util.Log.i(
                "PenguinVlDiagnostics",
                "bitmapPrepared source=${bitmap.width}x${bitmap.height} " +
                    "crop=${crop.width}x${crop.height}",
            )
            val directory = captureDirectory ?: return false
            val file = File(directory, "frame_%04d.png".format(framesCaptured + 1))
            val saved = FileOutputStream(file).use { output ->
                crop.compress(Bitmap.CompressFormat.PNG, 100, output)
            }
            android.util.Log.i(
                "PenguinVlDiagnostics",
                "pngPrepared path=${file.absolutePath} bytes=${file.length()} " +
                    "saved=$saved",
            )
            if (!saved) return false
            framesCaptured++
            return true
        } finally {
            crop?.recycle()
            bitmap?.recycle()
            image.close()
        }
    }

    private fun finishScan(
        interrupted: Boolean,
        status: String,
        errorMessage: String? = null,
    ) {
        stopScanInternal(
            interrupted = interrupted,
            save = true,
            status = status,
            errorMessage = errorMessage,
        )
        TerminalStateStore.update {
            it.copy(
                status = if (status == "ОШИБКА") {
                    TerminalStatus.ERROR
                } else {
                    TerminalStatus.COMPLETED
                },
                message = if (status == "ОШИБКА") {
                    errorMessage ?: "Ошибка захвата"
                } else {
                    "PENGUIN-VL АНАЛИЗИРУЕТ ВЫБРАННУЮ ОБЛАСТЬ"
                },
                secondsRemaining = 0,
                framesCaptured = framesCaptured,
                analysisState = if (status == "ОШИБКА") {
                    AnalysisState.ERROR
                } else {
                    AnalysisState.ANALYZING
                },
            )
        }
        if (!interrupted && status != "ОШИБКА") {
            analyzeCapturedFrames()
        }
    }

    private fun analyzeCapturedFrames() {
        val directory = captureDirectory ?: return
        val frames = directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".png") }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            .orEmpty()
        if (frames.isEmpty()) {
            showError("Нет реальных кадров для анализа")
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val image = frames.firstOrNull()?.let(::File)
                    ?: throw IllegalStateException("Нет реального PNG-кадра для анализа")
                val memory = ActivityManager.MemoryInfo().also {
                    (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
                }
                val requiredMemoryBytes = modelManager.modelFile.length() + 512L * 1024L * 1024L
                android.util.Log.i(
                    "PenguinVlDiagnostics",
                    "scanStart frames=${frames.size} pngBytes=${image.length()} " +
                        "pngPath=${image.absolutePath} availMem=${memory.availMem} " +
                        "requiredMem=$requiredMemoryBytes",
                )
                if (memory.availMem < requiredMemoryBytes) {
                    throw OutOfMemoryError(
                        "Недостаточно доступной памяти для Penguin-VL-2B " +
                            "(доступно ${memory.availMem / 1024 / 1024} МБ)",
                    )
                }
                val inferenceStarted = SystemClock.elapsedRealtime()
                android.util.Log.i(
                    "PenguinVlDiagnostics",
                    "jniStart modelBytes=${modelManager.modelFile.length()} " +
                        "imageBytes=${image.length()}",
                )
                val result = analysisModule.analyze(frames)
                val elapsedMillis = SystemClock.elapsedRealtime() - inferenceStarted
                val memoryAfter = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryAfter)
                val direction = requireNotNull(result.direction)
                val confidence = requireNotNull(result.confidencePercent)
                val explanation = requireNotNull(result.explanation)
                android.util.Log.i(
                    "PenguinVlDiagnostics",
                    "runtime=${result.diagnostics?.runtimeDiagnostics} " +
                        "elapsedMs=$elapsedMillis pssKb=${memoryAfter.totalPss} " +
                        "direction=$direction confidence=$confidence " +
                        "explanation=${explanation.take(160)}",
                )
                TerminalStateStore.update {
                    it.copy(
                        status = TerminalStatus.COMPLETED,
                        message = "$direction • уверенность ${"%.1f".format(confidence)}%",
                        analysisState = AnalysisState.COMPLETED,
                        signalDirection = direction,
                        signalConfidencePercent = confidence,
                        signalExplanation = explanation,
                    )
                }
            } catch (error: Throwable) {
                android.util.Log.e(
                    "PenguinVlDiagnostics",
                    "Inference failed: ${error.javaClass.simpleName}: ${error.message}",
                    error,
                )
                TerminalStateStore.update {
                    it.copy(
                        status = TerminalStatus.ERROR,
                        message = "Ошибка анализа: ${error.message ?: "неизвестная ошибка"}",
                        analysisState = AnalysisState.ERROR,
                    )
                }
            }
        }
    }

    private fun prepareModel() {
        if (modelManager.isInstalled()) {
            TerminalStateStore.update {
                it.copy(analysisState = AnalysisState.READY)
            }
            return
        }
        TerminalStateStore.update {
            it.copy(analysisState = AnalysisState.LOADING)
        }
        scope.launch(Dispatchers.IO) {
            try {
                modelManager.download().collect { progress ->
                    TerminalStateStore.update {
                        it.copy(
                            message = "Установка Penguin-VL-2B: ${progress.percent}%",
                            analysisState = AnalysisState.LOADING,
                        )
                    }
                }
                TerminalStateStore.update {
                    it.copy(
                        message = "Модель Penguin-VL-2B установлена",
                        analysisState = AnalysisState.READY,
                    )
                }
            } catch (error: Throwable) {
                TerminalStateStore.update {
                    it.copy(
                        message = "Не удалось установить модель: ${error.message}",
                        analysisState = AnalysisState.ERROR,
                    )
                }
            }
        }
    }

    private fun stopScanInternal(
        interrupted: Boolean,
        save: Boolean,
        status: String,
        errorMessage: String?,
    ) {
        if (!scanActive) return
        scanActive = false
        handler.removeCallbacksAndMessages(null)
        val elapsed = ((SystemClock.elapsedRealtime() - scanStartMillis) / 1000).toInt()
        if (save) {
            runBlocking(Dispatchers.IO) {
                historyStore.add(
                    ScanRecord(
                        id = System.currentTimeMillis(),
                        createdAtMillis = System.currentTimeMillis(),
                        durationSeconds = settingsDuration,
                        elapsedSeconds = elapsed,
                        frames = framesCaptured,
                        status = status,
                        pair = settingsPair,
                        market = settingsMarket,
                        expiry = settingsExpiry,
                        errorMessage = errorMessage,
                    ),
                )
            }
        }
    }

    private fun startAreaSelection() {
        if (selectionView != null) return
        TerminalStateStore.set(TerminalStatus.SELECTING_AREA, "Выделите область графика")
        val selection = SelectionOverlayView(
            this,
            onConfirm = { rect ->
                if (isAreaValid(rect)) {
                    scope.launch { settingsStore.saveArea(rect) }
                    TerminalStateStore.update {
                        it.copy(
                            selectedArea = rect,
                            status = TerminalStatus.READY,
                            message = "ОБЛАСТЬ СОХРАНЕНА",
                        )
                    }
                    closeAreaSelection()
                } else {
                    showError("Область слишком мала")
                }
            },
            onCancel = {
                closeAreaSelection()
                TerminalStateStore.set(TerminalStatus.READY, "Выделение отменено")
            },
        )
        val container = FrameLayout(this).apply {
            setBackgroundColor(0x88000000.toInt())
            addView(selection)
        }
        val confirm = Button(this).apply {
            text = "ПОДТВЕРДИТЬ"
            setOnClickListener { selection.confirmSelection() }
        }
        val cancel = Button(this).apply {
            text = "ОТМЕНИТЬ"
            setOnClickListener { selection.cancelSelection() }
        }
        val controls = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(confirm)
            addView(cancel)
        }
        val controlsParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(32)
        }
        container.addView(controls, controlsParams)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        windowManager.addView(container, params)
        selectionView = container
    }

    private fun closeAreaSelection() {
        selectionView?.let { runCatching { windowManager.removeView(it) } }
        selectionView = null
    }

    private fun isAreaValid(rect: Rect): Boolean {
        val metrics = resources.displayMetrics
        return rect.width() >= 80 &&
            rect.height() >= 80 &&
            rect.left >= 0 &&
            rect.top >= 0 &&
            rect.right <= metrics.widthPixels &&
            rect.bottom <= metrics.heightPixels
    }

    private fun stopTerminal() {
        stopping = true
        stopScanInternal(
            interrupted = true,
            save = true,
            status = "ПРЕРВАНО",
            errorMessage = "Сканирование прервано пользователем",
        )
        closeAreaSelection()
        releaseProjection()
        overlay?.hide()
        TerminalStateStore.set(TerminalStatus.STOPPED, "Терминал остановлен")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseProjection() {
        captureSessionActive = false
        capturePreparationRunnable?.let { handler.removeCallbacks(it) }
        capturePreparationRunnable = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projectionCallback?.let { callback ->
            projection?.unregisterCallback(callback)
        }
        projectionCallback = null
        projection?.stop()
        projection = null
    }

    private fun showError(message: String) {
        TerminalStateStore.set(TerminalStatus.ERROR, message)
    }

    private fun startForegroundSafely(): Boolean = try {
        startForeground(NOTIFICATION_ID, buildNotification(), mediaProjectionForegroundType())
        foregroundStarted = true
        true
    } catch (error: Throwable) {
        android.util.Log.e("PenguinTerminal", "Foreground service startup failed", error)
        TerminalStateStore.set(
            TerminalStatus.ERROR,
            "Не удалось запустить службу: ${error.message ?: "неизвестная ошибка"}",
        )
        false
    }

    private fun handleInitializationFailure(message: String, error: Throwable) {
        android.util.Log.e("PenguinTerminal", message, error)
        initializationFailed = true
        TerminalStateStore.set(
            TerminalStatus.ERROR,
            "$message: ${error.message ?: "неизвестная ошибка"}",
        )
        stopSelf()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Penguin AI Trader",
            NotificationManager.IMPORTANCE_LOW,
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, TerminalForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("PENGUIN AI TRADER — ТЕРМИНАЛ РАБОТАЕТ")
            .setContentText("Терминал готов к ручному сканированию")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_delete, "ОСТАНОВИТЬ ТЕРМИНАЛ", stopPending)
            .build()
    }

    private fun mediaProjectionForegroundType(): Int =
        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val CHANNEL_ID = "penguin_terminal"
        const val NOTIFICATION_ID = 1001
        const val FIRST_FRAME_TIMEOUT_MILLIS = 10_000L
        const val FIRST_FRAME_POLL_INTERVAL_MILLIS = 50L
        const val ACTION_START = "com.penguinaitrader.action.START"
        const val ACTION_STOP = "com.penguinaitrader.action.STOP"
        const val ACTION_CAPTURE_PERMISSION =
            "com.penguinaitrader.action.CAPTURE_PERMISSION"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"
    }
}

private fun android.media.Image.toBitmap(): Bitmap {
    require(planes.isNotEmpty()) { "ImageReader вернул кадр без Plane" }
    val plane = planes.first()
    require(plane.pixelStride == 4) {
        "Неподдерживаемый pixelStride Plane: ${plane.pixelStride}"
    }
    val pixelStride = plane.pixelStride
    val rowStride = plane.rowStride
    val expectedRowBytes = pixelStride * width
    require(rowStride >= expectedRowBytes) {
        "Некорректный rowStride Plane: $rowStride для $width пикселей"
    }
    val rowPadding = rowStride - expectedRowBytes
    val buffer = plane.buffer
    require(buffer.remaining() >= rowStride * height) {
        "Недостаточно данных Plane: remaining=${buffer.remaining()}, " +
            "required=${rowStride * height}"
    }
    val bitmap = Bitmap.createBitmap(
        width + rowPadding / pixelStride,
        height,
        Bitmap.Config.ARGB_8888,
    )
    bitmap.copyPixelsFromBuffer(buffer)
    return if (rowPadding == 0) {
        bitmap
    } else {
        Bitmap.createBitmap(bitmap, 0, 0, width, height).also { bitmap.recycle() }
    }
}

private fun cropBitmap(source: Bitmap, rect: Rect): Bitmap =
    Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
