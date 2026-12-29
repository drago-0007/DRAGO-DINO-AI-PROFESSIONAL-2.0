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

enum class ObstacleType {
    CACTUS,
    BIRD,
    UNKNOWN_OBSTACLE,
}

enum class DetectionStatusTag {
    UNKNOWN,
    GAME_CANDIDATE,
    GAME_ACTIVE,
    GAME_OVER,
    REJECTED_SCREEN,
    UNSUPPORTED_LAYOUT,
    STALE_FRAME,
}

enum class ThemeMode {
    DARK,
    LIGHT,
}

data class SessionSettings(
    val detectionSensitivity: Float = DEFAULT_SENSITIVITY,
    val autoRestartEnabled: Boolean = false,
    val forceManualAssist: Boolean = false,
    val minActionCooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val soundEnabled: Boolean = true,
    val soundVolume: Int = DEFAULT_SOUND_VOLUME,
    val hapticsEnabled: Boolean = true,
    val darkTheme: Boolean = true,
    val showDiagnostics: Boolean = false,
    val floatingShortcutsEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false,
) {
    fun validated(): Pair<SessionSettings, Boolean> {
        val clampedSensitivity = if (detectionSensitivity.isNaN() || detectionSensitivity.isInfinite()) {
            DEFAULT_SENSITIVITY
        } else {
            detectionSensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        }
        val clampedCooldown = minActionCooldownMs.coerceIn(MIN_COOLDOWN_MS, MAX_COOLDOWN_MS)
        val clampedVolume = soundVolume.coerceIn(0, 100)
        val corrected = clampedSensitivity != detectionSensitivity ||
            clampedCooldown != minActionCooldownMs ||
            clampedVolume != soundVolume
        return copy(
            detectionSensitivity = clampedSensitivity,
            minActionCooldownMs = clampedCooldown,
            soundVolume = clampedVolume,
        ) to corrected
    }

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
        const val DEFAULT_SOUND_VOLUME = 45
    }
}

data class SessionRecord(
    val id: Long = 0L,
    val startedAtEpochMs: Long,
    val endedAtEpochMs: Long,
    val durationMs: Long,
    val outcome: SessionOutcome,
    val controlMode: ControlMode,
    val verifiedScore: Int? = null,
    val averageConfidence: Float = 0f,
    val framesAnalyzed: Int = 0,
    val gesturesSent: Int = 0,
    val errorCode: String? = null,
)

data class PermissionSnapshot(
    val chromeInstalled: Boolean = false,
    val chromePackageName: String? = null,
    val accessibilityEnabled: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val overlayPermissionGranted: Boolean = false,
    val notificationGranted: Boolean = false,
    val projectionActive: Boolean = false,
    val chromeInForeground: Boolean = false,
    val serviceAvailable: Boolean = true,
    val androidApiSupported: Boolean = true,
    val supportedScreenLayout: Boolean = true,
) {
    val canRunAssistedGestures: Boolean
        get() = chromeInstalled && accessibilityEnabled && accessibilityConnected && serviceAvailable
}

data class CalibrationSummary(
    val gameVisible: Boolean = false,
    val dinoDetected: Boolean = false,
    val groundLineDetected: Boolean = false,
    val supportedLayout: Boolean = true,
    val confidenceSufficient: Boolean = false,
) {
    val isReady: Boolean
        get() = gameVisible && dinoDetected && groundLineDetected && supportedLayout && confidenceSufficient
}

data class ObstacleCandidate(
    val normalizedLeft: Float,
    val normalizedRight: Float,
    val normalizedTop: Float,
    val normalizedBottom: Float,
    val distanceFromDino: Float,
    val type: ObstacleType,
    val confidence: Float,
    val aspectRatio: Float = 1f,
    val fillDensity: Float = 0f,
    val estimatedSpeedPerSec: Float = 0f,
) {
    val isAerial: Boolean get() = type == ObstacleType.BIRD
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
    val gameOverConfidence: Float = 0f,
    val restartButtonNormalizedX: Float? = null,
    val restartButtonNormalizedY: Float? = null,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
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

data class DiagnosticsMetrics(
    val lastProcessingMs: Long = 0L,
    val averageProcessingMs: Long = 0L,
    val droppedFrames: Int = 0,
    val captureActive: Boolean = false,
    val recentErrorCodes: List<String> = emptyList(),
)

data class ControlSnapshot(
    val engineState: EngineState = EngineState.IDLE,
    val controlMode: ControlMode = ControlMode.MANUAL_ASSIST,
    val lastDetection: DetectionResult? = null,
    val calibration: CalibrationSummary = CalibrationSummary(),
    val lastEventMessage: String = "",
    val activeError: AppError? = null,
    val sessionStartedAtMs: Long? = null,
    val framesAnalyzed: Int = 0,
    val gesturesSent: Int = 0,
    val lastAction: DinoAction = DinoAction.NONE,
    val lastActionTimestampMs: Long = 0L,
    val confidenceSum: Float = 0f,
    val confidenceSamples: Int = 0,
    val manualCueAction: DinoAction = DinoAction.NONE,
    val lastSessionStopped: Boolean = false,
    val lastStopWasEmergency: Boolean = false,
    val diagnostics: DiagnosticsMetrics = DiagnosticsMetrics(),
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
