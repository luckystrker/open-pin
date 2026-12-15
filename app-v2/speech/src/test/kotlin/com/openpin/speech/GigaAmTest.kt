package com.openpin.speech

import java.io.File
import com.openpin.protocol.stt.Wav
import com.openpin.protocol.stt.SttEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class GigaAmTest {
    @Test fun timelineUsesWordBoundariesAndRealPauses() {
        val clock = SpeechTimeline()
        clock.append(" Дуб", 100)
        clock.append("овый", 1300)
        clock.append(" лист.", 1500)
        clock.append(" Here", 1900)
        clock.append(" now", 4000)
        val cues = clock.finish()
        assertEquals(listOf("Дубовый лист.", "Here", "now"), cues.map { it.text })
        assertEquals(listOf(0L, 1420L, 3520L), cues.map { it.offsetMs })
    }

    @Test fun packetBoundaries() {
        val blocks = mutableListOf<Int>()
        val mel = LogMel { data, count ->
            blocks += count
            for (i in 0 until count) assertEquals(-20.723266f, data[i], .0001f)
        }
        repeat(100) { mel.push(ByteArray(240)) }
        mel.flush()
        assertEquals(listOf(64, 10), blocks)
    }

    @Test fun referenceAudio() {
        val path = System.getenv("OPENPIN_SPEECH_FIXTURE")
        assumeTrue(path != null)
        val dir = File(path!!)
        val pcm = dir.resolve("sample.pcm").readBytes()
        runBlocking {
            val engine = LocalSpeech(ModelFiles(dir), this)
            val started = System.nanoTime()
            engine.startSession()
            val ready = System.nanoTime()
            var first = -1
            var updates = 0
            var partial = ""
            for (i in pcm.indices step 240) {
                val end = minOf(i + 240, pcm.size)
                engine.pushAudio(pcm.copyOfRange(i, end))
                val event = engine.events.replayCache.last() as SttEvent.Partial
                if (event.text != partial) {
                    if (first < 0) first = end / 32
                    updates++
                    partial = event.text
                }
            }
            val result = engine.endResult()
            val text = result.text
            assertTrue(result.cues.size >= 2)
            assertTrue(result.cues.zipWithNext().all { (a,b) -> a.offsetMs < b.offsetMs })
            assertTrue(result.cues.all { it.offsetMs in 0L until pcm.size / 32L })
            assertEquals(text, result.cues.joinToString(" ") { it.text })
            val elapsed = (System.nanoTime() - ready) / 1000000
            println("load=${(ready-started)/1000000}ms, audio=${pcm.size/32}ms, first=${first}ms, updates=$updates, inference=${elapsed}ms")
            assertTrue(first in 1..2000 && updates > 4)
            assertTrue(text.contains("похвал") && text.contains("любви"))
            assertTrue(text.contains("дуб", ignoreCase = true))
            assertEquals(result, engine.transcribe(Wav.wrap(pcm)))
            engine.startSession()
            repeat(120) { engine.pushAudio(ByteArray(240)) }
            assertEquals("", engine.endSession())
            engine.unload()
        }
    }
}
