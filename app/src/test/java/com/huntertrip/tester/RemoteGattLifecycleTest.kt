package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class RemoteGattLifecycleTest {
    @Test fun followsConnectAndDiscoveryStatesAndLatencyClock() {
        val model = RemoteGattLifecycle()
        val start = model.begin(100)!!
        assertEquals(RemoteGattLifecycle.State.CONNECTING, start.state)
        assertTrue(model.connected(start.generation, 833))
        assertTrue(model.discovering(start.generation))
        assertTrue(model.discovered(start.generation))
        assertEquals(733L, model.snapshot().connectedAtMs!! - start.startedAtMs!!)
        assertEquals(RemoteGattLifecycle.State.SERVICES_DISCOVERED, model.snapshot().state)
    }

    @Test fun duplicateConnectAndStaleCallbacksAreRejected() {
        val model = RemoteGattLifecycle()
        val first = model.begin(0)!!
        assertNull(model.begin(1))
        assertTrue(model.failed(first.generation, "status_147"))
        val second = model.begin(2)!!
        assertNotEquals(first.generation, second.generation)
        assertFalse(model.connected(first.generation, 3))
        assertTrue(model.connected(second.generation, 4))
    }

    @Test fun manualRetriesAreBoundedAndRequireNewAttempt() {
        val model = RemoteGattLifecycle()
        repeat(RemoteGattLifecycle.MAX_MANUAL_ATTEMPTS) { index ->
            val attempt = model.begin(index.toLong())!!
            assertEquals(index + 1, attempt.attempt)
            model.failed(attempt.generation, "platform_failure")
        }
        assertNull(model.begin(10))
    }

    @Test fun closingFailedGattDoesNotResetRetryLimit() {
        val model = RemoteGattLifecycle()
        repeat(RemoteGattLifecycle.MAX_MANUAL_ATTEMPTS) { index ->
            val attempt = model.begin(index.toLong())!!
            model.failed(attempt.generation, "timeout")
            model.disconnected(attempt.generation, closed = true)
        }
        assertNull(model.begin(99))
    }

    @Test fun status147IsPreservedAsUnresolved() {
        assertEquals("GATT_STATUS_147_UNRESOLVED_PLATFORM_STATUS", GattStatusDescription.describe(147))
    }

    @Test fun disconnectWhileConnectingCanBeClosed() {
        val model = RemoteGattLifecycle()
        val attempt = model.begin(100)!!
        assertTrue(model.disconnecting(attempt.generation))
        assertTrue(model.disconnected(attempt.generation, closed = true))
        assertEquals(RemoteGattLifecycle.State.CLOSED, model.snapshot().state)
    }

    @Test fun cancelledConnectionAttemptCountsTowardExplicitRetryLimit() {
        val model = RemoteGattLifecycle()
        val first = model.begin(0)!!
        model.disconnecting(first.generation)
        model.disconnected(first.generation)
        val second = model.begin(1)!!
        assertEquals(2, second.attempt)
    }
}
