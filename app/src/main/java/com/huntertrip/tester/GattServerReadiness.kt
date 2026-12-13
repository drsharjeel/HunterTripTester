package com.huntertrip.tester

/** Keeps local GATT server readiness tied to Android's service-added callback. */
class GattServerReadiness {
    enum class State { IDLE, OPENING, REGISTERING, READY, FAILED }
    var state = State.IDLE
        private set

    fun begin(): Boolean {
        if (state == State.OPENING || state == State.REGISTERING || state == State.READY) return false
        state = State.OPENING
        return true
    }
    fun registering(): Boolean {
        if (state != State.OPENING) return false
        state = State.REGISTERING
        return true
    }
    fun serviceAdded(success: Boolean): Boolean {
        if (state != State.REGISTERING) return false
        state = if (success) State.READY else State.FAILED
        return true
    }
    fun fail(): Boolean {
        if (state == State.IDLE || state == State.READY || state == State.FAILED) return false
        state = State.FAILED
        return true
    }
    fun close() { state = State.IDLE }
}

