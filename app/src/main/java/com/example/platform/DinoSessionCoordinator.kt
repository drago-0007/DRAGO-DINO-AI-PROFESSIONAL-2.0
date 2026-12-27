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

/**
 * Single source of truth connecting the state machine, conflated vision pipeline,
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
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Mutex()
    private val stateMachine = EngineStateMachine(EngineState.IDLE)

    private val frameChannel = Channel<GrayscaleFrame>(capacity = Channel.CONFLATED)
    private val acceptingFrames = AtomicBoolean(false)
    private val emergencyStopped = AtomicBoolean(false)
    private val sessionGeneration = AtomicInteger(0)
    private val minValidFrameTimestampMs = AtomicLong(0L)
    private val droppedFrameCounter = AtomicInteger(0)

    private var processingLatencySumMs = 0L
    private var processingLatencyCount = 0L
    private val recentErrors = ArrayDeque<String>()
    private var activeProjectionState = false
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

    /**
     * Synchronous fast check used by DinoCaptureService BEFORE allocating or converting RGBA bytes.
     * Eliminates wasted CPU/RAM during Pause, Idle, Stopping, or Error states.
     */
    fun shouldAcceptFrames(): Boolean = acceptingFrames.get() && !emergencyStopped.get()

    /**
     * Non-blocking conflated enqueue: keeps only the newest valid frame and counts drops honestly.
     */
    fun submitFrame(frame: GrayscaleFrame): Boolean {
        if (!shouldAcceptFrames()) {
            droppedFrameCounter.incrementAndGet()
            return false
        }
        if (frame.timestampMs < minValidFrameTimestampMs.get()) {
            droppedFrameCounter.incrementAndGet()
            return false
        }
        val result = frameChannel.trySend(frame)
        if (!result.isSuccess) {
            droppedFrameCounter.incrementAndGet()
        }
        return result.isSuccess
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
        sessionGeneration.incrementAndGet()
        scope.launch {
            stateLock.withLock {
                val perm = permissionProvider.snapshot(activeProjectionState)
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
                    diagnostics = DiagnosticsMetrics(recentErrorCodes = recentErrors.toList()),
                )
            }
        }
    }

    fun onProjectionStarted() {
        if (emergencyStopped.get()) return
        activeProjectionState = true
        minValidFrameTimestampMs.set(clockMs())
        scope.launch {
            stateLock.withLock {
                if (emergencyStopped.get()) return@withLock
                val mode = effectiveControlMode()
                val next = if (mode == ControlMode.ASSISTED_GESTURE && !isChromeForegroundProvider()) {
                    EngineState.WAITING_FOR_CHROME
                } else {
                    EngineState.CALIBRATING
                }
                if (stateMachine.currentState == EngineState.IDLE) {
                    stateMachine.transitionTo(EngineState.CHECKING_PERMISSIONS)
                }
                stateMachine.transitionTo(next)
                acceptingFrames.set(true)
                _snapshot.update {
                    it.copy(
                        engineState = stateMachine.currentState,
                        controlMode = mode,
                        activeError = null,
                        lastSessionStopped = false,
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
        }
    }

    fun onProjectionDenied() {
        activeProjectionState = false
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
        )
    }

    fun onCaptureError(code: ErrorCode, note: String) {
        stopSession(
            outcome = SessionOutcome.ERROR,
            error = AppError(code, clockMs(), note),
            reasonMessage = "Stopped due to capture error",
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
                if (!activeProjectionState) {
                    setErrorLocked(AppError(ErrorCode.CAPTURE_INTERRUPTED, clockMs(), "No active projection"))
                    return@withLock
                }
                drainConflatedFrames()
                detector.reset()
                decisionPolicy.reset()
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
        )
    }

    fun stopSession(
        outcome: SessionOutcome = SessionOutcome.STOPPED_BY_USER,
        error: AppError? = null,
        reasonMessage: String = "Session stopped safely",
    ) {
        val wasActive = activeProjectionState || acceptingFrames.get() || _snapshot.value.isSessionActive
        acceptingFrames.set(false)
        activeProjectionState = false
        sessionGeneration.incrementAndGet()
        controllerProvider()?.cancelPendingGestures()
        scope.launch {
            var recordToSave: SessionRecord? = null
            stateLock.withLock {
                if (!wasActive && stateMachine.currentState == EngineState.IDLE && error == null) {
                    emergencyStopped.set(false)
                    return@withLock
                }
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
            if (recordToSave != null) {
                sessionRepository.recordSession(recordToSave)
            }
        }
    }

    fun dismissError() {
        emergencyStopped.set(false)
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
            for (frame in frameChannel) {
                processLatestFrame(frame)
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
                    if (stateMachine.currentState == EngineState.CALIBRATING && calibration.isReady) {
                        stateMachine.transitionTo(EngineState.READY)
                    }
                    if (stateMachine.currentState in setOf(
                            EngineState.CALIBRATING,
                            EngineState.READY,
                            EngineState.GAME_OVER,
                        )
                    ) {
                        stateMachine.transitionTo(EngineState.RUNNING)
                    }
                }
                DetectionStatusTag.GAME_OVER -> {
                    if (stateMachine.canTransition(EngineState.GAME_OVER)) {
                        stateMachine.transitionTo(EngineState.GAME_OVER)
                        feedbackManager.signalWarning(currentSettings.soundEnabled, currentSettings.soundVolume, currentSettings.hapticsEnabled)
                    }
                }
                DetectionStatusTag.GAME_CANDIDATE -> {
                    if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                        stateMachine.transitionTo(EngineState.CALIBRATING)
                    }
                }
                DetectionStatusTag.UNSUPPORTED_LAYOUT -> {
                    stateMachine.transitionTo(EngineState.PAUSED)
                    acceptingFrames.set(false)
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
                if (now - lastLowConfidenceWarningMs > 1800L) {
                    lastLowConfidenceWarningMs = now
                    feedbackManager.signalWarning(currentSettings.soundEnabled, currentSettings.soundVolume, currentSettings.hapticsEnabled)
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
                        captureActive = activeProjectionState,
                        recentErrorCodes = recentErrors.toList(),
                    ),
                )
            }
        }
    }

    private fun drainConflatedFrames() {
        while (frameChannel.tryReceive().isSuccess) {
            // discard stale frames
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
}
