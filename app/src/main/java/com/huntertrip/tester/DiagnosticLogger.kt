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
    private val observation = ObservationSessionController({ SystemClock.elapsedRealtime() }, { ObservationSessionController.utcTimestamp() })

    fun bindChanged(callback: (String) -> Unit) { changed = callback }
    fun snapshotEvents(): List<DiagnosticEvent> = timeline.snapshot()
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
        val report = ObservationReport(info, timeline.snapshot(), snapshot)
        val folder = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        val txtFile = File(folder, "huntertrip-diagnostics.txt").apply { writeText(report.toText()) }
        val jsonFile = File(folder, "huntertrip-diagnostics.json").apply { writeText(report.toJson().toString(2)) }
        val uris = arrayListOf(FileProvider.getUriForFile(context, "${context.packageName}.files", txtFile), FileProvider.getUriForFile(context, "${context.packageName}.files", jsonFile))
        val intent = Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_SUBJECT, "HunterTrip passive BLE observation")
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, "Export TXT and JSON diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

}
