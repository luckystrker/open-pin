package com.openpin.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioUplinkTest {

    private class RecordingSink : PcmSink {
        val pcm = ArrayList<ByteArray>()
        val gaps = ArrayList<Long>()
        var starts = 0
        var ends = 0
        override fun onPcm(pcm: ByteArray) {
            this.pcm += pcm
        }
        override fun onGap(lostFrames: Long) {
            gaps += lostFrames
        }
        override fun onSessionStart(sessionId: String?) {
            starts++
        }
        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
            ends++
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
