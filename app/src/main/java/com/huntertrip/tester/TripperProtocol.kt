package com.huntertrip.tester

/** Tripper Pod command encoding kept independent of Android BLE/UI code. */
object TripperProtocol {
    val handshakeShowPin = fixed(0x21, 0x01, 0x50, 0xA7)
    val handshakeResume = fixed(0x21, 0x00, 0x40, 0x45)
    val pingFirmware = fixed(0x03, 0x00, 0x45, 0xD9)
    fun pin(value: String) = PacketEncoder.pin(value)
    fun setTimeNow(): ByteArray {
        val now = java.util.Calendar.getInstance()
        return PacketEncoder.setTime(now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE))
    }
    private fun fixed(command: Int, mode: Int, crcHigh: Int, crcLow: Int) =
        byteArrayOf(command.toByte(), mode.toByte()) + ByteArray(16) + byteArrayOf(crcHigh.toByte(), crcLow.toByte())
}
