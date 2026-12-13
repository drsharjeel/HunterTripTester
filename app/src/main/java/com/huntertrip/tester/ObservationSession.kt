package com.huntertrip.tester

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

enum class ObservationState { IDLE, STARTING, OBSERVING, STOPPING, COMPLETED, INTERRUPTED, FAILED }
enum class ObservationExportStatus { NOT_STARTED, RUNNING, COMPLETED, INTERRUPTED, FAILED }

data class ObservationSnapshot(
    val sessionId: String?,
    val state: ObservationState,
    val startedAt: String?,
    val endedAt: String?,
    val startedElapsedRealtimeMs: Long?,
    val endedElapsedRealtimeMs: Long?,
    val durationMs: Long,
    val stopReason: String?
) {
    val exportStatus: ObservationExportStatus get() = when (state) {
        ObservationState.IDLE -> ObservationExportStatus.NOT_STARTED
        ObservationState.STARTING, ObservationState.OBSERVING, ObservationState.STOPPING -> ObservationExportStatus.RUNNING
        ObservationState.COMPLETED -> ObservationExportStatus.COMPLETED
        ObservationState.INTERRUPTED -> ObservationExportStatus.INTERRUPTED
        ObservationState.FAILED -> ObservationExportStatus.FAILED
    }
}

/** Synchronized observation lifecycle. Wall-clock timestamps and monotonic duration never share a clock. */
class ObservationSessionController(
    private val elapsedRealtime: () -> Long,
    private val timestamp: () -> String,
    private val newSessionId: () -> String = { "OBS-${UUID.randomUUID()}" }
) {
    private var current = ObservationSnapshot(null, ObservationState.IDLE, null, null, null, null, 0L, null)

    @Synchronized
    fun start(): ObservationSnapshot? {
        if (current.state == ObservationState.STARTING || current.state == ObservationState.OBSERVING || current.state == ObservationState.STOPPING) return null
        current = current.copy(state = ObservationState.STARTING)
        val started = timestamp()
        val elapsed = elapsedRealtime()
        current = ObservationSnapshot(newSessionId(), ObservationState.OBSERVING, started, null, elapsed, null, 0L, null)
        return current
    }

    @Synchronized
    fun stop(reason: String = "user_stop"): ObservationSnapshot? = finish(ObservationState.COMPLETED, reason)

    @Synchronized
    fun interrupt(reason: String): ObservationSnapshot? = finish(ObservationState.INTERRUPTED, reason)

    @Synchronized
    fun fail(reason: String): ObservationSnapshot? = finish(ObservationState.FAILED, reason)

    @Synchronized
    fun snapshot(): ObservationSnapshot = current.copy(durationMs = durationNow())

    private fun finish(terminal: ObservationState, reason: String): ObservationSnapshot? {
        if (current.state != ObservationState.OBSERVING) return null
        current = current.copy(state = ObservationState.STOPPING)
        val ended = elapsedRealtime()
        val duration = (ended - (current.startedElapsedRealtimeMs ?: ended)).coerceAtLeast(0)
        current = current.copy(state = terminal, endedAt = timestamp(), endedElapsedRealtimeMs = ended, durationMs = duration, stopReason = reason)
        return current
    }

    private fun durationNow(): Long {
        val start = current.startedElapsedRealtimeMs ?: return 0L
        val end = current.endedElapsedRealtimeMs ?: if (current.state == ObservationState.OBSERVING || current.state == ObservationState.STARTING || current.state == ObservationState.STOPPING) elapsedRealtime() else return current.durationMs
        return (end - start).coerceAtLeast(0)
    }

    companion object {
        fun utcTimestamp(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
    }
}
