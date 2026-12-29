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
        var cancelCalls = 0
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
        override fun cancelPendingGestures() {
            cancelCalls++
        }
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

    @Test
    fun `incomplete calibration cannot enter RUNNING even with GAME_ACTIVE tag`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val partialDetector = object : DinoDetector {
            override fun reset() = Unit
            override fun analyze(frame: GrayscaleFrame): DetectionResult = DetectionResult(
                gameDetected = true,
                dinosaurDetected = false, // missing dino -> calibration.isReady == false
                obstacleCandidates = emptyList(),
                gameOverDetected = false,
                confidence = 0.90f,
                frameTimestampMs = frame.timestampMs,
                groundLineYNormalized = 0.68f,
                isDarkThemeFrame = false,
                diagnosticReason = "Partial match",
                statusTag = DetectionStatusTag.GAME_ACTIVE,
            )
        }
        var now = 60_000L
        val coordinator = DinoSessionCoordinator(
            detector = partialDetector,
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            isChromeForegroundProvider = { true },
            isAccessibilityConnectedProvider = { false },
            clockMs = { now },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        now += 50L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.framesAnalyzed == 1 }
        assertEquals(EngineState.CALIBRATING, coordinator.snapshot.value.engineState)
        assertFalse(coordinator.snapshot.value.calibration.isReady)
        coordinator.stopSession()
    }

    @Test
    fun `detector exception does not kill consumer and pauses safely after 3 consecutive errors`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var failCallsRemaining = 3
        val flakyDetector = object : DinoDetector {
            override fun reset() = Unit
            override fun analyze(frame: GrayscaleFrame): DetectionResult {
                if (failCallsRemaining > 0) {
                    failCallsRemaining--
                    throw IllegalStateException("Synthetic vision failure")
                }
                return FakeDetector().analyze(frame)
            }
        }
        var now = 70_000L
        val coordinator = DinoSessionCoordinator(
            detector = flakyDetector,
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            isChromeForegroundProvider = { true },
            isAccessibilityConnectedProvider = { false },
            clockMs = { now },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }

        repeat(3) { idx ->
            now = 70_100L + idx * 50L
            coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
            Thread.sleep(60)
        }

        awaitCondition { coordinator.snapshot.value.engineState == EngineState.PAUSED }
        assertEquals(EngineState.PAUSED, coordinator.snapshot.value.engineState)
        assertEquals(ErrorCode.INTERNAL_ERROR, coordinator.snapshot.value.activeError?.code)

        // Consumer must still be alive after resuming once the detector recovers.
        coordinator.resumeSession()
        awaitCondition { coordinator.shouldAcceptFrames() }
        now = 70_500L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.RUNNING }
        assertEquals(EngineState.RUNNING, coordinator.snapshot.value.engineState)
        coordinator.stopSession()
    }

    @Test
    fun `conflated mailbox releases displaced frames and increments droppedFrames accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var releasedCount = 0
        val slowDetector = object : DinoDetector {
            override fun reset() = Unit
            override fun analyze(frame: GrayscaleFrame): DetectionResult {
                Thread.sleep(80)
                return FakeDetector().analyze(frame)
            }
        }
        val coordinator = DinoSessionCoordinator(
            detector = slowDetector,
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            isChromeForegroundProvider = { true },
            isAccessibilityConnectedProvider = { false },
            clockMs = { 80_000L },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }

        for (i in 1..10) {
            val frame = GrayscaleFrame(
                width = 240,
                height = 180,
                timestampMs = 80_000L + i * 10L,
                luma = ByteArray(240 * 180),
                onRelease = { releasedCount++ },
            )
            coordinator.submitFrame(frame)
        }

        awaitCondition(timeoutMs = 2_000L) { releasedCount == 10 }
        assertEquals(10, releasedCount)
        assertTrue(
            "Expected droppedFrames > 0 when flooding slow consumer, got ${coordinator.snapshot.value.diagnostics.droppedFrames}",
            coordinator.snapshot.value.diagnostics.droppedFrames > 0,
        )
        coordinator.stopSession()
    }

    @Test
    fun `normal stop vs emergency stop preserve distinct semantics and invoke release callback once`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var releaseInvocations = 0
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            clockMs = { 90_000L },
            onReleaseCaptureRequested = { releaseInvocations++ },
        )

        // Normal Stop
        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        coordinator.stopSession(reasonMessage = "Normal stop")
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
        assertTrue(coordinator.snapshot.value.lastSessionStopped)
        assertFalse(coordinator.snapshot.value.lastStopWasEmergency)
        assertEquals(1, releaseInvocations)

        // Emergency Stop
        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        coordinator.emergencyStop("Emergency stop")
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
        assertTrue(coordinator.snapshot.value.lastSessionStopped)
        assertTrue(coordinator.snapshot.value.lastStopWasEmergency)
        assertEquals(2, releaseInvocations)
    }

    @Test
    fun `recordSession failure logs STORAGE_UNAVAILABLE in diagnostics without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val failingRepo = object : SessionRepository {
            override fun observeSessions(): Flow<Result<List<SessionRecord>>> = flowOf(Result.success(emptyList()))
            override suspend fun recordSession(record: SessionRecord): Result<Unit> =
                Result.failure(RuntimeException("Disk full"))
            override suspend fun clearAllSessions(): Result<Unit> = Result.success(Unit)
        }
        var now = 95_000L
        val coordinator = DinoSessionCoordinator(
            detector = FakeDetector(),
            sessionRepository = failingRepo,
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            isChromeForegroundProvider = { true },
            isAccessibilityConnectedProvider = { false },
            clockMs = { now },
        )

        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        now += 50L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.framesAnalyzed == 1 }

        coordinator.stopSession()
        awaitCondition {
            coordinator.snapshot.value.diagnostics.recentErrorCodes.contains(ErrorCode.STORAGE_UNAVAILABLE.wireCode)
        }
        assertTrue(
            coordinator.snapshot.value.diagnostics.recentErrorCodes.contains(ErrorCode.STORAGE_UNAVAILABLE.wireCode),
        )
    }

    @Test
    fun `onProjectionStarted from ERROR rejects transition and requests capture release`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var releases = 0
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            clockMs = { 98_000L },
            onReleaseCaptureRequested = { releases++ },
        )

        coordinator.onCaptureError(ErrorCode.CAPTURE_INTERRUPTED, "Simulated error")
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.ERROR }
        val releasesAfterError = releases

        coordinator.onProjectionStarted()
        awaitCondition { releases > releasesAfterError }
        assertEquals(EngineState.ERROR, coordinator.snapshot.value.engineState)
        assertFalse(coordinator.isCaptureActive())
        assertFalse(coordinator.shouldAcceptFrames())
    }

    @Test
    fun `losing Chrome foreground cancels pending gestures while transitioning to WAITING_FOR_CHROME`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expectedComponent = ComponentName(context, DinoAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            expectedComponent,
        )
        var chromeForeground = true
        var now = 99_000L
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
        awaitCondition { coordinator.shouldAcceptFrames() }
        now += 100L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.RUNNING }

        val cancelsBefore = fakeController.cancelCalls
        chromeForeground = false
        now += 100L
        coordinator.submitFrame(GrayscaleFrame(240, 180, now, ByteArray(240 * 180)))
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.WAITING_FOR_CHROME }
        assertTrue(fakeController.cancelCalls > cancelsBefore)

        coordinator.stopSession()
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
    }
}
