package com.example.domain

import kotlin.math.roundToInt

data class DecisionOutput(
    val action: DinoAction,
    val shouldPauseLowConfidence: Boolean = false,
    val reason: String,
    val obstacleSignature: String? = null,
    val targetXNorm: Float = 0.50f,
    val targetYNorm: Float = 0.56f,
)

/**
 * Safety-gated decision policy enforcing:
 * - Emergency Stop / Pause / Stopped blocking
 * - Chrome foreground verification
 * - Stale-frame rejection
 * - Confidence threshold & sustained low-confidence auto-pause
 * - Bird/Cactus classification confidence check (UNKNOWN_OBSTACLE never triggers blind gestures)
 * - Confirmed Game Over + Auto Restart OFF by default
 * - Cooldown interval, duplicate-action prevention, and rolling action rate cap
 */
class DecisionPolicy(
    private val maxFrameAgeMs: Long = DEFAULT_MAX_FRAME_AGE_MS,
    private val maxActionsPerSecond: Int = DEFAULT_MAX_ACTIONS_PER_SECOND,
    private val consecutiveLowConfidenceToPause: Int = DEFAULT_LOW_CONF_PAUSE_FRAMES,
    private val minObstacleConfidence: Float = DEFAULT_MIN_OBSTACLE_CONFIDENCE,
    private val minGameOverConfidence: Float = DEFAULT_MIN_GAME_OVER_CONFIDENCE,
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
        emergencyStopped: Boolean = false,
    ): DecisionOutput {
        if (emergencyStopped) {
            return DecisionOutput(DinoAction.NONE, reason = "Emergency stop active — actions blocked")
        }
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
                    "Sustained low confidence (${(detection.confidence * 100).roundToInt()}%) — paused safely"
                } else {
                    "Low confidence (${(detection.confidence * 100).roundToInt()}%) — holding action"
                },
            )
        }

        consecutiveLowConfidenceFrames = 0

        if (detection.gameOverDetected) {
            if (detection.gameOverConfidence < minGameOverConfidence) {
                consecutiveGameOverFrames = 0
                return DecisionOutput(DinoAction.NONE, reason = "Game over uncertain — holding action")
            }
            if (controlMode == ControlMode.MANUAL_ASSIST) {
                consecutiveGameOverFrames = 0
                return DecisionOutput(DinoAction.NONE, reason = "Game over confirmed (Manual-Assist)")
            }
            if (!settings.autoRestartEnabled) {
                consecutiveGameOverFrames = 0
                return DecisionOutput(DinoAction.NONE, reason = "Game over confirmed (Auto-restart is OFF)")
            }
            val restartX = detection.restartButtonNormalizedX
            val restartY = detection.restartButtonNormalizedY
            if (restartX == null || restartY == null) {
                consecutiveGameOverFrames = 0
                return DecisionOutput(DinoAction.NONE, reason = "Restart button location uncertain — tap manually")
            }
            consecutiveGameOverFrames++
            if (consecutiveGameOverFrames < 3) {
                return DecisionOutput(DinoAction.NONE, reason = "Confirming game over ($consecutiveGameOverFrames/3)")
            }
            return attemptAction(
                action = DinoAction.RESTART_TAP,
                nowMs = nowMs,
                cooldownMs = maxOf(settings.minActionCooldownMs, 650L),
                signature = "game_over_restart",
                targetXNorm = restartX,
                targetYNorm = restartY,
            )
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

        // Adaptive trigger distance scaled conservatively by sensitivity & measured approach speed.
        val speedBoost = (nearest.estimatedSpeedPerSec * 0.14f).coerceIn(0f, 0.08f)
        val triggerDistance = (0.18f + (settings.detectionSensitivity - 0.60f) * 0.14f + speedBoost)
            .coerceIn(0.14f, 0.30f)

        if (nearest.distanceFromDino > triggerDistance) {
            return DecisionOutput(DinoAction.NONE, reason = "Obstacle approaching (${formatPct(nearest.distanceFromDino)})")
        }

        // Refuse blind actions on uncertain obstacle classifications.
        if (nearest.type == ObstacleType.UNKNOWN_OBSTACLE || nearest.confidence < minObstacleConfidence) {
            return DecisionOutput(DinoAction.NONE, reason = "Uncertain obstacle — holding action safely")
        }

        val action = when (nearest.type) {
            ObstacleType.BIRD -> DinoAction.DUCK
            ObstacleType.CACTUS -> DinoAction.JUMP
            ObstacleType.UNKNOWN_OBSTACLE -> DinoAction.NONE
        }
        val bucket = (nearest.distanceFromDino * 25f).roundToInt()
        val signature = "${action.name}_${bucket}_${(nearest.widthFraction * 20f).roundToInt()}"
        val tapY = ((detection.groundLineYNormalized ?: 0.66f) - 0.10f).coerceIn(0.32f, 0.78f)

        if (controlMode == ControlMode.MANUAL_ASSIST) {
            return DecisionOutput(
                action = action,
                reason = "Manual-Assist cue: ${action.name} (${nearest.type.name}, ${formatPct(nearest.distanceFromDino)})",
                obstacleSignature = signature,
                targetXNorm = 0.50f,
                targetYNorm = tapY,
            )
        }

        if (signature == lastObstacleSignature && (nowMs - lastActionTimestampMs) < settings.minActionCooldownMs * 2) {
            return DecisionOutput(DinoAction.NONE, reason = "Duplicate obstacle action prevented")
        }

        return attemptAction(
            action = action,
            nowMs = nowMs,
            cooldownMs = settings.minActionCooldownMs,
            signature = signature,
            targetXNorm = 0.50f,
            targetYNorm = tapY,
        )
    }

    private fun attemptAction(
        action: DinoAction,
        nowMs: Long,
        cooldownMs: Long,
        signature: String,
        targetXNorm: Float,
        targetYNorm: Float,
    ): DecisionOutput {
        if (lastActionTimestampMs > 0L && (nowMs - lastActionTimestampMs) < cooldownMs) {
            return DecisionOutput(DinoAction.NONE, reason = "Cooldown active")
        }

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
            targetXNorm = targetXNorm,
            targetYNorm = targetYNorm,
        )
    }

    private fun formatPct(value: Float): String = "${(value * 100f).roundToInt()}%"

    companion object {
        const val DEFAULT_MAX_FRAME_AGE_MS = 450L
        const val DEFAULT_MAX_ACTIONS_PER_SECOND = 3
        const val DEFAULT_LOW_CONF_PAUSE_FRAMES = 6
        const val DEFAULT_MIN_OBSTACLE_CONFIDENCE = 0.58f
        const val DEFAULT_MIN_GAME_OVER_CONFIDENCE = 0.68f
    }
}
