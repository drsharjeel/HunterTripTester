package com.huntertrip.tester

import org.junit.Assert.*
import org.junit.Test

class PacketEncoderTest {
    @Test fun crcCheckVector() { assertEquals(0x29B1,PacketEncoder.crc16CcittFalse("123456789".toByteArray())) }
    @Test fun fixedPacketsValidate() {
        val packets=listOf(byteArrayOf(0x21,1)+ByteArray(16)+byteArrayOf(0x50.toByte(),0xA7.toByte()),byteArrayOf(0x21,0)+ByteArray(16)+byteArrayOf(0x40,0x45),byteArrayOf(3)+ByteArray(17)+byteArrayOf(0x45.toByte(),0xD9.toByte()))
        packets.forEach { assertEquals(20,it.size); assertTrue(PacketEncoder.validPacket(it)) }
    }
    @Test fun pinIsAsciiAndCrcAppended() { val p=PacketEncoder.pin("123456"); assertEquals(20,p.size); assertEquals(0x20,p[0].toInt()); assertEquals("123456",String(p,1,6)); assertTrue(PacketEncoder.validPacket(p)) }
    @Test fun invalidPinFails() { assertFalse(runCatching { PacketEncoder.pin("1234567") }.isSuccess); assertFalse(runCatching { PacketEncoder.pin("é") }.isSuccess) }
    @Test fun uuidsAreValid() { assertTrue(PacketEncoder.uuidsValid()) }
    @Test fun connectionStatesFollowCallbacks() {
        val manager=ConnectionManager(); manager.transition(ConnectionManager.State.SCANNING); manager.transition(ConnectionManager.State.CONNECTING); manager.transition(ConnectionManager.State.CONNECTED); manager.transition(ConnectionManager.State.DISCONNECTING); manager.transition(ConnectionManager.State.DISCONNECTED)
        assertEquals(ConnectionManager.State.DISCONNECTED,manager.state)
    }
    @Test fun connectionRejectsInvalidTransition() { val manager=ConnectionManager(); manager.transition(ConnectionManager.State.CONNECTING); assertFalse(runCatching { manager.transition(ConnectionManager.State.SCANNING) }.isSuccess) }
}
