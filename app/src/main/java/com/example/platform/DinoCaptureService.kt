package com.example.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.DragoDinoApplication
import com.example.MainActivity
import com.example.R
import com.example.domain.EngineState
import com.example.domain.ErrorCode
import com.example.vision.RgbaToGrayscaleConverter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardened Android 14–16 MediaProjection foreground service:
 * - startForegroundSafe() returns Boolean; capture NEVER starts if foreground promotion fails.
 * - Guards against duplicate ACTION_START initialization under resourceLock.
 * - Supports ACTION_RELEASE_ONLY so coordinator-initiated Normal/Emergency Stop never double-stops.
 * - Skips RGBA conversion completely when session is paused/idle/stopped.
 * - Adapts VirtualDisplay dimensions cleanly on orientation changes under resourceLock.
 * - Releases all resources on every exit path.
 */
class DinoCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val converter = RgbaToGrayscaleConverter()
    private val isConverting = AtomicBoolean(false)
    private val startingInProgress = AtomicBoolean(false)
    private val resourceLock = Any()
    private var lastProcessedMs = 0L
    private var lastWidth = 0
    private var lastHeight = 0

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var notificationObserverJob: Job? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            val coordinator = appCoordinator()
            releaseCaptureResources()
            coordinator?.onProjectionRevoked()
            stopSelfCleanly()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        observeCoordinatorForNotification()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val alreadyActive = synchronized(resourceLock) { mediaProjection != null }
                if (alreadyActive || !startingInProgress.compareAndSet(false, true)) {
                    return START_NOT_STICKY
                }
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Int.MIN_VALUE || resultData == null) {
                    startingInProgress.set(false)
                    appCoordinator()?.onCaptureError(ErrorCode.PERMISSION_DENIED, "Missing projection consent token")
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
                if (!startForegroundSafe(EngineState.CALIBRATING)) {
                    startingInProgress.set(false)
                    appCoordinator()?.onCaptureError(
                        ErrorCode.UNSUPPORTED_ANDROID,
                        "Foreground mediaProjection promotion rejected by Android",
                    )
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
                try {
                    beginCapture(resultCode, resultData)
                } finally {
                    startingInProgress.set(false)
                }
            }
            ACTION_PAUSE -> {
                appCoordinator()?.pauseSession("Paused from notification")
            }
            ACTION_RESUME -> {
                appCoordinator()?.resumeSession()
            }
            ACTION_RELEASE_ONLY -> {
                releaseCaptureResources()
                stopSelfCleanly()
            }
            ACTION_STOP_NORMAL -> {
                releaseCaptureResources()
                appCoordinator()?.stopSession(reasonMessage = "Stopped from notification")
                stopSelfCleanly()
            }
            ACTION_STOP, ACTION_EMERGENCY_STOP -> {
                releaseCaptureResources()
                appCoordinator()?.emergencyStop("Stopped via Emergency Stop")
                stopSelfCleanly()
            }
            else -> {
                stopSelfCleanly()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val hasProjection = synchronized(resourceLock) { mediaProjection != null }
        if (hasProjection) {
            val (w, h, dpi) = computeCaptureDimensions()
            if (w != lastWidth || h != lastHeight) {
                recreateSurface(w, h, dpi)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // TRIM_MEMORY_UI_HIDDEN (20) fires every time the user switches to Chrome — do NOT stop capture for it.
        if (isCriticalMemoryPressure(level)) {
            releaseCaptureResources()
            appCoordinator()?.onCaptureError(ErrorCode.LOW_MEMORY, "Low memory release triggered")
            stopSelfCleanly()
        }
    }

    @Suppress("DEPRECATION") // Retained for API 24–33; TRIM_MEMORY_UI_HIDDEN is intentionally ignored.
    private fun isCriticalMemoryPressure(level: Int): Boolean =
        level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        releaseCaptureResources()
        appCoordinator()?.stopSession(reasonMessage = "App closed — capture stopped safely")
        stopSelfCleanly()
    }

    override fun onDestroy() {
        isRunning = false
        notificationObserverJob?.cancel()
        serviceScope.cancel()
        releaseCaptureResources()
        super.onDestroy()
    }

    /** Returns true ONLY when Android accepts the foreground mediaProjection promotion. */
    private fun startForegroundSafe(state: EngineState): Boolean {
        val notification = buildNotification(state)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess
    }

    private fun beginCapture(resultCode: Int, data: Intent) {
        releaseCaptureResources(resetStartingFlag = false)
        runCatching {
            val mgr = getSystemService(MediaProjectionManager::class.java)
                ?: throw IllegalStateException("MediaProjectionManager unavailable")
            val projection = mgr.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjection returned null")

            val thread = HandlerThread("DragoCaptureThread").apply { start() }
            val handler = Handler(thread.looper)

            projection.registerCallback(projectionCallback, handler)

            val (capW, capH, densityDpi) = computeCaptureDimensions()
            val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
            reader.setOnImageAvailableListener(::handleIncomingImage, handler)

            val vd = projection.createVirtualDisplay(
                "DragoDinoLocalCapture",
                capW,
                capH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )

            synchronized(resourceLock) {
                captureThread = thread
                captureHandler = handler
                mediaProjection = projection
                imageReader = reader
                virtualDisplay = vd
                lastWidth = capW
                lastHeight = capH
            }

            appCoordinator()?.onProjectionStarted()
        }.onFailure {
            releaseCaptureResources(resetStartingFlag = false)
            appCoordinator()?.onCaptureError(
                ErrorCode.CAPTURE_INTERRUPTED,
                "Failed to initialize virtual display capture",
            )
            stopSelfCleanly()
        }
    }

    private fun recreateSurface(capW: Int, capH: Int, densityDpi: Int) {
        val handler = synchronized(resourceLock) { captureHandler } ?: return
        handler.post {
            val (vd, oldReader) = synchronized(resourceLock) {
                val display = virtualDisplay
                val prevReader = imageReader
                if (display == null || mediaProjection == null) null to null else display to prevReader
            }
            if (vd == null) return@post
            runCatching {
                val newReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
                newReader.setOnImageAvailableListener(::handleIncomingImage, handler)
                vd.resize(capW, capH, densityDpi)
                vd.surface = newReader.surface
                synchronized(resourceLock) {
                    if (virtualDisplay === vd) {
                        imageReader = newReader
                        lastWidth = capW
                        lastHeight = capH
                    } else {
                        newReader.close()
                        return@post
                    }
                }
                oldReader?.setOnImageAvailableListener(null, null)
                oldReader?.close()
                converter.reset()
            }
        }
    }

    private fun handleIncomingImage(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val coordinator = appCoordinator() ?: return
            if (!coordinator.shouldAcceptFrames()) return

            val now = System.currentTimeMillis()
            if (now - lastProcessedMs < MIN_FRAME_INTERVAL_MS) return
            if (!isConverting.compareAndSet(false, true)) return
            lastProcessedMs = now

            try {
                val plane = image.planes.firstOrNull() ?: return
                val frame = converter.convert(
                    buffer = plane.buffer,
                    srcWidth = image.width,
                    srcHeight = image.height,
                    pixelStride = plane.pixelStride,
                    rowStride = plane.rowStride,
                    timestampMs = now,
                )
                if (frame != null) {
                    if (!coordinator.submitFrame(frame)) {
                        frame.release()
                    }
                }
            } finally {
                isConverting.set(false)
            }
        } finally {
            runCatching { image.close() }
        }
    }

    private fun observeCoordinatorForNotification() {
        val coordinator = appCoordinator() ?: return
        notificationObserverJob?.cancel()
        notificationObserverJob = serviceScope.launch {
            coordinator.snapshot
                .map { it.engineState }
                .distinctUntilChanged()
                .collect { state ->
                    if (state == EngineState.IDLE || state == EngineState.ERROR) {
                        return@collect
                    }
                    updateNotification(state)
                }
        }
    }

    private fun computeCaptureDimensions(): Triple<Int, Int, Int> {
        val dm = getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        val wm = getSystemService(WindowManager::class.java)
        val metrics = DisplayMetrics()
        val rawW: Int
        val rawH: Int
        val dpi: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            rawW = bounds.width().coerceAtLeast(320)
            rawH = bounds.height().coerceAtLeast(320)
            dpi = resources.configuration.densityDpi.coerceAtLeast(160)
        } else {
            @Suppress("DEPRECATION")
            display?.getRealMetrics(metrics)
            rawW = metrics.widthPixels.coerceAtLeast(320)
            rawH = metrics.heightPixels.coerceAtLeast(320)
            dpi = metrics.densityDpi.coerceAtLeast(160)
        }
        val maxEdge = 640f
        val scale = (maxEdge / maxOf(rawW, rawH).toFloat()).coerceAtMost(1f)
        val capW = ((rawW * scale).toInt() / 2 * 2).coerceAtLeast(160)
        val capH = ((rawH * scale).toInt() / 2 * 2).coerceAtLeast(120)
        return Triple(capW, capH, dpi)
    }

    private fun releaseCaptureResources(resetStartingFlag: Boolean = true) {
        val reader: ImageReader?
        val vd: VirtualDisplay?
        val projection: MediaProjection?
        val thread: HandlerThread?
        synchronized(resourceLock) {
            reader = imageReader
            imageReader = null
            vd = virtualDisplay
            virtualDisplay = null
            projection = mediaProjection
            mediaProjection = null
            thread = captureThread
            captureThread = null
            captureHandler = null
            isConverting.set(false)
            if (resetStartingFlag) {
                startingInProgress.set(false)
            }
        }
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { vd?.release() }
        runCatching { reader?.close() }
        runCatching {
            projection?.unregisterCallback(projectionCallback)
            projection?.stop()
        }
        runCatching { thread?.quitSafely() }
        converter.reset()
    }

    private fun stopSelfCleanly() {
        isRunning = false
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun updateNotification(state: EngineState) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIFICATION_ID, buildNotification(state)) }
    }

    private fun buildNotification(state: EngineState): Notification {
        val titleRes = when (state) {
            EngineState.RUNNING -> R.string.notification_title_running
            EngineState.PAUSED -> R.string.notification_title_paused
            EngineState.WAITING_FOR_CHROME -> R.string.notification_title_waiting
            else -> R.string.notification_title_calibrating
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            Intent(this, DinoCaptureService::class.java).setAction(ACTION_EMERGENCY_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val toggleAction = if (state == EngineState.PAUSED) {
            val resumeIntent = PendingIntent.getService(
                this,
                REQ_TOGGLE,
                Intent(this, DinoCaptureService::class.java).setAction(ACTION_RESUME),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            NotificationCompat.Action(0, getString(R.string.notification_action_resume), resumeIntent)
        } else {
            val pauseIntent = PendingIntent.getService(
                this,
                REQ_TOGGLE,
                Intent(this, DinoCaptureService::class.java).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            NotificationCompat.Action(0, getString(R.string.notification_action_pause), pauseIntent)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_demon_castle_monochrome)
            .setContentTitle(getString(titleRes))
            .setContentText(getString(R.string.notification_body_local))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(toggleAction)
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun appCoordinator(): DinoSessionCoordinator? =
        (application as? DragoDinoApplication)?.coordinator

    companion object {
        const val CHANNEL_ID = "drago_dino_active_session"
        const val NOTIFICATION_ID = 4109
        const val ACTION_START = "com.drago.dinoai.action.START_CAPTURE"
        const val ACTION_PAUSE = "com.drago.dinoai.action.PAUSE_CAPTURE"
        const val ACTION_RESUME = "com.drago.dinoai.action.RESUME_CAPTURE"
        const val ACTION_STOP = "com.drago.dinoai.action.STOP_CAPTURE"
        const val ACTION_STOP_NORMAL = "com.drago.dinoai.action.STOP_CAPTURE_NORMAL"
        const val ACTION_EMERGENCY_STOP = "com.drago.dinoai.action.EMERGENCY_STOP_CAPTURE"
        const val ACTION_RELEASE_ONLY = "com.drago.dinoai.action.RELEASE_CAPTURE_ONLY"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val REQ_OPEN_APP = 10
        private const val REQ_TOGGLE = 11
        private const val REQ_STOP = 12
        private const val MIN_FRAME_INTERVAL_MS = 80L

        fun startCapture(context: Context, resultCode: Int, data: Intent): Boolean {
            val intent = Intent(context, DinoCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.isSuccess
        }

        fun sendAction(context: Context, action: String) {
            if (action != ACTION_START && !isRunning) return
            runCatching {
                val intent = Intent(context, DinoCaptureService::class.java).setAction(action)
                context.startService(intent)
            }
        }
    }
}
