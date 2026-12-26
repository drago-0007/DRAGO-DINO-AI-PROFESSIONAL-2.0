package com.example.domain

import com.example.vision.GrayscaleFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface ScreenFrameSource {
    val isCapturing: StateFlow<Boolean>
    val frames: Flow<GrayscaleFrame>
    fun stop()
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
