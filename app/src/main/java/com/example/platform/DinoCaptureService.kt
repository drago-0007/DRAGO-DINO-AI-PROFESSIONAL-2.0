package com.example.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground service managing user-authorized MediaProjection frame capture in memory.
 *
 * Guarantees:
 * - Zero disk or network frame persistence.
 * - Android 14/15/16 compliant startForeground(type=mediaProjection) before projection retrieval.
 * - Registers MediaProjection.Callback to handle system revocation cleanly.
 * - Bounds frame processing rate and drops stale frames instead of queueing.
 * - Releases all graphics/projection resources on every exit path.
 */
class DinoCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val converter = RgbaToGrayscaleConverter()
    private val isProcessing = AtomicBoolean(false)
    private var lastProcessedMs = 0L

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
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Int.MIN_VALUE || resultData == null) {
                    appCoordinator()?.onCaptureError(ErrorCode.PERMISSION_DENIED, "Missing projection consent token")
                    stopSelfCleanly()
                    return START_NOT_STICKY
                }
                startForegroundSafe(EngineState.CALIBRATING)
                beginCapture(resultCode, resultData)
            }
            ACTION_PAUSE -> {
                appCoordinator()?.pauseSession("Paused from notification")
                updateNotification(EngineState.PAUSED)
            }
            ACTION_RESUME -> {
                appCoordinator()?.resumeSession()
                updateNotification(EngineState.CALIBRATING)
            }
            ACTION_STOP -> {
                releaseCaptureResources()
                appCoordinator()?.stopSession(reasonMessage = "Stopped via Emergency Stop")
                stopSelfCleanly()
            }
            else -> {
                stopSelfCleanly()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) {
            releaseCaptureResources()
            appCoordinator()?.onCaptureError(ErrorCode.LOW_MEMORY, "System requested low-memory release")
            stopSelfCleanly()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        releaseCaptureResources()
        appCoordinator()?.stopSession(reasonMessage = "App task closed — capture stopped safely")
        stopSelfCleanly()
    }

    override fun onDestroy() {
        releaseCaptureResources()
        super.onDestroy()
    }

    private fun startForegroundSafe(state: EngineState) {
        val notification = buildNotification(state)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            appCoordinator()?.onCaptureError(ErrorCode.UNSUPPORTED_ANDROID, "Foreground mediaProjection start rejected")
            stopSelfCleanly()
        }
    }

    private fun beginCapture(resultCode: Int, data: Intent) {
        releaseCaptureResources()
        runCatching {
            val mgr = getSystemService(MediaProjectionManager::class.java)
                ?: throw IllegalStateException("MediaProjectionManager unavailable")
            val projection = mgr.getMediaProjection(resultCode, data)
                ?: throw IllegalStateException("MediaProjection returned null")

            val thread = HandlerThread("DragoCaptureThread").apply { start() }
            val handler = Handler(thread.looper)
            captureThread = thread
            captureHandler = handler

            projection.registerCallback(projectionCallback, handler)
            mediaProjection = projection

            val (capW, capH, densityDpi) = computeCaptureDimensions()
            val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
            imageReader = reader

            reader.setOnImageAvailableListener({ r ->
                handleIncomingImage(r)
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "DragoDinoLocalCapture",
                capW,
                capH,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler,
            )

            appCoordinator()?.onProjectionStarted()
        }.onFailure {
            releaseCaptureResources()
            appCoordinator()?.onCaptureError(
                ErrorCode.CAPTURE_INTERRUPTED,
                "Failed to initialize virtual display capture",
            )
            stopSelfCleanly()
        }
    }

    private fun handleIncomingImage(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val now = System.currentTimeMillis()
            // Cap processing rate (~12 fps) to protect battery and prevent thermal throttling.
            if (now - lastProcessedMs < MIN_FRAME_INTERVAL_MS) return
            if (!isProcessing.compareAndSet(false, true)) return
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
                    appCoordinator()?.onFrameCaptured(frame)
                }
            } finally {
                isProcessing.set(false)
            }
        } finally {
            runCatching { image.close() }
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
        // Downscale virtual display surface to keep memory minimal and avoid unnecessary pixel copies.
        val maxEdge = 640f
        val scale = (maxEdge / maxOf(rawW, rawH).toFloat()).coerceAtMost(1f)
        val capW = ((rawW * scale).toInt() / 2 * 2).coerceAtLeast(160)
        val capH = ((rawH * scale).toInt() / 2 * 2).coerceAtLeast(120)
        return Triple(capW, capH, dpi)
    }

    private fun releaseCaptureResources() {
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching {
            mediaProjection?.unregisterCallback(projectionCallback)
            mediaProjection?.stop()
        }
        mediaProjection = null
        runCatching { captureThread?.quitSafely() }
        captureThread = null
        captureHandler = null
        isProcessing.set(false)
    }

    private fun stopSelfCleanly() {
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
            Intent(this, DinoCaptureService::class.java).setAction(ACTION_STOP),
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
            .setSmallIcon(R.mipmap.ic_launcher)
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
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val REQ_OPEN_APP = 10
        private const val REQ_TOGGLE = 11
        private const val REQ_STOP = 12
        private const val MIN_FRAME_INTERVAL_MS = 80L

        fun startCapture(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, DinoCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun sendAction(context: Context, action: String) {
            runCatching {
                val intent = Intent(context, DinoCaptureService::class.java).setAction(action)
                context.startService(intent)
            }
        }
    }
}
