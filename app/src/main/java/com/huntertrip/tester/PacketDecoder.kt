package com.huntertrip.tester

data class DecodedPacketCandidate(
    val length: Int,
    val bytesHex: String,
    val byteFields: List<Int>,
    val crcResult: CrcHypothesisResult?,
    val evidence: EvidenceClass = EvidenceClass.HYPOTHESIS
)

/** Offline decoder for raw bytes. It does not assign protocol meaning to unknown fields. */
object PacketDecoder {
    fun decode(bytes: ByteArray): DecodedPacketCandidate {
        val crc = if (bytes.size >= 2) PacketCodec.verifyTrailingBigEndianCrc(bytes) else null
        return DecodedPacketCandidate(bytes.size, PacketCodec.toHex(bytes), bytes.map { it.toInt() and 0xFF }, crc)
    }
    fun decodeHex(hex: String) = decode(PacketCodec.parseHex(hex))
    fun readUInt16BigEndian(bytes: ByteArray, offset: Int): Int {
        require(offset >= 0 && offset + 1 < bytes.size) { "Two bytes are required at the selected offset" }
        return ((bytes[offset].toInt() and 255) shl 8) or (bytes[offset + 1].toInt() and 255)
    }
    fun readUInt16LittleEndian(bytes: ByteArray, offset: Int): Int {
        require(offset >= 0 && offset + 1 < bytes.size) { "Two bytes are required at the selected offset" }
        return (bytes[offset].toInt() and 255) or ((bytes[offset + 1].toInt() and 255) shl 8)
    }
}
