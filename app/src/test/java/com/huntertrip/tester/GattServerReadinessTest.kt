package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class GattServerReadinessTest {
    @Test fun serverIsNotReadyBeforeAndroidConfirmsServiceAdded() {
        val manager = GattServerReadiness()
        assertTrue(manager.begin()); assertTrue(manager.registering())
        assertEquals(GattServerReadiness.State.REGISTERING, manager.state)
        assertTrue(manager.serviceAdded(true)); assertEquals(GattServerReadiness.State.READY, manager.state)
    }

    @Test fun serviceRegistrationFailureIsReported() {
        val manager = GattServerReadiness(); manager.begin(); manager.registering()
        assertTrue(manager.serviceAdded(false)); assertEquals(GattServerReadiness.State.FAILED, manager.state)
    }

    @Test fun duplicateOpenWhileReadyIsRejected() {
        val manager = GattServerReadiness(); manager.begin(); manager.registering(); manager.serviceAdded(true)
        assertFalse(manager.begin()); assertEquals(GattServerReadiness.State.READY, manager.state)
    }
}

