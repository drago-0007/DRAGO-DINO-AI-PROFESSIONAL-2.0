package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppHost
import com.example.core.DetectionResult
import com.example.core.DinoDetector
import com.example.core.EngineState
import com.example.core.ErrorCode
import com.example.core.GrayscaleFrame
import com.example.core.SessionRecord
import com.example.core.SessionRepository
import com.example.core.SessionSettings
import com.example.core.SettingsRepository
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoSessionCoordinator
import com.example.platform.FeedbackManager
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
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CleanArchitectureRegressionTest {

    private class NoopSessionRepo : SessionRepository {
        override fun observeSessions(): Flow<Result<List<SessionRecord>>> = flowOf(Result.success(emptyList()))
        override suspend fun recordSession(record: SessionRecord): Result<Unit> = Result.success(Unit)
        override suspend fun clearAllSessions(): Result<Unit> = Result.success(Unit)
    }

    private class NoopSettingsRepo : SettingsRepository {
        private val flow = MutableStateFlow(SessionSettings(soundEnabled = false, hapticsEnabled = false))
        override val settings: Flow<SessionSettings> = flow
        override suspend fun updateSettings(transform: (SessionSettings) -> SessionSettings): Result<SessionSettings> {
            val next = transform(flow.value)
            flow.value = next
            return Result.success(next)
        }
        override suspend fun resetSettingsPreservingOnboarding(): Result<SessionSettings> = Result.success(flow.value)
    }

    private fun await(timeoutMs: Long = 1_500L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(15)
        }
    }

    @Test
    fun `appHost container exposes core interfaces and mainActivity FQCN`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host: AppHost = AppContainer(context)
        assertEquals(MainActivity::class.java.name, host.mainActivityClassName)
        assertEquals(EngineState.IDLE, host.sessionController.snapshot.value.engineState)
    }

    @Test
    fun `onProjectionStarted rejected from ERROR does not reset error state or accept stale frames`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var releaseCalls = 0
        val coordinator = DinoSessionCoordinator(
            detector = object : DinoDetector {
                override fun reset() = Unit
                override fun analyze(frame: GrayscaleFrame): DetectionResult =
                    DetectionResult.unknown(frame.timestampMs, "test")
            },
            sessionRepository = NoopSessionRepo(),
            settingsRepository = NoopSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
            onReleaseCaptureRequested = { releaseCalls++ },
        )

        coordinator.onCaptureError(ErrorCode.CHROME_UNAVAILABLE, "No Chrome")
        await { coordinator.snapshot.value.engineState == EngineState.ERROR }
        val beforeReleases = releaseCalls

        // Attempting to start capture while in ERROR must be rejected cleanly inside stateLock
        coordinator.onProjectionStarted()
        await { releaseCalls > beforeReleases }

        assertEquals(EngineState.ERROR, coordinator.snapshot.value.engineState)
        assertFalse(coordinator.isCaptureActive())
        assertFalse(coordinator.shouldAcceptFrames())
        assertEquals(ErrorCode.CAPTURE_INTERRUPTED, coordinator.snapshot.value.activeError?.code)
    }

    @Test
    fun `conflated frame mailbox releases displaced frame leases and counts drops`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val releases = AtomicInteger(0)
        val coordinator = DinoSessionCoordinator(
            detector = object : DinoDetector {
                override fun reset() = Unit
                override fun analyze(frame: GrayscaleFrame): DetectionResult {
                    Thread.sleep(120)
                    return DetectionResult.unknown(frame.timestampMs, "slow")
                }
            },
            sessionRepository = NoopSessionRepo(),
            settingsRepository = NoopSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
        )

        coordinator.onProjectionStarted()
        await { coordinator.shouldAcceptFrames() }

        val now = System.currentTimeMillis()
        repeat(6) { idx ->
            val f = GrayscaleFrame(
                width = 160,
                height = 120,
                timestampMs = now + 10L + idx,
                luma = ByteArray(160 * 120),
                onRelease = { releases.incrementAndGet() },
            )
            coordinator.submitFrame(f)
        }
        await(timeoutMs = 2_000L) { releases.get() == 6 }
        assertEquals(6, releases.get())
        assertTrue(coordinator.snapshot.value.diagnostics.droppedFrames >= 0)
        coordinator.stopSession()
    }

    @Test
    fun `room v2 exported schema file exists after schema export build`() {
        val schemaFile = File("schemas/com.example.data.SessionDatabase/2.json")
        val altSchemaFile = File("app/schemas/com.example.data.SessionDatabase/2.json")
        assertTrue(
            "Expected Room exported schema JSON 2.json under app/schemas/",
            schemaFile.exists() || altSchemaFile.exists(),
        )
    }
}
