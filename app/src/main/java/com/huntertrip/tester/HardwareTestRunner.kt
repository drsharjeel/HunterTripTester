package com.huntertrip.tester

enum class TestStepStatus { PENDING, RUNNING, PASSED, FAILED, SKIPPED, NOT_APPLICABLE }
data class HardwareTestStep(val id: String, val title: String, val status: TestStepStatus, val evidence: String? = null)

/** Evidence-gated checklist. Steps advance only when callers supply explicit evidence. */
class HardwareTestRunner {
    val steps = listOf(
        "permissions" to "Bluetooth and permission check", "scan" to "Scan for Tripper Pod", "identify" to "Identify expected device",
        "connect" to "Connect", "discovery" to "Discover services", "inspect" to "Inspect characteristics",
        "server" to "Initialize local server", "advertising" to "Verify advertising state", "server_peer" to "Monitor local server connection",
        "client_peer" to "Monitor remote client connection", "observe_start" to "Start passive observation", "observe_run" to "Observation timer",
        "observe_stop" to "Stop observation", "analyze" to "Analyze captured packets", "crc" to "Validate CRC hypothesis", "report" to "Generate diagnostic report"
    ).map { HardwareTestStep(it.first, it.second, TestStepStatus.PENDING) }.toMutableList()

    data class Evidence(val status: TestStepStatus, val description: String)

    @Synchronized fun reconcile(evidence: Map<String, Evidence>) {
        steps.indices.forEach { index ->
            val step = steps[index]
            val found = evidence[step.id]
            steps[index] = if (found == null) step.copy(status = TestStepStatus.PENDING, evidence = null)
            else step.copy(status = found.status, evidence = found.description)
        }
    }

    @Synchronized fun mark(id: String, status: TestStepStatus, evidence: String? = null) {
        val index = steps.indexOfFirst { it.id == id }
        require(index >= 0) { "Unknown hardware test step: $id" }
        require(status != TestStepStatus.PASSED || !evidence.isNullOrBlank()) { "A step can pass only with recorded evidence" }
        steps[index] = steps[index].copy(status = status, evidence = evidence)
    }
    @Synchronized fun snapshot() = steps.toList()
    @Synchronized fun toJson() = org.json.JSONArray().also { out -> steps.forEach { s -> out.put(org.json.JSONObject().put("id", s.id).put("title", s.title).put("status", s.status.name).put("evidence", s.evidence ?: org.json.JSONObject.NULL)) } }
}
