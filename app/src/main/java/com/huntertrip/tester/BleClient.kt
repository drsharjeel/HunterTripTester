package com.huntertrip.tester

import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

class BleClient(
    private val context: Context,
    private val log: (String, String, String?) -> Unit,
    private val servicesReady: (BluetoothGatt, BluetoothGattCharacteristic) -> Unit
) {
    var gatt: BluetoothGatt? = null
        private set
    private val sessions = GattSessionGate()
    private var connectedAt = 0L
    private var connectingAt = 0L
    private var disconnectTimeout: Runnable? = null
    private var connectedSession = false
    private val handler = Handler(Looper.getMainLooper())
    private fun isCurrent(session: Long, candidate: BluetoothGatt) = sessions.accepts(session) && candidate === gatt

    @Suppress("DEPRECATION")
    fun connect(device: BluetoothDevice): Boolean {
        if (gatt != null) {
            log("GATT_CONNECT_REJECTED", "", "A GATT session is already active")
            return false
        }
        val session = sessions.begin()
        connectingAt = System.currentTimeMillis(); connectedAt = 0; connectedSession = false
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(candidate: BluetoothGatt, status: Int, newState: Int) {
                if (!isCurrent(session, candidate)) { log("GATT_STALE_CALLBACK", "", "connection state ignored session=$session current=${sessions.currentSession} status=$status state=$newState"); runCatching { candidate.close() }; return }
                val now = System.currentTimeMillis()
                val success = status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED
                if (success) {
                    connectedSession = true; connectedAt = now
                    log("GATT_CONNECTED", "", "status=$status state=$newState connectLatency=${now - connectingAt}ms")
                    val accepted = try { candidate.discoverServices() } catch (e: SecurityException) { log("SERVICE_DISCOVERY_FAILED", "", "permission=${e.message}"); false }
                    if (!accepted) log("SERVICE_DISCOVERY_FAILED", "", "Android rejected discoverServices()")
                    return
                }
                if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    val duration = if (connectedAt > 0) now - connectedAt else 0
                    log(if (status == BluetoothGatt.GATT_SUCCESS) "GATT_DISCONNECTED" else "GATT_FAILED", "", "status=$status state=$newState connectionDuration=${duration}ms description=${gattStatus(status)}")
                    connectedSession = false; connectedAt = 0
                    cancelDisconnectTimeout()
                    runCatching { candidate.close() }
                    if (gatt === candidate) gatt = null
                }
            }

            override fun onServicesDiscovered(candidate: BluetoothGatt, status: Int) {
                if (!isCurrent(session, candidate) || !connectedSession) { log("GATT_STALE_CALLBACK", "", "service discovery ignored session=$session current=${sessions.currentSession} status=$status"); return }
                log("SERVICES_DISCOVERED", "", "status=$status description=${gattStatus(status)}")
                if (status != BluetoothGatt.GATT_SUCCESS) { log("SERVICE_DISCOVERY_FAILED", "", "status=$status description=${gattStatus(status)}"); return }
                candidate.services.forEach { service ->
                    log("SERVICE", "", service.uuid.toString())
                    service.characteristics.forEach { ch ->
                        log("CHARACTERISTIC", "", "${ch.uuid} properties=0x${ch.properties.toString(16)}")
                        ch.descriptors.forEach { log("DESCRIPTOR", "", it.uuid.toString()) }
                    }
                }
                val service = candidate.getService(UUID.fromString(PacketEncoder.SERVICE))
                if (service == null) { log("TARGET_SERVICE_MISSING", "", PacketEncoder.SERVICE); return }
                val characteristic = service.getCharacteristic(UUID.fromString(PacketEncoder.CHARACTERISTIC))
                if (characteristic == null) { log("TARGET_CHARACTERISTIC_MISSING", "", PacketEncoder.CHARACTERISTIC); return }
                servicesReady(candidate, characteristic)
            }

            override fun onCharacteristicWrite(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (!isCurrent(session, candidate) || !connectedSession) { log("GATT_STALE_CALLBACK", "TX", "write result ignored session=$session current=${sessions.currentSession}"); return }
                log("WRITE_CALLBACK", "TX", "status=$status description=${gattStatus(status)} uuid=${characteristic.uuid}")
            }

            override fun onCharacteristicChanged(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                if (!isCurrent(session, candidate) || !connectedSession) return
                log("GATT_NOTIFICATION", "RX", "uuid=${characteristic.uuid} bytes=${PacketEncoder.hex(value)}")
            }
        }
        return try {
            val created = if (Build.VERSION.SDK_INT >= 23) device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) else device.connectGatt(context, false, callback)
            if (created == null) { log("GATT_CONNECT_FAILED", "", "Android returned no GATT session"); return false }
            gatt = created
            log("GATT_CONNECT_REQUEST", "", "transport=LE session=$session")
            true
        } catch (e: SecurityException) {
            log("GATT_CONNECT_FAILED", "", "permission=${e.message ?: "Bluetooth permission revoked"}"); false
        } catch (e: RuntimeException) {
            log("GATT_CONNECT_FAILED", "", e.message ?: "Could not connect to BLE device"); false
        }
    }

    @Suppress("DEPRECATION")
    fun write(characteristic: BluetoothGattCharacteristic, bytes: ByteArray): Boolean {
        val current = gatt ?: return false
        if (!connectedSession) return false
        return try {
            characteristic.writeType = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= 33) current.writeCharacteristic(characteristic, bytes, characteristic.writeType) == BluetoothStatusCodes.SUCCESS
            else { characteristic.value = bytes; current.writeCharacteristic(characteristic) }
        } catch (e: SecurityException) { log("GATT_WRITE_FAILED", "TX", "permission=${e.message}"); false }
    }

    fun disconnect(force: Boolean = false) {
        val current = gatt ?: return
        if (force) sessions.invalidate()
        val session = sessions.currentSession
        connectedSession = false
        cancelDisconnectTimeout()
        if (force) {
            runCatching { current.disconnect() }; runCatching { current.close() }
            if (gatt === current) gatt = null
            log("GATT_CLOSED", "", "forced cleanup session=$session")
            return
        }
        try { current.disconnect(); log("GATT_DISCONNECT_REQUEST", "", "waiting for Android disconnect callback") }
        catch (e: SecurityException) { log("GATT_DISCONNECT_FAILED", "", e.message) }
        disconnectTimeout = Runnable {
            if (gatt === current && sessions.accepts(session)) {
                runCatching { current.close() }; gatt = null
                log("GATT_CLOSE_TIMEOUT", "", "closed after disconnect safety timeout")
                log("GATT_DISCONNECTED", "", "Android did not deliver disconnect callback; session closed by safety timeout")
            }
        }.also { handler.postDelayed(it, 2500) }
    }

    private fun cancelDisconnectTimeout() { disconnectTimeout?.let(handler::removeCallbacks); disconnectTimeout = null }
    private fun gattStatus(status: Int) = when (status) {
        BluetoothGatt.GATT_SUCCESS -> "Success"
        8 -> "Connection timeout"
        19 -> "Remote device terminated the connection"
        22 -> "Local host terminated the connection"
        133 -> "Android GATT failure (133)"
        else -> "GATT status $status"
    }
}

