package com.example.platform

import com.example.domain.AppError
import com.example.domain.ControlMode
import com.example.domain.ControlSnapshot
import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DecisionPolicy
import com.example.domain.DinoAction
import com.example.domain.DinoDetector
import com.example.domain.EngineState
import com.example.domain.EngineStateMachine
import com.example.domain.ErrorCode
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single source of truth connecting the finite state machine, computer-vision detector,
 * decision safety gate, Accessibility gesture dispatch, and local session storage.
 */
class DinoSessionCoordinator(
    private val detector: DinoDetector = ChromeDinoVisionDetector(),
    private val decisionPolicy: DecisionPolicy = DecisionPolicy(),
    private val sessionRepository: SessionRepository,
    private val settingsRepository: SettingsRepository,
    private val permissionProvider: ChromePermissionProvider,
    private val feedbackManager: FeedbackManager,
    private val controllerProvider: () -> com.example.domain.GameController? = {
        DinoAccessibilityService.currentController()
    },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Mutex()
    private val stateMachine = EngineStateMachine(EngineState.IDLE)

    private val _snapshot = MutableStateFlow(ControlSnapshot())
    val snapshot: StateFlow<ControlSnapshot> = _snapshot.asStateFlow()

    val settings: StateFlow<SessionSettings> = settingsRepository.settings.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = SessionSettings(),
    )

    private var activeProjectionState = false
    private var lastLowConfidenceWarningMs = 0L

    fun effectiveControlMode(currentSettings: SessionSettings = settings.value): ControlMode {
        val perm = permissionProvider.snapshot(activeProjectionState)
        return if (currentSettings.forceManualAssist || !perm.accessibilityEnabled) {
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
        scope.launch {
            stateLock.withLock {
                val perm = permissionProvider.snapshot(activeProjectionState)
                if (!perm.chromeInstalled) {
                    setErrorLocked(
                        AppError(ErrorCode.CHROME_UNAVAILABLE, clockMs(), "Chrome package not installed"),
                    )
                    return@withLock
                }
                detector.reset()
                decisionPolicy.reset()
                stateMachine.transitionTo(EngineState.CHECKING_PERMISSIONS)
                val mode = effectiveControlMode()
                _snapshot.value = ControlSnapshot(
                    engineState = stateMachine.currentState,
                    controlMode = mode,
                    lastEventMessage = "Checking system prerequisites",
                    sessionStartedAtMs = clockMs(),
                )
            }
        }
    }

    fun onProjectionStarted() {
        activeProjectionState = true
        scope.launch {
            stateLock.withLock {
                val mode = effectiveControlMode()
                val next = if (mode == ControlMode.ASSISTED_GESTURE && !DinoAccessibilityService.isChromeForeground.value) {
                    EngineState.WAITING_FOR_CHROME
                } else {
                    EngineState.CALIBRATING
                }
                if (stateMachine.currentState == EngineState.IDLE) {
                    stateMachine.transitionTo(EngineState.CHECKING_PERMISSIONS)
                }
                stateMachine.transitionTo(next)
                _snapshot.update {
                    it.copy(
                        engineState = stateMachine.currentState,
                        controlMode = mode,
                        activeError = null,
                        lastEventMessage = if (next == EngineState.WAITING_FOR_CHROME) {
                            "Switch to Chrome and open chrome://dino"
                        } else {
                            "Capture active — calibrating Dino horizon"
                        },
                        sessionStartedAtMs = it.sessionStartedAtMs ?: clockMs(),
                    )
                }
            }
        }
    }

    fun onProjectionDenied() {
        activeProjectionState = false
        scope.launch {
            stateLock.withLock {
                if (stateMachine.currentState != EngineState.IDLE) {
                    stateMachine.emergencyStop()
                    stateMachine.transitionTo(EngineState.IDLE)
                }
                _snapshot.update {
                    it.copy(
                        engineState = EngineState.IDLE,
                        activeError = AppError(ErrorCode.PERMISSION_DENIED, clockMs(), "MediaProjection declined"),
                        lastEventMessage = "Screen capture permission denied",
                        sessionStartedAtMs = null,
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
            reasonMessage = "Session stopped due to capture error",
        )
    }

    fun pauseSession(reason: String = "Paused by user") {
        scope.launch {
            stateLock.withLock {
                controllerProvider()?.cancelPendingGestures()
                val res = stateMachine.transitionTo(EngineState.PAUSED)
                if (res is TransitionResult.Allowed) {
                    feedbackManager.signalWarning(settings.value.soundEnabled, settings.value.hapticsEnabled)
                    _snapshot.update {
                        it.copy(
                            engineState = EngineState.PAUSED,
                            lastEventMessage = reason,
                            manualJumpHintActive = false,
                        )
                    }
                }
            }
        }
    }

    fun resumeSession() {
        scope.launch {
            stateLock.withLock {
                if (!activeProjectionState) {
                    setErrorLocked(AppError(ErrorCode.CAPTURE_INTERRUPTED, clockMs(), "No active projection"))
                    return@withLock
                }
                detector.reset()
                decisionPolicy.reset()
                val mode = effectiveControlMode()
                val next = if (mode == ControlMode.ASSISTED_GESTURE && !DinoAccessibilityService.isChromeForeground.value) {
                    EngineState.WAITING_FOR_CHROME
                } else {
                    EngineState.CALIBRATING
                }
                val res = stateMachine.transitionTo(next)
                if (res is TransitionResult.Allowed) {
                    _snapshot.update {
                        it.copy(
                            engineState = stateMachine.currentState,
                            controlMode = mode,
                            activeError = null,
                            lastEventMessage = "Resumed — recalibrating frames",
                        )
                    }
                }
            }
        }
    }

    fun stopSession(
        outcome: SessionOutcome = SessionOutcome.STOPPED_BY_USER,
        error: AppError? = null,
        reasonMessage: String = "Session stopped safely",
    ) {
        activeProjectionState = false
        scope.launch {
            val recordToSave: SessionRecord?
            stateLock.withLock {
                controllerProvider()?.cancelPendingGestures()
                val currentSnap = _snapshot.value
                val startMs = currentSnap.sessionStartedAtMs
                val endMs = clockMs()
                recordToSave = if (startMs != null && currentSnap.framesAnalyzed > 0) {
                    SessionRecord(
                        startedAtEpochMs = startMs,
                        endedAtEpochMs = endMs,
                        durationMs = (endMs - startMs).coerceAtLeast(0L),
                        outcome = outcome,
                        controlMode = currentSnap.controlMode,
                        // Score OCR is intentionally unverified until template-matched on real device frames.
                        verifiedScore = null,
                        averageConfidence = if (currentSnap.confidenceSamples > 0) {
                            (currentSnap.confidenceSum / currentSnap.confidenceSamples).coerceIn(0f, 1f)
                        } else {
                            0f
                        },
                        framesAnalyzed = currentSnap.framesAnalyzed,
                        gesturesSent = currentSnap.gesturesSent,
                    )
                } else {
                    null
                }

                stateMachine.emergencyStop()
                detector.reset()
                decisionPolicy.reset()
                stateMachine.transitionTo(if (error != null) EngineState.ERROR else EngineState.IDLE)
                feedbackManager.signalStop(settings.value.soundEnabled, settings.value.hapticsEnabled)

                _snapshot.value = ControlSnapshot(
                    engineState = stateMachine.currentState,
                    controlMode = effectiveControlMode(),
                    lastDetection = null,
                    lastEventMessage = reasonMessage,
                    activeError = error,
                    sessionStartedAtMs = null,
                )
            }
            if (recordToSave != null) {
                sessionRepository.recordSession(recordToSave)
            }
        }
    }

    fun dismissError() {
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

    fun onFrameCaptured(frame: GrayscaleFrame) {
        scope.launch {
            stateLock.withLock {
                val state = stateMachine.currentState
                if (state == EngineState.IDLE || state == EngineState.PAUSED || state == EngineState.STOPPING || state == EngineState.ERROR) {
                    return@withLock
                }

                val currentSettings = settings.value
                val mode = effectiveControlMode(currentSettings)
                val chromeForeground = if (mode == ControlMode.ASSISTED_GESTURE) {
                    DinoAccessibilityService.isChromeForeground.value
                } else {
                    // In Manual-Assist mode Accessibility may be off; rely directly on visual game rejection.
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
                            lastEventMessage = "Waiting for Chrome to return to foreground",
                        )
                    }
                    return@withLock
                }

                val detection: DetectionResult = detector.analyze(frame)
                val now = clockMs()

                // Update state transitions based on real detector output.
                when (detection.statusTag) {
                    DetectionStatusTag.GAME_ACTIVE -> {
                        if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME ||
                            stateMachine.currentState == EngineState.CALIBRATING ||
                            stateMachine.currentState == EngineState.READY ||
                            stateMachine.currentState == EngineState.GAME_OVER
                        ) {
                            stateMachine.transitionTo(EngineState.RUNNING)
                        }
                    }
                    DetectionStatusTag.GAME_OVER -> {
                        if (stateMachine.canTransition(EngineState.GAME_OVER)) {
                            stateMachine.transitionTo(EngineState.GAME_OVER)
                            feedbackManager.signalWarning(currentSettings.soundEnabled, currentSettings.hapticsEnabled)
                        }
                    }
                    DetectionStatusTag.GAME_CANDIDATE -> {
                        if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                            stateMachine.transitionTo(EngineState.CALIBRATING)
                        }
                    }
                    DetectionStatusTag.REJECTED_SCREEN, DetectionStatusTag.UNKNOWN, DetectionStatusTag.STALE_FRAME -> {
                        if (stateMachine.currentState == EngineState.RUNNING &&
                            detection.confidence < currentSettings.confidenceThreshold()
                        ) {
                            // Let DecisionPolicy confirm sustained low confidence before pausing.
                        } else if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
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
                )

                var gestureDispatched = false
                if (decision.shouldPauseLowConfidence && stateMachine.currentState == EngineState.RUNNING) {
                    if (now - lastLowConfidenceWarningMs > 1800L) {
                        lastLowConfidenceWarningMs = now
                        feedbackManager.signalWarning(currentSettings.soundEnabled, currentSettings.hapticsEnabled)
                    }
                    stateMachine.transitionTo(EngineState.PAUSED)
                } else if (decision.action != DinoAction.NONE && mode == ControlMode.ASSISTED_GESTURE) {
                    val controller = controllerProvider()
                    if (controller == null || !controller.isReadyForGestures()) {
                        stateMachine.transitionTo(EngineState.PAUSED)
                        _snapshot.update {
                            it.copy(
                                engineState = EngineState.PAUSED,
                                activeError = AppError(
                                    ErrorCode.SERVICE_DISCONNECTED,
                                    now,
                                    "Accessibility service unavailable",
                                ),
                                lastEventMessage = "Accessibility disconnected — paused safely",
                            )
                        }
                        return@withLock
                    }
                    when (decision.action) {
                        DinoAction.JUMP -> controller.performJump()
                        DinoAction.DUCK -> controller.performDuck()
                        DinoAction.RESTART_TAP -> controller.performRestartTap()
                        DinoAction.NONE -> Unit
                    }
                    gestureDispatched = true
                }

                _snapshot.update { prev ->
                    val nextFrames = prev.framesAnalyzed + 1
                    val nextGestures = prev.gesturesSent + if (gestureDispatched) 1 else 0
                    val nextAction = if (decision.action != DinoAction.NONE) decision.action else prev.lastAction
                    val nextActionTs = if (gestureDispatched) now else prev.lastActionTimestampMs
                    val confValid = detection.confidence in 0f..1f
                    prev.copy(
                        engineState = stateMachine.currentState,
                        controlMode = mode,
                        lastDetection = detection,
                        lastEventMessage = decision.reason,
                        framesAnalyzed = nextFrames,
                        gesturesSent = nextGestures,
                        lastAction = nextAction,
                        lastActionTimestampMs = nextActionTs,
                        confidenceSum = if (confValid) prev.confidenceSum + detection.confidence else prev.confidenceSum,
                        confidenceSamples = if (confValid) prev.confidenceSamples + 1 else prev.confidenceSamples,
                        manualJumpHintActive = mode == ControlMode.MANUAL_ASSIST && decision.action == DinoAction.JUMP,
                    )
                }
            }
        }
    }

    private fun setErrorLocked(error: AppError) {
        stateMachine.transitionTo(EngineState.ERROR)
        _snapshot.update {
            it.copy(
                engineState = EngineState.ERROR,
                activeError = error,
                lastEventMessage = error.code.wireCode,
            )
        }
    }
}
