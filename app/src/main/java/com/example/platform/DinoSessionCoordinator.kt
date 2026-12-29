package com.example.platform

import com.example.core.AppError
import com.example.core.CalibrationSummary
import com.example.core.CaptureFeedback
import com.example.core.ControlMode
import com.example.core.ControlSnapshot
import com.example.core.DecisionPolicy
import com.example.core.DiagnosticsMetrics
import com.example.core.DinoAction
import com.example.core.DinoDetector
import com.example.core.EngineState
import com.example.core.EngineStateMachine
import com.example.core.ErrorCode
import com.example.core.GameController
import com.example.core.GrayscaleFrame
import com.example.core.PermissionStatusProvider
import com.example.core.SessionController
import com.example.core.SessionOutcome
import com.example.core.SessionRecord
import com.example.core.SessionRepository
import com.example.core.SessionSettings
import com.example.core.SettingsRepository
import com.example.core.TransitionResult
import com.example.vision.ChromeDinoVisionDetector
import kotlinx.coroutines.CancellationException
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single source of truth connecting the state machine, [FrameMailboxProcessor],
 * [FrameEvaluationPipeline], Accessibility gesture dispatch, and local session storage.
 */
class DinoSessionCoordinator(
    private val detector: DinoDetector = ChromeDinoVisionDetector(),
    private val decisionPolicy: DecisionPolicy = DecisionPolicy(),
    private val sessionRepository: SessionRepository,
    private val settingsRepository: SettingsRepository,
    private val permissionProvider: PermissionStatusProvider,
    private val feedbackManager: CaptureFeedback,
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
) : SessionController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateLock = Mutex()
    private val stateMachine = EngineStateMachine(EngineState.IDLE)
    private val mailbox = FrameMailboxProcessor()

    private val acceptingFrames = AtomicBoolean(false)
    private val emergencyStopped = AtomicBoolean(false)
    private val activeProjectionState = AtomicBoolean(false)
    private val sessionGeneration = AtomicInteger(0)

    private val _snapshot = MutableStateFlow(ControlSnapshot())
    override val snapshot: StateFlow<ControlSnapshot> = _snapshot.asStateFlow()

    override val settings: StateFlow<SessionSettings> = settingsRepository.settings.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = SessionSettings(),
    )

    private val evaluationPipeline = FrameEvaluationPipeline(
        detector = detector,
        decisionPolicy = decisionPolicy,
        feedbackManager = feedbackManager,
        mailbox = mailbox,
        stateMachine = stateMachine,
        snapshotFlow = _snapshot,
        acceptingFrames = acceptingFrames,
        emergencyStopped = emergencyStopped,
        activeProjectionState = activeProjectionState,
        sessionGeneration = sessionGeneration,
        controllerProvider = controllerProvider,
        isChromeForegroundProvider = isChromeForegroundProvider,
        settingsProvider = { settings.value },
        clockMs = clockMs,
    )

    init {
        startFrameConsumer()
    }

    override fun isCaptureActive(): Boolean = activeProjectionState.get()

    override fun shouldAcceptFrames(): Boolean = acceptingFrames.get() && !emergencyStopped.get()

    override fun submitFrame(frame: GrayscaleFrame): Boolean =
        mailbox.enqueue(frame, accept = shouldAcceptFrames())

    override fun effectiveControlMode(currentSettings: SessionSettings): ControlMode =
        if (currentSettings.forceManualAssist || !isAccessibilityConnectedProvider()) {
            ControlMode.MANUAL_ASSIST
        } else {
            ControlMode.ASSISTED_GESTURE
        }

    override fun refreshControlMode() {
        _snapshot.update { it.copy(controlMode = effectiveControlMode()) }
    }

    override fun beginSessionStartup() {
        emergencyStopped.set(false)
        acceptingFrames.set(false)
        sessionGeneration.incrementAndGet()
        scope.launch {
            stateLock.withLock {
                mailbox.resetProcessingErrors()
                val perm = permissionProvider.snapshot(activeProjectionState.get())
                if (!perm.chromeInstalled) {
                    setErrorLocked(AppError(ErrorCode.CHROME_UNAVAILABLE, clockMs(), "Chrome not installed"))
                    return@withLock
                }
                detector.reset()
                decisionPolicy.reset()
                mailbox.resetMetrics()
                mailbox.drain()
                stateMachine.transitionTo(EngineState.CHECKING_PERMISSIONS)
                _snapshot.value = ControlSnapshot(
                    engineState = stateMachine.currentState,
                    controlMode = effectiveControlMode(),
                    lastEventMessage = "Checking permissions & readiness",
                    sessionStartedAtMs = clockMs(),
                    diagnostics = DiagnosticsMetrics(
                        captureActive = activeProjectionState.get(),
                        recentErrorCodes = mailbox.recentErrorCodes(),
                    ),
                )
            }
        }
    }

    override fun onProjectionStarted() {
        if (emergencyStopped.get()) return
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
                    mailbox.recordErrorCode(err.code.wireCode)
                    _snapshot.update {
                        it.copy(
                            activeError = err,
                            lastEventMessage = "Capture start rejected from ${stateMachine.currentState.name}",
                            diagnostics = it.diagnostics.copy(
                                captureActive = false,
                                recentErrorCodes = mailbox.recentErrorCodes(),
                            ),
                        )
                    }
                    return@withLock
                }
                // Reset error counter & valid frame timestamp strictly under stateLock AFTER transition acceptance.
                mailbox.resetProcessingErrors()
                mailbox.setMinValidTimestamp(clockMs())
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

    override fun onProjectionDenied() {
        activeProjectionState.set(false)
        acceptingFrames.set(false)
        scope.launch {
            stateLock.withLock {
                mailbox.drain()
                if (stateMachine.currentState != EngineState.IDLE) {
                    stateMachine.emergencyStop()
                    stateMachine.transitionTo(EngineState.IDLE)
                }
                val err = AppError(ErrorCode.PERMISSION_DENIED, clockMs(), "MediaProjection declined")
                mailbox.recordErrorCode(err.code.wireCode)
                _snapshot.update {
                    it.copy(
                        engineState = EngineState.IDLE,
                        activeError = err,
                        lastEventMessage = "Screen capture permission denied",
                        sessionStartedAtMs = null,
                        diagnostics = it.diagnostics.copy(
                            captureActive = false,
                            recentErrorCodes = mailbox.recentErrorCodes(),
                        ),
                    )
                }
            }
        }
    }

    override fun onProjectionRevoked() {
        stopSession(
            outcome = SessionOutcome.PERMISSION_REVOKED,
            error = AppError(ErrorCode.PERMISSION_REVOKED, clockMs(), "System revoked MediaProjection"),
            reasonMessage = "Screen capture revoked — stopped safely",
            isEmergency = false,
        )
    }

    override fun onCaptureError(code: ErrorCode, note: String) {
        stopSession(
            outcome = SessionOutcome.ERROR,
            error = AppError(code, clockMs(), note),
            reasonMessage = "Stopped due to capture error",
            isEmergency = false,
        )
    }

    override fun pauseSession(reason: String) {
        acceptingFrames.set(false)
        sessionGeneration.incrementAndGet()
        controllerProvider()?.cancelPendingGestures()
        scope.launch {
            stateLock.withLock {
                mailbox.drain()
                if (stateMachine.transitionTo(EngineState.PAUSED) is TransitionResult.Allowed) {
                    val s = settings.value
                    feedbackManager.signalWarning(s.soundEnabled, s.soundVolume, s.hapticsEnabled)
                    _snapshot.update {
                        it.copy(
                            engineState = EngineState.PAUSED,
                            lastEventMessage = reason,
                            manualCueAction = DinoAction.NONE,
                            diagnostics = it.diagnostics.copy(
                                droppedFrames = mailbox.droppedFrames(),
                                captureActive = activeProjectionState.get(),
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun resumeSession() {
        if (emergencyStopped.get()) return
        scope.launch {
            stateLock.withLock {
                if (emergencyStopped.get()) return@withLock
                if (!activeProjectionState.get()) {
                    setErrorLocked(AppError(ErrorCode.CAPTURE_INTERRUPTED, clockMs(), "No active projection"))
                    return@withLock
                }
                mailbox.drain()
                detector.reset()
                decisionPolicy.reset()
                mailbox.resetProcessingErrors()
                mailbox.setMinValidTimestamp(clockMs())
                sessionGeneration.incrementAndGet()
                val mode = effectiveControlMode()
                val next = if (mode == ControlMode.ASSISTED_GESTURE && !isChromeForegroundProvider()) {
                    EngineState.WAITING_FOR_CHROME
                } else {
                    EngineState.CALIBRATING
                }
                if (stateMachine.transitionTo(next) is TransitionResult.Allowed) {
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

    override fun emergencyStop(reasonMessage: String) {
        emergencyStopped.set(true)
        acceptingFrames.set(false)
        sessionGeneration.incrementAndGet()
        controllerProvider()?.cancelPendingGestures()
        stopSession(SessionOutcome.STOPPED_BY_USER, null, reasonMessage, isEmergency = true)
    }

    override fun stopSession(
        outcome: SessionOutcome,
        error: AppError?,
        reasonMessage: String,
        isEmergency: Boolean,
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
                mailbox.drain()
                val currentSnap = _snapshot.value
                val startMs = currentSnap.sessionStartedAtMs
                val endMs = clockMs()
                if (error != null) mailbox.recordErrorCode(error.code.wireCode)

                recordToSave = if (startMs != null && currentSnap.framesAnalyzed > 0) {
                    val avgConf = if (currentSnap.confidenceSamples > 0) {
                        (currentSnap.confidenceSum / currentSnap.confidenceSamples).coerceIn(0f, 1f)
                    } else 0f
                    SessionRecord(
                        startedAtEpochMs = startMs, endedAtEpochMs = endMs,
                        durationMs = (endMs - startMs).coerceAtLeast(0L), outcome = outcome,
                        controlMode = currentSnap.controlMode, verifiedScore = null,
                        averageConfidence = avgConf, framesAnalyzed = currentSnap.framesAnalyzed,
                        gesturesSent = currentSnap.gesturesSent, errorCode = error?.code?.wireCode,
                    )
                } else null

                stateMachine.emergencyStop()
                detector.reset()
                decisionPolicy.reset()
                mailbox.resetProcessingErrors()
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
                        droppedFrames = mailbox.droppedFrames(),
                        captureActive = false,
                        recentErrorCodes = mailbox.recentErrorCodes(),
                    ),
                )
                if (error == null) emergencyStopped.set(false)
            }
            if (shouldReleaseCapture) runCatching { onReleaseCaptureRequested?.invoke() }
            if (recordToSave != null && sessionRepository.recordSession(recordToSave).isFailure) {
                stateLock.withLock {
                    mailbox.recordErrorCode(ErrorCode.STORAGE_UNAVAILABLE.wireCode)
                    _snapshot.update {
                        it.copy(diagnostics = it.diagnostics.copy(recentErrorCodes = mailbox.recentErrorCodes()))
                    }
                }
            }
        }
    }

    override fun dismissError() {
        emergencyStopped.set(false)
        scope.launch {
            stateLock.withLock {
                mailbox.resetProcessingErrors()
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
            for (@Suppress("UNUSED_VARIABLE") signal in mailbox.wakeup) {
                val frame = mailbox.pollNext() ?: continue
                try {
                    val capturedGen = sessionGeneration.get()
                    if (!shouldAcceptFrames() || !mailbox.isFrameTimestampValid(frame.timestampMs)) {
                        mailbox.incrementDroppedFrame()
                        continue
                    }
                    stateLock.withLock {
                        val state = stateMachine.currentState
                        if (capturedGen != sessionGeneration.get() ||
                            emergencyStopped.get() ||
                            !acceptingFrames.get() ||
                            state == EngineState.IDLE ||
                            state == EngineState.PAUSED ||
                            state == EngineState.STOPPING ||
                            state == EngineState.ERROR
                        ) {
                            return@withLock
                        }
                        val currentSettings = settings.value
                        evaluationPipeline.evaluateLocked(
                            frame = frame,
                            capturedGen = capturedGen,
                            currentSettings = currentSettings,
                            mode = effectiveControlMode(currentSettings),
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    stateLock.withLock {
                        evaluationPipeline.handleProcessingExceptionLocked(t, MAX_CONSECUTIVE_PROCESSING_ERRORS)
                    }
                } finally {
                    frame.release()
                }
            }
        }
    }

    private fun setErrorLocked(error: AppError) {
        mailbox.recordErrorCode(error.code.wireCode)
        stateMachine.transitionTo(EngineState.ERROR)
        _snapshot.update {
            it.copy(
                engineState = EngineState.ERROR,
                activeError = error,
                lastEventMessage = error.code.wireCode,
                diagnostics = it.diagnostics.copy(recentErrorCodes = mailbox.recentErrorCodes()),
            )
        }
    }

    companion object {
        const val MAX_CONSECUTIVE_PROCESSING_ERRORS = 3
    }
}
