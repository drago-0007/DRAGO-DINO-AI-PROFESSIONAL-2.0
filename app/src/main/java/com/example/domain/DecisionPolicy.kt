package com.example.domain

import kotlin.math.roundToInt

data class DecisionOutput(
    val action: DinoAction,
    val shouldPauseLowConfidence: Boolean = false,
    val reason: String,
    val obstacleSignature: String? = null,
)

/**
 * Safety-gated decision policy enforcing:
 * - confidence threshold
 * - stale-frame rejection
 * - minimum cooldown interval
 * - duplicate-obstacle prevention
 * - rolling maximum action rate
 * - Chrome foreground verification
 */
class DecisionPolicy(
    private val maxFrameAgeMs: Long = DEFAULT_MAX_FRAME_AGE_MS,
    private val maxActionsPerSecond: Int = DEFAULT_MAX_ACTIONS_PER_SECOND,
    private val consecutiveLowConfidenceToPause: Int = DEFAULT_LOW_CONF_PAUSE_FRAMES,
) {
    private var lastActionTimestampMs: Long = 0L
    private var lastObstacleSignature: String? = null
    private var consecutiveLowConfidenceFrames: Int = 0
    private var consecutiveGameOverFrames: Int = 0
    private val recentActionTimestamps = ArrayDeque<Long>()

    fun reset() {
        lastActionTimestampMs = 0L
        lastObstacleSignature = null
        consecutiveLowConfidenceFrames = 0
        consecutiveGameOverFrames = 0
        recentActionTimestamps.clear()
    }

    fun evaluate(
        engineState: EngineState,
        controlMode: ControlMode,
        settings: SessionSettings,
        chromeInForeground: Boolean,
        detection: DetectionResult,
        nowMs: Long,
    ): DecisionOutput {
        if (engineState != EngineState.RUNNING && engineState != EngineState.GAME_OVER) {
            return DecisionOutput(DinoAction.NONE, reason = "Engine not active for input")
        }

        if (!chromeInForeground) {
            consecutiveLowConfidenceFrames = 0
            return DecisionOutput(DinoAction.NONE, reason = "Chrome is not the active foreground app")
        }

        val frameAgeMs = nowMs - detection.frameTimestampMs
        if (detection.frameTimestampMs <= 0L || frameAgeMs > maxFrameAgeMs || frameAgeMs < -500L) {
            return DecisionOutput(
                action = DinoAction.NONE,
                shouldPauseLowConfidence = true,
                reason = "Frame is stale (${frameAgeMs}ms)",
            )
        }

        val threshold = settings.confidenceThreshold()
        if (!detection.gameDetected || detection.confidence < threshold) {
            consecutiveLowConfidenceFrames++
            val shouldPause = consecutiveLowConfidenceFrames >= consecutiveLowConfidenceToPause
            return DecisionOutput(
                action = DinoAction.NONE,
                shouldPauseLowConfidence = shouldPause,
                reason = if (shouldPause) {
                    "Sustained low confidence (${(detection.confidence * 100).roundToInt()}%) — pausing safely"
                } else {
                    "Low confidence (${(detection.confidence * 100).roundToInt()}%) — holding action"
                },
            )
        }

        consecutiveLowConfidenceFrames = 0

        if (detection.gameOverDetected) {
            consecutiveGameOverFrames++
            if (controlMode == ControlMode.MANUAL_ASSIST) {
                return DecisionOutput(DinoAction.NONE, reason = "Game over detected (Manual-Assist)")
            }
            if (!settings.autoRestartEnabled) {
                return DecisionOutput(DinoAction.NONE, reason = "Game over detected (Auto-restart is OFF)")
            }
            if (consecutiveGameOverFrames < 3) {
                return DecisionOutput(DinoAction.NONE, reason = "Confirming game over state")
            }
            return attemptAction(DinoAction.RESTART_TAP, nowMs, settings.minActionCooldownMs, "game_over_restart")
        } else {
            consecutiveGameOverFrames = 0
        }

        if (engineState != EngineState.RUNNING) {
            return DecisionOutput(DinoAction.NONE, reason = "Waiting in ${engineState.name}")
        }

        val nearest = detection.obstacleCandidates
            .filter { it.distanceFromDino >= 0f }
            .minByOrNull { it.distanceFromDino }
            ?: return DecisionOutput(DinoAction.NONE, reason = "Path clear")

        // Adaptive trigger window scaled by sensitivity while staying conservatively bounded.
        val triggerDistance = (0.19f + (settings.detectionSensitivity - 0.60f) * 0.14f)
            .coerceIn(0.14f, 0.28f)
        if (nearest.distanceFromDino > triggerDistance) {
            return DecisionOutput(DinoAction.NONE, reason = "Obstacle approaching (${formatPct(nearest.distanceFromDino)})")
        }

        val action = if (nearest.isAerial) DinoAction.DUCK else DinoAction.JUMP
        val bucket = (nearest.distanceFromDino * 25f).roundToInt()
        val signature = "${action.name}_${bucket}_${(nearest.widthFraction * 20f).roundToInt()}"

        if (controlMode == ControlMode.MANUAL_ASSIST) {
            return DecisionOutput(
                action = action,
                reason = "Manual-Assist cue: ${action.name} (${formatPct(nearest.distanceFromDino)})",
                obstacleSignature = signature,
            )
        }

        if (signature == lastObstacleSignature && (nowMs - lastActionTimestampMs) < settings.minActionCooldownMs * 2) {
            return DecisionOutput(DinoAction.NONE, reason = "Duplicate obstacle action prevented")
        }

        return attemptAction(action, nowMs, settings.minActionCooldownMs, signature)
    }

    private fun attemptAction(
        action: DinoAction,
        nowMs: Long,
        cooldownMs: Long,
        signature: String,
    ): DecisionOutput {
        if (lastActionTimestampMs > 0L && (nowMs - lastActionTimestampMs) < cooldownMs) {
            return DecisionOutput(DinoAction.NONE, reason = "Cooldown active")
        }

        // Enforce rolling 1-second safe action cap.
        while (recentActionTimestamps.isNotEmpty() && nowMs - recentActionTimestamps.first() > 1000L) {
            recentActionTimestamps.removeFirst()
        }
        if (recentActionTimestamps.size >= maxActionsPerSecond) {
            return DecisionOutput(DinoAction.NONE, reason = "Safe action rate cap reached")
        }

        lastActionTimestampMs = nowMs
        lastObstacleSignature = signature
        recentActionTimestamps.addLast(nowMs)
        return DecisionOutput(
            action = action,
            reason = "Dispatched ${action.name}",
            obstacleSignature = signature,
        )
    }

    private fun formatPct(value: Float): String = "${(value * 100f).roundToInt()}%"

    companion object {
        const val DEFAULT_MAX_FRAME_AGE_MS = 450L
        const val DEFAULT_MAX_ACTIONS_PER_SECOND = 3
        const val DEFAULT_LOW_CONF_PAUSE_FRAMES = 6
    }
}
