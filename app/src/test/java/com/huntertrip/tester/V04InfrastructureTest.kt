package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class V04InfrastructureTest {
    @Test fun codecParsesAndNormalizesHex() {
        assertArrayEquals(byteArrayOf(0x0A, 0xFF.toByte()), PacketCodec.parseHex("0x0a:ff"))
        assertEquals("0AFF", PacketCodec.toHex(PacketCodec.parseHex("0a ff")))
    }

    @Test fun codecRejectsMalformedAndOddHex() {
        assertFalse(runCatching { PacketCodec.parseHex("ABC") }.isSuccess)
        assertFalse(runCatching { PacketCodec.parseHex("GH") }.isSuccess)
    }

    @Test fun decoderKeepsUnknownBytesUninterpretedAndSupportsEndianness() {
        val decoded = PacketDecoder.decodeHex("01 02 03 04")
        assertEquals("01020304", decoded.bytesHex)
        assertEquals(listOf(1, 2, 3, 4), decoded.byteFields)
        assertEquals(0x0102, PacketDecoder.readUInt16BigEndian(decoded.bytesHex.let(PacketCodec::parseHex), 0))
        assertEquals(0x0201, PacketDecoder.readUInt16LittleEndian(decoded.bytesHex.let(PacketCodec::parseHex), 0))
        assertEquals(EvidenceClass.HYPOTHESIS, decoded.evidence)
        assertFalse(runCatching { PacketDecoder.readUInt16BigEndian(byteArrayOf(1), 0) }.isSuccess)
    }

    @Test fun crcHypothesisMatchesReferenceVectorAndRejectsCorruption() {
        val data = "123456789".toByteArray()
        val valid = data + byteArrayOf(0x29, 0xB1.toByte())
        assertEquals(0x29B1, PacketCodec.verifyTrailingBigEndianCrc(valid).computed)
        assertTrue(PacketCodec.verifyTrailingBigEndianCrc(valid).matches)
        valid[0] = 'X'.code.toByte()
        assertFalse(PacketCodec.verifyTrailingBigEndianCrc(valid).matches)
    }

    @Test fun packetAnalysisReportsDistributionDuplicatesAndFrequencies() {
        val result = ProtocolAnalyzer.analyze(listOf("0102", "0102", "01FF00"))
        assertEquals(3, result.packetCount)
        assertEquals(2, result.uniquePacketCount)
        assertEquals(mapOf(2 to 2, 3 to 1), result.lengthDistribution)
        assertEquals(2, result.duplicateCounts["0102"])
        assertEquals("01", result.commonPrefixHex)
    }

    @Test fun packetCaptureIsBoundedAndKeepsPreparedFragmentsSeparate() {
        val engine = PacketCaptureEngine(1)
        val event = DiagnosticEvent("E", "2026-01-01T00:00:00.000Z", 10, "SERVER-1", 4, ObservationRole.LOCAL_SERVER,
            "SERVER_WRITE_REQUEST_RECEIVED", "P", "Pod", 0, "write", mapOf("observation_session_id" to "OBS-A", "characteristic_uuid" to "c", "offset" to "7", "prepared_write" to "true", "response_needed" to "false"), "AABB")
        val packet = engine.capture(event)!!
        assertEquals("CAPTURED_FRAGMENT_NOT_REASSEMBLED", packet.captureStatus)
        assertEquals(2, packet.payloadLength)
        assertEquals("OBS-A", packet.observationSessionId)
        assertNull(engine.capture(event.copy(rawPayloadHex = null)))
        engine.capture(event.copy(eventId = "E2", rawPayloadHex = "CC"))
        assertEquals(1, engine.snapshot().size)
        assertEquals("CC", engine.snapshot().single().payloadHex)
    }

    @Test fun simulationUsesIsolatedSyntheticSessions() {
        val result = SimulationEngine.run(SimulationScenario.SYNTHETIC_REQUESTS)
        assertTrue(result.label == "SIMULATION")
        assertTrue(result.sessionId.startsWith("SIM-"))
        assertTrue(result.events.all { it.sessionId == result.sessionId && it.metadata["simulation"] == "true" })
        assertTrue(result.packets.all { it.captureStatus == "SIMULATED_NOT_HARDWARE" })
        assertTrue(result.events.none { it.eventType.startsWith("GATT_WRITE") })
        SimulationScenario.values().forEach { scenario ->
            val run = SimulationEngine.run(scenario)
            assertTrue(run.events.all { it.sessionId == run.sessionId && it.metadata["simulation"] == "true" })
        }
    }

    @Test fun reportIncludesPacketAnalysisResearchAndFalseCommandStatus() {
        val observation = ObservationSnapshot("OBS-A", ObservationState.COMPLETED, "2026-01-01T00:00:00.000Z", "2026-01-01T00:00:01.000Z", 1, 1001, 1000, "user_stop")
        val packet = CapturedPacket("PKT-1", observation.startedAt!!, 1, "OBS-A", "SERVER-1", 1, "LOCAL_SERVER", "char", null, 0, false, false, "31323334353637383929B1", "APPLICATION_VISIBLE_GATT_PAYLOAD")
        val report = ObservationReport(org.json.JSONObject().put("applicationVersion", "0.4.0"), emptyList(), observation, listOf(packet))
        val json = report.toJson()
        assertEquals(1, json.getJSONArray("packet_captures").length())
        assertEquals(1, json.getJSONObject("packet_analysis").getInt("packet_count"))
        assertEquals(false, json.getJSONObject("metadata").getBoolean("application_commands_transmitted"))
        assertEquals("NOT_IMPLEMENTED_PHONE_DOES_NOT_ADVERTISE", json.getJSONObject("metadata").getString("advertising_state"))
        assertEquals(7, json.getJSONObject("metadata").getJSONArray("command_registry").length())
        assertTrue(report.toCompactSummary().contains("Application commands transmitted: false"))
    }

    @Test fun v05ReportExportsTimelineHierarchyAndExplicitZeroPayloadLimitation() {
        val svc = "01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0"
        val chr = "01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0"
        val timeline = ObservationTimeline()
        val events = listOf(
            ObservationEventInput(ObservationRole.REMOTE_CLIENT, "REMOTE_CLIENT_CONNECTION_REQUESTED", "REMOTE-003", 3, "00:60:37:59:FD:51", "RE_DISP"),
            ObservationEventInput(ObservationRole.REMOTE_CLIENT, "REMOTE_SERVICE_DISCOVERED", "REMOTE-003", 3, metadata = mapOf("service_uuid" to svc, "primary" to "true")),
            ObservationEventInput(ObservationRole.REMOTE_CLIENT, "REMOTE_CHARACTERISTIC_DISCOVERED", "REMOTE-003", 3, metadata = mapOf("service_uuid" to svc, "characteristic_uuid" to chr, "properties_hex" to "0x04", "read" to "false", "write" to "false", "write_without_response" to "true", "notify" to "false", "indicate" to "false", "permission_read" to "false", "permission_write" to "true", "descriptor_count" to "0"))
        ).map { timeline.add(it, "2026-12-13T08:51:13.039Z") }
        val observation = ObservationSnapshot("OBS-HW", ObservationState.COMPLETED, "2026-12-13T08:51:00.000Z", "2026-12-13T08:53:01.074Z", 1, 121075, 121074, "user_stop")
        val report = ObservationReport(org.json.JSONObject().put("applicationVersion", "0.5.0"), events, observation)
        val json = report.toJson()
        val metadata = json.getJSONObject("metadata")
        assertEquals("0.5.0", metadata.getString("applicationVersion"))
        assertEquals(3, json.getJSONArray("connection_timeline").length())
        val hierarchy = json.getJSONObject("gatt_hierarchy")
        assertEquals(1, hierarchy.getInt("service_count"))
        val characteristic = hierarchy.getJSONArray("services").getJSONObject(0).getJSONArray("characteristics").getJSONObject(0)
        assertEquals("0x04", characteristic.getString("properties_hex"))
        assertTrue(characteristic.getBoolean("write_without_response"))
        assertFalse(characteristic.getBoolean("read"))
        assertEquals(0, json.getJSONArray("packet_captures").length())
        assertEquals("NOT_IMPLEMENTED_PHONE_DOES_NOT_ADVERTISE", metadata.getString("advertising_state"))
        assertEquals(false, metadata.getBoolean("application_commands_transmitted"))
        assertTrue(report.toText().contains("HunterTrip Tester — Version 0.5.0"))
        assertTrue(report.toText().contains("NO APPLICATION-VISIBLE GATT PAYLOADS CAPTURED"))
    }

    @Test fun commandsRemainDisabledAndGuardBlocksEnqueueAndWrite() {
        assertEquals(7, ProtocolResearch.commands.size)
        assertTrue(ProtocolResearch.commands.all { it.implementationStatus == CommandStatus.DISABLED && it.knownPacketFormat == null })
        assertFalse(ObserveOnlyCommandGuard.mayEnqueueApplicationCommand())
        assertFalse(ObserveOnlyCommandGuard.mayWriteApplicationCommand())
        val queue = SessionWriteQueue<ByteArray> { ObserveOnlyCommandGuard.mayEnqueueApplicationCommand() }
        assertFalse(queue.add(queue.session, byteArrayOf(1)))
    }

    @Test fun guidedRunnerRequiresEvidenceToPassAndMarksAdvertisingUnavailable() {
        val runner = HardwareTestRunner()
        assertFalse(runCatching { runner.mark("scan", TestStepStatus.PASSED) }.isSuccess)
        runner.mark("scan", TestStepStatus.PASSED, "scan callback at 00:00:01")
        runner.mark("advertising", TestStepStatus.NOT_APPLICABLE, "Phone advertising is not implemented")
        assertEquals(TestStepStatus.PASSED, runner.snapshot().first { it.id == "scan" }.status)
        assertEquals(TestStepStatus.NOT_APPLICABLE, runner.snapshot().first { it.id == "advertising" }.status)
    }
}
