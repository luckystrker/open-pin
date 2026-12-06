package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Op2TokenTest {

    private fun token(seed: Int = 0) = ByteArray(Op2Token.BYTES) { (it + seed).toByte() }

    @Test
    fun hexRoundTrip() {
        val t = token(3)
        val hex = Op2Token.hexEncode(t)
        assertEquals(Op2Token.HEX_LEN, hex.length)
        assertTrue(t.contentEquals(Op2Token.hexDecode(hex)))
    }

    @Test
    fun hexDecodeRejectsMalformed() {
        assertNull(Op2Token.hexDecode("abc"))
        assertNull(Op2Token.hexDecode("z".repeat(64)))
        assertNull(Op2Token.hexDecode("".repeat(64)))
    }

    @Test
    fun hexIsLowercase() {
        assertEquals("00ff10", Op2Token.hexEncode(byteArrayOf(0, -1, 16)))
    }

    @Test
    fun constantTimeEquals() {
        val a = token(1)
        val b = token(1)
        val c = token(2)
        assertTrue(Op2Token.constantTimeEquals(a, b))
        assertFalse(Op2Token.constantTimeEquals(a, c))
        assertFalse(Op2Token.constantTimeEquals(a, ByteArray(31)))
    }

    @Test
    fun helloGateOnAnUnprovisionedPinIsPending() {
        assertEquals(Op2Token.HelloGate.PENDING, Op2Token.helloGate(null, null))
        assertEquals(Op2Token.HelloGate.PENDING, Op2Token.helloGate(null, token()))
    }

    @Test
    fun helloGateAcceptsAMatch() {
        val t = token(5)
        assertEquals(Op2Token.HelloGate.OK, Op2Token.helloGate(t, t.copyOf()))
    }

    @Test
    fun helloGateRejectsAMismatchAndAMissingToken() {
        val t = token(5)
        assertEquals(Op2Token.HelloGate.REJECTED, Op2Token.helloGate(t, token(6)))
        assertEquals(Op2Token.HelloGate.REJECTED, Op2Token.helloGate(t, null))
        assertEquals(Op2Token.HelloGate.REJECTED, Op2Token.helloGate(t, ByteArray(16)))
    }

    @Test
    fun uuidRoundTrip() {
        val sid = ByteArray(16) { (it * 11 + 3).toByte() }
        val s = Op2Token.uuidToString(sid)
        assertEquals(36, s.length)
        assertEquals('-', s[8])
        assertEquals('-', s[13])
        assertEquals('-', s[18])
        assertEquals('-', s[23])
        assertNotNull(Op2Token.uuidFromString(s))
        assertTrue(sid.contentEquals(Op2Token.uuidFromString(s)))
    }

    @Test
    fun uuidRejectsMalformed() {
        assertNull(Op2Token.uuidFromString("nope"))
        assertNull(Op2Token.uuidFromString("00000000-0000-0000-0000-00000000000"))
        assertNull(Op2Token.uuidFromString("0000000000000000000000000000000000000"))
        assertNull(Op2Token.uuidFromString("0000000x-0000-0000-0000-000000000000"))
    }

    @Test
    fun pairingWindowConstants() {
        assertEquals(60_000L, Op2Token.PAIRING_WINDOW_MS)
        assertEquals(10_000L, Op2Token.FACTORY_HOLD_MS)
    }
}
