package com.example.platform

import com.example.domain.AppError
import com.example.domain.CalibrationSummary
import com.example.domain.ControlMode
import com.example.domain.ControlSnapshot
import com.example.domain.DecisionPolicy
import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DiagnosticsMetrics
import com.example.domain.DinoAction
import com.example.domain.DinoDetector
import com.example.domain.EngineState
import com.example.domain.EngineStateMachine
import com.example.domain.ErrorCode
import com.example.domain.GameController
import com.example.domain.SessionOutcome
import com.example.domain.SessionRecord
import com.example.domain.SessionRepository
import com.example.domain.SessionSettings
import com.example.domain.SettingsRepository
import com.example.domain.TransitionResult
import com.example.vision.ChromeDinoVisionDetector
import com.example.vision.GrayscaleFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Single source of truth connecting the state machine, leased conflated vision mailbox,
 * safety-gated decision policy, Accessibility gesture dispatch, and local session storage.
 */
class DinoSessionCoordinator(
    private val detector: DinoDetector = ChromeDinoVisionDetector(),
    private val decisionPolicy: DecisionPolicy = DecisionPolicy(),
    private val sessionRepository: SessionRepository,
    private val settingsRepository: SettingsRepository,
    private val permissionProvider: ChromePermissionProvider,
    private val feedbackManager: FeedbackManager,
    private val controllerProvider: () -> GameController? = {
        DinoAccessibilityService.currentController()
    },
    private val isChromeForegroundProvider: () -> Boolean = {
        DinoAccessibilityService.isChromeForeground.value
    },
    private val isAccessibilityConnectedProvider: () -> Boolean = {
        DinoAccessibilityService.isConnected.value
    },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    var onReleaseCaptureRequested: (() -> Unit)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Mutex()
    private val stateMachine = EngineStateMachine(EngineState.IDLE)

    /**
     * Explicit single-slot conflated mailbox:
     * - Replaces any unread frame atomically.
     * - Immediately releases the replaced frame's buffer lease AND increments [droppedFrameCounter].
     * This guarantees accurate dropped-frame accounting (unlike blind Channel.CONFLATED.trySend()).
     */
    private val pendingFrame = AtomicReference<GrayscaleFrame?>(null)
    private val frameWakeup = Channel<Unit>(capacity = Channel.CONFLATED)

    private val acceptingFrames = AtomicBoolean(false)
    private val emergencyStopped = AtomicBoolean(false)
    private val activeProjectionState = AtomicBoolean(false)
    private val sessionGeneration = AtomicInteger(0)
    private val minValidFrameTimestampMs = AtomicLong(0L)
    private val droppedFrameCounter = AtomicInteger(0)
    private val consecutiveProcessingErrors = AtomicInteger(0)

    private var processingLatencySumMs = 0L
    private var processingLatencyCount = 0L
    private val recentErrors = ArrayDeque<String>()
    private var lastLowConfidenceWarningMs = 0L

    private val _snapshot = MutableStateFlow(ControlSnapshot())
    val snapshot: StateFlow<ControlSnapshot> = _snapshot.asStateFlow()

    val settings: StateFlow<SessionSettings> = settingsRepository.settings.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = SessionSettings(),
    )

    init {
        startFrameConsumer()
    }

    /** True only when MediaProjection capture is genuinely running (not merely checking permissions). */
    fun isCaptureActive(): Boolean = activeProjectionState.get()

    /**
     * Synchronous fast check used by DinoCaptureService BEFORE allocating or converting RGBA bytes.
     * Eliminates wasted CPU/RAM during Pause, Idle, Stopping, or Error states.
     */
    fun shouldAcceptFrames(): Boolean = acceptingFrames.get() && !emergencyStopped.get()

    /**
     * Non-blocking conflated enqueue: keeps only the newest valid frame, releases any displaced
     * unread frame immediately, and counts every drop accurately.
     */
    fun submitFrame(frame: GrayscaleFrame): Boolean {
        if (!shouldAcceptFrames() || frame.timestampMs < minValidFrameTimestampMs.get()) {
            droppedFrameCounter.incrementAndGet()
            frame.release()
            return false
        }
        val displaced = pendingFrame.getAndSet(frame)
        if (displaced != null) {
            droppedFrameCounter.incrementAndGet()
            displaced.release()
        }
        frameWakeup.trySend(Unit)
        return true
    }

    fun effectiveControlMode(currentSettings: SessionSettings = settings.value): ControlMode {
        val accessibilityLive = isAccessibilityConnectedProvider()
        return if (currentSettings.forceManualAssist || !accessibilityLive) {
            ControlMode.MANUAL_ASSIST
        } else {
            ControlMode.ASSISTED_GESTURE
        }
    }

    fun refreshControlMode() {
        val mode = effectiveControlMode()
        _snapshot.update { it.copy(controlMode = mode) }
    }

    fun beginSessionStartup() {
        emergencyStopped.set(false)
        acceptingFrames.set(false)
        consecutiveProcessingErrors.set(0)
        sessionGeneration.incrementAndGet()
        scope.launch {
            stateLock.withLock {
                val perm = permissionProvider.snapshot(activeProjectionState.get())
                if (!perm.chromeInstalled) {
                    setErrorLocked(AppError(ErrorCode.CHROME_UNAVAILABLE, clockMs(), "Chrome not installed"))
                    return@withLock
                }
                detector.reset()
                decisionPolicy.reset()
                droppedFrameCounter.set(0)
                processingLatencySumMs = 0L
                processingLatencyCount = 0L
                drainConflatedFrames()
                stateMachine.transitionTo(EngineState.CHECKING_PERMISSIONS)
                _snapshot.value = ControlSnapshot(
                    engineState = stateMachine.currentState,
                    controlMode = effectiveControlMode(),
                    lastEventMessage = "Checking permissions & readiness",
                    sessionStartedAtMs = clockMs(),
                    lastSessionStopped = false,
                    lastStopWasEmergency = false,
                    diagnostics = DiagnosticsMetrics(
                        captureActive = activeProjectionState.get(),
                        recentErrorCodes = recentErrors.toList(),
                    ),
                )
            }
        }
    }

    fun onProjectionStarted() {
        if (emergencyStopped.get()) return
        consecutiveProcessingErrors.set(0)
        minValidFrameTimestampMs.set(clockMs())
        scope.launch {
            var releaseRequested = false
            stateLock.withLock {
                if (emergencyStopped.get()) {
                    activeProjectionState.set(false)
                    releaseRequested = true
                    return@withLock
                }
                val mode = effectiveControlMode()
                val next = if (mode == ControlMode.ASSISTED_GESTURE && !isChromeForegroundProvider()) {
                    EngineState.WAITING_FOR_CHROME
                } else {
                    EngineState.CALIBRATING
                }
                if (stateMachine.currentState == EngineState.IDLE) {
                    stateMachine.transitionTo(EngineState.CHECKING_PERMISSIONS)
                }
                val transition = stateMachine.transitionTo(next)
                if (transition !is TransitionResult.Allowed) {
                    activeProjectionState.set(false)
                    acceptingFrames.set(false)
                    releaseRequested = true
                    val err = AppError(
                        ErrorCode.CAPTURE_INTERRUPTED,
                        clockMs(),
                        "Cannot start capture from state ${stateMachine.currentState.name}",
                    )
                    recordErrorCode(err.code.wireCode)
                    _snapshot.update {
                        it.copy(
                            activeError = err,
                            lastEventMessage = "Capture start rejected from ${stateMachine.currentState.name}",
                            diagnostics = it.diagnostics.copy(
                                captureActive = false,
                                recentErrorCodes = recentErrors.toList(),
                            ),
                        )
                    }
                    return@withLock
                }
                activeProjectionState.set(true)
                acceptingFrames.set(true)
                _snapshot.update {
                    it.copy(
                        engineState = stateMachine.currentState,
                        controlMode = mode,
                        activeError = null,
                        lastSessionStopped = false,
                        lastStopWasEmergency = false,
                        lastEventMessage = if (next == EngineState.WAITING_FOR_CHROME) {
                            "Switch to Chrome and open chrome://dino"
                        } else {
                            "Calibrating original Chrome Dino"
                        },
                        sessionStartedAtMs = it.sessionStartedAtMs ?: clockMs(),
                        diagnostics = it.diagnostics.copy(captureActive = true),
                    )
                }
            }
            if (releaseRequested) {
                runCatching { onReleaseCaptureRequested?.invoke() }
            }
        }
    }

    fun onProjectionDenied() {
        activeProjectionState.set(false)
        acceptingFrames.set(false)
        scope.launch {
            stateLock.withLock {
                drainConflatedFrames()
                if (stateMachine.currentState != EngineState.IDLE) {
                    stateMachine.emergencyStop()
                    stateMachine.transitionTo(EngineState.IDLE)
                }
                val err = AppError(ErrorCode.PERMISSION_DENIED, clockMs(), "MediaProjection declined")
                recordErrorCode(err.code.wireCode)
                _snapshot.update {
                    it.copy(
                        engineState = EngineState.IDLE,
                        activeError = err,
                        lastEventMessage = "Screen capture permission denied",
                        sessionStartedAtMs = null,
                        diagnostics = it.diagnostics.copy(
                            captureActive = false,
                            recentErrorCodes = recentErrors.toList(),
                        ),
                    )
                }
            }
        }
    }

    fun onProjectionRevoked() {
        stopSession(
            outcome = SessionOutcome.PERMISSION_REVOKED,
            error = AppError(ErrorCode.PERMISSION_REVOKED, clockMs(), "System revoked MediaProjection"),
            reasonMessage = "Screen capture revoked — stopped safely",
            isEmergency = false,
        )
    }

    fun onCaptureError(code: ErrorCode, note: String) {
        stopSession(
            outcome = SessionOutcome.ERROR,
            error = AppError(code, clockMs(), note),
            reasonMessage = "Stopped due to capture error",
            isEmergency = false,
        )
    }

    fun pauseSession(reason: String = "Paused by user") {
        // Flip acceptingFrames synchronously so DinoCaptureService immediately skips conversion.
        acceptingFrames.set(false)
        sessionGeneration.incrementAndGet()
        controllerProvider()?.cancelPendingGestures()
        scope.launch {
            stateLock.withLock {
                drainConflatedFrames()
                val res = stateMachine.transitionTo(EngineState.PAUSED)
                if (res is TransitionResult.Allowed) {
                    val s = settings.value
                    feedbackManager.signalWarning(s.soundEnabled, s.soundVolume, s.hapticsEnabled)
                    _snapshot.update {
                        it.copy(
                            engineState = EngineState.PAUSED,
                            lastEventMessage = reason,
                            manualCueAction = DinoAction.NONE,
                            diagnostics = it.diagnostics.copy(
                                droppedFrames = droppedFrameCounter.get(),
                                captureActive = activeProjectionState.get(),
                            ),
                        )
                    }
                }
            }
        }
    }

    fun resumeSession() {
        if (emergencyStopped.get()) return
        scope.launch {
            stateLock.withLock {
                if (emergencyStopped.get()) {
                    return@withLock
                }
                if (!activeProjectionState.get()) {
                    setErrorLocked(AppError(ErrorCode.CAPTURE_INTERRUPTED, clockMs(), "No active projection"))
                    return@withLock
                }
                drainConflatedFrames()
                detector.reset()
                decisionPolicy.reset()
                consecutiveProcessingErrors.set(0)
                minValidFrameTimestampMs.set(clockMs())
                sessionGeneration.incrementAndGet()
                val mode = effectiveControlMode()
                val next = if (mode == ControlMode.ASSISTED_GESTURE && !isChromeForegroundProvider()) {
                    EngineState.WAITING_FOR_CHROME
                } else {
                    EngineState.CALIBRATING
                }
                val res = stateMachine.transitionTo(next)
                if (res is TransitionResult.Allowed) {
                    acceptingFrames.set(true)
                    _snapshot.update {
                        it.copy(
                            engineState = stateMachine.currentState,
                            controlMode = mode,
                            activeError = null,
                            lastEventMessage = "Resumed — recalibrating frames",
                            manualCueAction = DinoAction.NONE,
                        )
                    }
                }
            }
        }
    }

    fun emergencyStop(reasonMessage: String = "Emergency Stop activated") {
        emergencyStopped.set(true)
        acceptingFrames.set(false)
        sessionGeneration.incrementAndGet()
        controllerProvider()?.cancelPendingGestures()
        stopSession(
            outcome = SessionOutcome.STOPPED_BY_USER,
            error = null,
            reasonMessage = reasonMessage,
            isEmergency = true,
        )
    }

    fun stopSession(
        outcome: SessionOutcome = SessionOutcome.STOPPED_BY_USER,
        error: AppError? = null,
        reasonMessage: String = "Session stopped safely",
        isEmergency: Boolean = false,
    ) {
        val wasCaptureActive = activeProjectionState.get()
        acceptingFrames.set(false)
        sessionGeneration.incrementAndGet()
        controllerProvider()?.cancelPendingGestures()
        scope.launch {
            var recordToSave: SessionRecord? = null
            var shouldReleaseCapture = false
            stateLock.withLock {
                val activeNow = activeProjectionState.get() || stateMachine.currentState != EngineState.IDLE
                if (!activeNow && error == null) {
                    emergencyStopped.set(false)
                    return@withLock
                }
                shouldReleaseCapture = activeProjectionState.getAndSet(false) || wasCaptureActive
                drainConflatedFrames()
                val currentSnap = _snapshot.value
                val startMs = currentSnap.sessionStartedAtMs
                val endMs = clockMs()
                if (error != null) recordErrorCode(error.code.wireCode)

                recordToSave = if (startMs != null && currentSnap.framesAnalyzed > 0) {
                    SessionRecord(
                        startedAtEpochMs = startMs,
                        endedAtEpochMs = endMs,
                        durationMs = (endMs - startMs).coerceAtLeast(0L),
                        outcome = outcome,
                        controlMode = currentSnap.controlMode,
                        verifiedScore = null,
                        averageConfidence = if (currentSnap.confidenceSamples > 0) {
                            (currentSnap.confidenceSum / currentSnap.confidenceSamples).coerceIn(0f, 1f)
                        } else {
                            0f
                        },
                        framesAnalyzed = currentSnap.framesAnalyzed,
                        gesturesSent = currentSnap.gesturesSent,
                        errorCode = error?.code?.wireCode,
                    )
                } else {
                    null
                }

                stateMachine.emergencyStop()
                detector.reset()
                decisionPolicy.reset()
                consecutiveProcessingErrors.set(0)
                stateMachine.transitionTo(if (error != null) EngineState.ERROR else EngineState.IDLE)
                val s = settings.value
                feedbackManager.signalStop(s.soundEnabled, s.soundVolume, s.hapticsEnabled)

                _snapshot.value = ControlSnapshot(
                    engineState = stateMachine.currentState,
                    controlMode = effectiveControlMode(),
                    lastDetection = null,
                    calibration = CalibrationSummary(),
                    lastEventMessage = reasonMessage,
                    activeError = error,
                    sessionStartedAtMs = null,
                    lastSessionStopped = error == null,
                    lastStopWasEmergency = error == null && isEmergency,
                    diagnostics = DiagnosticsMetrics(
                        droppedFrames = droppedFrameCounter.get(),
                        captureActive = false,
                        recentErrorCodes = recentErrors.toList(),
                    ),
                )
                if (error == null) {
                    emergencyStopped.set(false)
                }
            }
            if (shouldReleaseCapture) {
                runCatching { onReleaseCaptureRequested?.invoke() }
            }
            if (recordToSave != null) {
                val saveResult = sessionRepository.recordSession(recordToSave)
                if (saveResult.isFailure) {
                    stateLock.withLock {
                        recordErrorCode(ErrorCode.STORAGE_UNAVAILABLE.wireCode)
                        _snapshot.update {
                            it.copy(
                                diagnostics = it.diagnostics.copy(
                                    recentErrorCodes = recentErrors.toList(),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    fun dismissError() {
        emergencyStopped.set(false)
        consecutiveProcessingErrors.set(0)
        scope.launch {
            stateLock.withLock {
                if (stateMachine.currentState == EngineState.ERROR) {
                    stateMachine.transitionTo(EngineState.IDLE)
                }
                _snapshot.update {
                    it.copy(
                        engineState = stateMachine.currentState,
                        activeError = null,
                        lastEventMessage = "Ready",
                    )
                }
            }
        }
    }

    private fun startFrameConsumer() {
        scope.launch {
            for (@Suppress("UNUSED_VARIABLE") signal in frameWakeup) {
                val frame = pendingFrame.getAndSet(null) ?: continue
                try {
                    processLatestFrame(frame)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    handleProcessingException(t)
                } finally {
                    frame.release()
                }
            }
        }
    }

    private suspend fun handleProcessingException(t: Throwable) {
        val count = consecutiveProcessingErrors.incrementAndGet()
        val errNote = AppError.sanitizeDiagnosticNote(
            "Frame processing error (${t.javaClass.simpleName}) #$count",
        )
        stateLock.withLock {
            recordErrorCode(ErrorCode.INTERNAL_ERROR.wireCode)
            if (count >= MAX_CONSECUTIVE_PROCESSING_ERRORS) {
                acceptingFrames.set(false)
                controllerProvider()?.cancelPendingGestures()
                if (stateMachine.canTransition(EngineState.PAUSED)) {
                    stateMachine.transitionTo(EngineState.PAUSED)
                }
                val s = settings.value
                feedbackManager.signalWarning(s.soundEnabled, s.soundVolume, s.hapticsEnabled)
                _snapshot.update {
                    it.copy(
                        engineState = stateMachine.currentState,
                        activeError = AppError(ErrorCode.INTERNAL_ERROR, clockMs(), errNote),
                        lastEventMessage = "Paused safely after repeated detector errors",
                        manualCueAction = DinoAction.NONE,
                        diagnostics = it.diagnostics.copy(
                            droppedFrames = droppedFrameCounter.get(),
                            captureActive = activeProjectionState.get(),
                            recentErrorCodes = recentErrors.toList(),
                        ),
                    )
                }
            } else {
                _snapshot.update {
                    it.copy(
                        lastEventMessage = "Skipped frame after transient detector error",
                        diagnostics = it.diagnostics.copy(
                            droppedFrames = droppedFrameCounter.get(),
                            recentErrorCodes = recentErrors.toList(),
                        ),
                    )
                }
            }
        }
    }

    private suspend fun processLatestFrame(frame: GrayscaleFrame) {
        val capturedGen = sessionGeneration.get()
        if (!shouldAcceptFrames() || frame.timestampMs < minValidFrameTimestampMs.get()) {
            droppedFrameCounter.incrementAndGet()
            return
        }

        stateLock.withLock {
            if (capturedGen != sessionGeneration.get() || emergencyStopped.get() || !acceptingFrames.get()) {
                return@withLock
            }
            val state = stateMachine.currentState
            if (state == EngineState.IDLE ||
                state == EngineState.PAUSED ||
                state == EngineState.STOPPING ||
                state == EngineState.ERROR
            ) {
                return@withLock
            }

            val currentSettings = settings.value
            val mode = effectiveControlMode(currentSettings)
            val chromeForeground = if (mode == ControlMode.ASSISTED_GESTURE) {
                isChromeForegroundProvider()
            } else {
                true
            }

            if (mode == ControlMode.ASSISTED_GESTURE && !chromeForeground) {
                controllerProvider()?.cancelPendingGestures()
                if (stateMachine.canTransition(EngineState.WAITING_FOR_CHROME)) {
                    stateMachine.transitionTo(EngineState.WAITING_FOR_CHROME)
                }
                _snapshot.update {
                    it.copy(
                        engineState = stateMachine.currentState,
                        controlMode = mode,
                        lastEventMessage = "Waiting for Chrome foreground",
                        manualCueAction = DinoAction.NONE,
                    )
                }
                return@withLock
            }

            val startProcMs = clockMs()
            val detection: DetectionResult = detector.analyze(frame)
            consecutiveProcessingErrors.set(0)
            val procDurationMs = (clockMs() - startProcMs).coerceAtLeast(0L)
            processingLatencySumMs += procDurationMs
            processingLatencyCount++
            val avgProcMs = processingLatencySumMs / processingLatencyCount

            val now = clockMs()
            val threshold = currentSettings.confidenceThreshold()
            val calibration = CalibrationSummary(
                gameVisible = detection.gameDetected,
                dinoDetected = detection.dinosaurDetected,
                groundLineDetected = detection.groundLineYNormalized != null,
                supportedLayout = detection.statusTag != DetectionStatusTag.UNSUPPORTED_LAYOUT,
                confidenceSufficient = detection.confidence >= threshold,
            )

            when (detection.statusTag) {
                DetectionStatusTag.GAME_ACTIVE -> {
                    if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                        stateMachine.transitionTo(EngineState.CALIBRATING)
                    }
                    // Strict calibration gate: NEVER enter READY or RUNNING unless ALL calibration checks pass.
                    if (calibration.isReady) {
                        if (stateMachine.currentState == EngineState.CALIBRATING) {
                            stateMachine.transitionTo(EngineState.READY)
                        }
                        if (stateMachine.currentState == EngineState.READY ||
                            stateMachine.currentState == EngineState.GAME_OVER
                        ) {
                            stateMachine.transitionTo(EngineState.RUNNING)
                        }
                    }
                }
                DetectionStatusTag.GAME_OVER -> {
                    // Fire warning sound/haptics strictly ONCE per genuine transition into GAME_OVER.
                    if (stateMachine.currentState != EngineState.GAME_OVER &&
                        stateMachine.canTransition(EngineState.GAME_OVER)
                    ) {
                        stateMachine.transitionTo(EngineState.GAME_OVER)
                        feedbackManager.signalWarning(
                            currentSettings.soundEnabled,
                            currentSettings.soundVolume,
                            currentSettings.hapticsEnabled,
                        )
                    }
                }
                DetectionStatusTag.GAME_CANDIDATE -> {
                    if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                        stateMachine.transitionTo(EngineState.CALIBRATING)
                    }
                }
                DetectionStatusTag.UNSUPPORTED_LAYOUT -> {
                    acceptingFrames.set(false)
                    controllerProvider()?.cancelPendingGestures()
                    stateMachine.transitionTo(EngineState.PAUSED)
                    val err = AppError(ErrorCode.CALIBRATION_FAILED, now, detection.diagnosticReason)
                    recordErrorCode(err.code.wireCode)
                    _snapshot.update {
                        it.copy(
                            engineState = EngineState.PAUSED,
                            calibration = calibration,
                            activeError = err,
                            lastDetection = detection,
                            lastEventMessage = detection.diagnosticReason,
                        )
                    }
                    return@withLock
                }
                DetectionStatusTag.REJECTED_SCREEN, DetectionStatusTag.UNKNOWN, DetectionStatusTag.STALE_FRAME -> {
                    if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                        stateMachine.transitionTo(EngineState.CALIBRATING)
                    }
                }
            }

            val decision = decisionPolicy.evaluate(
                engineState = stateMachine.currentState,
                controlMode = mode,
                settings = currentSettings,
                chromeInForeground = chromeForeground,
                detection = detection,
                nowMs = now,
                emergencyStopped = emergencyStopped.get(),
            )

            if (decision.shouldPauseLowConfidence && stateMachine.currentState == EngineState.RUNNING) {
                acceptingFrames.set(false)
                controllerProvider()?.cancelPendingGestures()
                if (now - lastLowConfidenceWarningMs > 1800L) {
                    lastLowConfidenceWarningMs = now
                    feedbackManager.signalWarning(
                        currentSettings.soundEnabled,
                        currentSettings.soundVolume,
                        currentSettings.hapticsEnabled,
                    )
                }
                stateMachine.transitionTo(EngineState.PAUSED)
            } else if (
                decision.action != DinoAction.NONE &&
                mode == ControlMode.ASSISTED_GESTURE &&
                !emergencyStopped.get() &&
                capturedGen == sessionGeneration.get()
            ) {
                val controller = controllerProvider()
                if (controller == null || !controller.isReadyForGestures()) {
                    acceptingFrames.set(false)
                    stateMachine.transitionTo(EngineState.PAUSED)
                    val err = AppError(ErrorCode.SERVICE_DISCONNECTED, now, "Accessibility unavailable")
                    recordErrorCode(err.code.wireCode)
                    _snapshot.update {
                        it.copy(
                            engineState = EngineState.PAUSED,
                            activeError = err,
                            lastEventMessage = "Accessibility disconnected — paused safely",
                        )
                    }
                    return@withLock
                }
                val onGestureResult: (Boolean) -> Unit = { succeeded ->
                    if (succeeded && capturedGen == sessionGeneration.get() && !emergencyStopped.get()) {
                        _snapshot.update { prev ->
                            prev.copy(
                                gesturesSent = prev.gesturesSent + 1,
                                lastActionTimestampMs = now,
                            )
                        }
                    }
                }
                when (decision.action) {
                    DinoAction.JUMP -> controller.performJump(
                        normalizedX = decision.targetXNorm,
                        normalizedY = decision.targetYNorm,
                        onResult = onGestureResult,
                    )
                    DinoAction.DUCK -> controller.performDuck(
                        normalizedX = decision.targetXNorm,
                        normalizedStartY = (decision.targetYNorm - 0.08f).coerceIn(0.28f, 0.70f),
                        normalizedEndY = (decision.targetYNorm + 0.16f).coerceIn(0.45f, 0.85f),
                        onResult = onGestureResult,
                    )
                    DinoAction.RESTART_TAP -> controller.performRestartTap(
                        normalizedX = decision.targetXNorm,
                        normalizedY = decision.targetYNorm,
                        onResult = onGestureResult,
                    )
                    DinoAction.NONE -> Unit
                }
            }

            _snapshot.update { prev ->
                val confValid = detection.confidence in 0f..1f
                prev.copy(
                    engineState = stateMachine.currentState,
                    controlMode = mode,
                    lastDetection = detection,
                    calibration = calibration,
                    lastEventMessage = decision.reason,
                    framesAnalyzed = prev.framesAnalyzed + 1,
                    lastAction = if (decision.action != DinoAction.NONE) decision.action else prev.lastAction,
                    confidenceSum = if (confValid) prev.confidenceSum + detection.confidence else prev.confidenceSum,
                    confidenceSamples = if (confValid) prev.confidenceSamples + 1 else prev.confidenceSamples,
                    manualCueAction = if (mode == ControlMode.MANUAL_ASSIST) decision.action else DinoAction.NONE,
                    diagnostics = DiagnosticsMetrics(
                        lastProcessingMs = procDurationMs,
                        averageProcessingMs = avgProcMs,
                        droppedFrames = droppedFrameCounter.get(),
                        captureActive = activeProjectionState.get(),
                        recentErrorCodes = recentErrors.toList(),
                    ),
                )
            }
        }
    }

    private fun drainConflatedFrames() {
        pendingFrame.getAndSet(null)?.release()
        while (frameWakeup.tryReceive().isSuccess) {
            // discard stale wakeups
        }
    }

    private fun recordErrorCode(code: String) {
        recentErrors.addFirst(code)
        while (recentErrors.size > 5) recentErrors.removeLast()
    }

    private fun setErrorLocked(error: AppError) {
        recordErrorCode(error.code.wireCode)
        stateMachine.transitionTo(EngineState.ERROR)
        _snapshot.update {
            it.copy(
                engineState = EngineState.ERROR,
                activeError = error,
                lastEventMessage = error.code.wireCode,
                diagnostics = it.diagnostics.copy(recentErrorCodes = recentErrors.toList()),
            )
        }
    }

    companion object {
        const val MAX_CONSECUTIVE_PROCESSING_ERRORS = 3
    }
}
