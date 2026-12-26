package com.example.domain

sealed interface TransitionResult {
    data class Allowed(val from: EngineState, val to: EngineState) : TransitionResult
    data class Rejected(val from: EngineState, val attempted: EngineState, val reason: String) : TransitionResult
}

/**
 * Explicit, deterministic state machine guarding every lifecycle transition.
 * Emergency stop is always allowed from any non-IDLE state.
 */
class EngineStateMachine(
    initialState: EngineState = EngineState.IDLE,
) {
    var currentState: EngineState = initialState
        private set

    fun canTransition(to: EngineState): Boolean {
        if (to == currentState) return true
        return allowedTransitions[currentState]?.contains(to) == true
    }

    fun transitionTo(to: EngineState): TransitionResult {
        val from = currentState
        if (from == to) return TransitionResult.Allowed(from, to)
        val allowed = allowedTransitions[from]?.contains(to) == true
        return if (allowed) {
            currentState = to
            TransitionResult.Allowed(from, to)
        } else {
            TransitionResult.Rejected(
                from = from,
                attempted = to,
                reason = "Illegal transition from ${from.name} to ${to.name}",
            )
        }
    }

    fun emergencyStop(): TransitionResult {
        val from = currentState
        return if (from == EngineState.IDLE) {
            TransitionResult.Allowed(from, EngineState.IDLE)
        } else {
            currentState = EngineState.STOPPING
            TransitionResult.Allowed(from, EngineState.STOPPING)
        }
    }

    companion object {
        val allowedTransitions: Map<EngineState, Set<EngineState>> = mapOf(
            EngineState.IDLE to setOf(
                EngineState.CHECKING_PERMISSIONS,
                EngineState.ERROR,
            ),
            EngineState.CHECKING_PERMISSIONS to setOf(
                EngineState.WAITING_FOR_CHROME,
                EngineState.CALIBRATING,
                EngineState.PAUSED,
                EngineState.STOPPING,
                EngineState.ERROR,
                EngineState.IDLE,
            ),
            EngineState.WAITING_FOR_CHROME to setOf(
                EngineState.CALIBRATING,
                EngineState.READY,
                EngineState.PAUSED,
                EngineState.STOPPING,
                EngineState.ERROR,
            ),
            EngineState.CALIBRATING to setOf(
                EngineState.READY,
                EngineState.RUNNING,
                EngineState.WAITING_FOR_CHROME,
                EngineState.PAUSED,
                EngineState.STOPPING,
                EngineState.ERROR,
            ),
            EngineState.READY to setOf(
                EngineState.RUNNING,
                EngineState.CALIBRATING,
                EngineState.WAITING_FOR_CHROME,
                EngineState.PAUSED,
                EngineState.STOPPING,
                EngineState.ERROR,
            ),
            EngineState.RUNNING to setOf(
                EngineState.PAUSED,
                EngineState.GAME_OVER,
                EngineState.WAITING_FOR_CHROME,
                EngineState.CALIBRATING,
                EngineState.STOPPING,
                EngineState.ERROR,
            ),
            EngineState.PAUSED to setOf(
                EngineState.CHECKING_PERMISSIONS,
                EngineState.WAITING_FOR_CHROME,
                EngineState.CALIBRATING,
                EngineState.READY,
                EngineState.RUNNING,
                EngineState.STOPPING,
                EngineState.ERROR,
            ),
            EngineState.GAME_OVER to setOf(
                EngineState.CALIBRATING,
                EngineState.RUNNING,
                EngineState.PAUSED,
                EngineState.WAITING_FOR_CHROME,
                EngineState.STOPPING,
                EngineState.ERROR,
            ),
            EngineState.STOPPING to setOf(
                EngineState.IDLE,
                EngineState.ERROR,
            ),
            EngineState.ERROR to setOf(
                EngineState.IDLE,
                EngineState.STOPPING,
                EngineState.CHECKING_PERMISSIONS,
            ),
        )
    }
}
