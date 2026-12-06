package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Op2SyncTest {

    private fun sid() = ByteArray(16) { (it * 7 + 1).toByte() }

    @Test
    fun crc32MatchesTheStandardCheckValue() {
        assertEquals(0xCBF43926L, Op2Sync.crc32("123456789".toByteArray(Charsets.US_ASCII)))
        assertEquals(0L, Op2Sync.crc32(ByteArray(0)))
    }

    @Test
    fun crc32UpdateChainsLikeTheFirmware() {
        val data = ByteArray(200) { it.toByte() }
        val whole = Op2Sync.crc32(data)
        val part1 = Op2Sync.crc32Update(0L, data.copyOfRange(0, 90))
        val chained = Op2Sync.crc32Update(part1, data.copyOfRange(90, 200))
        assertEquals(whole, chained)
    }

    @Test
    fun frameRoundTrip() {
        val payload = ByteArray(120) { (it * 3).toByte() }
        val h = Op2Sync.Header(sid(), offset = 4096, len = payload.size, crc32 = 0)
        val frame = Op2Sync.build(h, payload, cap = 244)
        assertNotNull(frame)
        assertEquals(Op2Sync.HEADER_BYTES + payload.size, frame!!.size)

        val parsed = Op2Sync.parse(frame)
        assertNotNull(parsed)
        assertTrue(sid().contentEquals(parsed!!.header.sessionId))
        assertEquals(4096L, parsed.header.offset)
        assertEquals(payload.size, parsed.header.len)
        assertTrue(payload.contentEquals(parsed.payload))
        assertEquals(Op2Sync.crc32(payload), parsed.header.crc32)
    }

    @Test
    fun headerLayoutIsLittleEndian() {
        val payload = ByteArray(4) { 1 }
        val frame = Op2Sync.build(Op2Sync.Header(sid(), 0x01020304L, 4, 0), payload, 244)!!
        assertEquals(0x04.toByte(), frame[16])
        assertEquals(0x03.toByte(), frame[17])
        assertEquals(0x02.toByte(), frame[18])
        assertEquals(0x01.toByte(), frame[19])
        assertEquals(4.toByte(), frame[20])
        assertEquals(0.toByte(), frame[21])
    }

    @Test
    fun corruptPayloadFailsTheCrc() {
        val payload = ByteArray(64) { it.toByte() }
        val frame = Op2Sync.build(Op2Sync.Header(sid(), 0, payload.size, 0), payload, 244)!!
        frame[Op2Sync.HEADER_BYTES + 5] = (frame[Op2Sync.HEADER_BYTES + 5] + 1).toByte()
        assertNull(Op2Sync.parse(frame, verifyCrc = true))
        assertNotNull(Op2Sync.parse(frame, verifyCrc = false))
    }

    @Test
    fun wrongLengthIsRejected() {
        val payload = ByteArray(32)
        val frame = Op2Sync.build(Op2Sync.Header(sid(), 0, payload.size, 0), payload, 244)!!
        assertNull(Op2Sync.parse(frame.copyOfRange(0, frame.size - 1)))
        assertNull(Op2Sync.parse(frame.copyOfRange(0, Op2Sync.HEADER_BYTES - 1)))
    }

    @Test
    fun oversizedPayloadIsRefused() {
        val payload = ByteArray(Op2Sync.PAYLOAD_MAX + 1)
        assertNull(Op2Sync.build(Op2Sync.Header(sid(), 0, payload.size, 0), payload, 1024))
    }

    @Test
    fun frameMustFitTheCap() {
        val payload = ByteArray(Op2Sync.PAYLOAD_MAX)
        assertNull(Op2Sync.build(Op2Sync.Header(sid(), 0, payload.size, 0), payload, 200))
        assertNotNull(Op2Sync.build(Op2Sync.Header(sid(), 0, payload.size, 0), payload, 244))
    }

    @Test
    fun resumeRequestIsTwentyBytes() {
        val req = Op2Sync.resumeRequest(sid(), 1234)
        assertEquals(Op2Sync.RESUME_REQUEST_BYTES, req.size)
        val parsed = Op2Sync.parseResumeRequest(req)
        assertNotNull(parsed)
        assertEquals(1234L, parsed!!.offset)
        assertTrue(sid().contentEquals(parsed.sessionId))
        assertNull(Op2Sync.parseResumeRequest(ByteArray(19)))
    }
}
