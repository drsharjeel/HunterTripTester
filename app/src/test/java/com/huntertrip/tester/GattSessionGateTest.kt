package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class GattSessionGateTest {
    @Test fun oldGattCallbacksAreRejectedAfterNewSessionStarts() {
        val gate = GattSessionGate(); val first = gate.begin(); val second = gate.begin()
        assertFalse(gate.accepts(first)); assertTrue(gate.accepts(second))
    }

    @Test fun invalidatedSessionCannotCompleteAfterDisconnect() {
        val gate = GattSessionGate(); val session = gate.begin(); gate.invalidate()
        assertFalse(gate.accepts(session))
    }
}

