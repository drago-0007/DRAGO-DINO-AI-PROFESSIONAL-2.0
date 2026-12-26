package com.example

import com.example.domain.ControlMode
import com.example.domain.DecisionPolicy
import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DinoAction
import com.example.domain.EngineState
import com.example.domain.ObstacleCandidate
import com.example.domain.SessionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionPolicyTest {

    private fun activeDetection(
        timestampMs: Long,
        confidence: Float = 0.85f,
        obstacleDist: Float? = 0.14f,
        isAerial: Boolean = false,
        gameOver: Boolean = false,
    ): DetectionResult = DetectionResult(
        gameDetected = true,
        dinosaurDetected = true,
        obstacleCandidates = obstacleDist?.let {
            listOf(
                ObstacleCandidate(
                    normalizedLeft = 0.28f,
                    normalizedRight = 0.32f,
                    normalizedTop = if (isAerial) 0.50f else 0.58f,
                    normalizedBottom = if (isAerial) 0.56f else 0.68f,
                    distanceFromDino = it,
                    isAerial = isAerial,
                ),
            )
        } ?: emptyList(),
        gameOverDetected = gameOver,
        confidence = confidence,
        frameTimestampMs = timestampMs,
        groundLineYNormalized = 0.70f,
        isDarkThemeFrame = false,
        diagnosticReason = "test",
        statusTag = if (gameOver) DetectionStatusTag.GAME_OVER else DetectionStatusTag.GAME_ACTIVE,
    )

    @Test
    fun `blocks action when Chrome is not foreground`() {
        val policy = DecisionPolicy()
        val out = policy.evaluate(
            engineState = EngineState.RUNNING,
            controlMode = ControlMode.ASSISTED_GESTURE,
            settings = SessionSettings(),
            chromeInForeground = false,
            detection = activeDetection(timestampMs = 1_000L),
            nowMs = 1_050L,
        )
        assertEquals(DinoAction.NONE, out.action)
        assertFalse(out.shouldPauseLowConfidence)
    }

    @Test
    fun `pauses on stale frame`() {
        val policy = DecisionPolicy(maxFrameAgeMs = 400L)
        val out = policy.evaluate(
            engineState = EngineState.RUNNING,
            controlMode = ControlMode.ASSISTED_GESTURE,
            settings = SessionSettings(),
            chromeInForeground = true,
            detection = activeDetection(timestampMs = 1_000L),
            nowMs = 2_000L,
        )
        assertEquals(DinoAction.NONE, out.action)
        assertTrue(out.shouldPauseLowConfidence)
    }

    @Test
    fun `pauses safely after sustained low confidence`() {
        val policy = DecisionPolicy(consecutiveLowConfidenceToPause = 3)
        val settings = SessionSettings()
        val low = activeDetection(timestampMs = 1_000L, confidence = 0.25f)
        val r1 = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, low, 1_020L)
        val r2 = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, low.copy(frameTimestampMs = 1_100L), 1_120L)
        val r3 = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, low.copy(frameTimestampMs = 1_200L), 1_220L)
        assertFalse(r1.shouldPauseLowConfidence)
        assertFalse(r2.shouldPauseLowConfidence)
        assertTrue(r3.shouldPauseLowConfidence)
    }

    @Test
    fun `enforces cooldown and duplicate prevention`() {
        val policy = DecisionPolicy()
        val settings = SessionSettings(minActionCooldownMs = 300L)
        val first = policy.evaluate(
            EngineState.RUNNING,
            ControlMode.ASSISTED_GESTURE,
            settings,
            true,
            activeDetection(timestampMs = 1_000L, obstacleDist = 0.14f),
            1_020L,
        )
        assertEquals(DinoAction.JUMP, first.action)

        val insideCooldown = policy.evaluate(
            EngineState.RUNNING,
            ControlMode.ASSISTED_GESTURE,
            settings,
            true,
            activeDetection(timestampMs = 1_150L, obstacleDist = 0.12f),
            1_170L,
        )
        assertEquals(DinoAction.NONE, insideCooldown.action)

        val duplicateAfterCooldown = policy.evaluate(
            EngineState.RUNNING,
            ControlMode.ASSISTED_GESTURE,
            settings,
            true,
            activeDetection(timestampMs = 1_400L, obstacleDist = 0.14f),
            1_420L,
        )
        assertEquals(DinoAction.NONE, duplicateAfterCooldown.action)
    }

    @Test
    fun `auto restart defaults off and ducks aerial obstacle`() {
        val policy = DecisionPolicy()
        val defaults = SessionSettings()
        assertFalse(defaults.autoRestartEnabled)

        val gameOverOut = policy.evaluate(
            EngineState.GAME_OVER,
            ControlMode.ASSISTED_GESTURE,
            defaults,
            true,
            activeDetection(timestampMs = 2_000L, obstacleDist = null, gameOver = true),
            2_030L,
        )
        assertEquals(DinoAction.NONE, gameOverOut.action)

        val aerialOut = policy.evaluate(
            EngineState.RUNNING,
            ControlMode.ASSISTED_GESTURE,
            defaults,
            true,
            activeDetection(timestampMs = 2_500L, obstacleDist = 0.13f, isAerial = true),
            2_530L,
        )
        assertEquals(DinoAction.DUCK, aerialOut.action)
    }

    @Test
    fun `enforces max actions per second rate cap`() {
        val policy = DecisionPolicy(maxActionsPerSecond = 2)
        val settings = SessionSettings(minActionCooldownMs = 180L)
        val a1 = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_000L, obstacleDist = 0.10f), 1_010L)
        val a2 = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_250L, obstacleDist = 0.18f), 1_260L)
        val a3 = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_550L, obstacleDist = 0.15f), 1_560L)
        assertEquals(DinoAction.JUMP, a1.action)
        assertEquals(DinoAction.JUMP, a2.action)
        assertEquals(DinoAction.NONE, a3.action)
    }
}
