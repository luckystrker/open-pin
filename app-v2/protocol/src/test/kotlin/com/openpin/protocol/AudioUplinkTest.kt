package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioUplinkTest {

    private class RecordingSink : PcmSink {
        val pcm = ArrayList<ByteArray>()
        val gaps = ArrayList<Long>()
        val events = ArrayList<String>()
        val sessionIds = ArrayList<String?>()
        val endings = ArrayList<Triple<String?, String?, Boolean>>()
        var starts = 0
        var ends = 0
        override fun onPcm(pcm: ByteArray) {
            this.pcm += pcm
            events += "pcm"
        }
        override fun onGap(lostFrames: Long) {
            gaps += lostFrames
            events += "gap:$lostFrames"
        }
        override fun onSessionStart(sessionId: String?) {
            starts++
            sessionIds += sessionId
            events += "start:$sessionId"
        }
        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
            ends++
            endings += Triple(sessionId, reason, storedOffline)
            events += "end:$sessionId"
        }
    }

    private fun chunk(seq: Int, flags: Int = 0, seed: Int = 0): ByteArray =
        Op2Frame.build(seq, flags, ByteArray(Op2Frame.PCM_BYTES) { ((it + seed) and 0xFF).toByte() })

    @Test
    fun inOrderChunksAreForwarded() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        assertTrue(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 0))
        assertTrue(up.onNotify(chunk(1), 10))
        assertTrue(up.onNotify(chunk(2, Op2Frame.FLAG_LAST), 20))
        assertEquals(3, sink.pcm.size)
        assertEquals(3, up.chunks)
        assertEquals(3L * Op2Frame.PCM_BYTES, up.bytes)
        assertEquals(1, sink.starts)
        assertEquals(1, sink.ends)
        assertEquals(0, up.droppedFrames)
    }

    @Test
    fun aForwardJumpIsAGap() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.onNotify(chunk(0), 0)
        up.onNotify(chunk(5), 10)
        assertEquals(1, up.gapEvents)
        assertEquals(4, up.lostFrames())
        assertEquals(1, sink.gaps.size)
        assertEquals(4L, sink.gaps[0])
    }

    @Test
    fun aDuplicateIsDropped() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.onNotify(chunk(10), 0)
        up.onNotify(chunk(11), 10)
        assertFalse(up.onNotify(chunk(11), 20))
        assertEquals(2, sink.pcm.size)
        assertEquals(1, up.duplicateFrames())
        assertEquals(1, up.droppedFrames)
    }

    @Test
    fun malformedChunkIsIgnored() {
        val up = AudioUplink(RecordingSink())
        assertFalse(up.onNotify(ByteArray(100), 0))
        assertEquals(0, up.chunks)
    }

    @Test
    fun gapFlagFromThePinIsHonoured() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.onNotify(chunk(0), 0)
        up.onNotify(chunk(1, Op2Frame.FLAG_GAP), 10)
        assertEquals(1, sink.gaps.size)
    }

    @Test
    fun notifyRateIsMeasuredPerSecond() {
        val up = AudioUplink(RecordingSink())
        // 133 chunks per second is the healthy rate for this framing; feed a
        // little over one second so the window closes
        for (i in 0 until 160) {
            up.onNotify(chunk(i), i * 7L)
        }
        assertTrue(up.notifyRateHz > 100.0)
        assertTrue(up.notifyRateHz < 200.0)
    }

    @Test
    fun resetClearsTheCounters() {
        val up = AudioUplink(RecordingSink())
        up.onNotify(chunk(0), 0)
        up.onNotify(chunk(9), 10)
        up.reset()
        assertEquals(0, up.chunks)
        assertEquals(0, up.gapEvents)
        assertEquals(0, up.droppedFrames)
    }

    @Test
    fun controlSessionStartsBeforePcmAndEndsWithoutLast() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        assertTrue(up.recording)
        assertEquals("s1", up.sessionId)
        assertTrue(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST or Op2Frame.FLAG_GAP), 0))
        assertTrue(up.onNotify(chunk(1), 10))
        up.endSession("s1", "button", true)

        assertFalse(up.recording)
        assertEquals("s1", up.sessionId)
        assertEquals(listOf("start:s1", "gap:0", "pcm", "pcm", "end:s1"), sink.events)
        assertEquals(listOf(Triple("s1", "button", true)), sink.endings)
        assertEquals(2L, up.chunks)
        assertEquals(2L * Op2Frame.PCM_BYTES, up.bytes)
    }

    @Test
    fun controlAndFlagsDoNotDuplicateLifecycleOrLoseEndMetadata() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        up.startSession("s1")
        up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 0)
        assertFalse(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 1))
        up.onNotify(chunk(1, Op2Frame.FLAG_LAST), 10)
        assertTrue(up.recording)
        assertEquals(0, sink.ends)
        up.endSession("s1", "timeout", true)
        up.endSession("s1", "button", false)
        up.startSession("s1")
        assertFalse(up.onNotify(chunk(1, Op2Frame.FLAG_LAST), 20))
        assertFalse(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 21))

        assertFalse(up.recording)
        assertEquals(1, sink.starts)
        assertEquals(listOf(Triple("s1", "timeout", true)), sink.endings)
        assertEquals(2L, up.chunks)
        assertEquals(1L, up.duplicates)
    }

    @Test
    fun firstAfterControlStartDoesNotResetCountersOrSequence() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        up.onNotify(chunk(1), 0)
        assertFalse(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 10))
        up.startSession("s1")
        up.onNotify(chunk(2), 20)
        assertEquals(1, sink.starts)
        assertEquals(2L, up.chunks)
        assertEquals(1L, up.duplicates)
        assertEquals(0L, up.gapEvents)
    }

    @Test
    fun newControlSessionResetsAllCaptureCountersSequenceAndRate() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 0)
        up.onNotify(chunk(3, Op2Frame.FLAG_OVERRUN), 1000)
        assertFalse(up.onNotify(chunk(3), 1001))
        up.endSession("s1", "button")
        assertEquals(2L, up.chunks)
        assertEquals(2L * Op2Frame.PCM_BYTES, up.bytes)
        assertEquals(2L, up.lostFrames())
        assertEquals(1L, up.duplicateFrames())
        assertEquals(3L, up.droppedFrames)
        assertEquals(1L, up.gapEvents)
        assertEquals(1L, up.overrunEvents)
        assertEquals(2.0, up.notifyRateHz, 0.0)

        up.startSession("s2")
        assertEquals(0L, up.chunks)
        assertEquals(0L, up.bytes)
        assertEquals(0L, up.lostFrames())
        assertEquals(0L, up.duplicateFrames())
        assertEquals(0L, up.duplicates)
        assertEquals(0L, up.droppedFrames)
        assertEquals(0L, up.gapEvents)
        assertEquals(0L, up.overrunEvents)
        assertEquals(0.0, up.notifyRateHz, 0.0)
        assertTrue(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 5000))
        assertTrue(up.onNotify(chunk(1), 5010))
        assertEquals(0.0, up.notifyRateHz, 0.0)
        up.endSession("s1", "timeout")
        up.endSession(null, "timeout")
        assertTrue(up.recording)
        up.endSession("s2", "button")
        assertEquals(listOf("s1", "s2"), sink.sessionIds)
        assertEquals(2, sink.ends)
        assertEquals(2L, up.chunks)
        assertEquals(0L, up.droppedFrames)
    }

    @Test
    fun flagOnlySessionsCanRestartAtSequenceZero() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        repeat(2) { capture ->
            assertTrue(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), capture * 100L))
            assertEquals(1L, up.chunks)
            assertTrue(up.recording)
            assertTrue(up.onNotify(chunk(1, Op2Frame.FLAG_LAST), capture * 100L + 10))
            assertFalse(up.recording)
            assertEquals(2L, up.chunks)
            assertEquals(0L, up.droppedFrames)
        }
        assertEquals(2, sink.starts)
        assertEquals(2, sink.ends)
        assertEquals(4, sink.pcm.size)
    }

    @Test
    fun controlStartCanAdoptAFlagOpenedSessionWithoutResettingIt() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 0)
        up.startSession("s1")
        assertEquals("s1", up.sessionId)
        assertEquals(1L, up.chunks)
        assertEquals(1, sink.starts)
        assertFalse(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 1))
        up.onNotify(chunk(1, Op2Frame.FLAG_LAST), 10)
        up.endSession("s1", "button", false)
        assertEquals(listOf("start:null", "pcm", "pcm", "end:s1"), sink.events)
    }

    @Test
    fun aNewSessionClosesAnUnfinishedCaptureBeforeOpeningTheNext() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 0)
        up.startSession("s2")
        up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 10)
        assertEquals(listOf("start:s1", "pcm", "end:s1", "start:s2", "pcm"), sink.events)
        assertEquals(listOf(Triple("s1", "superseded", false)), sink.endings)
        assertEquals(1L, up.chunks)
        assertEquals(0L, up.droppedFrames)
    }

    @Test
    fun disconnectClosesOnceRetainsCountersAndClearsIdentity() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 0)
        up.disconnect()
        up.disconnect()
        up.endSession("s1", "button")
        assertFalse(up.recording)
        assertEquals(null, up.sessionId)
        assertEquals(1L, up.chunks)
        assertEquals(Op2Frame.PCM_BYTES.toLong(), up.bytes)
        assertEquals(listOf(Triple("s1", "disconnected", false)), sink.endings)
        up.startSession("s1")
        assertEquals(0L, up.chunks)
        assertTrue(up.onNotify(chunk(0, Op2Frame.FLAG_FIRST), 100))
        assertEquals(0L, up.droppedFrames)
        assertEquals(2, sink.starts)
    }

    @Test
    fun resetClosesAnOpenSinkBeforeClearingCounters() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.startSession("s1")
        up.onNotify(chunk(0), 0)
        up.reset()
        up.reset()
        assertFalse(up.recording)
        assertEquals(null, up.sessionId)
        assertEquals(0L, up.chunks)
        assertEquals(listOf(Triple("s1", "reset", false)), sink.endings)
    }

    @Test
    fun sequenceWrapAroundIsHandled() {
        val sink = RecordingSink()
        val up = AudioUplink(sink)
        up.onNotify(chunk(65534), 0)
        up.onNotify(chunk(65535), 10)
        up.onNotify(chunk(0), 20)
        assertEquals(0, up.gapEvents)
        assertEquals(3, sink.pcm.size)
    }
}
