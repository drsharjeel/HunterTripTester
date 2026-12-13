package com.huntertrip.tester

/** Platform-independent remote GATT lifecycle model, keyed by an attempt generation. */
class RemoteGattLifecycle {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, DISCOVERING_SERVICES, SERVICES_DISCOVERED, FAILED, DISCONNECTING, CLOSED }

    data class Snapshot(val state: State, val generation: Long, val attempt: Int, val startedAtMs: Long?, val connectedAtMs: Long?, val failure: String?)

    companion object { const val MAX_MANUAL_ATTEMPTS = 3 }

    private var value = Snapshot(State.DISCONNECTED, 0, 0, null, null, null)

    @Synchronized fun snapshot(): Snapshot = value.copy()

    /** Starts one user initiated attempt; retries remain explicit user actions and are bounded. */
    @Synchronized fun begin(nowMs: Long): Snapshot? {
        if (value.state in setOf(State.CONNECTING, State.CONNECTED, State.DISCOVERING_SERVICES, State.DISCONNECTING)) return null
        val failedSequence = value.failure != null
        if (failedSequence && value.attempt >= MAX_MANUAL_ATTEMPTS) return null
        val attempt = if (failedSequence) value.attempt + 1 else 1
        value = Snapshot(State.CONNECTING, value.generation + 1, attempt, nowMs, null, null)
        return value
    }

    @Synchronized fun connected(generation: Long, nowMs: Long): Boolean {
        if (!current(generation, State.CONNECTING)) return false
        value = value.copy(state = State.CONNECTED, connectedAtMs = nowMs)
        return true
    }

    @Synchronized fun discovering(generation: Long): Boolean {
        if (!current(generation, State.CONNECTED)) return false
        value = value.copy(state = State.DISCOVERING_SERVICES)
        return true
    }

    @Synchronized fun discovered(generation: Long): Boolean {
        if (!current(generation, State.DISCOVERING_SERVICES)) return false
        value = value.copy(state = State.SERVICES_DISCOVERED)
        return true
    }

    @Synchronized fun failed(generation: Long, reason: String): Boolean {
        if (generation != value.generation || value.state in setOf(State.CLOSED, State.DISCONNECTED, State.FAILED)) return false
        value = value.copy(state = State.FAILED, failure = reason)
        return true
    }

    @Synchronized fun disconnecting(generation: Long): Boolean {
        if (generation != value.generation || value.state !in setOf(State.CONNECTING, State.CONNECTED, State.DISCOVERING_SERVICES, State.SERVICES_DISCOVERED)) return false
        value = value.copy(state = State.DISCONNECTING)
        return true
    }

    @Synchronized fun disconnected(generation: Long, closed: Boolean = false): Boolean {
        if (generation != value.generation) return false
        val cancelledBeforeConnect = value.state == State.DISCONNECTING && value.connectedAtMs == null
        value = value.copy(state = if (closed) State.CLOSED else State.DISCONNECTED,
            failure = value.failure ?: if (cancelledBeforeConnect) "cancelled_before_connected" else null)
        return true
    }

    private fun current(generation: Long, expected: State) = generation == value.generation && value.state == expected
}

/** Status 147 is preserved verbatim: Android/vendor-specific root cause is not established. */
object GattStatusDescription {
    fun describe(status: Int): String = when (status) {
        0 -> "GATT_SUCCESS"
        8 -> "GATT_CONNECTION_TIMEOUT"
        19 -> "GATT_REMOTE_USER_TERMINATED"
        22 -> "GATT_LOCAL_HOST_TERMINATED"
        133 -> "ANDROID_GATT_FAILURE_133"
        147 -> "GATT_STATUS_147_UNRESOLVED_PLATFORM_STATUS"
        else -> "GATT_STATUS_$status"
    }
}
