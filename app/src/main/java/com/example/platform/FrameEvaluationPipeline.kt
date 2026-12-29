package com.example.platform

import com.example.core.AppError
import com.example.core.CalibrationSummary
import com.example.core.CaptureFeedback
import com.example.core.ControlMode
import com.example.core.ControlSnapshot
import com.example.core.DecisionOutput
import com.example.core.DecisionPolicy
import com.example.core.DetectionResult
import com.example.core.DetectionStatusTag
import com.example.core.DiagnosticsMetrics
import com.example.core.DinoAction
import com.example.core.DinoDetector
import com.example.core.EngineState
import com.example.core.EngineStateMachine
import com.example.core.ErrorCode
import com.example.core.GameController
import com.example.core.GrayscaleFrame
import com.example.core.SessionSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Single-frame evaluation pipeline executed strictly under the coordinator's state mutex.
 * Extracted from [DinoSessionCoordinator] to keep lifecycle control and CV/policy dispatch modular.
 */
internal class FrameEvaluationPipeline(
    private val detector: DinoDetector,
    private val decisionPolicy: DecisionPolicy,
    private val feedbackManager: CaptureFeedback,
    private val mailbox: FrameMailboxProcessor,
    private val stateMachine: EngineStateMachine,
    private val snapshotFlow: MutableStateFlow<ControlSnapshot>,
    private val acceptingFrames: AtomicBoolean,
    private val emergencyStopped: AtomicBoolean,
    private val activeProjectionState: AtomicBoolean,
    private val sessionGeneration: AtomicInteger,
    private val controllerProvider: () -> GameController?,
    private val isChromeForegroundProvider: () -> Boolean,
    private val settingsProvider: () -> SessionSettings,
    private val clockMs: () -> Long,
) {
    private var lastLowConfidenceWarningMs = 0L

    fun evaluateLocked(
        frame: GrayscaleFrame,
        capturedGen: Int,
        currentSettings: SessionSettings,
        mode: ControlMode,
    ) {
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
            snapshotFlow.update {
                it.copy(
                    engineState = stateMachine.currentState,
                    controlMode = mode,
                    lastEventMessage = "Waiting for Chrome foreground",
                    manualCueAction = DinoAction.NONE,
                )
            }
            return
        }

        val startProcMs = clockMs()
        val detection: DetectionResult = detector.analyze(frame)
        mailbox.resetProcessingErrors()
        val procDurationMs = (clockMs() - startProcMs).coerceAtLeast(0L)
        val avgProcMs = mailbox.recordProcessingLatency(procDurationMs)

        val now = clockMs()
        val threshold = currentSettings.confidenceThreshold()
        val calibration = CalibrationSummary(
            gameVisible = detection.gameDetected,
            dinoDetected = detection.dinosaurDetected,
            groundLineDetected = detection.groundLineYNormalized != null,
            supportedLayout = detection.statusTag != DetectionStatusTag.UNSUPPORTED_LAYOUT,
            confidenceSufficient = detection.confidence >= threshold,
        )

        val pauseUnsupported = applyDetectionStateTransition(
            detection = detection,
            calibration = calibration,
            currentSettings = currentSettings,
            now = now,
        )
        if (pauseUnsupported) return

        val decision = decisionPolicy.evaluate(
            engineState = stateMachine.currentState,
            controlMode = mode,
            settings = currentSettings,
            chromeInForeground = chromeForeground,
            detection = detection,
            nowMs = now,
            emergencyStopped = emergencyStopped.get(),
        )

        val pausedForDisconnect = handleDecisionAction(
            decision = decision,
            mode = mode,
            capturedGen = capturedGen,
            currentSettings = currentSettings,
            now = now,
        )
        if (pausedForDisconnect) return

        snapshotFlow.update { prev ->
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
                    droppedFrames = mailbox.droppedFrames(),
                    captureActive = activeProjectionState.get(),
                    recentErrorCodes = mailbox.recentErrorCodes(),
                ),
            )
        }
    }

    private fun applyDetectionStateTransition(
        detection: DetectionResult,
        calibration: CalibrationSummary,
        currentSettings: SessionSettings,
        now: Long,
    ): Boolean {
        when (detection.statusTag) {
            DetectionStatusTag.GAME_ACTIVE -> {
                if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                    stateMachine.transitionTo(EngineState.CALIBRATING)
                }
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
                mailbox.recordErrorCode(err.code.wireCode)
                snapshotFlow.update {
                    it.copy(
                        engineState = EngineState.PAUSED,
                        calibration = calibration,
                        activeError = err,
                        lastDetection = detection,
                        lastEventMessage = detection.diagnosticReason,
                    )
                }
                return true
            }
            DetectionStatusTag.REJECTED_SCREEN,
            DetectionStatusTag.UNKNOWN,
            DetectionStatusTag.STALE_FRAME,
            -> {
                if (stateMachine.currentState == EngineState.WAITING_FOR_CHROME) {
                    stateMachine.transitionTo(EngineState.CALIBRATING)
                }
            }
        }
        return false
    }

    private fun handleDecisionAction(
        decision: DecisionOutput,
        mode: ControlMode,
        capturedGen: Int,
        currentSettings: SessionSettings,
        now: Long,
    ): Boolean {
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
            return false
        }

        if (decision.action == DinoAction.NONE ||
            mode != ControlMode.ASSISTED_GESTURE ||
            emergencyStopped.get() ||
            capturedGen != sessionGeneration.get()
        ) {
            return false
        }

        val controller = controllerProvider()
        if (controller == null || !controller.isReadyForGestures()) {
            acceptingFrames.set(false)
            stateMachine.transitionTo(EngineState.PAUSED)
            val err = AppError(ErrorCode.SERVICE_DISCONNECTED, now, "Accessibility unavailable")
            mailbox.recordErrorCode(err.code.wireCode)
            snapshotFlow.update {
                it.copy(
                    engineState = EngineState.PAUSED,
                    activeError = err,
                    lastEventMessage = "Accessibility disconnected — paused safely",
                )
            }
            return true
        }

        val onGestureResult: (Boolean) -> Unit = { succeeded ->
            if (succeeded && capturedGen == sessionGeneration.get() && !emergencyStopped.get()) {
                snapshotFlow.update { prev ->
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
        return false
    }

    fun handleProcessingExceptionLocked(
        t: Throwable,
        maxConsecutiveErrors: Int,
    ) {
        val count = mailbox.incrementProcessingErrors()
        val errNote = AppError.sanitizeDiagnosticNote(
            "Frame processing error (${t.javaClass.simpleName}) #$count",
        )
        mailbox.recordErrorCode(ErrorCode.INTERNAL_ERROR.wireCode)
        if (count >= maxConsecutiveErrors) {
            acceptingFrames.set(false)
            controllerProvider()?.cancelPendingGestures()
            if (stateMachine.canTransition(EngineState.PAUSED)) {
                stateMachine.transitionTo(EngineState.PAUSED)
            }
            val s = settingsProvider()
            feedbackManager.signalWarning(s.soundEnabled, s.soundVolume, s.hapticsEnabled)
            snapshotFlow.update {
                it.copy(
                    engineState = stateMachine.currentState,
                    activeError = AppError(ErrorCode.INTERNAL_ERROR, clockMs(), errNote),
                    lastEventMessage = "Paused safely after repeated detector errors",
                    manualCueAction = DinoAction.NONE,
                    diagnostics = it.diagnostics.copy(
                        droppedFrames = mailbox.droppedFrames(),
                        captureActive = activeProjectionState.get(),
                        recentErrorCodes = mailbox.recentErrorCodes(),
                    ),
                )
            }
        } else {
            snapshotFlow.update {
                it.copy(
                    lastEventMessage = "Skipped frame after transient detector error",
                    diagnostics = it.diagnostics.copy(
                        droppedFrames = mailbox.droppedFrames(),
                        recentErrorCodes = mailbox.recentErrorCodes(),
                    ),
                )
            }
        }
    }
}
