package com.huntertrip.tester

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class DiagnosticLogger(private val context: Context, private val changed: (String) -> Unit) {
    data class Event(val time: String, val category: String, val direction: String, val details: String)
    private val events = mutableListOf<Event>()
    @Synchronized fun add(category: String, direction: String = "", details: String? = null) {
        val stamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).format(Date())
        events.add(Event(stamp, category, direction, details.orEmpty()))
        changed("[$stamp] $category ${if (direction.isNotEmpty()) "$direction " else ""}${details.orEmpty()}")
    }
    @Synchronized fun export(metadata: JSONObject = JSONObject()) {
        metadata.put("exportTimestamp", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date()))
        val json = JSONArray(); events.forEach { json.put(JSONObject().put("timestamp", it.time).put("category", it.category).put("direction", it.direction).put("details", it.details)) }
        val txt = buildString {
            appendLine("HunterTrip Tester diagnostics")
            appendLine("Exported: ${metadata.optString("exportTimestamp")}")
            appendLine("Application: ${metadata.optString("applicationVersion")}")
            appendLine("Android: ${metadata.optString("androidVersion")}")
            appendLine("Device: ${metadata.optString("manufacturer")} ${metadata.optString("model")}")
            appendLine("Bluetooth: ${metadata.optString("bluetoothState")}")
            appendLine("Permissions: ${metadata.optString("permissionState")}")
            appendLine("Scanner: ${metadata.optString("scannerState")}")
            appendLine("Local phone GATT server: ${metadata.optString("serverState")}")
            appendLine("Connection: ${metadata.optString("connectionState")}")
            appendLine("Devices discovered: ${metadata.optInt("discoveredDeviceCount")}")
            appendLine("\nDiscovered devices:")
            metadata.optJSONArray("devices")?.let { list -> for (i in 0 until list.length()) appendLine("- ${list.optJSONObject(i)?.toString()}") }
            appendLine("\nEvent history:")
            events.forEach { appendLine("${it.time} ${it.category} ${it.direction} ${it.details}".trim()) }
        }
        val structured = JSONObject().put("metadata", metadata).put("events", json)
        val folder=File(context.cacheDir,"diagnostics").apply { mkdirs() }
        val txtFile=File(folder,"huntertrip-diagnostics.txt").apply { writeText(txt) }
        val jsonFile=File(folder,"huntertrip-diagnostics.json").apply { writeText(structured.toString(2)) }
        val uris=arrayListOf(FileProvider.getUriForFile(context,"${context.packageName}.files",txtFile),FileProvider.getUriForFile(context,"${context.packageName}.files",jsonFile))
        val intent=Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply { type="application/octet-stream"; putExtra(Intent.EXTRA_SUBJECT,"HunterTrip diagnostics"); putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) },"Export TXT and JSON diagnostics").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

