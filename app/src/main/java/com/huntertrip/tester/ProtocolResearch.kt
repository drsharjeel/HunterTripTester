package com.huntertrip.tester

import org.json.JSONArray
import org.json.JSONObject

enum class EvidenceClass { CONFIRMED_BY_HARDWARE, CONFIRMED_BY_CODE, COMMUNITY_REPORTED, HYPOTHESIS, UNKNOWN }
enum class CommandStatus { NOT_RESEARCHED, HYPOTHESIS, IMPLEMENTED_OFFLINE, SIMULATED, HARDWARE_UNVERIFIED, HARDWARE_VERIFIED, DISABLED }

data class ProtocolFinding(val key: String, val value: String, val evidence: EvidenceClass, val note: String)

/** Research metadata only. A registry entry never constitutes permission to send. */
data class CommandDefinition(
    val id: String,
    val description: String,
    val evidence: EvidenceClass,
    val knownPacketFormat: String?,
    val requiredParameters: List<String>,
    val crcRequirements: String?,
    val preconditions: List<String>,
    val expectedResponse: String?,
    val safetyStatus: String = "LIVE_TRANSMISSION_DISABLED",
    val implementationStatus: CommandStatus = CommandStatus.DISABLED
) {
    fun toJson() = JSONObject().put("command_id", id).put("description", description).put("evidence", evidence.name)
        .put("known_packet_format", knownPacketFormat ?: JSONObject.NULL).put("required_parameters", JSONArray(requiredParameters))
        .put("crc_requirements", crcRequirements ?: JSONObject.NULL).put("preconditions", JSONArray(preconditions))
        .put("expected_response", expectedResponse ?: JSONObject.NULL).put("safety_status", safetyStatus)
        .put("implementation_status", implementationStatus.name)
}

object ProtocolResearch {
    val findings = listOf(
        ProtocolFinding("expected_service_uuid", PacketEncoder.SERVICE, EvidenceClass.COMMUNITY_REPORTED, "Observed in prior user-supplied Tripper Pod test notes."),
        ProtocolFinding("expected_characteristic_uuid", PacketEncoder.CHARACTERISTIC, EvidenceClass.COMMUNITY_REPORTED, "Observed in prior user-supplied Tripper Pod test notes."),
        ProtocolFinding("characteristic_property_0x04", "WRITE_WITHOUT_RESPONSE", EvidenceClass.COMMUNITY_REPORTED, "Previously reported discovery result; validate against each hardware session."),
        ProtocolFinding("packet_length_crc_layout", "18 data bytes + 2 trailing CRC bytes", EvidenceClass.HYPOTHESIS, "Community-derived packet format hypothesis; not an official specification."),
        ProtocolFinding("crc", "CRC-16/CCITT-FALSE; poly=0x1021 init=0xFFFF refin=false refout=false xorout=0x0000", EvidenceClass.HYPOTHESIS, "Candidate CRC hypothesis. A match on one packet does not confirm protocol semantics.")
    )
    val commands = listOf("show_pin", "resume", "pin_confirmation", "time_synchronization", "firmware_ping", "keepalive", "other_discovered").map { id ->
        CommandDefinition(id, when (id) {
            "show_pin" -> "Show PIN"; "resume" -> "Resume"; "pin_confirmation" -> "PIN confirmation"
            "time_synchronization" -> "Time synchronization"; "firmware_ping" -> "Firmware ping"; "keepalive" -> "Keepalive"
            else -> "Other discovered command"
        }, EvidenceClass.UNKNOWN, null, emptyList(), null, emptyList(), null)
    }
    fun commandsJson() = JSONArray().also { out -> commands.forEach { out.put(it.toJson()) } }
    fun findingsJson() = JSONArray().also { out -> findings.forEach { f -> out.put(JSONObject().put("key", f.key).put("value", f.value).put("evidence", f.evidence.name).put("note", f.note)) } }
}

