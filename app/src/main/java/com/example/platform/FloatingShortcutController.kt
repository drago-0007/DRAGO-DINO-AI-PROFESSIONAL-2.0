package com.example.platform

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import com.example.MainActivity
import com.example.R
import com.example.domain.ControlSnapshot
import com.example.domain.EngineState
import kotlin.math.abs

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
 * Design notes:
 * - Zero extra manifest permissions required (no SYSTEM_ALERT_WINDOW).
 * - Automatically removed whenever AccessibilityService disconnects or user disables the toggle.
 * - All 4 controls enforce 48dp minimum touch targets, 350ms tap debounce, real service-bound
 *   checks, and immediate visible Toast feedback.
 */
class FloatingShortcutController(
    private val context: Context,
    private val coordinator: DinoSessionCoordinator,
    private val permissionProvider: ChromePermissionProvider,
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

        val (screenW, screenH) = currentScreenBounds()
        val bar = buildBarView()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dpToPx(INITIAL_X_DP)
            y = (screenH / 3).coerceAtLeast(dpToPx(INITIAL_Y_MIN_DP))
        }

        val attachResult = runCatching {
            wm.addView(bar, params)
        }

        if (attachResult.isSuccess) {
            rootView = bar
            layoutParams = params
            onAttachStateChanged(true, null)
            // Clamp initial coordinates once measured
            bar.post {
                if (rootView === bar) {
                    val (w, h) = currentScreenBounds()
                    clampAndUpdateLayout(w, h)
                }
            }
            updateState(latestSnapshot, latestChromeForeground)
        } else {
            val reason = attachResult.exceptionOrNull()?.message
                ?: attachResult.exceptionOrNull()?.javaClass?.simpleName
                ?: "Overlay rejected by Android"
            rootView = null
            statusDotView = null
            playPauseButton = null
            barBackground = null
            layoutParams = null
            onAttachStateChanged(false, reason)
        }
    }

    fun updateState(snapshot: ControlSnapshot, chromeForeground: Boolean) {
        latestSnapshot = snapshot
        latestChromeForeground = chromeForeground
        val dotBg = statusDotView?.background as? GradientDrawable
        dotBg?.setColor(statusColorArgb(snapshot.engineState))

        val borderColor = if (chromeForeground) {
            Color.parseColor(COLOR_BORDER_CHROME_ACTIVE)
        } else {
            Color.parseColor(COLOR_BORDER_IDLE)
        }
        barBackground?.setStroke(dpToPx(1), borderColor)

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
        if (rootView == null) return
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
        rootView = null
        statusDotView = null
        playPauseButton = null
        barBackground = null
        layoutParams = null
        if (view != null) {
            runCatching {
                windowManager?.removeViewImmediate(view)
            }
        }
        onAttachStateChanged(false, null)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBarView(): LinearLayout {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(24).toFloat()
            setColor(Color.parseColor(COLOR_BAR_BG))
            setStroke(dpToPx(1), Color.parseColor(COLOR_BORDER_IDLE))
        }
        barBackground = bg

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            elevation = dpToPx(8).toFloat()
            setPadding(dpToPx(6), dpToPx(2), dpToPx(6), dpToPx(2))
        }

        // Live status indicator dot
        val dotSize = dpToPx(8)
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(statusColorArgb(latestSnapshot.engineState))
            }
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginStart = dpToPx(6)
                marginEnd = dpToPx(2)
            }
        }
        statusDotView = dot
        container.addView(dot)

        // Drag handle with touch-slop detection
        val dragHandle = ImageView(context).apply {
            setImageResource(R.drawable.ic_shortcut_drag)
            contentDescription = context.getString(R.string.shortcut_drag_cd)
            scaleType = ImageView.ScaleType.CENTER
            val size = dpToPx(32)
            layoutParams = LinearLayout.LayoutParams(size, dpToPx(BUTTON_SIZE_DP))
            setOnTouchListener(createDragTouchListener())
        }
        container.addView(dragHandle)

        // 1. Play / Pause / Resume
        val playPauseBtn = createShortcutButton(
            iconRes = R.drawable.ic_shortcut_play,
            contentDescRes = R.string.shortcut_action_play_pause_cd,
        ) {
            handleControlClick(ShortcutControl.PLAY_PAUSE)
        }
        playPauseButton = playPauseBtn
        container.addView(playPauseBtn)

        // 2. Emergency Stop
        container.addView(
            createShortcutButton(
                iconRes = R.drawable.ic_shortcut_stop,
                contentDescRes = R.string.shortcut_action_stop_cd,
            ) {
                handleControlClick(ShortcutControl.STOP)
            },
        )

        // 3. Open Chrome (chrome://dino)
        container.addView(
            createShortcutButton(
                iconRes = R.drawable.ic_shortcut_chrome,
                contentDescRes = R.string.shortcut_action_chrome_cd,
            ) {
                handleControlClick(ShortcutControl.OPEN_CHROME)
            },
        )

        // 4. Open DRAGO DINO AI app
        container.addView(
            createShortcutButton(
                iconRes = R.drawable.ic_shortcut_app,
                contentDescRes = R.string.shortcut_action_app_cd,
            ) {
                handleControlClick(ShortcutControl.OPEN_APP)
            },
        )

        return container
    }

    private fun createShortcutButton(
        iconRes: Int,
        contentDescRes: Int,
        onClick: () -> Unit,
    ): ImageButton {
        val touchSize = dpToPx(BUTTON_SIZE_DP)
        return ImageButton(context).apply {
            setImageResource(iconRes)
            contentDescription = context.getString(contentDescRes)
            setBackgroundColor(Color.TRANSPARENT)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = dpToPx(12)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(touchSize, touchSize)
            setOnClickListener { onClick() }
        }
    }

    private fun createDragTouchListener(): View.OnTouchListener {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        return object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var downRawX = 0f
            private var downRawY = 0f
            private var dragging = false

            @SuppressLint("ClickableViewAccessibility")
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                val params = layoutParams ?: return false
                val view = rootView ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        downRawX = event.rawX
                        downRawY = event.rawY
                        dragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val (screenW, screenH) = currentScreenBounds()
                            val (clampedX, clampedY) = clampPosition(
                                x = (startX + dx).toInt(),
                                y = (startY + dy).toInt(),
                                viewW = view.width.coerceAtLeast(dpToPx(FALLBACK_BAR_W_DP)),
                                viewH = view.height.coerceAtLeast(dpToPx(BUTTON_SIZE_DP)),
                                screenW = screenW,
                                screenH = screenH,
                            )
                            params.x = clampedX
                            params.y = clampedY
                            runCatching { windowManager?.updateViewLayout(view, params) }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        return true
                    }
                    else -> return false
                }
            }
        }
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
                    if (launchMainApp()) {
                        showToast(R.string.shortcut_toast_start_in_app)
                    } else {
                        showToast(R.string.shortcut_toast_launch_app_failed)
                    }
                }
            }

            ShortcutControl.STOP -> when (resolveStopAction(snap)) {
                ShortcutStopAction.STOP_SESSION -> {
                    DinoCaptureService.sendAction(context, DinoCaptureService.ACTION_STOP)
                    coordinator.emergencyStop("Stopped from floating shortcut")
                    showToast(R.string.shortcut_toast_stopped)
                }
                ShortcutStopAction.ALREADY_STOPPED -> {
                    showToast(R.string.shortcut_toast_already_stopped)
                }
            }

            ShortcutControl.OPEN_CHROME -> {
                val result = permissionProvider.openChromeDino()
                showToast(chromeLaunchToastRes(result))
            }

            ShortcutControl.OPEN_APP -> {
                if (launchMainApp()) {
                    showToast(R.string.shortcut_toast_open_app)
                } else {
                    showToast(R.string.shortcut_toast_launch_app_failed)
                }
            }
        }
    }

    private fun launchMainApp(): Boolean = runCatching {
        val intent = Intent(context, MainActivity::class.java).apply {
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
            viewW = view.width.coerceAtLeast(dpToPx(FALLBACK_BAR_W_DP)),
            viewH = view.height.coerceAtLeast(dpToPx(BUTTON_SIZE_DP)),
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

    private fun dpToPx(dp: Int): Int =
        (dp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

    companion object {
        const val TAP_DEBOUNCE_MS = 350L
        private const val BUTTON_SIZE_DP = 48
        private const val FALLBACK_BAR_W_DP = 248
        private const val INITIAL_X_DP = 12
        private const val INITIAL_Y_MIN_DP = 96

        private const val COLOR_BAR_BG = "#EE0D1215"
        private const val COLOR_BORDER_IDLE = "#FF2B3A34"
        private const val COLOR_BORDER_CHROME_ACTIVE = "#FF34D399"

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
            EngineState.RUNNING -> Color.parseColor("#FF34D399")
            EngineState.PAUSED,
            EngineState.WAITING_FOR_CHROME,
            EngineState.GAME_OVER,
            -> Color.parseColor("#FFFBBF24")
            EngineState.CALIBRATING,
            EngineState.CHECKING_PERMISSIONS,
            -> Color.parseColor("#FF38BDF8")
            EngineState.ERROR -> Color.parseColor("#FFF87171")
            EngineState.READY -> Color.parseColor("#FF34D399")
            EngineState.STOPPING,
            EngineState.IDLE,
            -> Color.parseColor("#FF94A3B8")
        }

        fun chromeLaunchToastRes(result: ChromeLaunchResult): Int = when (result) {
            ChromeLaunchResult.OPENED_DINO_INTENT -> R.string.shortcut_toast_chrome_dino_intent
            ChromeLaunchResult.OPENED_CHROME_HOME_ONLY -> R.string.shortcut_toast_chrome_home_fallback
            ChromeLaunchResult.CHROME_NOT_INSTALLED -> R.string.shortcut_toast_chrome_missing
            ChromeLaunchResult.LAUNCH_FAILED -> R.string.shortcut_toast_chrome_failed
        }
    }
}
