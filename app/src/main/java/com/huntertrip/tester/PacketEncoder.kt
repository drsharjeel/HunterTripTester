package com.huntertrip.tester

import java.util.UUID

object PacketEncoder {
    const val PACKET_SIZE = 20
    const val SERVICE = "01FF0100-BA5E-F4EE-5CA1-EB1E5E4B1CE0"
    const val CHARACTERISTIC = "01FF0101-BA5E-F4EE-5CA1-EB1E5E4B1CE0"
    fun crc16CcittFalse(bytes: ByteArray, length: Int = bytes.size): Int {
        require(length in 0..bytes.size)
        var crc = 0xFFFF
        for (i in 0 until length) {
            crc = crc xor ((bytes[i].toInt() and 255) shl 8)
            repeat(8) { crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF }
        }
        return crc
    }
    fun packet(payload: ByteArray): ByteArray {
        require(payload.size <= 18)
        val out = ByteArray(PACKET_SIZE); payload.copyInto(out)
        val crc = crc16CcittFalse(out, 18); out[18] = (crc shr 8).toByte(); out[19] = crc.toByte(); return out
    }
    fun pin(pin: String): ByteArray {
        require(pin.length in 1..6 && pin.all { it.code in 0x20..0x7E }) { "PIN must contain 1–6 printable ASCII characters" }
        val data = ByteArray(18); data[0] = 0x20; pin.toByteArray(Charsets.US_ASCII).copyInto(data, 1); return packet(data)
    }
    fun setTime(hour: Int, minute: Int): ByteArray {
        require(hour in 0..23 && minute in 0..59)
        val data = ByteArray(18); data[0] = 0x50; data[1] = hour.toByte(); data[2] = minute.toByte(); return packet(data)
    }
    fun validPacket(bytes: ByteArray): Boolean = bytes.size == 20 && crc16CcittFalse(bytes, 18) == (((bytes[18].toInt() and 255) shl 8) or (bytes[19].toInt() and 255))
    fun hex(bytes: ByteArray) = bytes.joinToString(" ") { "%02X".format(it.toInt() and 255) }
    fun uuidsValid() = runCatching { UUID.fromString(SERVICE); UUID.fromString(CHARACTERISTIC) }.isSuccess
}
