package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Op2EnvelopeTest {

    private fun parse(json: String) = Op2Envelope.parse(json)

    @Test
    fun helloCarriesTheTokenAsHex() {
        val token = ByteArray(32) { it.toByte() }
        val json = Op2Envelope.hello(token, deviceId = "pixel")
        assertTrue(json.contains("\"v\":2"))
        assertTrue(json.contains("\"type\":\"hello\""))
        val r = parse(json)
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertNotNull(r.envelope!!.token)
        assertTrue(token.contentEquals(r.envelope!!.token))
        assertEquals("pixel", r.envelope!!.deviceId)
    }

    @Test
    fun helloWithoutTokenIsAccepted() {
        val r = parse(Op2Envelope.hello(null))
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertNull(r.envelope!!.token)
    }

    @Test
    fun helloRejectsAShortToken() {
        val r = parse("""{"v":2,"type":"hello","token":"abcd"}""")
        assertEquals(Op2Envelope.ParseError.BAD_FIELD, r.error)
        assertNull(r.envelope)
    }

    @Test
    fun helloRejectsANonHexToken() {
        val bad = "z".repeat(64)
        val r = parse("""{"v":2,"type":"hello","token":"$bad"}""")
        assertEquals(Op2Envelope.ParseError.BAD_FIELD, r.error)
    }

    @Test
    fun pinHelloDecodesTheBatteryBoundaries() {
        val json = """{"v":2,"type":"hello","device_id":"open-pin-1","fw":"2.7",
            "board":"xiao","battery_mv":3900,"buffer_used_pct":12,"transport":"ble",
            "low_battery_mv":3500,"refuse_mv":3300}"""
        val r = parse(json)
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        val e = r.envelope!!
        assertEquals("open-pin-1", e.deviceId)
        assertEquals(3900L, e.batteryMv)
        assertEquals(12L, e.bufferUsedPct)
        assertEquals(3500L, e.lowBatteryMv)
        assertEquals(3300L, e.refuseMv)
    }

    @Test
    fun helloAckRoundTrip() {
        val json = Op2Envelope.helloAck(ok = true, maxSessionS = 90)
        val r = parse(json)
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertEquals(true, r.envelope!!.ok)
        assertEquals(90L, r.envelope!!.maxSessionS)
    }

    @Test
    fun helloAckRequiresOk() {
        val r = parse("""{"v":2,"type":"hello_ack"}""")
        assertEquals(Op2Envelope.ParseError.BAD_FIELD, r.error)
    }

    @Test
    fun ttsStartAndEndRoundTrip() {
        val start = parse(Op2Envelope.ttsStart("pb-1", "confirm_prompt"))
        assertEquals(Op2Envelope.ParseError.OK, start.error)
        assertEquals("pb-1", start.envelope!!.id)
        assertEquals("confirm_prompt", start.envelope!!.reason)

        val end = parse(Op2Envelope.ttsEnd("pb-1"))
        assertEquals(Op2Envelope.ParseError.OK, end.error)
        assertEquals("pb-1", end.envelope!!.id)
        assertNull(end.envelope!!.ok)
        assertFalse(end.envelope!!.hasOk)

        val failed = parse(Op2Envelope.ttsEnd("pb-1", ok = false))
        assertEquals(false, failed.envelope!!.ok)
        assertTrue(failed.envelope!!.hasOk)
    }

    @Test
    fun ttsEndRequiresThePlaybackId() {
        val r = parse("""{"v":2,"type":"tts_end"}""")
        assertEquals(Op2Envelope.ParseError.BAD_FIELD, r.error)
    }

    @Test
    fun confirmRequestRoundTrip() {
        val r = parse(Op2Envelope.confirmRequest("cmd-1", "Delete everything?", 15))
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertEquals("cmd-1", r.envelope!!.id)
        assertEquals("Delete everything?", r.envelope!!.text)
        assertEquals(15L, r.envelope!!.timeoutS)
    }

    @Test
    fun audioStartAndEndDecode() {
        val start = parse(
            """{"v":2,"type":"audio_start","session_id":"s-1","mode":"dictation",
               "trigger":"button_short","sample_rate":16000,"bits":16,
               "channels":1,"encoding":"pcm_s16le"}"""
        )
        assertEquals(Op2Envelope.ParseError.OK, start.error)
        assertEquals("dictation", start.envelope!!.mode)

        val end = parse(
            """{"v":2,"type":"audio_end","session_id":"s-1","chunks":133,
               "duration_ms":1000,"reason":"button","stored_offline":true}"""
        )
        assertEquals(Op2Envelope.ParseError.OK, end.error)
        assertEquals(133L, end.envelope!!.chunks)
        assertEquals(1000L, end.envelope!!.durationMs)
        assertEquals(true, end.envelope!!.storedOffline)
    }

    @Test
    fun offlineListRequestAndPagedReply() {
        val req = parse(Op2Envelope.offlineListRequest(offset = 3))
        assertEquals(Op2Envelope.ParseError.OK, req.error)
        assertEquals(3L, req.envelope!!.offset)

        val reply = parse(
            """{"v":2,"type":"offline_list","sessions":[
               {"session_id":"a","codec":"ima-adpcm","bytes":8000,
                "duration_ms":1000,"crc32":123,"synced":false}],
               "next":4}"""
        )
        assertEquals(Op2Envelope.ParseError.OK, reply.error)
        assertEquals(1, reply.envelope!!.sessions!!.size)
        assertEquals("a", reply.envelope!!.sessions!![0].sessionId)
        assertEquals(4L, reply.envelope!!.next)
    }

    @Test
    fun offlineListAcceptsANumericCrc32() {
        val r = parse(
            """{"v":2,"type":"offline_list","sessions":[
               {"session_id":"a","codec":"ima-adpcm","bytes":8000,
                "duration_ms":1000,"crc32":3195135782,"synced":false}]}"""
        )
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertEquals(3195135782L, r.envelope!!.sessions!![0].crc32)
    }

    @Test
    fun offlineListAcceptsTheLegacyHexStringCrc32() {
        val r = parse(
            """{"v":2,"type":"offline_list","sessions":[
               {"session_id":"a","codec":"adpcm","bytes":8000,
                "duration_ms":1000,"crc32":"be604326","synced":false}]}"""
        )
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertEquals(0xBE604326L, r.envelope!!.sessions!![0].crc32)
    }

    @Test
    fun offlineListRejectsAnUnreadableCrc32() {
        val bad = listOf(
            "\"crc32\":\"be6043\"",
            "\"crc32\":\"be60432g\"",
            "\"crc32\":\"be6043260\"",
            "\"crc32\":-1",
            "\"crc32\":4294967296",
            "\"crc32\":true",
            "\"crc32\":null",
        )
        for (field in bad) {
            val json = "{\"v\":2,\"type\":\"offline_list\",\"sessions\":[{" +
                "\"session_id\":\"a\",\"codec\":\"adpcm\",\"bytes\":8," +
                "\"duration_ms\":1," + field + ",\"synced\":false}]}"
            val r = parse(json)
            assertEquals(
                "expected $field to be rejected",
                Op2Envelope.ParseError.BAD_FIELD, r.error
            )
            assertNull(r.envelope)
        }
        // a missing crc32 is rejected too: the whole-session CRC check needs it
        val missing = parse(
            """{"v":2,"type":"offline_list","sessions":[
               {"session_id":"a","codec":"adpcm","bytes":8,"duration_ms":1,
                "synced":false}]}"""
        )
        assertEquals(Op2Envelope.ParseError.BAD_FIELD, missing.error)
        assertNull(missing.envelope)
    }

    @Test
    fun offlineListRejectsANonArraySessions() {
        val r = parse("""{"v":2,"type":"offline_list","sessions":{}}""")
        assertEquals(Op2Envelope.ParseError.BAD_FIELD, r.error)
    }

    @Test
    fun syncEnvelopesRoundTrip() {
        val req = parse(Op2Envelope.syncRequest("sid", 800))
        assertEquals(Op2Envelope.ParseError.OK, req.error)
        assertEquals(800L, req.envelope!!.offset)

        val ack = parse(Op2Envelope.syncAck("sid", 8000, crcOk = true))
        assertEquals(Op2Envelope.ParseError.OK, ack.error)
        assertEquals(8000L, ack.envelope!!.receivedBytes)
        assertEquals(true, ack.envelope!!.crcOk)

        val del = parse(Op2Envelope.deleteSession("sid"))
        assertEquals(Op2Envelope.ParseError.OK, del.error)
        assertEquals("sid", del.envelope!!.sessionId)
    }

    @Test
    fun syncAckRequiresEveryField() {
        assertEquals(
            Op2Envelope.ParseError.BAD_FIELD,
            parse("""{"v":2,"type":"sync_ack","session_id":"s"}""").error
        )
        assertEquals(
            Op2Envelope.ParseError.BAD_FIELD,
            parse("""{"v":2,"type":"sync_ack","received_bytes":1,"crc_ok":true}""").error
        )
    }

    @Test
    fun pinOwnedEnvelopesDecode() {
        val deg = parse(
            """{"v":2,"type":"link_degraded","reason":"mtu_23","action":"offline_buffer"}"""
        )
        assertEquals(Op2Envelope.ParseError.OK, deg.error)
        assertEquals("mtu_23", deg.envelope!!.reason)
        assertEquals("offline_buffer", deg.envelope!!.action)

        val full = parse("""{"v":2,"type":"buffer_full","used_pct":100,"oldest_session":"a"}""")
        assertEquals(Op2Envelope.ParseError.OK, full.error)
        assertEquals(100L, full.envelope!!.usedPct)

        val err = parse("""{"v":2,"type":"error","code":"BAD_TOKEN","message":"nope"}""")
        assertEquals(Op2Envelope.ParseError.OK, err.error)
        assertEquals("BAD_TOKEN", err.envelope!!.code)
        assertEquals("nope", err.envelope!!.text)

        val conf = parse("""{"v":2,"type":"command_confirm","command_id":"c","accepted":true}""")
        assertEquals(Op2Envelope.ParseError.OK, conf.error)
        assertEquals(true, conf.envelope!!.accepted)
    }

    @Test
    fun malformedInputIsRejected() {
        assertEquals(Op2Envelope.ParseError.BAD_JSON, parse("").error)
        assertEquals(Op2Envelope.ParseError.BAD_JSON, parse("{").error)
        assertEquals(Op2Envelope.ParseError.BAD_JSON, parse("not json").error)
        assertEquals(Op2Envelope.ParseError.BAD_JSON, parse("[1,2,3]").error)
        assertEquals(Op2Envelope.ParseError.BAD_VERSION, parse("""{"type":"hello"}""").error)
        assertEquals(
            Op2Envelope.ParseError.BAD_VERSION,
            parse("""{"v":3,"type":"hello"}""").error
        )
        assertEquals(
            Op2Envelope.ParseError.BAD_TYPE,
            parse("""{"v":2,"type":"nope"}""").error
        )
        assertEquals(Op2Envelope.ParseError.BAD_TYPE, parse("""{"v":2}""").error)
        assertEquals(
            Op2Envelope.ParseError.BAD_FIELD,
            parse("""{"v":2,"type":"hello","battery_mv":"x"}""").error
        )
        assertEquals(
            Op2Envelope.ParseError.BAD_FIELD,
            parse("""{"v":2,"type":"hello","battery_mv":-1}""").error
        )
        assertEquals(
            Op2Envelope.ParseError.BAD_FIELD,
            parse("""{"v":2,"type":"audio_end","chunks":1,"duration_ms":1,
                    "stored_offline":"yes"}""").error
        )
    }

    @Test
    fun overlongEnvelopeIsRejected() {
        val big = "x".repeat(Op2Envelope.MAX_ENVELOPE_BYTES + 10)
        val r = parse("""{"v":2,"type":"hello","device_id":"$big"}""")
        assertEquals(Op2Envelope.ParseError.TOO_LONG, r.error)
    }

    @Test
    fun longFieldsAreTruncatedNotRejected() {
        val long = "y".repeat(500)
        val r = parse("""{"v":2,"type":"error","code":"E","message":"$long"}""")
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertEquals(Op2Envelope.TEXT_LEN, r.envelope!!.text!!.length)
    }

    @Test
    fun errorEnvelopeFitsOneNotification() {
        val json = Op2Envelope.error("PIPELINE", "z".repeat(400), "session-1")
        assertTrue(Op2Envelope.fitsNotification(json))
        val r = parse(json)
        assertEquals(Op2Envelope.ParseError.OK, r.error)
        assertEquals(Op2Envelope.ERROR_MSG_MAX, r.envelope!!.text!!.length)
    }
}
