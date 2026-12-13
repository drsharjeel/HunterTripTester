package com.huntertrip.tester

/** Monotonic token used to reject callbacks from closed or replaced GATT sessions. */
class GattSessionGate {
    var currentSession: Long = 0
        private set
    fun begin(): Long = ++currentSession
    fun invalidate(): Long = ++currentSession
    fun accepts(session: Long): Boolean = session == currentSession
}

