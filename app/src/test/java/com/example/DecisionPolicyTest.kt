package com.example

import com.example.domain.ControlMode
import com.example.domain.DecisionPolicy
import com.example.domain.DetectionResult
import com.example.domain.DetectionStatusTag
import com.example.domain.DinoAction
import com.example.domain.EngineState
import com.example.domain.ObstacleCandidate
import com.example.domain.ObstacleType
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
        obstacleType: ObstacleType = ObstacleType.CACTUS,
        obstacleConfidence: Float = 0.82f,
        gameOver: Boolean = false,
        gameOverConfidence: Float = 0.85f,
        restartX: Float? = 0.50f,
        restartY: Float? = 0.48f,
    ): DetectionResult = DetectionResult(
        gameDetected = true,
        dinosaurDetected = true,
        obstacleCandidates = obstacleDist?.let {
            listOf(
                ObstacleCandidate(
                    normalizedLeft = 0.28f,
                    normalizedRight = 0.34f,
                    normalizedTop = if (obstacleType == ObstacleType.BIRD) 0.50f else 0.58f,
                    normalizedBottom = if (obstacleType == ObstacleType.BIRD) 0.56f else 0.68f,
                    distanceFromDino = it,
                    type = obstacleType,
                    confidence = obstacleConfidence,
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
        gameOverConfidence = if (gameOver) gameOverConfidence else 0f,
        restartButtonNormalizedX = if (gameOver) restartX else null,
        restartButtonNormalizedY = if (gameOver) restartY else null,
    )

    @Test
    fun `blocks all actions when emergency stop is active`() {
        val policy = DecisionPolicy()
        val out = policy.evaluate(
            engineState = EngineState.RUNNING,
            controlMode = ControlMode.ASSISTED_GESTURE,
            settings = SessionSettings(),
            chromeInForeground = true,
            detection = activeDetection(timestampMs = 1_000L),
            nowMs = 1_050L,
            emergencyStopped = true,
        )
        assertEquals(DinoAction.NONE, out.action)
    }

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
        assertFalse(policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, low, 1_020L).shouldPauseLowConfidence)
        assertFalse(policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, low.copy(frameTimestampMs = 1_100L), 1_120L).shouldPauseLowConfidence)
        assertTrue(policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, low.copy(frameTimestampMs = 1_200L), 1_220L).shouldPauseLowConfidence)
    }

    @Test
    fun `holds action on uncertain obstacle classification`() {
        val policy = DecisionPolicy()
        val out = policy.evaluate(
            engineState = EngineState.RUNNING,
            controlMode = ControlMode.ASSISTED_GESTURE,
            settings = SessionSettings(),
            chromeInForeground = true,
            detection = activeDetection(1_000L, obstacleType = ObstacleType.UNKNOWN_OBSTACLE, obstacleConfidence = 0.35f),
            nowMs = 1_020L,
        )
        assertEquals(DinoAction.NONE, out.action)
    }

    @Test
    fun `enforces cooldown and duplicate prevention`() {
        val policy = DecisionPolicy()
        val settings = SessionSettings(minActionCooldownMs = 300L)
        assertEquals(
            DinoAction.JUMP,
            policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_000L, obstacleDist = 0.14f), 1_020L).action,
        )
        assertEquals(
            DinoAction.NONE,
            policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_150L, obstacleDist = 0.12f), 1_170L).action,
        )
        assertEquals(
            DinoAction.NONE,
            policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_400L, obstacleDist = 0.14f), 1_420L).action,
        )
    }

    @Test
    fun `auto restart defaults off and requires confirmed restart button when enabled`() {
        val policy = DecisionPolicy()
        val defaults = SessionSettings()
        assertFalse(defaults.autoRestartEnabled)

        assertEquals(
            DinoAction.NONE,
            policy.evaluate(EngineState.GAME_OVER, ControlMode.ASSISTED_GESTURE, defaults, true, activeDetection(2_000L, obstacleDist = null, gameOver = true), 2_020L).action,
        )

        val autoOn = defaults.copy(autoRestartEnabled = true)
        // Missing restart button coordinates must block auto restart safely
        assertEquals(
            DinoAction.NONE,
            policy.evaluate(EngineState.GAME_OVER, ControlMode.ASSISTED_GESTURE, autoOn, true, activeDetection(2_100L, obstacleDist = null, gameOver = true, restartX = null, restartY = null), 2_120L).action,
        )
        assertEquals(
            DinoAction.NONE,
            policy.evaluate(EngineState.GAME_OVER, ControlMode.ASSISTED_GESTURE, autoOn, true, activeDetection(2_200L, obstacleDist = null, gameOver = true), 2_220L).action,
        )
        assertEquals(
            DinoAction.NONE,
            policy.evaluate(EngineState.GAME_OVER, ControlMode.ASSISTED_GESTURE, autoOn, true, activeDetection(2_300L, obstacleDist = null, gameOver = true), 2_320L).action,
        )
        assertEquals(
            DinoAction.RESTART_TAP,
            policy.evaluate(EngineState.GAME_OVER, ControlMode.ASSISTED_GESTURE, autoOn, true, activeDetection(2_400L, obstacleDist = null, gameOver = true), 2_420L).action,
        )
    }

    @Test
    fun `ducks bird and enforces max actions per second`() {
        val policy = DecisionPolicy(maxActionsPerSecond = 2)
        val settings = SessionSettings(minActionCooldownMs = 180L)
        val bird = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_000L, obstacleDist = 0.10f, obstacleType = ObstacleType.BIRD), 1_010L)
        val cactus = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_250L, obstacleDist = 0.18f, obstacleType = ObstacleType.CACTUS), 1_260L)
        val capped = policy.evaluate(EngineState.RUNNING, ControlMode.ASSISTED_GESTURE, settings, true, activeDetection(1_550L, obstacleDist = 0.15f, obstacleType = ObstacleType.CACTUS), 1_560L)
        assertEquals(DinoAction.DUCK, bird.action)
        assertEquals(DinoAction.JUMP, cactus.action)
        assertEquals(DinoAction.NONE, capped.action)
    }
}
