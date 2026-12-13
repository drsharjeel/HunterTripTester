package com.huntertrip.tester

/** Platform-independent scan state and device de-duplication. */
class ScannerStateManager {
    enum class State { IDLE, STARTING, SCANNING, STOPPING, COMPLETED, FAILED }
    data class Device(
        val name: String,
        val address: String,
        val rssi: Int,
        val lastSeenMillis: Long,
        val advertisedServices: Set<String>,
        val isCandidate: Boolean,
        val expectedService: Boolean?,
        val firstSeenMillis: Long = lastSeenMillis,
        val advertisementCount: Int = 1,
        val rssiHistory: List<Int> = listOf(rssi),
        val manufacturerDataHex: Map<String, String> = emptyMap()
    )

    var state: State = State.IDLE
        private set
    var session: Long = 0
        private set
    private val byAddress = linkedMapOf<String, Device>()

    fun begin(): Long? {
        if (state == State.STARTING || state == State.SCANNING || state == State.STOPPING) return null
        session++
        state = State.STARTING
        byAddress.clear()
        return session
    }

    fun scanning(id: Long): Boolean {
        if (id != session || state != State.STARTING) return false
        state = State.SCANNING
        return true
    }

    fun stop(id: Long): Boolean {
        if (id != session || (state != State.SCANNING && state != State.STARTING)) return false
        state = State.STOPPING
        return true
    }

    fun idle(id: Long): Boolean {
        if (id != session || state != State.STOPPING) return false
        state = State.IDLE
        return true
    }

    fun complete(id: Long): Boolean {
        if (id != session || (state != State.SCANNING && state != State.STOPPING)) return false
        state = State.COMPLETED
        return true
    }

    fun fail(id: Long): Boolean {
        if (id != session || state == State.IDLE || state == State.COMPLETED || state == State.FAILED) return false
        state = State.FAILED
        return true
    }

    fun add(id: Long, device: Device): Boolean {
        if (id != session || state != State.SCANNING) return false
        val prior = byAddress[device.address]
        byAddress[device.address] = device.copy(
            firstSeenMillis = prior?.firstSeenMillis ?: device.firstSeenMillis,
            advertisementCount = (prior?.advertisementCount ?: 0) + 1,
            rssiHistory = ((prior?.rssiHistory ?: emptyList()) + device.rssi).takeLast(MAX_RSSI_HISTORY),
            manufacturerDataHex = prior?.manufacturerDataHex.orEmpty() + device.manufacturerDataHex
        )
        return true
    }

    fun devices(): List<Device> = byAddress.values.sortedWith(
        compareByDescending<Device> { it.lastSeenMillis }.thenByDescending { it.rssi }
    )

    companion object {
        const val MAX_RSSI_HISTORY = 64
        fun errorMessage(code: Int): String = when (code) {
            1 -> "A scan was already running. Stop it before starting another."
            2 -> "Android could not register this app for Bluetooth scanning. Toggle Bluetooth and try again."
            3 -> "Android reported an internal Bluetooth scanning error. Try again shortly."
            4 -> "This phone does not support the requested BLE scan feature."
            5 -> "Android has no Bluetooth resources available for this scan. Wait, then try again."
            6 -> "Android is limiting repeated scans. Wait before trying again."
            else -> "Bluetooth scanning failed (error $code). Check Bluetooth and permissions."
        }
    }
}

