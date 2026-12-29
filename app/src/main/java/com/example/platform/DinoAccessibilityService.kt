package com.example.platform

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.res.Configuration
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import com.example.core.AppHost
import com.example.core.GameController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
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
    private var serviceScope: CoroutineScope? = null
    private var overlayObserverJob: Job? = null
    private var floatingController: FloatingShortcutController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isInterrupted.value = false
        _lastDisconnectReason.value = null
        _isConnected.value = true
        attachOverlayObserver()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // Android may resume delivering events after onInterrupt() without re-calling onServiceConnected().
        if (_isInterrupted.value) {
            _isInterrupted.value = false
            _lastDisconnectReason.value = null
        }
        // Ignore transient system UI overlays (volume/status bar pull) and active/OEM IME keyboards
        if (isTransientOverlayOrIme(pkg)) return
        _activePackageName.value = pkg
        _isChromeForeground.value = pkg in CHROME_PACKAGES
    }

    private fun isTransientOverlayOrIme(pkg: String): Boolean {
        if (pkg in IGNORED_TRANSIENT_PACKAGES) return true
        return runCatching {
            val imm = getSystemService(InputMethodManager::class.java) ?: return false
            imm.enabledInputMethodList.any { it.packageName == pkg }
        }.getOrDefault(false)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        floatingController?.onConfigurationChanged()
    }

    override fun onInterrupt() {
        cancelPendingGestures()
        _isInterrupted.value = true
        _lastDisconnectReason.value = "System interrupted AccessibilityService"
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        clearState(reason = "Service unbound by Android")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearState(reason = "Service destroyed")
        super.onDestroy()
    }

    private fun attachOverlayObserver() {
        val host = application as? AppHost ?: return
        overlayObserverJob?.cancel()
        serviceScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        serviceScope = scope
        val controller = FloatingShortcutController(
            context = this,
            coordinator = host.sessionController,
            chromeLauncher = host.chromeLauncher,
            mainActivityClassName = host.mainActivityClassName,
            onAttachStateChanged = { attached, errorReason ->
                _overlayAttached.value = attached
                _overlayError.value = errorReason
            },
        )
        floatingController = controller

        overlayObserverJob = scope.launch {
            combine(
                host.sessionController.settings,
                host.sessionController.snapshot,
                _isChromeForeground,
            ) { settings, snapshot, chromeForeground ->
                Triple(settings.floatingShortcutsEnabled, snapshot, chromeForeground)
            }.collect { (enabled, snapshot, chromeForeground) ->
                if (enabled && _isConnected.value) {
                    if (!controller.isAttached) {
                        controller.attach()
                    }
                    controller.updateState(snapshot, chromeForeground)
                } else {
                    controller.detach()
                }
            }
        }
    }

    private fun clearState(reason: String? = null) {
        cancelPendingGestures()
        overlayObserverJob?.cancel()
        overlayObserverJob = null
        serviceScope?.cancel()
        serviceScope = null
        floatingController?.detach()
        floatingController = null
        _isConnected.value = false
        _isInterrupted.value = false
        _isChromeForeground.value = false
        _activePackageName.value = null
        _overlayAttached.value = false
        _overlayError.value = null
        if (reason != null && _lastDisconnectReason.value == null) {
            _lastDisconnectReason.value = reason
        }
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
    }

    override fun isReadyForGestures(): Boolean =
        _isConnected.value && !_isInterrupted.value && _isChromeForeground.value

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
        if (!_isConnected.value || _isInterrupted.value || !_isChromeForeground.value) return false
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
            "com.touchtype.swiftkey",
            "com.samsung.android.honeyboard",
            "com.transsion.keyboard",
            "com.emoji.keyboard.touchpal",
            "com.kikao.emoji.keyboard",
        )

        @Volatile
        private var instanceRef: WeakReference<DinoAccessibilityService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _isInterrupted = MutableStateFlow(false)
        val isInterrupted: StateFlow<Boolean> = _isInterrupted.asStateFlow()

        private val _isChromeForeground = MutableStateFlow(false)
        val isChromeForeground: StateFlow<Boolean> = _isChromeForeground.asStateFlow()

        private val _activePackageName = MutableStateFlow<String?>(null)
        val activePackageName: StateFlow<String?> = _activePackageName.asStateFlow()

        private val _lastDisconnectReason = MutableStateFlow<String?>(null)
        val lastDisconnectReason: StateFlow<String?> = _lastDisconnectReason.asStateFlow()

        private val _overlayAttached = MutableStateFlow(false)
        val overlayAttached: StateFlow<Boolean> = _overlayAttached.asStateFlow()

        private val _overlayError = MutableStateFlow<String?>(null)
        val overlayError: StateFlow<String?> = _overlayError.asStateFlow()

        fun currentController(): GameController? = instanceRef?.get()

        fun markAppEnteredForeground() {
            _isChromeForeground.value = false
        }
    }
}
