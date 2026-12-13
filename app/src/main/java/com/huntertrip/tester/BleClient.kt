package com.huntertrip.tester

import android.bluetooth.*
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.UUID

@SuppressLint("MissingPermission") // Entry points are permission-gated; callbacks and cleanup catch SecurityException.
class BleClient(
    private val context: Context,
    private val log: (String, String, String?) -> Unit,
    private val servicesReady: (BluetoothGatt, BluetoothGattCharacteristic) -> Unit,
    private val observe: (ObservationEventInput) -> Unit = {}
) {
    var gatt: BluetoothGatt? = null
        private set
    private val sessions = GattSessionGate()
    private var connectedAt = 0L
    private var connectingAt = 0L
    private var disconnectTimeout: Runnable? = null
    private var connectionTimeout: Runnable? = null
    private var discoveryTimeout: Runnable? = null
    private var connectedSession = false
    private val lifecycle = RemoteGattLifecycle()
    private var peerAddress: String? = null
    private var peerName: String? = null
    private val sessionPeers = LinkedHashMap<Long, Pair<String?, String?>>()
    private val callbackDeduper = CallbackDeduper()
    private val handler = Handler(Looper.getMainLooper())
    val currentGeneration get() = sessions.currentSession
    val currentSessionId get() = "REMOTE-${sessions.currentSession.toString().padStart(3, '0')}"
    val isConnected get() = connectedSession && gatt != null
    val lifecycleState get() = lifecycle.snapshot().state
    val lifecycleSnapshot get() = lifecycle.snapshot()
    private fun isCurrent(session: Long, candidate: BluetoothGatt) = sessions.accepts(session) && candidate === gatt
    private fun event(type: String, description: String, session: Long, status: Int? = null, metadata: Map<String, String> = emptyMap(), payload: ByteArray? = null) {
        val (address, name) = synchronized(sessionPeers) { sessionPeers[session] ?: (null to null) }
        observe(ObservationEventInput(ObservationRole.REMOTE_CLIENT, type, "REMOTE-${session.toString().padStart(3, '0')}", session,
            address, name, status, description, metadata, payload?.copyOf()))
    }

    @Suppress("DEPRECATION")
    fun connect(device: BluetoothDevice): Boolean {
        if (gatt != null) {
            log("GATT_CONNECT_REJECTED", "", "A GATT session is already active")
            return false
        }
        val lifecycleStart = lifecycle.begin(SystemClock.elapsedRealtime()) ?: run {
            log("GATT_CONNECT_REJECTED", "", "state=${lifecycleState} attempts=${lifecycleSnapshot.attempt}/${RemoteGattLifecycle.MAX_MANUAL_ATTEMPTS}; retries require an explicit new user action")
            return false
        }
        val session = lifecycleStart.generation
        sessions.begin()
        peerAddress = runCatching { device.address }.getOrNull()
        peerName = runCatching { device.name }.getOrNull()
        synchronized(sessionPeers) {
            sessionPeers[session] = peerAddress to peerName
            while (sessionPeers.size > 64) sessionPeers.remove(sessionPeers.keys.first())
        }
        connectingAt = SystemClock.elapsedRealtime(); connectedAt = 0; connectedSession = false
        event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: CONNECTING", session, metadata = mapOf("connection_state" to lifecycleState.name, "attempt" to lifecycleStart.attempt.toString()))
        val address = peerAddress.orEmpty()
        event("REMOTE_CLIENT_CONNECTION_REQUESTED", "Phone requested a remote LE GATT connection", session, metadata = mapOf("transport" to "LE"))
        log("GATT_CONNECT_REQUEST", "", "transport=LE session=$session address=$address name=${peerName.orEmpty()}")
        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(candidate: BluetoothGatt, status: Int, newState: Int) {
                if (!isCurrent(session, candidate)) { log("GATT_STALE_CALLBACK", "", "connection state ignored session=$session current=${sessions.currentSession} status=$status state=$newState"); event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old GATT connection callback ignored", session, status, mapOf("callback" to "connection_state", "current_generation" to sessions.currentSession.toString(), "new_state" to newState.toString())); runCatching { candidate.close() }; return }
                val now = SystemClock.elapsedRealtime()
                val success = status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED
                if (success) {
                    if (lifecycleState == RemoteGattLifecycle.State.DISCONNECTING) {
                        event("REMOTE_CLIENT_CONNECTED_DURING_DISCONNECT", "Connection callback arrived after disconnect was requested; immediately closing transport", session, status,
                            mapOf("new_state" to newState.toString(), "connection_state" to lifecycleState.name))
                        runCatching { candidate.disconnect() }
                        return
                    }
                    cancelConnectionTimeout()
                    lifecycle.connected(session, now)
                    connectedSession = true; connectedAt = now
                    val latency = now - connectingAt
                    log("GATT_CONNECTED", "", "status=$status state=$newState connectLatency=${latency}ms")
                    event("REMOTE_CLIENT_CONNECTED", "GATT connection callback succeeded; this does not prove protocol communication", session, status,
                        mapOf("new_state" to newState.toString(), "connection_latency_ms" to latency.toString(), "connection_state" to lifecycleState.name))
                    lifecycle.discovering(session)
                    event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: DISCOVERING_SERVICES", session, metadata = mapOf("connection_state" to lifecycleState.name))
                    event("REMOTE_SERVICE_DISCOVERY_STARTED", "Phone requested remote service discovery", session)
                    val accepted = try { candidate.discoverServices() } catch (e: SecurityException) {
                        log("SERVICE_DISCOVERY_FAILED", "", "permission=${e.message}"); event("REMOTE_SERVICE_DISCOVERY_FAILED", e.message.orEmpty(), session); false
                    }
                    if (!accepted) { lifecycle.failed(session, "discover_services_rejected"); log("SERVICE_DISCOVERY_FAILED", "", "Android rejected discoverServices()"); event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: FAILED", session, metadata = mapOf("connection_state" to lifecycleState.name, "reason" to "discover_services_rejected")); event("REMOTE_SERVICE_DISCOVERY_FAILED", "Android rejected discoverServices()", session); closeAfterFailure(candidate, session, "service_discovery_rejected") }
                    else scheduleDiscoveryTimeout(candidate, session)
                    return
                }
                if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                    val duration = if (connectedAt > 0) now - connectedAt else 0
                    val type = if (status == BluetoothGatt.GATT_SUCCESS) "REMOTE_CLIENT_DISCONNECTED" else "REMOTE_CLIENT_CONNECTION_FAILED"
                    cancelConnectionTimeout(); cancelDiscoveryTimeout()
                    if (status != BluetoothGatt.GATT_SUCCESS) lifecycle.failed(session, GattStatusDescription.describe(status)) else lifecycle.disconnected(session)
                    log(if (status == BluetoothGatt.GATT_SUCCESS) "GATT_DISCONNECTED" else "GATT_FAILED", "", "status=$status state=$newState connectionDuration=${duration}ms description=${gattStatus(status)}")
                    event(type, "${GattStatusDescription.describe(status)}; connected duration ${duration}ms", session, status, mapOf("new_state" to newState.toString(), "connection_duration_ms" to duration.toString(), "disconnect_reason" to GattStatusDescription.describe(status), "connection_state" to lifecycleState.name))
                    connectedSession = false; connectedAt = 0
                    cancelDisconnectTimeout()
                    runCatching { candidate.close() }
                    if (gatt === candidate) gatt = null
                    event("REMOTE_CLIENT_GATT_CLOSED", "Android GATT instance closed after callback", session, status, mapOf("connection_state" to lifecycleState.name))
                }
            }

            override fun onServicesDiscovered(candidate: BluetoothGatt, status: Int) {
                if (!isCurrent(session, candidate) || !connectedSession || lifecycleState != RemoteGattLifecycle.State.DISCOVERING_SERVICES) { log("GATT_STALE_CALLBACK", "", "service discovery ignored session=$session current=${sessions.currentSession} status=$status"); event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old, disconnected, or out-of-state GATT discovery callback ignored", session, status, mapOf("callback" to "service_discovery", "current_generation" to sessions.currentSession.toString(), "connection_state" to lifecycleState.name)); return }
                log("SERVICES_DISCOVERED", "", "status=$status description=${gattStatus(status)}")
                    cancelDiscoveryTimeout()
                    if (status != BluetoothGatt.GATT_SUCCESS) { lifecycle.failed(session, "service_discovery_status_${status}"); log("SERVICE_DISCOVERY_FAILED", "", "status=$status description=${GattStatusDescription.describe(status)}"); event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: FAILED", session, status, mapOf("connection_state" to lifecycleState.name)); event("REMOTE_SERVICE_DISCOVERY_FAILED", GattStatusDescription.describe(status), session, status); closeAfterFailure(candidate, session, "service_discovery_failed"); return }
                lifecycle.discovered(session)
                event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: SERVICES_DISCOVERED", session, metadata = mapOf("connection_state" to lifecycleState.name))
                event("REMOTE_SERVICE_DISCOVERY_SUCCEEDED", "Service discovery callback succeeded", session, status, mapOf("service_count" to candidate.services.size.toString()))
                candidate.services.forEach { service ->
                    log("SERVICE", "", service.uuid.toString())
                    event("REMOTE_SERVICE_DISCOVERED", "Remote service discovered", session, status, mapOf("service_uuid" to service.uuid.toString(), "primary" to (service.type == BluetoothGattService.SERVICE_TYPE_PRIMARY).toString()))
                    service.characteristics.forEach { ch ->
                        val props = ch.properties
                        val propertyMeta = mapOf(
                            "service_uuid" to service.uuid.toString(), "characteristic_uuid" to ch.uuid.toString(),
                            "properties_hex" to "0x${props.toString(16).uppercase().padStart(2, '0')}", "instance_id" to ch.instanceId.toString(),
                            "permission_read" to ((ch.permissions and BluetoothGattCharacteristic.PERMISSION_READ) != 0).toString(),
                            "permission_write" to ((ch.permissions and (BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED or BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM)) != 0).toString(),
                            "write" to ((props and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0).toString(),
                            "write_without_response" to ((props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0).toString(),
                            "notify" to ((props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0).toString(),
                            "indicate" to ((props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0).toString(),
                            "read" to ((props and BluetoothGattCharacteristic.PROPERTY_READ) != 0).toString(),
                            "descriptor_uuids" to ch.descriptors.joinToString(",") { it.uuid.toString() }, "descriptor_count" to ch.descriptors.size.toString()
                        )
                        log("CHARACTERISTIC", "", "${ch.uuid} properties=0x${props.toString(16)}")
                        event("REMOTE_CHARACTERISTIC_DISCOVERED", "Remote characteristic inspected; no read or subscription performed", session, status, propertyMeta)
                        ch.descriptors.forEach { descriptor ->
                            log("DESCRIPTOR", "", descriptor.uuid.toString())
                            event("REMOTE_DESCRIPTOR_DISCOVERED", "Remote descriptor UUID observed; not read or written", session, status,
                                mapOf("service_uuid" to service.uuid.toString(), "characteristic_uuid" to ch.uuid.toString(), "characteristic_instance_id" to ch.instanceId.toString(), "descriptor_uuid" to descriptor.uuid.toString(), "permissions" to descriptor.permissions.toString()))
                        }
                    }
                }
                val service = candidate.getService(UUID.fromString(PacketEncoder.SERVICE))
                if (service == null) { log("TARGET_SERVICE_MISSING", "", PacketEncoder.SERVICE); event("REMOTE_EXPECTED_SERVICE_MISSING", "Expected service not discovered", session, metadata = mapOf("expected_service_uuid" to PacketEncoder.SERVICE)); return }
                event("REMOTE_EXPECTED_SERVICE_FOUND", "Expected Tripper service discovered", session, metadata = mapOf("service_uuid" to service.uuid.toString()))
                val characteristic = service.getCharacteristic(UUID.fromString(PacketEncoder.CHARACTERISTIC))
                if (characteristic == null) { log("TARGET_CHARACTERISTIC_MISSING", "", PacketEncoder.CHARACTERISTIC); event("REMOTE_EXPECTED_CHARACTERISTIC_MISSING", "Expected characteristic not discovered", session, metadata = mapOf("expected_characteristic_uuid" to PacketEncoder.CHARACTERISTIC)); return }
                event("REMOTE_EXPECTED_CHARACTERISTIC_FOUND", "Expected Tripper characteristic discovered", session, metadata = mapOf("characteristic_uuid" to characteristic.uuid.toString(), "properties_hex" to "0x${characteristic.properties.toString(16).uppercase().padStart(2, '0')}"))
                servicesReady(candidate, characteristic)
            }

            override fun onCharacteristicWrite(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (!isCurrent(session, candidate) || !connectedSession) { log("GATT_STALE_CALLBACK", "TX", "write result ignored session=$session current=${sessions.currentSession}"); event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old GATT write callback ignored", session, status, mapOf("callback" to "characteristic_write", "current_generation" to sessions.currentSession.toString())); return }
                log("WRITE_CALLBACK", "TX", "status=$status description=${gattStatus(status)} uuid=${characteristic.uuid}")
                event("REMOTE_CLIENT_WRITE_CALLBACK", "Callback for a client write; v0.3 guard prevents application writes", session, status, mapOf("characteristic_uuid" to characteristic.uuid.toString()))
            }

            @Deprecated("Legacy Android callback")
            override fun onCharacteristicChanged(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                if (!isCurrent(session, candidate) || !connectedSession) { event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old GATT notification callback ignored", session, metadata = mapOf("callback" to "notification", "current_generation" to sessions.currentSession.toString())); return }
                recordNotification(session, characteristic, characteristic.value?.copyOf() ?: ByteArray(0), "legacy")
            }

            override fun onCharacteristicChanged(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                if (!isCurrent(session, candidate) || !connectedSession) { event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old GATT notification callback ignored", session, metadata = mapOf("callback" to "notification", "current_generation" to sessions.currentSession.toString())); return }
                recordNotification(session, characteristic, value.copyOf(), "api33")
            }

            @Deprecated("Legacy Android callback")
            override fun onCharacteristicRead(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (!isCurrent(session, candidate) || !connectedSession) { event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old GATT read callback ignored", session, status, mapOf("callback" to "characteristic_read", "current_generation" to sessions.currentSession.toString())); return }
                recordReadCallback(session, characteristic, status, characteristic.value?.copyOf(), "legacy")
            }

            override fun onCharacteristicRead(candidate: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                if (!isCurrent(session, candidate) || !connectedSession) { event("REMOTE_CLIENT_STALE_CALLBACK_IGNORED", "Old GATT read callback ignored", session, status, mapOf("callback" to "characteristic_read", "current_generation" to sessions.currentSession.toString())); return }
                recordReadCallback(session, characteristic, status, value.copyOf(), "api33")
            }
        }
        return try {
            val created = if (Build.VERSION.SDK_INT >= 23) device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) else device.connectGatt(context, false, callback)
            if (created == null) { lifecycle.failed(session, "connect_gatt_returned_null"); log("GATT_CONNECT_FAILED", "", "Android returned no GATT session"); event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: FAILED", session, metadata = mapOf("connection_state" to lifecycleState.name, "reason" to "connect_gatt_returned_null")); event("REMOTE_CLIENT_CONNECTION_FAILED", "Android returned no GATT session", session); return false }
            gatt = created
            connectionTimeout = Runnable {
                if (sessions.accepts(session) && gatt === created && lifecycleState == RemoteGattLifecycle.State.CONNECTING) {
                    lifecycle.failed(session, "connection_timeout")
                    log("GATT_CONNECT_TIMEOUT", "", "20s elapsed without connected callback")
                    event("REMOTE_CLIENT_CONNECTION_TIMEOUT", "No connection callback before timeout; exact transport outcome unknown", session,
                        metadata = mapOf("timeout_ms" to "20000", "connection_state" to lifecycleState.name))
                    log("GATT_CONNECT_TIMEOUT", "", "20s elapsed without connected callback; closing GATT instance")
                    cleanupGatt(created, session, "connection_timeout")
                }
            }.also { handler.postDelayed(it, 20_000) }
            true
        } catch (e: SecurityException) {
            lifecycle.failed(session, "permission_denied"); log("GATT_CONNECT_FAILED", "", "permission=${e.message ?: "Bluetooth permission revoked"}"); event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: FAILED", session, metadata = mapOf("connection_state" to lifecycleState.name, "reason" to "permission_denied")); event("REMOTE_CLIENT_CONNECTION_FAILED", e.message ?: "Bluetooth permission revoked", session); false
        } catch (e: RuntimeException) {
            lifecycle.failed(session, "connect_gatt_exception"); log("GATT_CONNECT_FAILED", "", e.message ?: "Could not connect to BLE device"); event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: FAILED", session, metadata = mapOf("connection_state" to lifecycleState.name, "reason" to "connect_gatt_exception")); event("REMOTE_CLIENT_CONNECTION_FAILED", e.message ?: "Could not connect to BLE device", session); false
        }
    }

    private fun recordNotification(session: Long, characteristic: BluetoothGattCharacteristic, value: ByteArray, callbackApi: String) {
        val copy = value.copyOf()
        val fingerprint = "notification:$session:${characteristic.uuid}:${PayloadHex.encode(copy)}"
        if (!callbackDeduper.firstWithin(fingerprint, SystemClock.elapsedRealtime())) return
        log("GATT_NOTIFICATION", "RX", "uuid=${characteristic.uuid} bytes=${PacketEncoder.hex(copy)}")
        event("REMOTE_NOTIFICATION_RECEIVED", "Notification callback received; payload not decoded", session,
            metadata = mapOf("characteristic_uuid" to characteristic.uuid.toString(), "payload_length" to copy.size.toString(), "payload_state" to PayloadHex.state(copy), "callback_api" to callbackApi), payload = copy)
    }

    private fun recordReadCallback(session: Long, characteristic: BluetoothGattCharacteristic, status: Int, value: ByteArray?, callbackApi: String) {
        val copy = value?.copyOf()
        val fingerprint = "read:$session:${characteristic.uuid}:$status:${PayloadHex.encode(copy)}"
        if (!callbackDeduper.firstWithin(fingerprint, SystemClock.elapsedRealtime())) return
        event("REMOTE_CLIENT_READ_CALLBACK", "Read callback observed; this app does not initiate reads", session, status,
            mapOf("characteristic_uuid" to characteristic.uuid.toString(), "callback_api" to callbackApi), copy)
    }

    @Suppress("DEPRECATION")
    fun write(characteristic: BluetoothGattCharacteristic, bytes: ByteArray): Boolean {
        if (!ObserveOnlyCommandGuard.mayWriteApplicationCommand()) {
                log("APPLICATION_WRITE_BLOCKED", "TX", "Observe-only guard blocked application-level GATT write bytes=${PayloadHex.encode(bytes)}")
            event("APPLICATION_COMMAND_BLOCKED", "Application-level GATT write blocked by observe-only guard", sessions.currentSession,
                metadata = mapOf("characteristic_uuid" to characteristic.uuid.toString(), "payload_length" to bytes.size.toString()))
            return false
        }
        val current = gatt ?: return false
        if (!connectedSession) return false
        return try {
            characteristic.writeType = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            if (Build.VERSION.SDK_INT >= 33) current.writeCharacteristic(characteristic, bytes.copyOf(), characteristic.writeType) == BluetoothStatusCodes.SUCCESS
            else { characteristic.value = bytes.copyOf(); current.writeCharacteristic(characteristic) }
        } catch (e: SecurityException) { log("GATT_WRITE_FAILED", "TX", "permission=${e.message}"); false }
    }

    fun disconnect(force: Boolean = false) {
        val current = gatt ?: return
        val session = sessions.currentSession
        connectedSession = false
        cancelDisconnectTimeout()
        cancelConnectionTimeout(); cancelDiscoveryTimeout()
        if (force) {
            runCatching { current.disconnect() }; runCatching { current.close() }
            if (gatt === current) gatt = null
            lifecycle.disconnected(session, closed = true)
            log("GATT_CLOSED", "", "forced cleanup session=$session")
            event("REMOTE_CLIENT_CLOSED", "GATT client closed for activity cleanup", session)
            return
        }
        lifecycle.disconnecting(session)
        event("REMOTE_CLIENT_STATE_CHANGED", "Remote client state: DISCONNECTING", session, metadata = mapOf("connection_state" to lifecycleState.name))
        try { current.disconnect(); log("GATT_DISCONNECT_REQUEST", "", "waiting for Android disconnect callback"); event("REMOTE_CLIENT_DISCONNECT_REQUESTED", "Phone requested GATT disconnect", session) }
        catch (e: SecurityException) { log("GATT_DISCONNECT_FAILED", "", e.message); event("REMOTE_CLIENT_DISCONNECT_FAILED", e.message.orEmpty(), session) }
        disconnectTimeout = Runnable {
            if (gatt === current && sessions.accepts(session)) {
                runCatching { current.close() }; gatt = null
                lifecycle.disconnected(session, closed = true)
                log("GATT_CLOSE_TIMEOUT", "", "closed after disconnect safety timeout")
                log("GATT_DISCONNECTED", "", "Android did not deliver disconnect callback; session closed by safety timeout")
                event("REMOTE_CLIENT_DISCONNECTED", "No Android callback; app closed GATT after safety timeout", session, metadata = mapOf("disconnect_reason" to "callback_timeout"))
                event("REMOTE_CLIENT_GATT_CLOSED", "GATT resource closed after disconnect callback timeout", session, metadata = mapOf("connection_state" to lifecycleState.name))
            }
        }.also { handler.postDelayed(it, 2500) }
    }

    private fun cancelDisconnectTimeout() { disconnectTimeout?.let(handler::removeCallbacks); disconnectTimeout = null }
    private fun cancelConnectionTimeout() { connectionTimeout?.let(handler::removeCallbacks); connectionTimeout = null }
    private fun cancelDiscoveryTimeout() { discoveryTimeout?.let(handler::removeCallbacks); discoveryTimeout = null }
    private fun scheduleDiscoveryTimeout(candidate: BluetoothGatt, session: Long) {
        discoveryTimeout = Runnable {
            if (sessions.accepts(session) && gatt === candidate && lifecycleState == RemoteGattLifecycle.State.DISCOVERING_SERVICES) {
                lifecycle.failed(session, "service_discovery_timeout")
                log("SERVICE_DISCOVERY_TIMEOUT", "", "15s elapsed without discovery callback")
                event("REMOTE_SERVICE_DISCOVERY_TIMEOUT", "No service discovery callback before timeout", session, metadata = mapOf("timeout_ms" to "15000"))
                cleanupGatt(candidate, session, "service_discovery_timeout")
            }
        }.also { handler.postDelayed(it, 15_000) }
    }
    private fun closeAfterFailure(candidate: BluetoothGatt, session: Long, reason: String) {
        handler.postDelayed({ if (gatt === candidate && sessions.accepts(session)) cleanupGatt(candidate, session, reason) }, 250)
    }
    private fun cleanupGatt(candidate: BluetoothGatt, session: Long, reason: String) {
        cancelConnectionTimeout(); cancelDiscoveryTimeout(); cancelDisconnectTimeout()
        runCatching { candidate.disconnect() }; runCatching { candidate.close() }
        connectedSession = false
        if (gatt === candidate) gatt = null
        lifecycle.disconnected(session, closed = true)
        event("REMOTE_CLIENT_GATT_CLOSED", "GATT resource closed: $reason", session, metadata = mapOf("reason" to reason, "connection_state" to lifecycleState.name))
    }
    private fun gattStatus(status: Int) = when (status) {
        else -> GattStatusDescription.describe(status)
    }
}
