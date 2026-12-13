package com.huntertrip.tester

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

class DiagnosticLogger(private val context: Context, private val changed: (String) -> Unit) {
    private val timeline = ObservationTimeline()
    private var observationStartedAt: String? = null
    private var observationEndedAt: String? = null
    private var observationStartNanos: Long? = null
    private var observationDuration: Long = 0L
    fun snapshotEvents(): List<DiagnosticEvent> = timeline.snapshot()
    val observationDurationMs: Long @Synchronized get() = if (observationStartNanos == null) observationDuration else ((System.nanoTime() - observationStartNanos!!) / 1_000_000L).coerceAtLeast(0)

    @Synchronized fun startObservation() {
        observationStartedAt = nowIso(); observationEndedAt = null; observationStartNanos = System.nanoTime(); observationDuration = 0L
        record(ObservationEventInput(ObservationRole.APP, "OBSERVATION_STARTED", description = "Passive observation started; application commands are disabled"))
    }

    @Synchronized fun stopObservation() {
        observationEndedAt = nowIso()
        observationDuration = observationDurationMs; observationStartNanos = null
        record(ObservationEventInput(ObservationRole.APP, "OBSERVATION_STOPPED", description = "Passive observation stopped"))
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
        val observationElapsed = observationStartNanos?.let { ((System.nanoTime() - it) / 1_000_000L).coerceAtLeast(0).toString() } ?: "not_started"
        val recorded = input.copy(metadata = input.metadata + ("observation_elapsed_ms" to observationElapsed))
        val event = timeline.add(recorded, nowIso())
        val payload = event.rawPayloadHex?.let { " payload=$it" }.orEmpty()
        changed("[${event.timestamp}] ${event.role.name} ${event.eventType} ${event.description}$payload".trim())
    }

    @Synchronized fun note(category: String, details: String? = null) {
        changed("[${nowIso()}] $category ${details.orEmpty()}".trim())
    }

    @Synchronized fun export(metadata: JSONObject = JSONObject()) {
        val info = JSONObject(metadata.toString()).put("export_timestamp", nowIso()).put("observation_duration_ms", observationDurationMs)
        val report = ObservationReport(info, timeline.snapshot(), observationStartedAt, observationEndedAt)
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

    private fun nowIso(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date())
}
