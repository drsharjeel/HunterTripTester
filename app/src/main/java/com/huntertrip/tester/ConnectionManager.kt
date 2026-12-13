package com.huntertrip.tester

/** Small, testable state model; callbacks are recorded as observed, not inferred from discovery. */
class ConnectionManager(private val onState: (State) -> Unit = {}) {
    enum class State { OBSERVING, SCANNING, CONNECTING, CONNECTED, DISCONNECTING, DISCONNECTED, FAILED }
    var state: State = State.OBSERVING; private set
    fun transition(next: State) {
        val allowed = when (state) {
            State.OBSERVING -> setOf(State.SCANNING, State.CONNECTING, State.DISCONNECTED)
            State.SCANNING -> setOf(State.OBSERVING, State.CONNECTING, State.DISCONNECTED, State.FAILED)
            State.CONNECTING -> setOf(State.CONNECTED, State.DISCONNECTING, State.DISCONNECTED, State.FAILED)
            State.CONNECTED -> setOf(State.DISCONNECTING, State.DISCONNECTED, State.FAILED)
            State.DISCONNECTING -> setOf(State.DISCONNECTED, State.FAILED)
            State.DISCONNECTED, State.FAILED -> setOf(State.OBSERVING, State.SCANNING, State.CONNECTING)
        }
        require(next == state || next in allowed) { "Invalid connection transition $state → $next" }
        state = next; onState(next)
    }
}
