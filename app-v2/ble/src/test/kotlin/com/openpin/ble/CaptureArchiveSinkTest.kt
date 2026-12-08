package com.openpin.ble

import com.openpin.protocol.PcmSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.io.path.createTempDirectory

class CaptureArchiveSinkTest {

    private class FakeSink : PcmSink {
        var started = false
        var ended = false
        var forwarded = 0
        var startMode: String? = null
        var startTrigger: String? = null

        override fun onPcm(pcm: ByteArray) {
            forwarded += pcm.size
        }

        override fun onGap(lostFrames: Long) = Unit

        override fun onSessionStart(sessionId: String?) {
            started = true
        }

        override fun onSessionStart(sessionId: String?, mode: String?, trigger: String?) {
            started = true
            startMode = mode
            startTrigger = trigger
        }

        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
            ended = true
        }
    }

    @Test
    fun writesAPlayableWavAndSavesTheSessionBeforeTheTranscript() {
        val dir = createTempDirectory("capture").toFile()
        val delegate = FakeSink()
        var saved: com.openpin.archive.SessionEntity? = null
        var errors = 0
        val times = ArrayDeque(listOf(100L, 200L))
        val sink = CaptureArchiveSink(
            delegate = delegate,
            directory = dir,
            clock = { times.removeFirst() },
            onSaved = { saved = it },
            onError = { errors++ },
        )

        sink.onSessionStart("s1", "dictation", "button")
        repeat(4) { sink.onPcm(ByteArray(240) { it.toByte() }) }
        sink.onSessionEnd("s1", null, false)

        assertEquals(0, errors)
        assertTrue(delegate.started)
        assertTrue(delegate.ended)
        assertEquals("dictation", delegate.startMode)
        assertEquals("button", delegate.startTrigger)
        assertEquals(960, delegate.forwarded)

        val file = File(dir, "s1.wav")
        assertTrue(file.isFile)
        assertEquals(44 + 960, file.length().toInt())
        val bytes = file.readBytes()
        val riff = ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val data = ByteBuffer.wrap(bytes, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(36 + 960, riff)
        assertEquals(960, data)

        val entity = saved
        assertNotNull(entity)
        assertEquals("s1", entity!!.id)
        assertEquals("dictation", entity.mode)
        assertEquals(4L, entity.chunks)
        assertEquals(100L, entity.durationMs)
        assertEquals(file.absolutePath, entity.audioPath)
    }

    @Test
    fun anEmptySessionLeavesNoFile() {
        val dir = createTempDirectory("empty").toFile()
        val sink = CaptureArchiveSink(
            delegate = FakeSink(),
            directory = dir,
            clock = { 1L },
            onSaved = { throw AssertionError("no session expected") },
            onError = { throw AssertionError(it) },
        )
        sink.onSessionStart("empty", "dictation", "button")
        sink.onSessionEnd("empty", "reset", false)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
}
