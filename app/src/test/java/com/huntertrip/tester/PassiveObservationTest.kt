package com.huntertrip.tester

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PassiveObservationTest {
    @Test fun eventSerializationIncludesRoleSessionGenerationAndPayload() {
        val timeline = ObservationTimeline()
        val event = timeline.add(ObservationEventInput(
            role = ObservationRole.LOCAL_SERVER, eventType = "SERVER_WRITE_REQUEST_RECEIVED",
            sessionId = "SERVER-001", connectionGeneration = 1, peerAddress = "00:60:37:59:FD:51",
            statusCode = 0, description = "captured", metadata = mapOf("request_id" to "4"), payload = byteArrayOf(0xAA.toByte(), 0x01)
        ), "2026-01-01T00:00:00.000Z")
        val serialized = JSONObject(event.toJson().toString())
        assertEquals("LOCAL_SERVER", serialized.getString("role"))
        assertEquals("SERVER-001", serialized.getString("session_id"))
        assertEquals(1, serialized.getLong("connection_generation"))
        assertEquals("AA01", serialized.getString("raw_payload_hex"))
        assertEquals("4", serialized.getJSONObject("metadata").getString("request_id"))
    }

    @Test fun payloadHexDistinguishesNullEmptyAndBytesAndCopiesInput() {
        assertNull(PayloadHex.encode(null))
        assertEquals("", PayloadHex.encode(byteArrayOf()))
        assertEquals("NO_PAYLOAD_OBSERVED", PayloadHex.state(null))
        assertEquals("EMPTY_PAYLOAD_RECEIVED", PayloadHex.state(byteArrayOf()))
        assertEquals("PAYLOAD_RECEIVED_NOT_DECODED", PayloadHex.state(byteArrayOf(0x10)))
        val input = byteArrayOf(0x10)
        val event = ObservationTimeline().add(ObservationEventInput(ObservationRole.LOCAL_SERVER, "payload", payload = input), "t")
        input[0] = 0x20
        assertEquals("10", event.rawPayloadHex)
    }

    @Test fun eventOrderingAndSessionGenerationAreIsolated() {
        val timeline = ObservationTimeline()
        val first = timeline.add(ObservationEventInput(ObservationRole.REMOTE_CLIENT, "REMOTE_CLIENT_CONNECTED", "REMOTE-001", 1), "t1")
        val second = timeline.add(ObservationEventInput(ObservationRole.LOCAL_SERVER, "SERVER_CLIENT_CONNECTED", "SERVER-001", 1), "t2")
        val third = timeline.add(ObservationEventInput(ObservationRole.REMOTE_CLIENT, "REMOTE_CLIENT_DISCONNECTED", "REMOTE-002", 2), "t3")
        assertTrue(first.elapsedMs <= second.elapsedMs && second.elapsedMs <= third.elapsedMs)
        assertEquals(listOf("EVT-1", "EVT-2", "EVT-3"), timeline.snapshot().map { it.eventId })
        assertEquals("REMOTE-001", first.sessionId)
        assertEquals("SERVER-001", second.sessionId)
        assertNotEquals(first.sessionId, third.sessionId)
    }

    @Test fun duplicateCallbackKeyIsOnlyAcceptedOnce() {
        val deduper = CallbackDeduper()
        assertTrue(deduper.first("SERVER-001:write:5"))
        assertFalse(deduper.first("SERVER-001:write:5"))
        assertTrue(deduper.first("SERVER-002:write:5"))
    }

    @Test fun serverWritePolicyAcceptsOnlyExpectedNonPreparedZeroOffsetWrites() {
        val allowed = GattServerRequestPolicy.evaluate(PacketEncoder.CHARACTERISTIC, 0, false)
        assertTrue(allowed.accepted)
        assertEquals(0, allowed.responseStatus(true))
        assertNull(allowed.responseStatus(false))
        assertEquals(GattServerRequestPolicy.INVALID_OFFSET, GattServerRequestPolicy.evaluate(PacketEncoder.CHARACTERISTIC, 2, false).statusCode)
        assertEquals(GattServerRequestPolicy.REQUEST_NOT_SUPPORTED, GattServerRequestPolicy.evaluate(PacketEncoder.CHARACTERISTIC, 0, true).statusCode)
        assertEquals(GattServerRequestPolicy.WRITE_NOT_PERMITTED, GattServerRequestPolicy.evaluate("00000000-0000-0000-0000-000000000000", 0, false).statusCode)
    }

    @Test fun serverWriteEventCapturesRequestMetadataAndRawHexWithoutDecoding() {
        val event = GattServerRequestPolicy.observationEvent("SERVER-009", 9, "00:60:37:59:FD:51", "RE_DISP",
            PacketEncoder.CHARACTERISTIC, 3, 17, 0, true, false, byteArrayOf(0xAA.toByte(), 0xBB.toByte()))
        assertEquals(ObservationRole.LOCAL_SERVER, event.role)
        assertEquals("SERVER_WRITE_REQUEST_RECEIVED", event.eventType)
        assertEquals("17", event.metadata["request_id"])
        assertEquals("true", event.metadata["response_needed"])
        assertEquals("2", event.metadata["payload_length"])
        assertEquals("AABB", PayloadHex.encode(event.payload))
        assertEquals(GattServerRequestPolicy.SUCCESS, event.statusCode)
    }

    @Test fun reportSeparatesRolesAndMarksNoServerWritesWithoutClaimingFailure() {
        val events = listOf(
            DiagnosticEvent("EVT-1", "t1", 0, "REMOTE-001", 1, ObservationRole.REMOTE_CLIENT, "REMOTE_CLIENT_CONNECTED", "00:60:37:59:FD:51", "RE_DISP", 0, "transport connected"),
            DiagnosticEvent("EVT-2", "t2", 5, "SERVER-001", 1, ObservationRole.LOCAL_SERVER, "SERVER_CLIENT_CONNECTED", "00:60:37:59:FD:51", "RE_DISP", 0, "peer callback")
        )
        val report = ObservationReport(JSONObject().put("applicationVersion", "0.3"), events, snapshot(ObservationState.COMPLETED, "start", "end", 0, 5, 5, "user_stop"))
        val json = JSONObject(report.toJson().toString())
        assertEquals(1, json.getJSONArray("remote_client_timeline").length())
        assertEquals(1, json.getJSONArray("local_server_timeline").length())
        assertFalse(json.getJSONObject("summary").getBoolean("incoming_server_write_requests_observed"))
        assertEquals("NO_SERVER_WRITE_REQUESTS_OBSERVED", json.getJSONObject("summary").getString("server_write_observation"))
        assertFalse(json.getJSONObject("summary").getBoolean("application_commands_transmitted"))
        assertTrue(report.toText().contains("NO_SERVER_WRITE_REQUESTS_OBSERVED"))
        assertTrue(report.toText().contains("PHONE → TRIPPER POD"))
        assertTrue(report.toText().contains("TRIPPER POD → PHONE SERVER"))
    }

    @Test fun reportCallsOutKnownCharacteristicProperty04Explicitly() {
        val event = DiagnosticEvent("EVT-1", "t", 1, "REMOTE-001", 1, ObservationRole.REMOTE_CLIENT,
            "REMOTE_CHARACTERISTIC_DISCOVERED", null, null, 0, "inspected", mapOf("characteristic_uuid" to PacketEncoder.CHARACTERISTIC, "properties_hex" to "0x04"))
        val summary = JSONObject(ObservationReport(JSONObject(), listOf(event), snapshot(ObservationState.COMPLETED, "s", "e", 0, 1, 1, "user_stop")).toJson().toString()).getJSONObject("summary")
        assertEquals("confirmed", summary.getString("expected_characteristic_property_0x04"))
    }

    @Test fun observeOnlyGuardCannotQueueApplicationCommands() {
        assertFalse(ObserveOnlyCommandGuard.mayEnqueueApplicationCommand())
        assertFalse(ObserveOnlyCommandGuard.mayWriteApplicationCommand())
        val queue = SessionWriteQueue<String> { ObserveOnlyCommandGuard.mayEnqueueApplicationCommand() }
        assertFalse(queue.add(queue.session, "show pin"))
        assertTrue(queue.isEmpty)
    }

    @Test fun disconnectEventsAreSerializableInCombinedTimeline() {
        val event = DiagnosticEvent("EVT-1", "t", 9, "REMOTE-001", 1, ObservationRole.REMOTE_CLIENT, "REMOTE_CLIENT_DISCONNECTED", "AA:BB", null, 19, "remote disconnected")
        val report = ObservationReport(JSONObject(), listOf(event), snapshot(ObservationState.COMPLETED, "start", "end", 0, 9, 9, "user_stop"))
        assertEquals("REMOTE_CLIENT_DISCONNECTED", JSONObject(report.toJson().toString()).getJSONArray("combined_timeline").getJSONObject(0).getString("event"))
    }

    @Test fun observationStartsWithWallAndMonotonicClocksAndStopsWithDuration() {
        var elapsed = 100L
        var wall = "2026-12-13T08:00:00.000Z"
        val controller = ObservationSessionController({ elapsed }, { wall }, { "OBS-1" })
        val started = controller.start()!!
        assertEquals(ObservationState.OBSERVING, started.state)
        assertEquals("2026-12-13T08:00:00.000Z", started.startedAt)
        assertEquals(100L, started.startedElapsedRealtimeMs)
        elapsed = 4_600L; wall = "2026-12-13T08:00:04.500Z"
        assertEquals(4500L, controller.snapshot().durationMs)
        val stopped = controller.stop("user_stop")!!
        assertEquals(ObservationState.COMPLETED, stopped.state)
        assertEquals(ObservationExportStatus.COMPLETED, stopped.exportStatus)
        assertEquals(4500L, stopped.durationMs)
        assertEquals("2026-12-13T08:00:04.500Z", stopped.endedAt)
        assertEquals("user_stop", stopped.stopReason)
    }

    @Test fun duplicateStartAndStopAreRejected() {
        var elapsed = 1L
        val controller = ObservationSessionController({ elapsed }, { "t" }, { "OBS-one" })
        assertNotNull(controller.start())
        assertNull(controller.start())
        elapsed = 5
        assertNotNull(controller.stop())
        assertNull(controller.stop())
        assertNull(controller.interrupt("duplicate"))
    }

    @Test fun newSessionCannotBeChangedByOldSessionTimerIdentity() {
        var elapsed = 0L
        var id = 0
        val controller = ObservationSessionController({ elapsed }, { "t$elapsed" }, { "OBS-${++id}" })
        val old = controller.start()!!
        elapsed = 5; controller.stop()
        val next = controller.start()!!
        assertEquals("OBS-1", old.sessionId)
        assertEquals("OBS-2", next.sessionId)
        assertEquals(ObservationState.OBSERVING, controller.snapshot().state)
        assertNotEquals(old.sessionId, controller.snapshot().sessionId)
    }

    @Test fun exportBeforeStartIsNotStartedAndNeverLooksCompleted() {
        val report = ObservationReport(JSONObject(), emptyList(), snapshot())
        val meta = JSONObject(report.toJson().toString()).getJSONObject("metadata")
        assertEquals("NOT_STARTED", meta.getString("observation_status"))
        assertEquals("IDLE", meta.getString("observation_state"))
        assertTrue(meta.isNull("observation_started_at"))
        assertTrue(meta.isNull("observation_ended_at"))
        assertEquals(0L, meta.getLong("observation_duration_ms"))
        assertTrue(report.toText().contains("not started"))
    }

    @Test fun completedZeroRequestWindowIsDistinctFromNeverStarted() {
        val completed = snapshot(ObservationState.COMPLETED, "start", "end", 10, 1010, 1000, "user_stop")
        val meta = JSONObject(ObservationReport(JSONObject(), emptyList(), completed).toJson().toString()).getJSONObject("metadata")
        assertEquals("COMPLETED", meta.getString("observation_status"))
        assertEquals(1000L, meta.getLong("observation_duration_ms"))
        assertEquals(0, meta.getInt("incoming_write_count"))
        assertEquals(0, meta.getInt("incoming_read_count"))
    }

    @Test fun interruptedWindowRetainsElapsedTimeAndReason() {
        var elapsed = 10L
        val controller = ObservationSessionController({ elapsed }, { "utc" }, { "OBS-i" })
        controller.start(); elapsed = 95
        val interrupted = controller.interrupt("remote_client_disconnected")!!
        assertEquals(ObservationState.INTERRUPTED, interrupted.state)
        assertEquals(ObservationExportStatus.INTERRUPTED, interrupted.exportStatus)
        assertEquals(85L, interrupted.durationMs)
        assertEquals("remote_client_disconnected", interrupted.stopReason)
    }

    @Test fun failureHasExplicitFailedStatusAndReason() {
        var elapsed = 2L
        val controller = ObservationSessionController({ elapsed }, { "utc" }, { "OBS-f" })
        controller.start(); elapsed = 8
        val failed = controller.fail("adapter_lost")!!
        assertEquals(ObservationState.FAILED, failed.state)
        assertEquals(ObservationExportStatus.FAILED, failed.exportStatus)
        assertEquals(6L, failed.durationMs)
        assertEquals("adapter_lost", failed.stopReason)
    }

    @Test fun reportCapturesCharacteristicReadAndDescriptorRequestsSeparately() {
        val events = listOf(
            diagnostic("SERVER_READ_REQUEST_RECEIVED", ObservationRole.LOCAL_SERVER),
            diagnostic("SERVER_DESCRIPTOR_READ_REQUEST", ObservationRole.LOCAL_SERVER),
            diagnostic("SERVER_DESCRIPTOR_WRITE_REQUEST", ObservationRole.LOCAL_SERVER),
            diagnostic("REMOTE_NOTIFICATION_RECEIVED", ObservationRole.REMOTE_CLIENT)
        )
        val meta = JSONObject(ObservationReport(JSONObject(), events, snapshot(ObservationState.COMPLETED, "s", "e", 1, 2, 1, "user_stop")).toJson().toString()).getJSONObject("metadata")
        assertEquals(1, meta.getInt("incoming_read_count"))
        assertEquals(1, meta.getInt("incoming_descriptor_read_count"))
        assertEquals(1, meta.getInt("incoming_descriptor_write_count"))
        assertEquals(1, meta.getInt("remote_notification_count"))
    }

    @Test fun bothRolesKeepIndependentOrderedSessionsInCombinedTimeline() {
        val events = listOf(
            DiagnosticEvent("EVT-1", "2026-12-13T08:51:13.039Z", 0, "SERVER-001", 1, ObservationRole.LOCAL_SERVER, "SERVER_CLIENT_CONNECTED", "00:60:37:59:FD:51", "RE_DISP", 0, "server callback"),
            DiagnosticEvent("EVT-2", "2026-12-13T08:51:13.073Z", 34, "REMOTE-001", 1, ObservationRole.REMOTE_CLIENT, "REMOTE_CLIENT_CONNECTED", "00:60:37:59:FD:51", "RE_DISP", 0, "client callback")
        )
        val report = ObservationReport(JSONObject(), events, snapshot(ObservationState.COMPLETED, "s", "e", 0, 34, 34, "user_stop"))
        val root = JSONObject(report.toJson().toString())
        val combined = root.getJSONArray("combined_timeline")
        assertEquals("LOCAL_SERVER", combined.getJSONObject(0).getString("role"))
        assertEquals("REMOTE_CLIENT", combined.getJSONObject(1).getString("role"))
        assertEquals("SERVER-001", combined.getJSONObject(0).getString("session_id"))
        assertEquals("REMOTE-001", combined.getJSONObject(1).getString("session_id"))
        assertEquals("2026-12-13T08:51:13.073Z", combined.getJSONObject(1).getString("timestamp"))
    }

    @Test fun duplicateApiOverloadCallbackRequestIsDeduplicatedBySessionAndRequest() {
        val deduper = CallbackDeduper()
        val sameApiRequest = "SERVER-001:characteristic-write:7"
        assertTrue(deduper.first(sameApiRequest))
        assertFalse(deduper.first(sameApiRequest))
        assertTrue(deduper.first("SERVER-002:characteristic-write:7"))
    }

    @Test fun legacyAndApi33ClientCallbackOverloadsDeduplicateOnlySameInstantPayload() {
        val deduper = CallbackDeduper()
        val callbackFingerprint = "notification:1:${PacketEncoder.CHARACTERISTIC}:AABB"
        assertTrue(deduper.firstWithin(callbackFingerprint, 100)) // legacy overload
        assertFalse(deduper.firstWithin(callbackFingerprint, 101)) // API 33 overload for same callback
        assertTrue(deduper.firstWithin(callbackFingerprint, 102)) // later identical notification remains observable
    }

    @Test fun startingAndStoppingObservationDoesNotQueueProtocolCommands() {
        var elapsed = 0L
        val controller = ObservationSessionController({ elapsed }, { "utc" }, { "OBS-safe" })
        val queue = SessionWriteQueue<String> { ObserveOnlyCommandGuard.mayEnqueueApplicationCommand() }
        assertNotNull(controller.start())
        elapsed = 90_000L
        assertNotNull(controller.stop())
        assertFalse(ObserveOnlyCommandGuard.mayEnqueueApplicationCommand())
        assertFalse(ObserveOnlyCommandGuard.mayWriteApplicationCommand())
        assertFalse(queue.add(queue.session, "time sync"))
        assertTrue(queue.isEmpty)
    }

    private fun snapshot(
        state: ObservationState = ObservationState.IDLE,
        started: String? = null,
        ended: String? = null,
        startElapsed: Long? = null,
        endElapsed: Long? = null,
        duration: Long = 0,
        reason: String? = null
    ) = ObservationSnapshot(if (state == ObservationState.IDLE) null else "OBS-test", state, started, ended, startElapsed, endElapsed, duration, reason)

    private fun diagnostic(type: String, role: ObservationRole) = DiagnosticEvent("$type-id", "2026-12-13T08:00:00.000Z", 0, "SESSION-1", 1, role, type, null, null, 0, type,
        mapOf("observation_session_id" to "OBS-test"))
}
