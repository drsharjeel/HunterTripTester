package com.huntertrip.tester

import org.json.JSONArray
import org.json.JSONObject
import java.util.LinkedHashMap

/** Bounded application-visible GATT payload store. Prepared fragments stay separate records. */
data class CapturedPacket(
    val packetId: String,
    val timestamp: String,
    val elapsedMs: Long,
    val observationSessionId: String?,
    val connectionSessionId: String?,
    val connectionGeneration: Long?,
    val sourceRole: String,
    val characteristicUuid: String?,
    val descriptorUuid: String?,
    val offset: Int?,
    val preparedWrite: Boolean?,
    val responseNeeded: Boolean?,
    val payloadHex: String,
    val captureStatus: String
) {
    val payloadLength get() = payloadHex.length / 2
    fun toJson() = JSONObject()
        .put("packet_id", packetId).put("timestamp", timestamp).put("elapsed_ms", elapsedMs)
        .put("observation_session_id", observationSessionId ?: JSONObject.NULL)
        .put("connection_session_id", connectionSessionId ?: JSONObject.NULL)
        .put("connection_generation", connectionGeneration ?: JSONObject.NULL)
        .put("source_role", sourceRole).put("characteristic_uuid", characteristicUuid ?: JSONObject.NULL)
        .put("descriptor_uuid", descriptorUuid ?: JSONObject.NULL).put("payload_length", payloadLength)
        .put("offset", offset ?: JSONObject.NULL).put("prepared_write", preparedWrite ?: JSONObject.NULL)
        .put("response_needed", responseNeeded ?: JSONObject.NULL).put("payload_hex", payloadHex)
        .put("capture_status", captureStatus)
}

class PacketCaptureEngine(private val capacity: Int = 2_000) {
    init { require(capacity > 0) }
    private val packets = ArrayDeque<CapturedPacket>()
    private var sequence = 0L
    @Synchronized fun capture(event: DiagnosticEvent): CapturedPacket? {
        val hex = event.rawPayloadHex ?: return null
        if (event.eventType !in setOf("SERVER_WRITE_REQUEST_RECEIVED", "SERVER_DESCRIPTOR_WRITE_REQUEST", "REMOTE_NOTIFICATION_RECEIVED")) return null
        val m = event.metadata
        val packet = CapturedPacket(
            "PKT-${(++sequence).toString().padStart(6, '0')}", event.timestamp, event.elapsedMs,
            m["observation_session_id"], event.sessionId, event.connectionGeneration, event.role.name,
            m["characteristic_uuid"], m["descriptor_uuid"], m["offset"]?.toIntOrNull(),
            m["prepared_write"]?.toBooleanStrictOrNull(), m["response_needed"]?.toBooleanStrictOrNull(),
            hex, if (m["prepared_write"] == "true") "CAPTURED_FRAGMENT_NOT_REASSEMBLED" else "APPLICATION_VISIBLE_GATT_PAYLOAD"
        )
        if (packets.size == capacity) packets.removeFirst()
        packets.addLast(packet)
        return packet
    }
    @Synchronized fun snapshot(observationSessionId: String? = null): List<CapturedPacket> = packets.filter {
        observationSessionId == null || it.observationSessionId == observationSessionId
    }
    @Synchronized fun toJson(observationSessionId: String? = null) = JSONArray().also { out -> snapshot(observationSessionId).forEach { out.put(it.toJson()) } }
}

data class PacketAnalysis(
    val packetCount: Int,
    val uniquePacketCount: Int,
    val lengthDistribution: Map<Int, Int>,
    val byteFrequency: Map<String, Int>,
    val commonPrefixHex: String,
    val commonSuffixHex: String,
    val duplicateCounts: Map<String, Int>
) {
    fun toJson() = JSONObject().put("packet_count", packetCount).put("unique_packet_count", uniquePacketCount)
        .put("length_distribution", JSONObject().also { o -> lengthDistribution.toSortedMap().forEach { (k, v) -> o.put(k.toString(), v) } })
        .put("byte_frequency", JSONObject().also { o -> byteFrequency.toSortedMap().forEach { (k, v) -> o.put(k, v) } })
        .put("common_prefix_hex", commonPrefixHex).put("common_suffix_hex", commonSuffixHex)
        .put("duplicate_counts", JSONObject().also { o -> duplicateCounts.toSortedMap().forEach { (k, v) -> o.put(k, v) } })
}

object ProtocolAnalyzer {
    fun analyze(hexPackets: List<String>): PacketAnalysis {
        val bytes = hexPackets.map { PacketCodec.parseHex(it) }
        val counts = LinkedHashMap<String, Int>()
        bytes.forEach { counts[PacketCodec.toHex(it)] = (counts[PacketCodec.toHex(it)] ?: 0) + 1 }
        val minLength = bytes.minOfOrNull { it.size } ?: 0
        var prefix = 0
        while (prefix < minLength && bytes.isNotEmpty() && bytes.all { it[prefix] == bytes[0][prefix] }) prefix++
        var suffix = 0
        while (suffix < minLength && bytes.isNotEmpty() && bytes.all { it[it.size - suffix - 1] == bytes[0][bytes[0].size - suffix - 1] }) suffix++
        val frequencies = IntArray(256)
        bytes.forEach { packet -> packet.forEach { frequencies[it.toInt() and 255]++ } }
        return PacketAnalysis(bytes.size, counts.size, bytes.groupingBy { it.size }.eachCount(),
            frequencies.indices.filter { frequencies[it] > 0 }.associate { "%02X".format(it) to frequencies[it] },
            PacketCodec.toHex(bytes.firstOrNull()?.copyOfRange(0, prefix) ?: byteArrayOf()),
            PacketCodec.toHex(bytes.firstOrNull()?.let { it.copyOfRange(it.size - suffix, it.size) } ?: byteArrayOf()),
            counts.filterValues { it > 1 })
    }

    fun compare(leftHex: String, rightHex: String): List<String> {
        val left = PacketCodec.parseHex(leftHex); val right = PacketCodec.parseHex(rightHex)
        return (0 until maxOf(left.size, right.size)).map { i ->
            "%04d: %s → %s%s".format(i, left.getOrNull(i)?.let { "%02X".format(it.toInt() and 255) } ?: "--",
                right.getOrNull(i)?.let { "%02X".format(it.toInt() and 255) } ?: "--",
                if (left.getOrNull(i) == right.getOrNull(i)) "" else " *")
        }
    }
}

object PacketCodec {
    fun parseHex(input: String): ByteArray {
        val cleaned = input.replace(Regex("(?i)0x"), "").filterNot { it.isWhitespace() || it == ':' || it == '-' }
        require(cleaned.length % 2 == 0) { "Hex input must contain complete byte pairs" }
        require(cleaned.all { it.digitToIntOrNull(16) != null }) { "Input contains a non-hexadecimal character" }
        return ByteArray(cleaned.length / 2) { i -> cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
    fun toHex(bytes: ByteArray) = bytes.joinToString("") { "%02X".format(it.toInt() and 255) }
    fun encodeDataWithCrc(data: ByteArray): ByteArray {
        require(data.size <= 18) { "Payload cannot exceed 18 bytes for the 20-byte CRC hypothesis" }
        return PacketEncoder.packet(data)
    }
    fun verifyTrailingBigEndianCrc(bytes: ByteArray, dataLength: Int = bytes.size - 2): CrcHypothesisResult {
        require(dataLength >= 0 && dataLength + 2 == bytes.size) { "Candidate layout must be data followed by two CRC bytes" }
        val calculated = PacketEncoder.crc16CcittFalse(bytes, dataLength)
        val observed = ((bytes[dataLength].toInt() and 255) shl 8) or (bytes[dataLength + 1].toInt() and 255)
        return CrcHypothesisResult(calculated, observed, calculated == observed, 0 until dataLength, dataLength, "trailing_big_endian_crc16_ccitt_false")
    }
}

data class CrcHypothesisResult(val computed: Int, val observed: Int, val matches: Boolean, val testedRange: IntRange, val crcOffset: Int, val candidateLayout: String) {
    fun toJson() = JSONObject().put("computed_crc", "%04X".format(computed)).put("observed_crc", "%04X".format(observed))
        .put("match", matches).put("tested_start", testedRange.first).put("tested_end_exclusive", testedRange.last + 1)
        .put("crc_offset", crcOffset).put("candidate_layout", candidateLayout).put("classification", "HYPOTHESIS")
}
