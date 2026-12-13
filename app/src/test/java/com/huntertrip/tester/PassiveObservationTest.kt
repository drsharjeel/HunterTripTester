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
        val report = ObservationReport(JSONObject().put("applicationVersion", "0.3"), events, "start", "end")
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
        val summary = JSONObject(ObservationReport(JSONObject(), listOf(event), "s", "e").toJson().toString()).getJSONObject("summary")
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
        val report = ObservationReport(JSONObject(), listOf(event), "start", "end")
        assertEquals("REMOTE_CLIENT_DISCONNECTED", JSONObject(report.toJson().toString()).getJSONArray("combined_timeline").getJSONObject(0).getString("event"))
    }
}
