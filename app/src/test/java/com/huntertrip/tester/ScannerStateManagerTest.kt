package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class ScannerStateManagerTest {
    private fun device(address: String = "AA:BB:CC:DD:EE:FF", rssi: Int = -70, time: Long = 1) = ScannerStateManager.Device(
        "Unknown BLE device", address, rssi, time, emptySet(), false, null
    )

    @Test fun idleStartingScanning() {
        val manager = ScannerStateManager(); val id = manager.begin()!!
        assertEquals(ScannerStateManager.State.STARTING, manager.state)
        assertTrue(manager.scanning(id)); assertEquals(ScannerStateManager.State.SCANNING, manager.state)
    }

    @Test fun scanningStoppingIdle() {
        val manager = ScannerStateManager(); val id = manager.begin()!!
        manager.scanning(id); assertTrue(manager.stop(id)); assertEquals(ScannerStateManager.State.STOPPING, manager.state)
        assertTrue(manager.idle(id)); assertEquals(ScannerStateManager.State.IDLE, manager.state)
    }

    @Test fun scanningCanFail() {
        val manager = ScannerStateManager(); val id = manager.begin()!!; manager.scanning(id)
        assertTrue(manager.fail(id)); assertEquals(ScannerStateManager.State.FAILED, manager.state)
    }

    @Test fun duplicateStartIsRejectedWhileActive() {
        val manager = ScannerStateManager(); val id = manager.begin()!!; manager.scanning(id)
        assertNull(manager.begin()); assertEquals(id, manager.session)
    }

    @Test fun repeatedStopIsSafe() {
        val manager = ScannerStateManager(); val id = manager.begin()!!; manager.scanning(id)
        assertTrue(manager.stop(id)); assertFalse(manager.stop(id)); assertTrue(manager.idle(id))
    }

    @Test fun timeoutCompletesActiveScan() {
        val manager = ScannerStateManager(); val id = manager.begin()!!; manager.scanning(id)
        assertTrue(manager.complete(id)); assertEquals(ScannerStateManager.State.COMPLETED, manager.state)
    }

    @Test fun oldTimeoutCannotCompleteNewerSession() {
        val manager = ScannerStateManager(); val old = manager.begin()!!; manager.scanning(old); manager.stop(old); manager.idle(old)
        val current = manager.begin()!!; manager.scanning(current)
        assertFalse(manager.complete(old)); assertEquals(ScannerStateManager.State.SCANNING, manager.state)
    }

    @Test fun oldCallbackCannotChangeNewSession() {
        val manager = ScannerStateManager(); val old = manager.begin()!!; manager.scanning(old); manager.stop(old); manager.idle(old)
        val current = manager.begin()!!; manager.scanning(current)
        assertFalse(manager.fail(old)); assertFalse(manager.scanning(old)); assertEquals(current, manager.session)
    }

    @Test fun scanErrorMessagesAreReadable() {
        assertTrue(ScannerStateManager.errorMessage(1).contains("already running"))
        assertTrue(ScannerStateManager.errorMessage(2).contains("register"))
        assertTrue(ScannerStateManager.errorMessage(3).contains("internal"))
        assertTrue(ScannerStateManager.errorMessage(4).contains("does not support"))
        assertTrue(ScannerStateManager.errorMessage(999).contains("999"))
    }

    @Test fun devicesAreDeduplicatedAndRssiRefreshes() {
        val manager = ScannerStateManager(); val id = manager.begin()!!; manager.scanning(id)
        manager.add(id, device(rssi = -81, time = 1)); manager.add(id, device(rssi = -54, time = 2))
        assertEquals(1, manager.devices().size); assertEquals(-54, manager.devices().single().rssi)
    }

    @Test fun devicesSortByMostRecentlySeen() {
        val manager = ScannerStateManager(); val id = manager.begin()!!; manager.scanning(id)
        manager.add(id, device("OLDER", -20, 1)); manager.add(id, device("NEWER", -90, 2))
        assertEquals("NEWER", manager.devices().first().address)
    }

    @Test fun staleDeviceCallbackCannotUpdateNewScan() {
        val manager = ScannerStateManager(); val old = manager.begin()!!; manager.scanning(old); manager.stop(old); manager.idle(old)
        val current = manager.begin()!!; manager.scanning(current)
        assertFalse(manager.add(old, device())); assertTrue(manager.devices().isEmpty())
    }
}

