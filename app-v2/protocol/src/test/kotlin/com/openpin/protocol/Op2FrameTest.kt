package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Op2FrameTest {

    private fun pcm(seed: Int = 0): ByteArray =
        ByteArray(Op2Frame.PCM_BYTES) { ((it + seed) and 0xFF).toByte() }

    @Test
    fun buildAndParseRoundTrip() {
        val payload = Op2Frame.build(0x1234, Op2Frame.FLAG_FIRST or Op2Frame.FLAG_GAP, pcm(7))
        assertEquals(Op2Frame.NOTIFY_BYTES, payload.size)
        val parsed = Op2Frame.parse(payload)
        assertNotNull(parsed)
        assertEquals(0x1234, parsed!!.seq)
        assertEquals(Op2Frame.FLAG_FIRST or Op2Frame.FLAG_GAP, parsed.flags)
        assertTrue(parsed.isFirst)
        assertTrue(parsed.hasGap)
        assertTrue(!parsed.isLast)
        assertEquals(Op2Frame.PCM_BYTES, parsed.pcm.size)
        assertTrue(pcm(7).contentEquals(parsed.pcm))
    }

    @Test
    fun headerIsLittleEndian() {
        val payload = Op2Frame.build(0xBEEF, 0x0102, pcm())
        assertEquals(0xEF.toByte(), payload[0])
        assertEquals(0xBE.toByte(), payload[1])
        assertEquals(0x02.toByte(), payload[2])
        assertEquals(0x01.toByte(), payload[3])
    }

    @Test
    fun wrongSizeIsRejected() {
        assertNull(Op2Frame.parse(ByteArray(243)))
        assertNull(Op2Frame.parse(ByteArray(245)))
        assertNull(Op2Frame.parse(ByteArray(0)))
    }

    @Test
    fun buildRejectsShortPcm() {
        var threw = false
        try {
            Op2Frame.build(0, 0, ByteArray(100))
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun sequenceAdvancesAndWraps() {
        val t = Op2SeqTracker()
        t.accept(65534)
        assertTrue(t.accept(65535))
        assertTrue(t.accept(0))
        assertTrue(t.accept(1))
        assertEquals(4, t.frames)
        assertEquals(0, t.gapEvents)
    }

    @Test
    fun forwardJumpCountsLostFrames() {
        val t = Op2SeqTracker()
        assertTrue(t.accept(10))
        assertTrue(t.accept(14))
        assertEquals(1, t.gapEvents)
        assertEquals(3, t.lostFrames)
        assertEquals(2, t.frames)
    }

    @Test
    fun backwardJumpIsADuplicate() {
        val t = Op2SeqTracker()
        assertTrue(t.accept(5))
        assertTrue(t.accept(6))
        assertTrue(!t.accept(5))
        assertEquals(1, t.duplicates)
        assertEquals(2, t.frames)
        // the tracker must not move backwards
        assertEquals(7, t.expectedNext())
    }

    @Test
    fun senderSideTakesSequenceAndFlags() {
        val t = Op2SeqTracker()
        assertEquals(0, t.next())
        t.addFlags(Op2Frame.FLAG_GAP)
        t.addFlags(Op2Frame.FLAG_OVERRUN)
        assertEquals(Op2Frame.FLAG_GAP or Op2Frame.FLAG_OVERRUN, t.takeFlags())
        assertEquals(0, t.takeFlags())
        assertEquals(1, t.next())
    }

    @Test
    fun chunkGeometryMatchesTheFirmware() {
        assertEquals(244, Op2Frame.NOTIFY_BYTES)
        assertEquals(240, Op2Frame.PCM_BYTES)
        assertEquals(120, Op2Frame.CHUNK_SAMPLES)
        assertEquals(7500, Op2Frame.CHUNK_MICROS)
        assertEquals(32000, Op2Frame.PCM_BYTES_PER_SECOND)
    }
}
