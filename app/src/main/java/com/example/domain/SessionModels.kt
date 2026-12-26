package com.example.domain

enum class EngineState {
    IDLE,
    CHECKING_PERMISSIONS,
    WAITING_FOR_CHROME,
    CALIBRATING,
    READY,
    RUNNING,
    PAUSED,
    GAME_OVER,
    STOPPING,
    ERROR,
}

enum class ControlMode {
    ASSISTED_GESTURE,
    MANUAL_ASSIST,
}

enum class SessionOutcome {
    STOPPED_BY_USER,
    GAME_OVER,
    PERMISSION_REVOKED,
    CHROME_LOST,
    ERROR,
}

enum class DinoAction {
    NONE,
    JUMP,
    DUCK,
    RESTART_TAP,
}

enum class DetectionStatusTag {
    UNKNOWN,
    GAME_CANDIDATE,
    GAME_ACTIVE,
    GAME_OVER,
    REJECTED_SCREEN,
    STALE_FRAME,
}

data class SessionSettings(
    val detectionSensitivity: Float = DEFAULT_SENSITIVITY,
    val autoRestartEnabled: Boolean = false,
    val forceManualAssist: Boolean = false,
    val minActionCooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val soundEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val reducedMotion: Boolean = false,
    val onboardingCompleted: Boolean = false,
) {
    /**
     * Returns a safely clamped copy and a flag if any value required correction.
     */
    fun validated(): Pair<SessionSettings, Boolean> {
        val clampedSensitivity = if (detectionSensitivity.isNaN() || detectionSensitivity.isInfinite()) {
            DEFAULT_SENSITIVITY
        } else {
            detectionSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        }
        val clampedCooldown = minActionCooldownMs.coerceIn(MIN_COOLDOWN_MS, MAX_COOLDOWN_MS)
        val corrected = clampedSensitivity != detectionSensitivity || clampedCooldown != minActionCooldownMs
        return copy(
            detectionSensitivity = clampedSensitivity,
            minActionCooldownMs = clampedCooldown,
        ) to corrected
    }

    /**
     * Confidence threshold derived from user sensitivity.
     * Higher sensitivity slightly lowers the threshold, bounded strictly to safe values.
     */
    fun confidenceThreshold(): Float {
        val normalized = (detectionSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY) - MIN_SENSITIVITY) /
            (MAX_SENSITIVITY - MIN_SENSITIVITY)
        return (0.78f - normalized * 0.24f).coerceIn(0.52f, 0.80f)
    }

    companion object {
        const val DEFAULT_SENSITIVITY = 0.60f
        const val MIN_SENSITIVITY = 0.35f
        const val MAX_SENSITIVITY = 0.90f
        const val DEFAULT_COOLDOWN_MS = 320L
        const val MIN_COOLDOWN_MS = 180L
        const val MAX_COOLDOWN_MS = 900L
    }
}

data class SessionRecord(
    val id: Long = 0L,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long,
    val durationMs: Long,
    val outcome: SessionOutcome,
    val controlMode: ControlMode,
    // Score is null unless verified with high-confidence OCR/template detection.
    val verifiedScore: Int? = null,
    val averageConfidence: Float = 0f,
    val framesAnalyzed: Int = 0,
    val gesturesSent: Int = 0,
)

data class PermissionSnapshot(
    val chromeInstalled: Boolean = false,
    val chromePackageName: String? = null,
    val accessibilityEnabled: Boolean = false,
    val notificationGranted: Boolean = false,
    val projectionActive: Boolean = false,
    val chromeInForeground: Boolean = false,
) {
    val canRunAssistedGestures: Boolean
        get() = chromeInstalled && accessibilityEnabled
}

data class ObstacleCandidate(
    val normalizedLeft: Float,
    val normalizedRight: Float,
    val normalizedTop: Float,
    val normalizedBottom: Float,
    val distanceFromDino: Float,
    val isAerial: Boolean,
) {
    val widthFraction: Float get() = (normalizedRight - normalizedLeft).coerceAtLeast(0f)
    val heightFraction: Float get() = (normalizedBottom - normalizedTop).coerceAtLeast(0f)
}

data class DetectionResult(
    val gameDetected: Boolean,
    val dinosaurDetected: Boolean,
    val obstacleCandidates: List<ObstacleCandidate>,
    val gameOverDetected: Boolean,
    val confidence: Float,
    val frameTimestampMs: Long,
    val groundLineYNormalized: Float?,
    val isDarkThemeFrame: Boolean,
    val diagnosticReason: String,
    val statusTag: DetectionStatusTag,
    val dinoNormalizedX: Float? = null,
) {
    companion object {
        fun unknown(timestampMs: Long, reason: String): DetectionResult = DetectionResult(
            gameDetected = false,
            dinosaurDetected = false,
            obstacleCandidates = emptyList(),
            gameOverDetected = false,
            confidence = 0f,
            frameTimestampMs = timestampMs,
            groundLineYNormalized = null,
            isDarkThemeFrame = false,
            diagnosticReason = reason,
            statusTag = DetectionStatusTag.UNKNOWN,
        )
    }
}

data class ControlSnapshot(
    val engineState: EngineState = EngineState.IDLE,
    val controlMode: ControlMode = ControlMode.MANUAL_ASSIST,
    val lastDetection: DetectionResult? = null,
    val lastEventMessage: String = "",
    val activeError: AppError? = null,
    val sessionStartedAtMs: Long? = null,
    val framesAnalyzed: Int = 0,
    val gesturesSent: Int = 0,
    val lastAction: DinoAction = DinoAction.NONE,
    val lastActionTimestampMs: Long = 0L,
    val confidenceSum: Float = 0f,
    val confidenceSamples: Int = 0,
    val manualJumpHintActive: Boolean = false,
) {
    val isSessionActive: Boolean
        get() = engineState in setOf(
            EngineState.CHECKING_PERMISSIONS,
            EngineState.WAITING_FOR_CHROME,
            EngineState.CALIBRATING,
            EngineState.READY,
            EngineState.RUNNING,
            EngineState.PAUSED,
            EngineState.GAME_OVER,
            EngineState.STOPPING,
        )
}
