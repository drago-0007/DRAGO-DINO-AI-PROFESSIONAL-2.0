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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal, user-enabled AccessibilityService strictly scoped to:
 * 1. Observing TYPE_WINDOW_STATE_CHANGED package name to detect entering OR leaving Chrome.
 * 2. Dispatching user-authorized adaptive gestures strictly when Chrome is foreground
 *    and session authorization is active.
 *
 * Window content reading (canRetrieveWindowContent) is explicitly disabled.
 */
class DinoAccessibilityService : AccessibilityService(), GameController {

    private val gestureInFlight = AtomicBoolean(false)
    private val gestureGeneration = AtomicInteger(0)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Ignore transient system UI overlays (volume/status bar pull) and IME keyboards
        if (pkg in IGNORED_TRANSIENT_PACKAGES) return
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

    override fun isReadyForGestures(): Boolean = _isConnected.value && _isChromeForeground.value

    override fun performJump(
        normalizedX: Float,
        normalizedY: Float,
        onResult: (Boolean) -> Unit,
    ) {
        if (!canDispatchNow()) {
            onResult(false)
            return
        }
        val (w, h) = currentScreenBounds()
        val tapX = w * normalizedX.coerceIn(0.15f, 0.85f)
        val tapY = h * normalizedY.coerceIn(0.25f, 0.82f)
        val path = Path().apply { moveTo(tapX, tapY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 48L)
        dispatchSingleGesture(stroke, onResult)
    }

    override fun performDuck(
        normalizedX: Float,
        normalizedStartY: Float,
        normalizedEndY: Float,
        durationMs: Long,
        onResult: (Boolean) -> Unit,
    ) {
        if (!canDispatchNow()) {
            onResult(false)
            return
        }
        val (w, h) = currentScreenBounds()
        val x = w * normalizedX.coerceIn(0.15f, 0.85f)
        val startY = h * normalizedStartY.coerceIn(0.28f, 0.72f)
        val endY = h * normalizedEndY.coerceIn((startY / h) + 0.10f, 0.86f)
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(150L, 420L))
        dispatchSingleGesture(stroke, onResult)
    }

    override fun performRestartTap(
        normalizedX: Float,
        normalizedY: Float,
        onResult: (Boolean) -> Unit,
    ) {
        if (!canDispatchNow()) {
            onResult(false)
            return
        }
        val (w, h) = currentScreenBounds()
        val tapX = w * normalizedX.coerceIn(0.20f, 0.80f)
        val tapY = h * normalizedY.coerceIn(0.22f, 0.78f)
        val path = Path().apply { moveTo(tapX, tapY) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 55L)
        dispatchSingleGesture(stroke, onResult)
    }

    override fun cancelPendingGestures() {
        gestureGeneration.incrementAndGet()
        gestureInFlight.set(false)
    }

    private fun canDispatchNow(): Boolean {
        if (!_isConnected.value || !_isChromeForeground.value) return false
        return gestureInFlight.compareAndSet(false, true)
    }

    private fun dispatchSingleGesture(
        stroke: GestureDescription.StrokeDescription,
        onResult: (Boolean) -> Unit,
    ) {
        val gen = gestureGeneration.get()
        runCatching {
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (gestureGeneration.get() == gen) {
                            gestureInFlight.set(false)
                            onResult(true)
                        }
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (gestureGeneration.get() == gen) {
                            gestureInFlight.set(false)
                            onResult(false)
                        }
                    }
                },
                null,
            )
            if (!accepted && gestureGeneration.get() == gen) {
                gestureInFlight.set(false)
                onResult(false)
            }
        }.onFailure {
            if (gestureGeneration.get() == gen) {
                gestureInFlight.set(false)
                onResult(false)
            }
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

        private val IGNORED_TRANSIENT_PACKAGES: Set<String> = setOf(
            "com.android.systemui",
            "com.google.android.inputmethod.latin",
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
            _isChromeForeground.value = false
        }
    }
}
