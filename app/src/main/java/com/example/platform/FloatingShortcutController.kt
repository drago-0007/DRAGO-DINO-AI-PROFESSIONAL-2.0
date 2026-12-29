package com.example.platform

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.graphics.toColorInt
import com.example.R
import com.example.core.ChromeLaunchResult
import com.example.core.ChromeLauncher
import com.example.core.ControlSnapshot
import com.example.core.EngineState
import com.example.core.SessionController

enum class ShortcutControl {
    PLAY_PAUSE,
    STOP,
    OPEN_CHROME,
    OPEN_APP,
}

enum class ShortcutPlayPauseAction {
    RESUME,
    PAUSE,
    OPEN_APP_TO_START,
}

enum class ShortcutStopAction {
    STOP_SESSION,
    ALREADY_STOPPED,
}

/**
 * Manages the global 4-control floating shortcut bar rendered via
 * [WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY].
 *
 * Zero extra permissions (no SYSTEM_ALERT_WINDOW) and zero direct dependency on
 * concrete Activity/Application types.
 */
class FloatingShortcutController(
    private val context: Context,
    private val coordinator: SessionController,
    private val chromeLauncher: ChromeLauncher,
    private val mainActivityClassName: String? = null,
    private val isServiceBound: () -> Boolean = { DinoAccessibilityService.isConnected.value },
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val onAttachStateChanged: (attached: Boolean, errorReason: String?) -> Unit = { _, _ -> },
) {
    private val windowManager: WindowManager? = context.getSystemService(WindowManager::class.java)
    private var rootView: LinearLayout? = null
    private var statusDotView: View? = null
    private var playPauseButton: ImageButton? = null
    private var barBackground: GradientDrawable? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var latestSnapshot: ControlSnapshot = coordinator.snapshot.value
    private var latestChromeForeground: Boolean = false
    private val lastTapByControl = mutableMapOf<ShortcutControl, Long>()
    private var lastToast: Toast? = null

    val isAttached: Boolean
        get() = rootView != null

    fun attach() {
        val wm = windowManager
        if (wm == null) {
            onAttachStateChanged(false, "WindowManager unavailable")
            return
        }
        if (rootView != null) return
        if (!isServiceBound()) {
            onAttachStateChanged(false, "Accessibility service not bound")
            return
        }

        val (_, screenH) = currentScreenBounds()
        val views = FloatingShortcutBarView.build(
            context = context,
            initialState = latestSnapshot.engineState,
            onControlClick = ::handleControlClick,
            onDragBy = { startX, startY, dx, dy, view ->
                val params = layoutParams ?: return@build
                val (sw, sh) = currentScreenBounds()
                val (cx, cy) = clampPosition(
                    x = (startX + dx).toInt(),
                    y = (startY + dy).toInt(),
                    viewW = view.width.coerceAtLeast(FloatingShortcutBarView.dpToPx(context, FloatingShortcutBarView.FALLBACK_BAR_W_DP)),
                    viewH = view.height.coerceAtLeast(FloatingShortcutBarView.dpToPx(context, FloatingShortcutBarView.BUTTON_SIZE_DP)),
                    screenW = sw,
                    screenH = sh,
                )
                params.x = cx
                params.y = cy
                runCatching { windowManager?.updateViewLayout(view, params) }
            },
            currentOrigin = { layoutParams?.let { it.x to it.y } },
        )
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = FloatingShortcutBarView.dpToPx(context, FloatingShortcutBarView.INITIAL_X_DP)
            y = (screenH / 3).coerceAtLeast(FloatingShortcutBarView.dpToPx(context, FloatingShortcutBarView.INITIAL_Y_MIN_DP))
        }

        val attachResult = runCatching { wm.addView(views.root, params) }
        if (attachResult.isSuccess) {
            rootView = views.root
            statusDotView = views.statusDot
            playPauseButton = views.playPauseButton
            barBackground = views.background
            layoutParams = params
            onAttachStateChanged(true, null)
            views.root.post {
                if (rootView === views.root) {
                    val (w, h) = currentScreenBounds()
                    clampAndUpdateLayout(w, h)
                }
            }
            updateState(latestSnapshot, latestChromeForeground)
        } else {
            val reason = attachResult.exceptionOrNull()?.message
                ?: attachResult.exceptionOrNull()?.javaClass?.simpleName
                ?: "Overlay rejected by Android"
            clearViews()
            onAttachStateChanged(false, reason)
        }
    }

    fun updateState(snapshot: ControlSnapshot, chromeForeground: Boolean) {
        latestSnapshot = snapshot
        latestChromeForeground = chromeForeground
        (statusDotView?.background as? GradientDrawable)?.setColor(statusColorArgb(snapshot.engineState))

        val borderColor = if (chromeForeground) {
            FloatingShortcutBarView.COLOR_BORDER_CHROME_ACTIVE.toColorInt()
        } else {
            FloatingShortcutBarView.COLOR_BORDER_IDLE.toColorInt()
        }
        barBackground?.setStroke(FloatingShortcutBarView.dpToPx(context, 1), borderColor)

        val btn = playPauseButton ?: return
        val iconRes = when (resolvePlayPauseAction(snapshot)) {
            ShortcutPlayPauseAction.PAUSE -> R.drawable.ic_shortcut_pause
            ShortcutPlayPauseAction.RESUME,
            ShortcutPlayPauseAction.OPEN_APP_TO_START,
            -> R.drawable.ic_shortcut_play
        }
        btn.setImageResource(iconRes)
    }

    fun onConfigurationChanged() {
        val view = rootView ?: return
        view.post {
            if (rootView === view) {
                val (screenW, screenH) = currentScreenBounds()
                clampAndUpdateLayout(screenW, screenH)
            }
        }
    }

    fun detach() {
        val view = rootView
        clearViews()
        if (view != null) {
            runCatching { windowManager?.removeViewImmediate(view) }
        }
        onAttachStateChanged(false, null)
    }

    private fun clearViews() {
        rootView = null
        statusDotView = null
        playPauseButton = null
        barBackground = null
        layoutParams = null
    }

    internal fun handleControlClick(control: ShortcutControl) {
        val now = clockMs()
        val last = lastTapByControl[control] ?: -TAP_DEBOUNCE_MS
        if (isDebounced(last, now, TAP_DEBOUNCE_MS)) return
        lastTapByControl[control] = now

        if (!isServiceBound()) {
            showToast(R.string.shortcut_toast_service_disconnected)
            return
        }

        val snap = coordinator.snapshot.value
        when (control) {
            ShortcutControl.PLAY_PAUSE -> when (resolvePlayPauseAction(snap)) {
                ShortcutPlayPauseAction.RESUME -> {
                    coordinator.resumeSession()
                    showToast(R.string.shortcut_toast_resumed)
                }
                ShortcutPlayPauseAction.PAUSE -> {
                    coordinator.pauseSession("Paused from floating shortcut")
                    showToast(R.string.shortcut_toast_paused)
                }
                ShortcutPlayPauseAction.OPEN_APP_TO_START -> {
                    showToast(
                        if (launchMainApp()) R.string.shortcut_toast_start_in_app
                        else R.string.shortcut_toast_launch_app_failed,
                    )
                }
            }

            ShortcutControl.STOP -> when (resolveStopAction(snap)) {
                ShortcutStopAction.STOP_SESSION -> {
                    coordinator.emergencyStop("Stopped from floating shortcut")
                    showToast(R.string.shortcut_toast_stopped)
                }
                ShortcutStopAction.ALREADY_STOPPED -> {
                    showToast(R.string.shortcut_toast_already_stopped)
                }
            }

            ShortcutControl.OPEN_CHROME -> {
                showToast(chromeLaunchToastRes(chromeLauncher.openChromeDino()))
            }

            ShortcutControl.OPEN_APP -> {
                showToast(
                    if (launchMainApp()) R.string.shortcut_toast_open_app
                    else R.string.shortcut_toast_launch_app_failed,
                )
            }
        }
    }

    private fun launchMainApp(): Boolean = runCatching {
        val intent = if (!mainActivityClassName.isNullOrBlank()) {
            Intent().setClassName(context, mainActivityClassName)
        } else {
            context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return false
        }.apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    private fun showToast(messageRes: Int) {
        runCatching {
            lastToast?.cancel()
            lastToast = Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_SHORT)
            lastToast?.show()
        }
    }

    private fun clampAndUpdateLayout(screenW: Int, screenH: Int) {
        val view = rootView ?: return
        val params = layoutParams ?: return
        val (clampedX, clampedY) = clampPosition(
            x = params.x,
            y = params.y,
            viewW = view.width.coerceAtLeast(FloatingShortcutBarView.dpToPx(context, FloatingShortcutBarView.FALLBACK_BAR_W_DP)),
            viewH = view.height.coerceAtLeast(FloatingShortcutBarView.dpToPx(context, FloatingShortcutBarView.BUTTON_SIZE_DP)),
            screenW = screenW,
            screenH = screenH,
        )
        if (clampedX != params.x || clampedY != params.y) {
            params.x = clampedX
            params.y = clampedY
            runCatching { windowManager?.updateViewLayout(view, params) }
        }
    }

    private fun currentScreenBounds(): Pair<Int, Int> {
        val wm = windowManager ?: return 1080 to 1920
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val rect: Rect = wm.currentWindowMetrics.bounds
            rect.width().coerceAtLeast(320) to rect.height().coerceAtLeast(320)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getRealMetrics(metrics)
            metrics.widthPixels.coerceAtLeast(320) to metrics.heightPixels.coerceAtLeast(320)
        }
    }

    companion object {
        const val TAP_DEBOUNCE_MS = 350L

        fun clampPosition(
            x: Int,
            y: Int,
            viewW: Int,
            viewH: Int,
            screenW: Int,
            screenH: Int,
        ): Pair<Int, Int> {
            val maxX = (screenW - viewW).coerceAtLeast(0)
            val maxY = (screenH - viewH).coerceAtLeast(0)
            return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
        }

        fun isDebounced(
            lastTapMs: Long,
            nowMs: Long,
            minIntervalMs: Long = TAP_DEBOUNCE_MS,
        ): Boolean = (nowMs - lastTapMs) in 0 until minIntervalMs

        fun resolvePlayPauseAction(snapshot: ControlSnapshot): ShortcutPlayPauseAction =
            when {
                snapshot.engineState == EngineState.PAUSED -> ShortcutPlayPauseAction.RESUME
                snapshot.isSessionActive -> ShortcutPlayPauseAction.PAUSE
                else -> ShortcutPlayPauseAction.OPEN_APP_TO_START
            }

        fun resolveStopAction(snapshot: ControlSnapshot): ShortcutStopAction =
            if (snapshot.isSessionActive || snapshot.engineState == EngineState.PAUSED) {
                ShortcutStopAction.STOP_SESSION
            } else {
                ShortcutStopAction.ALREADY_STOPPED
            }

        fun statusColorArgb(state: EngineState): Int = when (state) {
            EngineState.RUNNING,
            EngineState.READY,
            -> "#FF34D399".toColorInt()
            EngineState.PAUSED,
            EngineState.WAITING_FOR_CHROME,
            EngineState.GAME_OVER,
            -> "#FFFBBF24".toColorInt()
            EngineState.CALIBRATING,
            EngineState.CHECKING_PERMISSIONS,
            -> "#FF38BDF8".toColorInt()
            EngineState.ERROR -> "#FFF87171".toColorInt()
            EngineState.STOPPING,
            EngineState.IDLE,
            -> "#FF94A3B8".toColorInt()
        }

        fun chromeLaunchToastRes(result: ChromeLaunchResult): Int = when (result) {
            ChromeLaunchResult.OPENED_DINO_INTENT -> R.string.shortcut_toast_chrome_dino_intent
            ChromeLaunchResult.OPENED_CHROME_HOME_ONLY -> R.string.shortcut_toast_chrome_home_fallback
            ChromeLaunchResult.CHROME_NOT_INSTALLED -> R.string.shortcut_toast_chrome_missing
            ChromeLaunchResult.LAUNCH_FAILED -> R.string.shortcut_toast_chrome_failed
        }
    }
}
