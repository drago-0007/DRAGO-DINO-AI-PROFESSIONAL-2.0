package com.example.platform

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.example.domain.GameController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal, user-enabled AccessibilityService strictly scoped to:
 * 1. Observing TYPE_WINDOW_STATE_CHANGED package name for Chrome browsers.
 * 2. Dispatching user-authorized jump/duck/restart gestures during active Dino sessions.
 *
 * Window content reading (canRetrieveWindowContent) is explicitly disabled.
 */
class DinoAccessibilityService : AccessibilityService(), GameController {

    private val gestureInFlight = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        _activePackageName.value = pkg
        _isChromeForeground.value = pkg in CHROME_PACKAGES
    }

    override fun onInterrupt() {
        cancelPendingGestures()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        clearState()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearState()
        super.onDestroy()
    }

    private fun clearState() {
        cancelPendingGestures()
        _isConnected.value = false
        _isChromeForeground.value = false
        _activePackageName.value = null
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
    }

    override fun isReadyForGestures(): Boolean = _isConnected.value

    override fun performJump(onResult: (Boolean) -> Unit) {
        if (!gestureInFlight.compareAndSet(false, true)) {
            onResult(false)
            return
        }
        val (w, h) = currentScreenBounds()
        val tapX = w * 0.50f
        val tapY = h * 0.56f
        val path = Path().apply { moveTo(tapX, tapY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 48L)
        dispatchSingleGesture(stroke, onResult)
    }

    override fun performDuck(durationMs: Long, onResult: (Boolean) -> Unit) {
        if (!gestureInFlight.compareAndSet(false, true)) {
            onResult(false)
            return
        }
        val (w, h) = currentScreenBounds()
        val x = w * 0.50f
        val startY = h * 0.48f
        val endY = h * 0.72f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(140L, 420L))
        dispatchSingleGesture(stroke, onResult)
    }

    override fun performRestartTap(onResult: (Boolean) -> Unit) {
        if (!gestureInFlight.compareAndSet(false, true)) {
            onResult(false)
            return
        }
        val (w, h) = currentScreenBounds()
        val tapX = w * 0.50f
        val tapY = h * 0.46f
        val path = Path().apply { moveTo(tapX, tapY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        dispatchSingleGesture(stroke, onResult)
    }

    override fun cancelPendingGestures() {
        gestureInFlight.set(false)
    }

    private fun dispatchSingleGesture(
        stroke: GestureDescription.StrokeDescription,
        onResult: (Boolean) -> Unit,
    ) {
        runCatching {
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        gestureInFlight.set(false)
                        onResult(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        gestureInFlight.set(false)
                        onResult(false)
                    }
                },
                null,
            )
            if (!accepted) {
                gestureInFlight.set(false)
                onResult(false)
            }
        }.onFailure {
            gestureInFlight.set(false)
            onResult(false)
        }
    }

    private fun currentScreenBounds(): Pair<Float, Float> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val rect: Rect = wm.currentWindowMetrics.bounds
            rect.width().toFloat().coerceAtLeast(320f) to rect.height().toFloat().coerceAtLeast(320f)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(metrics)
            metrics.widthPixels.toFloat().coerceAtLeast(320f) to
                metrics.heightPixels.toFloat().coerceAtLeast(320f)
        }
    }

    companion object {
        val CHROME_PACKAGES: Set<String> = setOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "org.chromium.chrome",
        )

        @Volatile
        private var instanceRef: WeakReference<DinoAccessibilityService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _isChromeForeground = MutableStateFlow(false)
        val isChromeForeground: StateFlow<Boolean> = _isChromeForeground.asStateFlow()

        private val _activePackageName = MutableStateFlow<String?>(null)
        val activePackageName: StateFlow<String?> = _activePackageName.asStateFlow()

        fun currentController(): GameController? = instanceRef?.get()

        fun markAppEnteredForeground() {
            // When user returns to DRAGO DINO AI, Chrome is no longer in foreground.
            _isChromeForeground.value = false
        }
    }
}
