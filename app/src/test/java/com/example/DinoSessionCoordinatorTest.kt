package com.example

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DinoDetector
import com.example.domain.EngineState
import com.example.domain.ErrorCode
import com.example.domain.GameController
import com.example.domain.ObstacleCandidate
import com.example.domain.ObstacleType
import com.example.domain.SessionRecord
import com.example.domain.SessionRepository
import com.example.domain.SessionSettings
import com.example.domain.SettingsRepository
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoAccessibilityService
import com.example.platform.DinoSessionCoordinator
import com.example.platform.FeedbackManager
import com.example.vision.GrayscaleFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DinoSessionCoordinatorTest {

    private class FakeSessionRepo : SessionRepository {
        val saved = mutableListOf<SessionRecord>()
        override fun observeSessions(): Flow<Result<List<SessionRecord>>> = flowOf(Result.success(saved.toList()))
        override suspend fun recordSession(record: SessionRecord): Result<Unit> {
            saved.add(record)
            return Result.success(Unit)
        }
        override suspend fun clearAllSessions(): Result<Unit> {
            saved.clear()
            return Result.success(Unit)
        }
    }

    private class FakeSettingsRepo : SettingsRepository {
        private val state = MutableStateFlow(SessionSettings(soundEnabled = false, hapticsEnabled = false))
        override val settings: Flow<SessionSettings> = state
        override suspend fun updateSettings(transform: (SessionSettings) -> SessionSettings): Result<SessionSettings> {
            val next = transform(state.value)
            state.value = next
            return Result.success(next)
        }
        override suspend fun resetSettingsPreservingOnboarding(): Result<SessionSettings> = Result.success(state.value)
    }

    private class FakeDetector : DinoDetector {
        override fun reset() = Unit
        override fun analyze(frame: GrayscaleFrame): DetectionResult = DetectionResult(
            gameDetected = true,
            dinosaurDetected = true,
            obstacleCandidates = listOf(
                ObstacleCandidate(
                    normalizedLeft = 0.25f,
                    normalizedRight = 0.30f,
                    normalizedTop = 0.55f,
                    normalizedBottom = 0.66f,
                    distanceFromDino = 0.12f,
                    type = ObstacleType.CACTUS,
                    confidence = 0.90f,
                ),
            ),
            gameOverDetected = false,
            confidence = 0.92f,
            frameTimestampMs = frame.timestampMs,
            groundLineYNormalized = 0.68f,
            isDarkThemeFrame = false,
            diagnosticReason = "Synthetic cactus",
            statusTag = DetectionStatusTag.GAME_ACTIVE,
        )
    }

    private class FakeController(var nextResult: Boolean) : GameController {
        var calls = 0
        override fun isReadyForGestures(): Boolean = true
        override fun performJump(normalizedX: Float, normalizedY: Float, onResult: (Boolean) -> Unit) {
            calls++
            onResult(nextResult)
        }
        override fun performDuck(
            normalizedX: Float,
            normalizedStartY: Float,
            normalizedEndY: Float,
            durationMs: Long,
            onResult: (Boolean) -> Unit,
        ) = onResult(nextResult)
        override fun performRestartTap(normalizedX: Float, normalizedY: Float, onResult: (Boolean) -> Unit) =
            onResult(nextResult)
        override fun cancelPendingGestures() = Unit
    }

    private fun awaitCondition(timeoutMs: Long = 1_500L, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            Thread.sleep(15)
        }
    }

    @Test
    fun `pause rejects frames immediately and emergency stop transitions safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            clockMs = { 10_000L },
        )

        assertFalse(coordinator.shouldAcceptFrames())
        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        assertTrue(coordinator.shouldAcceptFrames())

        coordinator.pauseSession("User paused")
        assertFalse(coordinator.shouldAcceptFrames())
        assertFalse(coordinator.submitFrame(GrayscaleFrame(240, 180, 10_100L, ByteArray(240 * 180))))
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.PAUSED }
        assertEquals(EngineState.PAUSED, coordinator.snapshot.value.engineState)

        coordinator.emergencyStop("Test emergency stop")
        assertFalse(coordinator.shouldAcceptFrames())
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
        assertEquals(EngineState.IDLE, coordinator.snapshot.value.engineState)
    }

    @Test
    fun `projection denial sets error and dismiss returns cleanly to idle`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            clockMs = { 20_000L },
        )

        coordinator.onProjectionDenied()
        awaitCondition { coordinator.snapshot.value.activeError != null }
        assertEquals(EngineState.IDLE, coordinator.snapshot.value.engineState)
        assertEquals(ErrorCode.PERMISSION_DENIED, coordinator.snapshot.value.activeError?.code)

        coordinator.dismissError()
        awaitCondition { coordinator.snapshot.value.activeError == null }
        assertEquals(EngineState.IDLE, coordinator.snapshot.value.engineState)
    }

    @Test
    fun `gesturesSent increments only when gesture callback succeeds`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedComponent = ComponentName(context, DinoAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            expectedComponent,
        )
        var now = 30_000L
        val fakeController = FakeController(nextResult = false)
        val coordinator = DinoSessionCoordinator(
            detector = FakeDetector(),
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            controllerProvider = { fakeController },
            isChromeForegroundProvider = { true },
            isAccessibilityConnectedProvider = { true },
            clockMs = { now },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }

        // First jump rejected by callback -> gesturesSent must stay 0
        now = 30_100L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { fakeController.calls >= 1 }
        assertEquals(1, fakeController.calls)
        assertEquals(0, coordinator.snapshot.value.gesturesSent)

        // Second jump after cooldown succeeds -> gesturesSent becomes 1
        fakeController.nextResult = true
        now = 30_900L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.gesturesSent == 1 }
        assertEquals(2, fakeController.calls)
        assertEquals(1, coordinator.snapshot.value.gesturesSent)

        coordinator.stopSession()
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
    }

    @Test
    fun `effectiveControlMode stays MANUAL_ASSIST when setting is enabled but service is unbound`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedComponent = ComponentName(context, DinoAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            expectedComponent,
        )
        var bound = false
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            isAccessibilityConnectedProvider = { bound },
        )

        assertEquals(com.example.domain.ControlMode.MANUAL_ASSIST, coordinator.effectiveControlMode())
        bound = true
        assertEquals(com.example.domain.ControlMode.ASSISTED_GESTURE, coordinator.effectiveControlMode())
    }

    @Test
    fun `WAITING_FOR_CHROME transitions cleanly to RUNNING when Chrome enters foreground`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var chromeForeground = false
        var now = 50_000L
        val fakeController = FakeController(nextResult = true)
        val coordinator = DinoSessionCoordinator(
            detector = FakeDetector(),
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            controllerProvider = { fakeController },
            isChromeForegroundProvider = { chromeForeground },
            isAccessibilityConnectedProvider = { true },
            clockMs = { now },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.WAITING_FOR_CHROME }
        assertEquals(EngineState.WAITING_FOR_CHROME, coordinator.snapshot.value.engineState)

        // Switching to Chrome and receiving a GAME_ACTIVE frame must NOT get stuck in WAITING_FOR_CHROME
        chromeForeground = true
        now = 50_200L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.RUNNING }
        assertEquals(EngineState.RUNNING, coordinator.snapshot.value.engineState)
        awaitCondition { coordinator.snapshot.value.gesturesSent == 1 }
        assertEquals(1, coordinator.snapshot.value.gesturesSent)

        coordinator.stopSession()
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
    }

    @Test
    fun `stop sets lastSessionStopped, duplicate emergencyStop is idempotent, and start resets flag`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sessionRepo = FakeSessionRepo()
        val coordinator = DinoSessionCoordinator(
            sessionRepository = sessionRepo,
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            clockMs = { 40_000L },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        assertFalse(coordinator.snapshot.value.lastSessionStopped)

        coordinator.emergencyStop("First stop")
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
        assertTrue(coordinator.snapshot.value.lastSessionStopped)
        val savedCountAfterFirstStop = sessionRepo.saved.size

        // Repeated emergency stop while already IDLE must be a safe no-op
        coordinator.emergencyStop("Duplicate stop")
        Thread.sleep(60)
        assertEquals(EngineState.IDLE, coordinator.snapshot.value.engineState)
        assertTrue(coordinator.snapshot.value.lastSessionStopped)
        assertEquals(savedCountAfterFirstStop, sessionRepo.saved.size)

        // Starting a new session clears the stopped flag immediately
        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        assertFalse(coordinator.snapshot.value.lastSessionStopped)
    }
}
