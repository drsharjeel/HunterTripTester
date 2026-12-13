package com.huntertrip.tester

import android.bluetooth.*
import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

@SuppressLint("MissingPermission") // Server entry is UI permission-gated; platform operations catch permission failures.
class BleServer(
    private val context: Context,
    private val log: (String, String, String?) -> Unit,
    @Suppress("unused") private val receive: (ByteArray) -> Unit = {},
    private val changed: (GattServerReadiness.State, String) -> Unit = { _, _ -> },
    private val observe: (ObservationEventInput) -> Unit = {}
) {
    data class Peer(val sessionId: String, val generation: Long, val address: String, val name: String?)
    private val readiness = GattServerReadiness()
    private val peers = LinkedHashMap<String, Peer>()
    private val deduper = CallbackDeduper()
    private var server: BluetoothGattServer? = null
    private var generation = 0L
    private var nextPeerGeneration = 0L
    private var timeout: Runnable? = null
    val state get() = readiness.state
    val connectedPeerCount get() = synchronized(peers) { peers.size }
    val connectedPeers get() = synchronized(peers) { peers.values.toList() }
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

    private fun emit(type: String, description: String = "", peer: Peer? = null, status: Int? = null, metadata: Map<String, String> = emptyMap(), payload: ByteArray? = null) {
        observe(ObservationEventInput(ObservationRole.LOCAL_SERVER, type, peer?.sessionId ?: "SERVER-${generation.toString().padStart(3, '0')}", peer?.generation ?: generation,
            peer?.address, peer?.name, status, description, metadata, payload?.copyOf()))
    }

    fun open(manager: BluetoothManager): Boolean {
        if (state == GattServerReadiness.State.OPENING || state == GattServerReadiness.State.REGISTERING || state == GattServerReadiness.State.READY) {
            log("SERVER_OPEN_IGNORED", "", "state=$state already initializing or ready")
            return false
        }
        generation++
        val serverGeneration = generation
        setState(GattServerReadiness.State.OPENING)
        log("SERVER_OPENING", "", "Opening local phone GATT server")
        emit("LOCAL_SERVER_OPEN_REQUESTED", "User requested opening the phone-side GATT server; this does not advertise it")
        emit("LOCAL_SERVER_INITIALIZED", "Phone GATT server open requested", status = null)
        val callback = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService) {
                if (serverGeneration != generation || server == null) return
                cancelTimeout()
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    setState(GattServerReadiness.State.READY)
                    log("SERVER_SERVICE_ADDED", "", "status=$status service=${service.uuid} state=$state")
                    emit("LOCAL_SERVER_READY", "Android confirmed local service registration", status = status, metadata = mapOf("service_uuid" to service.uuid.toString()))
                } else {
                    readiness.serviceAdded(false); changed(state, statusMessage)
                    log("SERVER_SERVICE_FAILED", "", "status=$status service=${service.uuid}")
                    emit("LOCAL_SERVER_ERROR", "Service registration failed", status = status, metadata = mapOf("service_uuid" to service.uuid.toString()))
                    closeServerOnly()
                }
            }

            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                if (serverGeneration != generation) return
                val address = runCatching { device.address }.getOrDefault("unknown")
                val name = runCatching { device.name }.getOrNull()
                if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                    val (peer, isNewPeer) = synchronized(peers) {
                        val existing = peers[address]
                        if (existing != null) existing to false
                        else Peer("SERVER-${(++nextPeerGeneration).toString().padStart(3, '0')}", nextPeerGeneration, address, name).also { peers[address] = it } to true
                    }
                    if (isNewPeer) {
                        log("SERVER_CLIENT_CONNECTED", "", "$address name=${name.orEmpty()} status=$status state=$newState session=${peer.sessionId}")
                        emit("SERVER_CLIENT_CONNECTED", "Local server observed a connected peer", peer, status, mapOf("new_state" to newState.toString(), "peer_name" to name.orEmpty()))
                    }
                } else {
                    val peer = synchronized(peers) { peers.remove(address) }
                    val type = if (newState == BluetoothProfile.STATE_DISCONNECTED) "SERVER_CLIENT_DISCONNECTED" else "SERVER_CLIENT_STATE"
                    log(type, "", "$address name=${name.orEmpty()} status=$status state=$newState session=${peer?.sessionId.orEmpty()}")
                    emit(type, "Local server peer connection callback", peer ?: Peer("SERVER-$serverGeneration", serverGeneration, address, name), status,
                        mapOf("new_state" to newState.toString(), "peer_name" to name.orEmpty()))
                }
            }

            override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
                handleCharacteristicWrite(device, requestId, characteristic, preparedWrite, responseNeeded, offset, value.copyOf(), "api33")
            }

            override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic) {
                handleRead(device, requestId, offset, "SERVER_READ_REQUEST_RECEIVED", characteristic.uuid.toString(), characteristic.instanceId)
            }

            override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
                handleRead(device, requestId, offset, "SERVER_DESCRIPTOR_READ_REQUEST", descriptor.uuid.toString(), descriptor.characteristic?.instanceId)
            }

            @Deprecated("Legacy Android callback")
            override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
                handleDescriptorWrite(device, requestId, descriptor, preparedWrite, responseNeeded, offset, value.copyOf())
            }
        }
        return try {
            val opened = manager.openGattServer(context, callback)
            if (opened == null) {
                setState(GattServerReadiness.State.FAILED); log("SERVER_OPEN_FAILED", "", "Android did not create a GATT server")
                emit("LOCAL_SERVER_ERROR", "Android did not create a GATT server"); return false
            }
            server = opened
            val service = BluetoothGattService(UUID.fromString(PacketEncoder.SERVICE), BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val characteristic = BluetoothGattCharacteristic(UUID.fromString(PacketEncoder.CHARACTERISTIC), BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE)
            service.addCharacteristic(characteristic)
            setState(GattServerReadiness.State.REGISTERING)
            val accepted = opened.addService(service)
            log("SERVER_REGISTER_REQUEST", "", "accepted=$accepted service=${service.uuid}")
            emit("LOCAL_SERVER_SERVICE_REGISTRATION_REQUESTED", "Android addService invoked", status = null, metadata = mapOf("accepted" to accepted.toString(), "service_uuid" to service.uuid.toString()))
            if (!accepted) {
                setState(GattServerReadiness.State.FAILED); closeServerOnly(); emit("LOCAL_SERVER_ERROR", "Android rejected addService request"); return false
            }
            timeout = Runnable {
                if (serverGeneration == generation && state == GattServerReadiness.State.REGISTERING) {
                    setState(GattServerReadiness.State.FAILED); log("SERVER_REGISTRATION_TIMEOUT", "", "No onServiceAdded callback within 10 seconds")
                    emit("LOCAL_SERVER_ERROR", "No onServiceAdded callback within 10 seconds"); closeServerOnly()
                }
            }.also { Handler(Looper.getMainLooper()).postDelayed(it, 10_000) }
            true
        } catch (e: SecurityException) {
            setState(GattServerReadiness.State.FAILED); log("SERVER_PERMISSION_ERROR", "", e.message ?: "Bluetooth permission revoked"); emit("LOCAL_SERVER_ERROR", e.message.orEmpty()); closeServerOnly(); false
        } catch (e: RuntimeException) {
            setState(GattServerReadiness.State.FAILED); log("SERVER_OPEN_FAILED", "", e.message ?: "Could not open local GATT server"); emit("LOCAL_SERVER_ERROR", e.message.orEmpty()); closeServerOnly(); false
        }
    }

    private fun peer(device: BluetoothDevice): Peer? {
        val address = runCatching { device.address }.getOrNull() ?: return null
        return synchronized(peers) { peers[address] } ?: Peer("SERVER-$generation", generation, address, runCatching { device.name }.getOrNull())
    }

    private fun handleCharacteristicWrite(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic, prepared: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray, callbackApi: String) {
        val peer = peer(device)
        val key = "${peer?.sessionId}:characteristic-write:$requestId"
        if (!deduper.first(key)) return
        val decision = GattServerRequestPolicy.evaluate(characteristic.uuid.toString(), offset, prepared)
        val status = decision.statusCode
        val accepted = decision.accepted
        val copied = value.copyOf()
        val baseObservation = GattServerRequestPolicy.observationEvent(peer?.sessionId ?: "SERVER-$generation", peer?.generation ?: generation,
            peer?.address, peer?.name, characteristic.uuid.toString(), characteristic.instanceId, requestId, offset, responseNeeded, prepared, copied)
        observe(baseObservation.copy(metadata = baseObservation.metadata + ("callback_api" to callbackApi)))
        log("SERVER_WRITE_REQUEST_RECEIVED", "RX", "peer=${peer?.address} uuid=${characteristic.uuid} instance=${characteristic.instanceId} request=$requestId offset=$offset responseNeeded=$responseNeeded prepared=$prepared length=${copied.size} accepted=$accepted reason=${decision.reason} hex=${PayloadHex.encode(copied)}")
        if (responseNeeded) sendTransportResponse(device, requestId, status, offset, peer, "characteristic write")
    }

    private fun handleRead(device: BluetoothDevice, requestId: Int, offset: Int, event: String, uuid: String, instanceId: Int?) {
        val peer = peer(device)
        val key = "${peer?.sessionId}:$event:$requestId"
        if (!deduper.first(key)) return
        val status = BluetoothGatt.GATT_READ_NOT_PERMITTED
        val metadata = mapOf("request_id" to requestId.toString(), "offset" to offset.toString(), "attribute_uuid" to uuid,
            "instance_id" to (instanceId?.toString() ?: "unavailable"), "accepted" to "false", "reason" to "read_not_permitted")
        emit(event, "Read request observed; no attribute value exposed", peer, status, metadata)
        log(event, "RX", "peer=${peer?.address} uuid=$uuid request=$requestId offset=$offset rejected=read_not_permitted")
        sendTransportResponse(device, requestId, status, offset, peer, "read request")
    }

    private fun handleDescriptorWrite(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor, prepared: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
        val peer = peer(device)
        val key = "${peer?.sessionId}:descriptor-write:$requestId"
        if (!deduper.first(key)) return
        val status = if (prepared) BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED else BluetoothGatt.GATT_WRITE_NOT_PERMITTED
        val copied = value.copyOf()
        emit("SERVER_DESCRIPTOR_WRITE_REQUEST", "Descriptor configuration is not modified by this observer", peer, status,
            mapOf("request_id" to requestId.toString(), "offset" to offset.toString(), "response_needed" to responseNeeded.toString(), "prepared_write" to prepared.toString(), "descriptor_uuid" to descriptor.uuid.toString(), "payload_length" to copied.size.toString(), "accepted" to "false", "reason" to rejectReason(status)), copied)
        log("SERVER_DESCRIPTOR_WRITE_REQUEST", "RX", "peer=${peer?.address} descriptor=${descriptor.uuid} request=$requestId offset=$offset responseNeeded=$responseNeeded prepared=$prepared rejected=${rejectReason(status)}")
        if (responseNeeded) sendTransportResponse(device, requestId, status, offset, peer, "descriptor write")
    }

    private fun sendTransportResponse(device: BluetoothDevice, requestId: Int, status: Int, offset: Int, peer: Peer?, operation: String) {
        val sent = try { server?.sendResponse(device, requestId, status, offset, null) == true } catch (e: SecurityException) {
            log("SERVER_TRANSPORT_RESPONSE_FAILED", "", "operation=$operation permission=${e.message}"); false
        } catch (e: RuntimeException) {
            log("SERVER_TRANSPORT_RESPONSE_FAILED", "", "operation=$operation error=${e.message}"); false
        }
        emit(if (sent) "SERVER_TRANSPORT_RESPONSE_SENT" else "SERVER_TRANSPORT_RESPONSE_FAILED", "Android GATT transport response only; no protocol response sent", peer, status,
            mapOf("request_id" to requestId.toString(), "operation" to operation, "response_sent" to sent.toString()))
        log("SERVER_TRANSPORT_RESPONSE", "", "operation=$operation request=$requestId status=$status responseSent=$sent (transport-level only)")
    }

    private fun rejectReason(status: Int): String = when (status) {
        GattServerRequestPolicy.REQUEST_NOT_SUPPORTED -> "prepared writes are not accumulated by passive observer"
        GattServerRequestPolicy.INVALID_OFFSET -> "nonzero write offsets are not accepted"
        BluetoothGatt.GATT_READ_NOT_PERMITTED -> "read_not_permitted"
        BluetoothGatt.GATT_WRITE_NOT_PERMITTED -> "write_not_permitted"
        else -> if (status == BluetoothGatt.GATT_SUCCESS) "accepted" else "gatt_status_$status"
    }

    private fun cancelTimeout() { timeout?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }; timeout = null }
    private fun closeServerOnly() { cancelTimeout(); runCatching { server?.close() }; server = null }
    fun close() {
        val oldGeneration = generation
        synchronized(peers) { peers.values.toList().forEach { emit("SERVER_CLIENT_DISCONNECTED", "Local server shut down", it) }; peers.clear() }
        generation++
        closeServerOnly(); setState(GattServerReadiness.State.IDLE)
        emit("LOCAL_SERVER_SHUTDOWN", "Phone GATT server closed", sessionId = null, generation = oldGeneration)
        log("SERVER_CLOSED", "", "generation=$oldGeneration")
    }

    private fun emit(type: String, description: String, sessionId: String?, generation: Long?) = observe(ObservationEventInput(ObservationRole.LOCAL_SERVER, type, sessionId, generation, description = description))
}
