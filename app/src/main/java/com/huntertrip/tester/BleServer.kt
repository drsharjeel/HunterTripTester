package com.huntertrip.tester

import android.bluetooth.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

class BleServer(
    private val context: Context,
    private val log: (String, String, String?) -> Unit,
    private val receive: (ByteArray) -> Unit,
    private val changed: (GattServerReadiness.State, String) -> Unit = { _, _ -> }
) {
    private val readiness = GattServerReadiness()
    private var server: BluetoothGattServer? = null
    private var generation = 0L
    private var timeout: Runnable? = null
    val state get() = readiness.state
    val statusMessage get() = when (state) {
        GattServerReadiness.State.IDLE -> "Not started"
        GattServerReadiness.State.OPENING -> "Opening…"
        GattServerReadiness.State.REGISTERING -> "Registering service…"
        GattServerReadiness.State.READY -> "Ready · phone service registered"
        GattServerReadiness.State.FAILED -> "Failed · see recent events"
    }

    private fun setState(value: GattServerReadiness.State) {
        when (value) {
            GattServerReadiness.State.OPENING -> readiness.begin()
            GattServerReadiness.State.REGISTERING -> readiness.registering()
            GattServerReadiness.State.READY -> readiness.serviceAdded(true)
            GattServerReadiness.State.FAILED -> readiness.fail()
            GattServerReadiness.State.IDLE -> readiness.close()
        }
        changed(state, statusMessage)
    }

    fun open(manager: BluetoothManager): Boolean {
        if (state == GattServerReadiness.State.OPENING || state == GattServerReadiness.State.REGISTERING || state == GattServerReadiness.State.READY) {
            log("SERVER_OPEN_IGNORED", "", "state=$state already initializing or ready")
            return false
        }
        generation++
        val session = generation
        setState(GattServerReadiness.State.OPENING)
        log("SERVER_OPENING", "", "Opening local phone GATT server")
        val callback = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService) {
                if (session != generation || server == null) return
                cancelTimeout()
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    readiness.serviceAdded(true)
                    changed(state, statusMessage)
                    log("SERVER_SERVICE_ADDED", "", "status=$status service=${service.uuid} state=$state")
                } else {
                    readiness.serviceAdded(false)
                    changed(state, statusMessage)
                    log("SERVER_SERVICE_FAILED", "", "status=$status service=${service.uuid}")
                    closeServerOnly()
                }
            }
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (session != generation) return
                log(if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) "SERVER_CLIENT_CONNECTED" else "SERVER_CLIENT_STATE", "", "${device.address} status=$status state=$newState")
            }
            override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
                if (session != generation) return
                log("SERVER_WRITE", "RX", "${device.address} status=0 uuid=${characteristic.uuid} bytes=${PacketEncoder.hex(value)}")
                receive(value.copyOf())
                if (responseNeeded) try { server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null) } catch (e: SecurityException) { log("SERVER_RESPONSE_ERROR", "", e.message) }
            }
        }
        return try {
            val opened = manager.openGattServer(context, callback)
            if (opened == null) {
                setState(GattServerReadiness.State.FAILED); log("SERVER_OPEN_FAILED", "", "Android did not create a GATT server"); return false
            }
            server = opened
            val service = BluetoothGattService(UUID.fromString(PacketEncoder.SERVICE), BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val characteristic = BluetoothGattCharacteristic(UUID.fromString(PacketEncoder.CHARACTERISTIC), BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE)
            service.addCharacteristic(characteristic)
            setState(GattServerReadiness.State.REGISTERING)
            val accepted = opened.addService(service)
            log("SERVER_REGISTER_REQUEST", "", "accepted=$accepted service=${service.uuid}")
            if (!accepted) {
                setState(GattServerReadiness.State.FAILED); closeServerOnly(); return false
            }
            timeout = Runnable {
                if (session == generation && state == GattServerReadiness.State.REGISTERING) {
                    setState(GattServerReadiness.State.FAILED); log("SERVER_REGISTRATION_TIMEOUT", "", "No onServiceAdded callback within 10 seconds"); closeServerOnly()
                }
            }.also { Handler(Looper.getMainLooper()).postDelayed(it, 10_000) }
            true
        } catch (e: SecurityException) {
            setState(GattServerReadiness.State.FAILED); log("SERVER_PERMISSION_ERROR", "", e.message ?: "Bluetooth permission revoked"); closeServerOnly(); false
        } catch (e: RuntimeException) {
            setState(GattServerReadiness.State.FAILED); log("SERVER_OPEN_FAILED", "", e.message ?: "Could not open local GATT server"); closeServerOnly(); false
        }
    }

    private fun cancelTimeout() { timeout?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }; timeout = null }
    private fun closeServerOnly() { cancelTimeout(); runCatching { server?.close() }; server = null }
    fun close() { generation++; closeServerOnly(); setState(GattServerReadiness.State.IDLE); log("SERVER_CLOSED", "", null) }
}

