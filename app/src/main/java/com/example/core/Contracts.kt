package com.example.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

enum class ChromeLaunchResult {
    OPENED_DINO_INTENT,
    OPENED_CHROME_HOME_ONLY,
    CHROME_NOT_INSTALLED,
    LAUNCH_FAILED,
}

interface DinoDetector {
    fun reset()
    fun analyze(frame: GrayscaleFrame): DetectionResult
}

interface GameController {
    fun isReadyForGestures(): Boolean
    fun performJump(
        normalizedX: Float = 0.50f,
        normalizedY: Float = 0.56f,
        onResult: (Boolean) -> Unit = {},
    )
    fun performDuck(
        normalizedX: Float = 0.50f,
        normalizedStartY: Float = 0.48f,
        normalizedEndY: Float = 0.72f,
        durationMs: Long = 260L,
        onResult: (Boolean) -> Unit = {},
    )
    fun performRestartTap(
        normalizedX: Float,
        normalizedY: Float,
        onResult: (Boolean) -> Unit = {},
    )
    fun cancelPendingGestures()
}

interface SessionRepository {
    fun observeSessions(): Flow<Result<List<SessionRecord>>>
    suspend fun recordSession(record: SessionRecord): Result<Unit>
    suspend fun clearAllSessions(): Result<Unit>
}

interface SettingsRepository {
    val settings: Flow<SessionSettings>
    suspend fun updateSettings(transform: (SessionSettings) -> SessionSettings): Result<SessionSettings>
    suspend fun resetSettingsPreservingOnboarding(): Result<SessionSettings>
}

interface PermissionStatusProvider {
    fun snapshot(projectionActive: Boolean): PermissionSnapshot
}

interface ChromeLauncher {
    fun openChromeDino(): ChromeLaunchResult
    fun openChrome(): Boolean
    fun openAccessibilitySettings(): Boolean
    fun openNotificationSettings(): Boolean
    fun openAppInfo(): Boolean
    fun copyChromeDinoUrl(): Boolean
}

interface CaptureFeedback {
    fun signalAction(soundEnabled: Boolean, volume: Int, hapticsEnabled: Boolean, durationMs: Long = 35L)
    fun signalWarning(soundEnabled: Boolean, volume: Int, hapticsEnabled: Boolean)
    fun signalStop(soundEnabled: Boolean, volume: Int, hapticsEnabled: Boolean)
    fun release()
}

interface SessionController {
    val snapshot: StateFlow<ControlSnapshot>
    val settings: StateFlow<SessionSettings>

    fun isCaptureActive(): Boolean
    fun shouldAcceptFrames(): Boolean
    fun submitFrame(frame: GrayscaleFrame): Boolean
    fun effectiveControlMode(currentSettings: SessionSettings = settings.value): ControlMode
    fun refreshControlMode()

    fun beginSessionStartup()
    fun onProjectionStarted()
    fun onProjectionDenied()
    fun onProjectionRevoked()
    fun onCaptureError(code: ErrorCode, note: String)
    fun pauseSession(reason: String = "Paused by user")
    fun resumeSession()
    fun emergencyStop(reasonMessage: String = "Emergency Stop activated")
    fun stopSession(
        outcome: SessionOutcome = SessionOutcome.STOPPED_BY_USER,
        error: AppError? = null,
        reasonMessage: String = "Session stopped safely",
        isEmergency: Boolean = false,
    )
    fun dismissError()
}

/**
 * Pure abstraction provided by the Application layer so platform services and
 * floating controls never depend directly on concrete Activity or Application types.
 */
interface AppHost {
    val sessionController: SessionController
    val chromeLauncher: ChromeLauncher
    val mainActivityClassName: String
}
