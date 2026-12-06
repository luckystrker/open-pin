package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Op2StatusTest {

    private fun sample() = Op2Status.Status(
        state = Op2Status.State.CAPTURING,
        batteryMv = 3875,
        batteryPct = 61,
        bufferUsedPct = 42,
        flags = Op2Status.FLAG_BONDED or Op2Status.FLAG_LED_OK or Op2Status.FLAG_LINK_2M,
        fwMajor = 2,
        fwMinor = 7,
        uptimeS = 123456L,
        reserved = 0,
    )

    @Test
    fun offsetsMatchTheWireLayout() {
        val b = Op2Status.pack(sample())
        assertEquals(Op2Status.BYTES, b.size)
        assertEquals(1.toByte(), b[Op2Status.OFF_STATE])
        assertEquals(0x23.toByte(), b[Op2Status.OFF_BATTERY_MV])       // 3875 = 0x0F23, LE
        assertEquals(0x0F.toByte(), b[Op2Status.OFF_BATTERY_MV + 1])
        assertEquals(61.toByte(), b[Op2Status.OFF_BATTERY_PCT])
        assertEquals(42.toByte(), b[Op2Status.OFF_BUFFER_PCT])
        assertEquals(0x0D.toByte(), b[Op2Status.OFF_FLAGS])
        assertEquals(2.toByte(), b[Op2Status.OFF_FW_MAJOR])
        assertEquals(7.toByte(), b[Op2Status.OFF_FW_MINOR])
        assertEquals(0x40.toByte(), b[Op2Status.OFF_UPTIME_S])          // 123456 = 0x0001E240
        assertEquals(0xE2.toByte(), b[Op2Status.OFF_UPTIME_S + 1])
        assertEquals(0x01.toByte(), b[Op2Status.OFF_UPTIME_S + 2])
        assertEquals(0x00.toByte(), b[Op2Status.OFF_RESERVED])
        assertEquals(0x00.toByte(), b[Op2Status.OFF_PAD])
        assertEquals(0x00.toByte(), b[Op2Status.OFF_PAD + 1])
    }

    @Test
    fun packUnpackRoundTrip() {
        val s = sample()
        val back = Op2Status.unpack(Op2Status.pack(s))
        assertNotNull(back)
        assertEquals(s, back)
        assertTrue(back!!.bonded)
        assertTrue(back.ledOk)
        assertTrue(back.link2m)
        assertTrue(!back.charging)
        assertEquals("2.7", back.firmware)
    }

    @Test
    fun wrongSizeIsRejected() {
        assertNull(Op2Status.unpack(ByteArray(15)))
        assertNull(Op2Status.unpack(ByteArray(17)))
    }

    @Test
    fun unknownStateIsSurfacedNotThrown() {
        val b = Op2Status.pack(sample())
        b[Op2Status.OFF_STATE] = 99
        val back = Op2Status.unpack(b)
        assertEquals(Op2Status.State.UNKNOWN, back!!.state)
    }

    @Test
    fun allStatesDecode() {
        for (state in Op2Status.State.values()) {
            if (state == Op2Status.State.UNKNOWN) continue
            val b = Op2Status.pack(sample().copy(state = state))
            assertEquals(state, Op2Status.unpack(b)!!.state)
        }
    }
}
