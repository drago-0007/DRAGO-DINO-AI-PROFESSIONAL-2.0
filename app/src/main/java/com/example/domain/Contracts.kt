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
    fun performJump(onResult: (Boolean) -> Unit = {})
    fun performDuck(durationMs: Long = 260L, onResult: (Boolean) -> Unit = {})
    fun performRestartTap(onResult: (Boolean) -> Unit = {})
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
