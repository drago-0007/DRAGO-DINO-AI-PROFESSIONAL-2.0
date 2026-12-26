package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.EngineState
import com.example.domain.SessionRecord
import com.example.domain.SessionRepository
import com.example.domain.SessionSettings
import com.example.domain.SettingsRepository
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoSessionCoordinator
import com.example.platform.FeedbackManager
import com.example.vision.GrayscaleFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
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
}
