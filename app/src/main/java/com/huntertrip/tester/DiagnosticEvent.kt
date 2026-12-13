package com.huntertrip.tester

import org.json.JSONObject

enum class ObservationRole { APP, REMOTE_CLIENT, LOCAL_SERVER }

/** Immutable callback snapshot. Payloads are stored as hex so mutable Android byte arrays never escape. */
data class DiagnosticEvent(
    val eventId: String,
    val timestamp: String,
    val elapsedMs: Long,
    val sessionId: String?,
    val connectionGeneration: Long?,
    val role: ObservationRole,
    val eventType: String,
    val peerAddress: String?,
    val peerName: String?,
    val statusCode: Int?,
    val description: String,
    val metadata: Map<String, String> = emptyMap(),
    val rawPayloadHex: String? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("event_id", eventId)
        .put("timestamp", timestamp)
        .put("elapsed_ms", elapsedMs)
        .put("session_id", sessionId ?: JSONObject.NULL)
        .put("connection_generation", connectionGeneration ?: JSONObject.NULL)
        .put("role", role.name)
        .put("event", eventType)
        .put("peer_address", peerAddress ?: JSONObject.NULL)
        .put("peer_name", peerName ?: JSONObject.NULL)
        .put("status_code", statusCode ?: JSONObject.NULL)
        .put("description", description)
        .put("metadata", JSONObject().also { out -> metadata.toSortedMap().forEach { (key, value) -> out.put(key, value) } })
        .put("raw_payload_hex", rawPayloadHex ?: JSONObject.NULL)
}

data class ObservationEventInput(
    val role: ObservationRole,
    val eventType: String,
    val sessionId: String? = null,
    val connectionGeneration: Long? = null,
    val peerAddress: String? = null,
    val peerName: String? = null,
    val statusCode: Int? = null,
    val description: String = "",
    val metadata: Map<String, String> = emptyMap(),
    val payload: ByteArray? = null
)

object PayloadHex {
    fun encode(payload: ByteArray?): String? = payload?.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    fun state(payload: ByteArray?): String = when {
        payload == null -> "NO_PAYLOAD_OBSERVED"
        payload.isEmpty() -> "EMPTY_PAYLOAD_RECEIVED"
        else -> "PAYLOAD_RECEIVED_NOT_DECODED"
    }
}

/** Pure policy used at both the activity queue boundary and GATT write boundary. */
object ObserveOnlyCommandGuard {
    const val APPLICATION_COMMANDS_ALLOWED = false
    fun mayEnqueueApplicationCommand(): Boolean = APPLICATION_COMMANDS_ALLOWED
    fun mayWriteApplicationCommand(): Boolean = APPLICATION_COMMANDS_ALLOWED
}

/** Request IDs are scoped to a server session. Protects against duplicate overload dispatch. */
class CallbackDeduper {
    private val seen = LinkedHashSet<String>()
    private val recent = LinkedHashMap<String, Long>()
    @Synchronized fun first(key: String): Boolean {
        if (!seen.add(key)) return false
        while (seen.size > 512) seen.remove(seen.first())
        return true
    }
    /** De-duplicates old/API-33 overload dispatches while allowing later identical BLE values through. */
    @Synchronized fun firstWithin(key: String, elapsedRealtimeMs: Long, duplicateWindowMs: Long = 1L): Boolean {
        val previous = recent[key]
        if (previous != null && elapsedRealtimeMs - previous <= duplicateWindowMs) return false
        recent[key] = elapsedRealtimeMs
        while (recent.size > 512) recent.remove(recent.keys.first())
        return true
    }
}

class ObservationTimeline(private val capacity: Int = 5_000) {
    init { require(capacity > 0) }
    private val events = mutableListOf<DiagnosticEvent>()
    private var originNanos = System.nanoTime()
    private var nextId = 0L
    private var droppedCount = 0L
    @Synchronized fun add(input: ObservationEventInput, timestamp: String): DiagnosticEvent {
        val event = DiagnosticEvent(
            eventId = "EVT-${++nextId}", timestamp = timestamp,
            elapsedMs = ((System.nanoTime() - originNanos) / 1_000_000L).coerceAtLeast(0),
            sessionId = input.sessionId, connectionGeneration = input.connectionGeneration,
            role = input.role, eventType = input.eventType, peerAddress = input.peerAddress,
            peerName = input.peerName, statusCode = input.statusCode,
            description = input.description, metadata = java.util.Collections.unmodifiableMap(input.metadata.toMap()),
            rawPayloadHex = PayloadHex.encode(input.payload?.copyOf())
        )
        events.add(event)
        if (events.size > capacity) { events.removeAt(0); droppedCount++ }
        return event
    }
    @Synchronized fun snapshot(): List<DiagnosticEvent> = events.toList()
    @Synchronized fun droppedEvents(): Long = droppedCount
}
