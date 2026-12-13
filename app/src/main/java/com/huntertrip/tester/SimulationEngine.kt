package com.huntertrip.tester

import java.util.UUID

enum class SimulationScenario { DISCOVERY_ONLY, CONNECTION_FAILURE, ZERO_REQUEST_OBSERVATION, SYNTHETIC_REQUESTS, MALFORMED_AND_CRC_EXAMPLES, DUPLICATE_AND_STALE_CALLBACKS }

data class SimulationResult(val sessionId: String, val scenario: SimulationScenario, val events: List<DiagnosticEvent>, val packets: List<CapturedPacket>) {
    val label = "SIMULATION"
}

/** Pure offline simulator. It has no Android Bluetooth references and cannot touch a physical connection. */
object SimulationEngine {
    fun run(scenario: SimulationScenario, timestamp: String = ObservationSessionController.utcTimestamp()): SimulationResult {
        val id = "SIM-${UUID.randomUUID()}"
        val rawEvents = when (scenario) {
            SimulationScenario.DISCOVERY_ONLY, SimulationScenario.ZERO_REQUEST_OBSERVATION -> listOf("SIM_SCAN_RESULT", "SIM_REMOTE_CONNECTED", "SIM_SERVICE_DISCOVERED")
            SimulationScenario.CONNECTION_FAILURE -> listOf("SIM_SCAN_RESULT", "SIM_REMOTE_CONNECTION_FAILED")
            SimulationScenario.SYNTHETIC_REQUESTS -> listOf("SIM_SERVER_CLIENT_CONNECTED", "SIM_SERVER_WRITE_REQUEST", "SIM_SERVER_READ_REQUEST")
            SimulationScenario.MALFORMED_AND_CRC_EXAMPLES -> listOf("SIM_EMPTY_PAYLOAD", "SIM_MALFORMED_HEX_EXAMPLE", "SIM_CRC_VALID_EXAMPLE", "SIM_CRC_INVALID_EXAMPLE")
            SimulationScenario.DUPLICATE_AND_STALE_CALLBACKS -> listOf("SIM_REMOTE_CONNECTED", "SIM_DUPLICATE_CALLBACK", "SIM_STALE_CALLBACK_IGNORED")
        }
        val events = rawEvents.mapIndexed { index, type ->
            DiagnosticEvent("$id-EVT-${index + 1}", timestamp, index.toLong(), id, index.toLong(),
                if (type.contains("SERVER")) ObservationRole.LOCAL_SERVER else ObservationRole.REMOTE_CLIENT,
                type, "SIMULATED-PEER", "SIMULATION", 0, "Synthetic offline event; not from hardware",
                mapOf("simulation" to "true"), when (type) { "SIM_SERVER_WRITE_REQUEST" -> "0011223344"; "SIM_CRC_VALID_EXAMPLE" -> "31323334353637383929B1"; "SIM_CRC_INVALID_EXAMPLE" -> "3132333435363738390000"; else -> null })
        }
        val packets = events.mapIndexedNotNull { index, event -> event.rawPayloadHex?.let { CapturedPacket("$id-PKT-${index + 1}", timestamp, index.toLong(), null, id, index.toLong(), event.role.name, null, null, 0, false, false, it, "SIMULATED_NOT_HARDWARE") } }
        return SimulationResult(id, scenario, events, packets)
    }
}

