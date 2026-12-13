package com.huntertrip.tester

import org.json.JSONArray
import org.json.JSONObject

class ObservationReport(
    private val metadata: JSONObject,
    private val events: List<DiagnosticEvent>,
    private val observation: ObservationSnapshot,
    private val packets: List<CapturedPacket> = emptyList(),
    private val hardwareChecklist: JSONArray = JSONArray()
) {
    private val observationEvents: List<DiagnosticEvent>
        get() = observation.sessionId?.let { id -> events.filter { it.metadata["observation_session_id"] == id } }.orEmpty()

    fun toJson(): JSONObject {
        val windowEvents = observationEvents
        val info = JSONObject(metadata.toString())
            .put("observation_session_id", observation.sessionId ?: JSONObject.NULL)
            .put("observation_state", observation.state.name)
            .put("observation_status", observation.exportStatus.name)
            .put("observation_started_at", observation.startedAt ?: JSONObject.NULL)
            .put("observation_ended_at", observation.endedAt ?: JSONObject.NULL)
            .put("observation_started_elapsed_realtime_ms", observation.startedElapsedRealtimeMs ?: JSONObject.NULL)
            .put("observation_ended_elapsed_realtime_ms", observation.endedElapsedRealtimeMs ?: JSONObject.NULL)
            .put("observation_duration_ms", observation.durationMs)
            .put("observation_stop_reason", observation.stopReason ?: JSONObject.NULL)
            .put("local_server_advertising", false)
            .put("remote_client_session_id", metadata.optString("remoteClientSessionId").takeIf { it.isNotBlank() && it != "none" }?.let { it } ?: latestSession(ObservationRole.REMOTE_CLIENT) ?: JSONObject.NULL)
            .put("local_server_session_id", latestSession(ObservationRole.LOCAL_SERVER) ?: JSONObject.NULL)
            .put("local_server_peer_count", metadata.optInt("localServerConnectedPeerCount"))
            .put("remote_client_state", metadata.optString("connectionState", "not_recorded"))
            .put("remote_gatt_lifecycle_state", metadata.optString("remoteGattLifecycleState", "not_recorded"))
            .put("local_server_state", metadata.optString("serverState", "not_recorded"))
            .put("incoming_write_count", windowEvents.count { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" })
            .put("incoming_read_count", windowEvents.count { it.eventType == "SERVER_READ_REQUEST_RECEIVED" })
            .put("incoming_descriptor_write_count", windowEvents.count { it.eventType == "SERVER_DESCRIPTOR_WRITE_REQUEST" })
            .put("incoming_descriptor_read_count", windowEvents.count { it.eventType == "SERVER_DESCRIPTOR_READ_REQUEST" })
            .put("remote_notification_count", windowEvents.count { it.eventType == "REMOTE_NOTIFICATION_RECEIVED" })
            .put("observe_only", true)
            .put("application_commands_transmitted", false)
        val client = events.filter { it.role == ObservationRole.REMOTE_CLIENT }
        val local = events.filter { it.role == ObservationRole.LOCAL_SERVER }
        val analysis = ProtocolAnalyzer.analyze(packets.map { it.payloadHex })
        val crc = JSONArray().also { out -> packets.filter { it.payloadLength == 20 }.forEach { p ->
            out.put(JSONObject().put("packet_id", p.packetId).put("result", PacketCodec.verifyTrailingBigEndianCrc(PacketCodec.parseHex(p.payloadHex)).toJson()))
        } }
        info.put("protocol_findings", ProtocolResearch.findingsJson()).put("command_registry", ProtocolResearch.commandsJson())
        info.put("advertising_supported_by_app", false).put("advertising_state", "NOT_IMPLEMENTED_PHONE_DOES_NOT_ADVERTISE")
        info.put("simulation", false).put("test_checklist", metadata.optJSONArray("test_checklist") ?: hardwareChecklist)
        val root = JSONObject().put("metadata", info).put("summary", summary(events))
            .put("remote_client_timeline", eventArray(client))
            .put("local_server_timeline", eventArray(local))
            .put("combined_timeline", eventArray(events))
            .put("connection_timeline", eventArray(events.filter { it.role == ObservationRole.REMOTE_CLIENT || it.eventType.startsWith("SCAN_") || it.eventType == "OBSERVATION_STARTED" || it.eventType == "OBSERVATION_STOPPED" }))
            .put("gatt_hierarchy", gattHierarchy(events))
            .put("packet_captures", JSONArray().also { out -> packets.forEach { out.put(it.toJson()) } })
            .put("packet_analysis", analysis.toJson()).put("crc_hypothesis_results", crc)
        return root
    }

    fun toText(): String {
        val summary = summary(events)
        val client = events.filter { it.role == ObservationRole.REMOTE_CLIENT }
        val local = events.filter { it.role == ObservationRole.LOCAL_SERVER }
        return buildString {
            appendLine("HunterTrip Tester — Version ${metadata.optString("applicationVersion", "0.5.0")}")
            appendLine("Exported: ${metadata.optString("export_timestamp")}")
            appendLine("Observation session: ${observation.sessionId ?: "none"}")
            appendLine("Observation state: ${observation.state} · export status: ${observation.exportStatus}")
            appendLine("Observation started: ${observation.startedAt ?: "not started"}")
            appendLine("Observation ended: ${observation.endedAt ?: if (observation.exportStatus == ObservationExportStatus.RUNNING) "still running" else "not recorded"}")
            appendLine("Observation stop reason: ${observation.stopReason ?: "none"}")
            appendLine("Device: ${metadata.optString("manufacturer")} ${metadata.optString("model")}")
            appendLine("Android: ${metadata.optString("androidVersion")} · API ${metadata.optInt("android_api")}")
            appendLine("App version: ${metadata.optString("applicationVersion")}")
            appendLine("Bluetooth: ${metadata.optString("bluetoothState")} · scan: ${metadata.optString("scannerState")}")
            appendLine("Permissions: ${metadata.optString("permissionState", "not recorded")}")
            appendLine("Selected device: ${metadata.optString("selectedDeviceName")} · ${metadata.optString("selectedDeviceAddress")}")
            appendLine("Remote client state: ${metadata.optString("connectionState", "not recorded")} · session ${metadata.optString("remoteClientSessionId", "none")}")
            appendLine("Local server state: ${metadata.optString("serverState", "not recorded")} · connected peers ${metadata.optInt("localServerConnectedPeerCount")}")
            appendLine("Observation duration: ${observation.durationMs}ms${if (observation.exportStatus == ObservationExportStatus.NOT_STARTED) " (not started)" else ""}")
            appendLine("Observe only: true · application commands transmitted: false")
            appendLine("Phone advertising: not implemented; local service is not advertised")
            appendLine("Captured application-visible GATT payloads: ${packets.size} (not Bluetooth link-layer capture)")
            if (packets.isEmpty()) appendLine("NO APPLICATION-VISIBLE GATT PAYLOADS CAPTURED; this does not establish that no Bluetooth traffic occurred.")
            appendLine("Packet analysis: ${ProtocolAnalyzer.analyze(packets.map { it.payloadHex }).toJson()}")
            packets.filter { it.payloadLength == 20 }.forEach { packet ->
                appendLine("CRC hypothesis ${packet.packetId}: ${PacketCodec.verifyTrailingBigEndianCrc(PacketCodec.parseHex(packet.payloadHex)).toJson()}")
            }
            appendLine("Protocol finding evidence: ${ProtocolResearch.findings.joinToString { "${it.key}=${it.evidence}" }}")
            appendLine("\nSummary:")
            summary.keys().asSequence().forEach { appendLine("- $it: ${summary.opt(it)}") }
            appendLine("\nREMOTE_CLIENT timeline (PHONE → TRIPPER POD role):")
            client.forEach { appendLine(it.toText()) }
            appendLine("\nLOCAL_SERVER timeline (TRIPPER POD → PHONE SERVER role):")
            if (observation.exportStatus == ObservationExportStatus.NOT_STARTED) appendLine("SERVER_WRITE_REQUEST_COUNT_NOT_MEASURED: OBSERVATION_NOT_STARTED")
            else if (observationEvents.none { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" }) appendLine("NO_SERVER_WRITE_REQUESTS_OBSERVED")
            local.forEach { appendLine(it.toText()) }
            appendLine("\nCombined chronological timeline:")
            events.forEach { appendLine(it.toText()) }
        }
    }

    fun toCompactSummary(): String {
        val summary = summary(events)
        return buildString {
            appendLine("HUNTERTRIP FIELD SUMMARY · ${metadata.optString("applicationVersion")}")
            appendLine("Observation: ${observation.exportStatus} · ${observation.durationMs} ms · ${observation.sessionId ?: "no session"}")
            appendLine("Pod discovered: ${summary.optBoolean("tripper_pod_discovered")}")
            appendLine("Remote GATT connected: ${summary.optBoolean("remote_gatt_connection_successful")}")
            appendLine("Service discovery: ${summary.optBoolean("service_discovery_successful")}")
            appendLine("Expected characteristic: ${summary.optBoolean("expected_characteristic_found")}")
            appendLine("Local server ready: ${summary.optBoolean("local_gatt_server_ready")}")
            appendLine("Phone advertising: no · not implemented")
            appendLine("Local-server peer callback: ${summary.optBoolean("local_server_reported_peer_connection")}")
            appendLine("Incoming writes=${summary.optInt("incoming_server_write_request_count")} reads=${summary.optInt("incoming_server_read_request_count")} descriptorWrites=${summary.optInt("incoming_descriptor_write_count")} descriptorReads=${summary.optInt("incoming_descriptor_read_count")}")
            appendLine("Application-visible packets captured: ${packets.size}; no link-layer capture")
            appendLine("Application commands transmitted: false")
            appendLine("Protocol / CRC conclusions remain evidence-labelled research findings.")
        }
    }

    private fun summary(all: List<DiagnosticEvent>): JSONObject {
        val windowEvents = observationEvents
        val incomingWrites = windowEvents.count { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" }
        val incomingReads = windowEvents.count { it.eventType == "SERVER_READ_REQUEST_RECEIVED" }
        val descriptorWrites = windowEvents.count { it.eventType == "SERVER_DESCRIPTOR_WRITE_REQUEST" }
        val descriptorReads = windowEvents.count { it.eventType == "SERVER_DESCRIPTOR_READ_REQUEST" }
        val notifications = windowEvents.count { it.eventType == "REMOTE_NOTIFICATION_RECEIVED" }
        val result = JSONObject()
            .put("observation_session_id", observation.sessionId ?: JSONObject.NULL)
            .put("observation_state", observation.state.name)
            .put("observation_status", observation.exportStatus.name)
            .put("observation_started_at", observation.startedAt ?: JSONObject.NULL)
            .put("observation_ended_at", observation.endedAt ?: JSONObject.NULL)
            .put("observation_duration_ms", observation.durationMs)
            .put("observation_stop_reason", observation.stopReason ?: JSONObject.NULL)
            .put("local_server_advertising", false)
            .put("tripper_pod_discovered", all.any { it.eventType == "SCAN_RESULT" && (it.peerName.equals("RE_DISP", true) || it.peerAddress.equals("00:60:37:59:FD:51", true)) })
            .put("remote_gatt_connection_successful", all.any { it.eventType == "REMOTE_CLIENT_CONNECTED" })
            .put("service_discovery_successful", all.any { it.eventType == "REMOTE_SERVICE_DISCOVERY_SUCCEEDED" })
            .put("expected_service_found", all.any { it.eventType == "REMOTE_EXPECTED_SERVICE_FOUND" })
            .put("expected_characteristic_found", all.any { it.eventType == "REMOTE_EXPECTED_CHARACTERISTIC_FOUND" })
            .put("local_gatt_server_ready", all.any { it.eventType == "LOCAL_SERVER_READY" })
            .put("local_server_reported_peer_connection", all.any { it.eventType == "SERVER_CLIENT_CONNECTED" })
            .put("incoming_server_write_requests_observed", incomingWrites > 0)
            .put("incoming_server_write_request_count", incomingWrites)
            .put("incoming_server_read_requests_observed", incomingReads + descriptorReads > 0)
            .put("incoming_server_read_request_count", incomingReads)
            .put("incoming_descriptor_write_count", descriptorWrites)
            .put("incoming_descriptor_read_count", descriptorReads)
            .put("remote_notifications_received", notifications > 0)
            .put("remote_notification_count", notifications)
            .put("expected_characteristic_property_0x04", all.lastOrNull { it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" && it.metadata["characteristic_uuid"].equals(PacketEncoder.CHARACTERISTIC, true) }?.metadata?.get("properties_hex")?.let { if (it.equals("0x04", true)) "confirmed" else "different_properties:$it" } ?: "not_observed")
        result.put("server_write_observation", when {
            observation.exportStatus == ObservationExportStatus.NOT_STARTED -> "OBSERVATION_NOT_STARTED; REQUEST_COUNT_NOT_MEASURED"
            incomingWrites == 0 -> "NO_SERVER_WRITE_REQUESTS_OBSERVED"
            else -> "SERVER_WRITE_REQUESTS_OBSERVED"
        })
        result.put("application_commands_transmitted", false)
        return result
    }

    private fun eventArray(list: List<DiagnosticEvent>) = JSONArray().also { out -> list.forEach { out.put(it.toJson()) } }

    /** Reconstructs only the hierarchy present in Android discovery callbacks; it performs no GATT operations. */
    private fun gattHierarchy(source: List<DiagnosticEvent>): JSONObject {
        val services = JSONArray()
        val serviceEvents = source.filter { it.eventType == "REMOTE_SERVICE_DISCOVERED" }
        serviceEvents.forEachIndexed { serviceIndex, serviceEvent ->
            val uuid = serviceEvent.metadata["service_uuid"].orEmpty()
            val characteristics = JSONArray()
            source.filter { it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" && it.metadata["service_uuid"].equals(uuid, true) }
                .forEach { characteristicEvent ->
                    val m = characteristicEvent.metadata
                    val descriptors = JSONArray()
                    source.filter { it.eventType == "REMOTE_DESCRIPTOR_DISCOVERED" && it.metadata["service_uuid"].equals(uuid, true) && it.metadata["characteristic_uuid"].equals(m["characteristic_uuid"], true) && (it.metadata["characteristic_instance_id"] == null || it.metadata["characteristic_instance_id"] == m["instance_id"]) }
                        .forEach { descriptors.put(JSONObject().put("uuid", it.metadata["descriptor_uuid"]).put("permissions", it.metadata["permissions"] ?: "unavailable")) }
                    characteristics.put(JSONObject().put("uuid", m["characteristic_uuid"])
                        .put("properties_hex", m["properties_hex"]).put("read", m["read"] == "true")
                        .put("write", m["write"] == "true").put("write_without_response", m["write_without_response"] == "true")
                        .put("notify", m["notify"] == "true").put("indicate", m["indicate"] == "true")
                        .put("permissions_read", m["permission_read"] == "true").put("permissions_write", m["permission_write"] == "true")
                        .put("descriptor_count", descriptors.length()).put("descriptors", descriptors))
                }
            services.put(JSONObject().put("uuid", uuid).put("discovery_order", serviceIndex + 1)
                .put("primary", serviceEvent.metadata["primary"]?.toBooleanStrictOrNull() ?: JSONObject.NULL)
                .put("characteristic_count", characteristics.length()).put("characteristics", characteristics))
        }
        return JSONObject().put("device_name", source.lastOrNull { it.eventType == "REMOTE_CLIENT_CONNECTION_REQUESTED" }?.peerName ?: JSONObject.NULL)
            .put("device_address", source.lastOrNull { it.eventType == "REMOTE_CLIENT_CONNECTION_REQUESTED" }?.peerAddress ?: JSONObject.NULL)
            .put("service_count", services.length()).put("services", services)
    }

    private fun latestSession(role: ObservationRole): String? = events.lastOrNull { it.role == role && it.sessionId != null }?.sessionId

    private fun DiagnosticEvent.toText(): String = buildString {
        append("[$timestamp +${elapsedMs}ms] ${role.name} $eventType")
        sessionId?.let { append(" session=$it") }
        connectionGeneration?.let { append(" generation=$it") }
        peerAddress?.let { append(" peer=$it") }
        statusCode?.let { append(" status=$it") }
        if (description.isNotBlank()) append(" · $description")
        if (metadata.isNotEmpty()) append(" · ${metadata.toSortedMap()}")
        rawPayloadHex?.let { append(" · payload_hex=$it (${it.length / 2} bytes)") }
    }
}
