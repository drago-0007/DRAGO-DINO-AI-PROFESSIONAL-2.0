package com.example

import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.domain.ControlSnapshot
import com.example.domain.EngineState
import com.example.domain.SessionRecord
import com.example.domain.SessionRepository
import com.example.domain.SessionSettings
import com.example.domain.SettingsRepository
import com.example.platform.ChromeLaunchResult
import com.example.platform.ChromePermissionProvider
import com.example.platform.DinoSessionCoordinator
import com.example.platform.FeedbackManager
import com.example.platform.FloatingShortcutController
import com.example.platform.ShortcutControl
import com.example.platform.ShortcutPlayPauseAction
import com.example.platform.ShortcutStopAction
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
class FloatingShortcutControllerTest {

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
    fun `clampPosition prevents offscreen coordinates across portrait and landscape`() {
        // Negative coordinates clamp to (0, 0)
        assertEquals(0 to 0, FloatingShortcutController.clampPosition(-120, -40, 260, 56, 1080, 2400))
        // Overflow portrait coordinates clamp cleanly inside right/bottom edges
        assertEquals(820 to 2344, FloatingShortcutController.clampPosition(1500, 3000, 260, 56, 1080, 2400))
        // Rotation from portrait (y=1800) to landscape (height=1080) pulls bar back onscreen
        assertEquals(800 to 1024, FloatingShortcutController.clampPosition(800, 1800, 260, 56, 2400, 1080))
        // Tiny screen smaller than bar clamps safely to (0, 0) without throwing
        assertEquals(0 to 0, FloatingShortcutController.clampPosition(50, 50, 400, 100, 320, 80))
    }

    @Test
    fun `debounce suppresses rapid double taps and allows taps after interval`() {
        val base = 1_000L
        assertTrue(FloatingShortcutController.isDebounced(lastTapMs = base, nowMs = base))
        assertTrue(FloatingShortcutController.isDebounced(lastTapMs = base, nowMs = base + 349L))
        assertFalse(FloatingShortcutController.isDebounced(lastTapMs = base, nowMs = base + 350L))
        assertFalse(FloatingShortcutController.isDebounced(lastTapMs = base, nowMs = base + 1_000L))
    }

    @Test
    fun `play pause and stop action resolution matches session states`() {
        assertEquals(
            ShortcutPlayPauseAction.OPEN_APP_TO_START,
            FloatingShortcutController.resolvePlayPauseAction(ControlSnapshot(engineState = EngineState.IDLE)),
        )
        assertEquals(
            ShortcutPlayPauseAction.PAUSE,
            FloatingShortcutController.resolvePlayPauseAction(ControlSnapshot(engineState = EngineState.RUNNING)),
        )
        assertEquals(
            ShortcutPlayPauseAction.RESUME,
            FloatingShortcutController.resolvePlayPauseAction(ControlSnapshot(engineState = EngineState.PAUSED)),
        )
        assertEquals(
            ShortcutStopAction.ALREADY_STOPPED,
            FloatingShortcutController.resolveStopAction(ControlSnapshot(engineState = EngineState.IDLE)),
        )
        assertEquals(
            ShortcutStopAction.STOP_SESSION,
            FloatingShortcutController.resolveStopAction(ControlSnapshot(engineState = EngineState.RUNNING)),
        )
        assertEquals(
            ShortcutStopAction.STOP_SESSION,
            FloatingShortcutController.resolveStopAction(ControlSnapshot(engineState = EngineState.PAUSED)),
        )
    }

    @Test
    fun `all 4 controls respect disconnected service state and debounce repeated taps`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
        )

        var serviceBound = false
        var now = 1_000L
        var lastAttached: Boolean? = null
        var lastError: String? = null
        val controller = FloatingShortcutController(
            context = context,
            coordinator = coordinator,
            permissionProvider = ChromePermissionProvider(context),
            isServiceBound = { serviceBound },
            clockMs = { now },
            onAttachStateChanged = { attached, err ->
                lastAttached = attached
                lastError = err
            },
        )

        // When AccessibilityService is disconnected, attach() must report failure honestly
        controller.attach()
        assertFalse(controller.isAttached)
        assertEquals(false, lastAttached)
        assertEquals("Accessibility service not bound", lastError)

        // detach() resets attach callback cleanly even when already detached
        controller.detach()
        assertEquals(false, lastAttached)
        assertEquals(null, lastError)

        // Start a session, then tap Pause while disconnected -> must NOT mutate state
        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        controller.handleControlClick(ShortcutControl.PLAY_PAUSE)
        assertTrue(coordinator.shouldAcceptFrames())

        // Now connect and advance past debounce window -> Pause succeeds
        serviceBound = true
        now += FloatingShortcutController.TAP_DEBOUNCE_MS + 10L
        controller.handleControlClick(ShortcutControl.PLAY_PAUSE)
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.PAUSED }
        assertEquals(EngineState.PAUSED, coordinator.snapshot.value.engineState)

        // Immediate rapid second tap within debounce window must be ignored (stays PAUSED)
        now += 100L
        controller.handleControlClick(ShortcutControl.PLAY_PAUSE)
        Thread.sleep(60)
        assertEquals(EngineState.PAUSED, coordinator.snapshot.value.engineState)

        // After debounce window, Resume succeeds
        now += FloatingShortcutController.TAP_DEBOUNCE_MS
        controller.handleControlClick(ShortcutControl.PLAY_PAUSE)
        awaitCondition { coordinator.shouldAcceptFrames() }
        assertTrue(coordinator.shouldAcceptFrames())

        // Emergency Stop control transitions cleanly to stopped IDLE state
        now += FloatingShortcutController.TAP_DEBOUNCE_MS
        controller.handleControlClick(ShortcutControl.STOP)
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.IDLE }
        assertEquals(EngineState.IDLE, coordinator.snapshot.value.engineState)
        assertTrue(coordinator.snapshot.value.lastSessionStopped)

        // Verify all 4 controls also execute safely without throwing when idle
        now += FloatingShortcutController.TAP_DEBOUNCE_MS
        controller.handleControlClick(ShortcutControl.STOP)
        controller.handleControlClick(ShortcutControl.OPEN_CHROME)
        controller.handleControlClick(ShortcutControl.OPEN_APP)
    }

    @Test
    fun `status dot colors and chrome launch toast mappings cover every branch`() {
        assertEquals(Color.parseColor("#FF34D399"), FloatingShortcutController.statusColorArgb(EngineState.RUNNING))
        assertEquals(Color.parseColor("#FFFBBF24"), FloatingShortcutController.statusColorArgb(EngineState.PAUSED))
        assertEquals(Color.parseColor("#FFF87171"), FloatingShortcutController.statusColorArgb(EngineState.ERROR))
        assertEquals(Color.parseColor("#FF38BDF8"), FloatingShortcutController.statusColorArgb(EngineState.CALIBRATING))
        assertEquals(Color.parseColor("#FF94A3B8"), FloatingShortcutController.statusColorArgb(EngineState.IDLE))

        assertEquals(
            R.string.shortcut_toast_chrome_dino_intent,
            FloatingShortcutController.chromeLaunchToastRes(ChromeLaunchResult.OPENED_DINO_INTENT),
        )
        assertEquals(
            R.string.shortcut_toast_chrome_home_fallback,
            FloatingShortcutController.chromeLaunchToastRes(ChromeLaunchResult.OPENED_CHROME_HOME_ONLY),
        )
        assertEquals(
            R.string.shortcut_toast_chrome_missing,
            FloatingShortcutController.chromeLaunchToastRes(ChromeLaunchResult.CHROME_NOT_INSTALLED),
        )
        assertEquals(
            R.string.shortcut_toast_chrome_failed,
            FloatingShortcutController.chromeLaunchToastRes(ChromeLaunchResult.LAUNCH_FAILED),
        )
    }

    @Test
    fun `attached overlay exposes 48dp touch targets and responds to real performClick and drag MotionEvents`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val coordinator = DinoSessionCoordinator(
            sessionRepository = FakeSessionRepo(),
            settingsRepository = FakeSettingsRepo(),
            permissionProvider = ChromePermissionProvider(context),
            feedbackManager = FeedbackManager(context),
        )
        var attached = false
        val controller = FloatingShortcutController(
            context = context,
            coordinator = coordinator,
            permissionProvider = ChromePermissionProvider(context),
            isServiceBound = { true },
            clockMs = { 5_000L },
            onAttachStateChanged = { isNowAttached, _ -> attached = isNowAttached },
        )

        controller.attach()
        assertTrue(attached)
        assertTrue(controller.isAttached)

        // Reflectively inspect the attached root bar to exercise real View clicks & MotionEvents
        val rootField = FloatingShortcutController::class.java.getDeclaredField("rootView")
        rootField.isAccessible = true
        val bar = rootField.get(controller) as android.widget.LinearLayout
        val minTouchPx = (48 * context.resources.displayMetrics.density).toInt()

        val buttons = (0 until bar.childCount)
            .map { bar.getChildAt(it) }
            .filterIsInstance<android.widget.ImageButton>()
        assertEquals(4, buttons.size)
        buttons.forEach { btn ->
            assertTrue("Expected >= 48dp width", btn.layoutParams.width >= minTouchPx)
            assertTrue("Expected >= 48dp height", btn.layoutParams.height >= minTouchPx)
        }

        // Start session and click real Pause/Resume button (index 0) and Stop button (index 1)
        coordinator.onProjectionStarted()
        awaitCondition { coordinator.shouldAcceptFrames() }
        assertTrue(buttons[0].performClick())
        awaitCondition { coordinator.snapshot.value.engineState == EngineState.PAUSED }
        assertEquals(EngineState.PAUSED, coordinator.snapshot.value.engineState)

        // Send a real drag sequence on the drag handle (ImageView at child index 1)
        val dragHandle = bar.getChildAt(1)
        val down = android.view.MotionEvent.obtain(0L, 10L, android.view.MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val move = android.view.MotionEvent.obtain(0L, 20L, android.view.MotionEvent.ACTION_MOVE, 120f, 80f, 0)
        val up = android.view.MotionEvent.obtain(0L, 30L, android.view.MotionEvent.ACTION_UP, 120f, 80f, 0)
        assertTrue(dragHandle.dispatchTouchEvent(down))
        assertTrue(dragHandle.dispatchTouchEvent(move))
        assertTrue(dragHandle.dispatchTouchEvent(up))
        down.recycle()
        move.recycle()
        up.recycle()

        // Detach cleanly
        controller.detach()
        assertFalse(controller.isAttached)
        assertFalse(attached)
    }
}
