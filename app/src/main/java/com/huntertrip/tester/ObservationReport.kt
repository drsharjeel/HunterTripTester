package com.huntertrip.tester

import org.json.JSONArray
import org.json.JSONObject

class ObservationReport(
    private val metadata: JSONObject,
    private val events: List<DiagnosticEvent>,
    private val startedAt: String?,
    private val endedAt: String?
) {
    fun toJson(): JSONObject {
        val info = JSONObject(metadata.toString())
            .put("observation_started_at", startedAt ?: JSONObject.NULL)
            .put("observation_ended_at", endedAt ?: JSONObject.NULL)
            .put("observe_only", true)
            .put("application_commands_transmitted", false)
        val client = events.filter { it.role == ObservationRole.REMOTE_CLIENT }
        val local = events.filter { it.role == ObservationRole.LOCAL_SERVER }
        val root = JSONObject().put("metadata", info).put("summary", summary(events))
            .put("remote_client_timeline", eventArray(client))
            .put("local_server_timeline", eventArray(local))
            .put("combined_timeline", eventArray(events))
        return root
    }

    fun toText(): String {
        val summary = summary(events)
        val client = events.filter { it.role == ObservationRole.REMOTE_CLIENT }
        val local = events.filter { it.role == ObservationRole.LOCAL_SERVER }
        return buildString {
            appendLine("HunterTrip Tester — Phase 0.3 Passive Observation")
            appendLine("Exported: ${metadata.optString("export_timestamp")}")
            appendLine("Observation started: ${startedAt ?: "not recorded"}")
            appendLine("Observation ended: ${endedAt ?: "still running or not recorded"}")
            appendLine("Device: ${metadata.optString("manufacturer")} ${metadata.optString("model")}")
            appendLine("Android: ${metadata.optString("androidVersion")} · API ${metadata.optInt("android_api")}")
            appendLine("App version: ${metadata.optString("applicationVersion")}")
            appendLine("Bluetooth: ${metadata.optString("bluetoothState")} · scan: ${metadata.optString("scannerState")}")
            appendLine("Permissions: ${metadata.optString("permissionState", "not recorded")}")
            appendLine("Selected device: ${metadata.optString("selectedDeviceName")} · ${metadata.optString("selectedDeviceAddress")}")
            appendLine("Remote client state: ${metadata.optString("connectionState", "not recorded")} · session ${metadata.optString("remoteClientSessionId", "none")}")
            appendLine("Local server state: ${metadata.optString("serverState", "not recorded")} · connected peers ${metadata.optInt("localServerConnectedPeerCount")}")
            appendLine("Observation duration: ${metadata.optLong("observationDurationMs", metadata.optLong("observation_duration_ms"))}ms")
            appendLine("Observe only: true · application commands transmitted: false")
            appendLine("\nSummary:")
            summary.keys().asSequence().forEach { appendLine("- $it: ${summary.opt(it)}") }
            appendLine("\nREMOTE_CLIENT timeline (PHONE → TRIPPER POD role):")
            client.forEach { appendLine(it.toText()) }
            appendLine("\nLOCAL_SERVER timeline (TRIPPER POD → PHONE SERVER role):")
            if (local.none { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" }) appendLine("NO_SERVER_WRITE_REQUESTS_OBSERVED")
            local.forEach { appendLine(it.toText()) }
            appendLine("\nCombined chronological timeline:")
            events.forEach { appendLine(it.toText()) }
        }
    }

    private fun summary(all: List<DiagnosticEvent>): JSONObject {
        val result = JSONObject()
            .put("tripper_pod_discovered", all.any { it.eventType == "SCAN_RESULT" && (it.peerName.equals("RE_DISP", true) || it.peerAddress.equals("00:60:37:59:FD:51", true)) })
            .put("remote_gatt_connection_successful", all.any { it.eventType == "REMOTE_CLIENT_CONNECTED" })
            .put("service_discovery_successful", all.any { it.eventType == "REMOTE_SERVICE_DISCOVERY_SUCCEEDED" })
            .put("expected_service_found", all.any { it.eventType == "REMOTE_EXPECTED_SERVICE_FOUND" })
            .put("expected_characteristic_found", all.any { it.eventType == "REMOTE_EXPECTED_CHARACTERISTIC_FOUND" })
            .put("local_gatt_server_ready", all.any { it.eventType == "LOCAL_SERVER_READY" })
            .put("local_server_reported_peer_connection", all.any { it.eventType == "SERVER_CLIENT_CONNECTED" })
            .put("incoming_server_write_requests_observed", all.any { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" })
            .put("incoming_server_write_request_count", all.count { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" })
            .put("incoming_server_read_requests_observed", all.any { it.eventType == "SERVER_READ_REQUEST_RECEIVED" || it.eventType == "SERVER_DESCRIPTOR_READ_REQUEST" })
            .put("incoming_server_read_request_count", all.count { it.eventType == "SERVER_READ_REQUEST_RECEIVED" || it.eventType == "SERVER_DESCRIPTOR_READ_REQUEST" })
            .put("remote_notifications_received", all.any { it.eventType == "REMOTE_NOTIFICATION_RECEIVED" })
            .put("remote_notification_count", all.count { it.eventType == "REMOTE_NOTIFICATION_RECEIVED" })
            .put("expected_characteristic_property_0x04", all.lastOrNull { it.eventType == "REMOTE_CHARACTERISTIC_DISCOVERED" && it.metadata["characteristic_uuid"].equals(PacketEncoder.CHARACTERISTIC, true) }?.metadata?.get("properties_hex")?.let { if (it.equals("0x04", true)) "confirmed" else "different_properties:$it" } ?: "not_observed")
        if (all.none { it.eventType == "SERVER_WRITE_REQUEST_RECEIVED" }) result.put("server_write_observation", "NO_SERVER_WRITE_REQUESTS_OBSERVED")
        result.put("application_commands_transmitted", false)
        return result
    }

    private fun eventArray(list: List<DiagnosticEvent>) = JSONArray().also { out -> list.forEach { out.put(it.toJson()) } }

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
