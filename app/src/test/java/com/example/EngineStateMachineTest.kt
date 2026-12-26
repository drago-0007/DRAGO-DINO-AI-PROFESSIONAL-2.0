package com.example

import com.example.domain.EngineState
import com.example.domain.EngineStateMachine
import com.example.domain.TransitionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineStateMachineTest {

    @Test
    fun `happy path lifecycle transitions succeed`() {
        val sm = EngineStateMachine()
        assertEquals(EngineState.IDLE, sm.currentState)
        assertTrue(sm.transitionTo(EngineState.CHECKING_PERMISSIONS) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.WAITING_FOR_CHROME) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.CALIBRATING) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.READY) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.RUNNING) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.PAUSED) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.RUNNING) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.GAME_OVER) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.STOPPING) is TransitionResult.Allowed)
        assertTrue(sm.transitionTo(EngineState.IDLE) is TransitionResult.Allowed)
    }

    @Test
    fun `illegal transitions are rejected without mutating state`() {
        val sm = EngineStateMachine(EngineState.IDLE)
        val jumpToRun = sm.transitionTo(EngineState.RUNNING)
        assertTrue(jumpToRun is TransitionResult.Rejected)
        assertEquals(EngineState.IDLE, sm.currentState)

        sm.transitionTo(EngineState.CHECKING_PERMISSIONS)
        sm.transitionTo(EngineState.WAITING_FOR_CHROME)
        val illegalGameOver = sm.transitionTo(EngineState.GAME_OVER)
        assertTrue(illegalGameOver is TransitionResult.Rejected)
        assertEquals(EngineState.WAITING_FOR_CHROME, sm.currentState)
    }

    @Test
    fun `emergency stop works from every active state`() {
        for (state in EngineState.entries) {
            val sm = EngineStateMachine(state)
            val result = sm.emergencyStop()
            assertTrue("Expected emergency stop allowed from $state", result is TransitionResult.Allowed)
            if (state == EngineState.IDLE) {
                assertEquals(EngineState.IDLE, sm.currentState)
            } else {
                assertEquals(EngineState.STOPPING, sm.currentState)
                assertTrue(sm.transitionTo(EngineState.IDLE) is TransitionResult.Allowed)
            }
        }
    }

    @Test
    fun `repeated 25 start-stop cycles remain clean`() {
        val sm = EngineStateMachine()
        repeat(25) {
            assertTrue(sm.transitionTo(EngineState.CHECKING_PERMISSIONS) is TransitionResult.Allowed)
            assertTrue(sm.transitionTo(EngineState.CALIBRATING) is TransitionResult.Allowed)
            assertTrue(sm.transitionTo(EngineState.RUNNING) is TransitionResult.Allowed)
            assertTrue(sm.transitionTo(EngineState.PAUSED) is TransitionResult.Allowed)
            assertTrue(sm.emergencyStop() is TransitionResult.Allowed)
            assertTrue(sm.transitionTo(EngineState.IDLE) is TransitionResult.Allowed)
            assertEquals(EngineState.IDLE, sm.currentState)
        }
    }
}
