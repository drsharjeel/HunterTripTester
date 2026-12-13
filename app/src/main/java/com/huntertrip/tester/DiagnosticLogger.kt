package com.huntertrip.tester

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import android.os.SystemClock
import java.io.File
import org.json.JSONObject

class DiagnosticLogger(context: Context, changed: (String) -> Unit) {
    private val context = context.applicationContext
    @Volatile private var changed: (String) -> Unit = changed
    private val timeline = ObservationTimeline()
    private val packetCapture = PacketCaptureEngine()
    private val observation = ObservationSessionController({ SystemClock.elapsedRealtime() }, { ObservationSessionController.utcTimestamp() })

    fun bindChanged(callback: (String) -> Unit) { changed = callback }
    fun snapshotEvents(): List<DiagnosticEvent> = timeline.snapshot()
    fun timelineDroppedEvents(): Long = timeline.droppedEvents()
    fun snapshotPackets(sessionId: String? = observation.snapshot().sessionId): List<CapturedPacket> = if (sessionId == null) emptyList() else packetCapture.snapshot(sessionId)
    fun observationSnapshot(): ObservationSnapshot = observation.snapshot()
    val observationDurationMs: Long get() = observation.snapshot().durationMs

    @Synchronized fun startObservation(): Boolean {
        val snapshot = observation.start() ?: return false
        record(ObservationEventInput(ObservationRole.APP, "OBSERVATION_STARTED", snapshot.sessionId, description = "User started passive observation; application commands are disabled",
            metadata = mapOf("observation_state" to snapshot.state.name, "observation_started_at" to snapshot.startedAt.orEmpty(), "monotonic_start_ms" to snapshot.startedElapsedRealtimeMs.toString())))
        return true
    }

    @Synchronized fun stopObservation(reason: String = "user_stop"): Boolean {
        val snapshot = observation.stop(reason) ?: return false
        record(ObservationEventInput(ObservationRole.APP, "OBSERVATION_STOPPED", snapshot.sessionId, description = "Passive observation completed: $reason",
            metadata = mapOf("observation_state" to snapshot.state.name, "observation_ended_at" to snapshot.endedAt.orEmpty(), "observation_duration_ms" to snapshot.durationMs.toString(), "stop_reason" to reason)))
        return true
    }

    @Synchronized fun interruptObservation(reason: String): Boolean {
        val snapshot = observation.interrupt(reason) ?: return false
        record(ObservationEventInput(ObservationRole.APP, "OBSERVATION_INTERRUPTED", snapshot.sessionId, description = "Passive observation interrupted: $reason",
            metadata = mapOf("observation_state" to snapshot.state.name, "observation_ended_at" to snapshot.endedAt.orEmpty(), "observation_duration_ms" to snapshot.durationMs.toString(), "stop_reason" to reason)))
        return true
    }

    @Synchronized fun failObservation(reason: String): Boolean {
        val snapshot = observation.fail(reason) ?: return false
        record(ObservationEventInput(ObservationRole.APP, "OBSERVATION_FAILED", snapshot.sessionId, description = "Passive observation failed: $reason",
            metadata = mapOf("observation_state" to snapshot.state.name, "observation_ended_at" to snapshot.endedAt.orEmpty(), "observation_duration_ms" to snapshot.durationMs.toString(), "stop_reason" to reason)))
        return true
    }

    @Synchronized fun add(category: String, direction: String = "", details: String? = null) {
        val role = when {
            category.startsWith("SERVER_") || category == "LOCAL_SERVER_READY" || category == "LOCAL_SERVER_INITIALIZED" -> ObservationRole.LOCAL_SERVER
            category.startsWith("GATT_") || category.startsWith("SERVICE") || category.startsWith("CHARACTERISTIC") || category.startsWith("DESCRIPTOR") || category.startsWith("REMOTE_") || category.startsWith("TARGET_") || category.startsWith("APPLICATION_WRITE") -> ObservationRole.REMOTE_CLIENT
            else -> ObservationRole.APP
        }
        record(ObservationEventInput(role, category, description = details.orEmpty(), metadata = if (direction.isBlank()) emptyMap() else mapOf("legacy_direction" to direction)))
    }

    @Synchronized fun record(input: ObservationEventInput) {
        val snapshot = observation.snapshot()
        val metadata = input.metadata.toMutableMap()
        if (snapshot.state == ObservationState.OBSERVING) {
            snapshot.sessionId?.let { metadata["observation_session_id"] = it }
            metadata["observation_elapsed_ms"] = (snapshot.durationMs).toString()
        }
        val recorded = input.copy(metadata = java.util.Collections.unmodifiableMap(metadata.toMap()))
        val event = timeline.add(recorded, ObservationSessionController.utcTimestamp())
        packetCapture.capture(event)
        val payload = event.rawPayloadHex?.let { " payload=$it" }.orEmpty()
        changed("[${event.timestamp}] ${event.role.name} ${event.eventType} ${event.description}$payload".trim())
    }

    @Synchronized fun note(category: String, details: String? = null) {
        changed("[${ObservationSessionController.utcTimestamp()}] $category ${details.orEmpty()}".trim())
    }

    @Synchronized fun export(metadata: JSONObject = JSONObject()) {
        val snapshot = observation.snapshot()
        val info = JSONObject(metadata.toString())
            .put("export_timestamp", ObservationSessionController.utcTimestamp())
            .put("observation_session_id", snapshot.sessionId ?: JSONObject.NULL)
            .put("observation_state", snapshot.state.name)
            .put("observation_status", snapshot.exportStatus.name)
            .put("observation_started_at", snapshot.startedAt ?: JSONObject.NULL)
            .put("observation_ended_at", snapshot.endedAt ?: JSONObject.NULL)
            .put("observation_started_elapsed_realtime_ms", snapshot.startedElapsedRealtimeMs ?: JSONObject.NULL)
            .put("observation_ended_elapsed_realtime_ms", snapshot.endedElapsedRealtimeMs ?: JSONObject.NULL)
            .put("observation_duration_ms", snapshot.durationMs)
            .put("observation_stop_reason", snapshot.stopReason ?: JSONObject.NULL)
        var report = ObservationReport(info, timeline.snapshot(), snapshot, snapshotPackets(snapshot.sessionId))
        val folder = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val txtFile = File(folder, "huntertrip-diagnostics.txt").apply { writeText(report.toText()) }
        val json = report.toJson()
        val jsonFile = File(folder, "huntertrip-diagnostics.json").apply { writeText(json.toString(2)) }
        val connectionTimelineFile = File(folder, "huntertrip-connection-timeline.json").apply { writeText((json.optJSONArray("connection_timeline") ?: org.json.JSONArray()).toString(2)) }
        val hierarchyFile = File(folder, "huntertrip-gatt-hierarchy.json").apply { writeText((json.optJSONObject("gatt_hierarchy") ?: JSONObject()).toString(2)) }
        val checklist = info.optJSONArray("test_checklist")
        if (checklist != null) for (i in 0 until checklist.length()) {
            val step = checklist.optJSONObject(i) ?: continue
            if (step.optString("id") == "report") { step.put("status", "PASSED").put("evidence", "JSON, TXT and compact summary generated") }
        }
        info.put("diagnostic_export_generated", true)
        report = ObservationReport(info, timeline.snapshot(), snapshot, snapshotPackets(snapshot.sessionId))
        txtFile.writeText(report.toText())
        val finalJson = report.toJson()
        jsonFile.writeText(finalJson.toString(2))
        connectionTimelineFile.writeText((finalJson.optJSONArray("connection_timeline") ?: org.json.JSONArray()).toString(2))
        hierarchyFile.writeText((finalJson.optJSONObject("gatt_hierarchy") ?: JSONObject()).toString(2))
        val summaryFile = File(folder, "huntertrip-summary.txt").apply { writeText(report.toCompactSummary()) }
        val uris = arrayListOf(txtFile, jsonFile, summaryFile, connectionTimelineFile, hierarchyFile).mapTo(arrayListOf()) { FileProvider.getUriForFile(context, "${context.packageName}.files", it) }
        val intent = Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_SUBJECT, "HunterTrip v0.5.0 passive BLE diagnostic export")
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Export five passive diagnostic reports").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

}
