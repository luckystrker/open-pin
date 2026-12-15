package com.openpin.protocol.stt

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SttPcmSinkTest {
    private class Adapter : SttAdapter {
        override val capability = SttCapability.STREAMING
        override val events = emptyFlow<SttEvent>()
        val calls = mutableListOf<String>()
        var failSend = false
        override suspend fun startSession(lang: String, sampleRate: Int) {
            delay(100)
            calls += "start"
        }
        override suspend fun pushAudio(pcm: ByteArray) {
            delay(10)
            if (failSend) error("provider failed")
            calls += "pcm:${pcm[0]}"
        }
        override suspend fun endSession(): String {
            delay(50)
            calls += "end"
            return "a complete transcript"
        }
    }

    @Test fun slowProviderReceivesEveryChunkInOrderBeforeEnd() = runTest {
        val adapter = Adapter()
        val results = mutableListOf<PcmTranscript>()
        val errors = mutableListOf<Throwable>()
        var time = 100L
        val sink = SttPcmSink(adapter, backgroundScope, { results += it }, { errors += it }, { time })
        sink.onSessionStart("capture-1")
        val pcm = byteArrayOf(1, 2)
        sink.onPcm(pcm)
        pcm[0] = 99
        sink.onPcm(byteArrayOf(3, 4))
        time = 200
        sink.onSessionEnd("capture-1", "button", false)
        testScheduler.advanceTimeBy(1000)
        assertEquals(listOf("start", "pcm:1", "pcm:3", "end"), adapter.calls)
        assertEquals(1, results.size)
        assertEquals(PcmTranscript("capture-1", "a complete transcript", 100, 200, 2, 4, false), results.single())
        assertTrue(errors.isEmpty())
    }

    @Test fun consecutiveCapturesRemainSeparateEvenIfProviderIsSlow() = runTest {
        val adapter = Adapter()
        val results = mutableListOf<PcmTranscript>()
        val sink = SttPcmSink(adapter, backgroundScope, { results += it }, { throw it })
        repeat(2) {
            sink.onSessionStart("capture-$it")
            sink.onPcm(byteArrayOf(it.toByte()))
            sink.onSessionEnd("capture-$it", "button", false)
        }
        testScheduler.advanceTimeBy(1000)
        assertEquals(listOf("start", "pcm:0", "end", "start", "pcm:1", "end"), adapter.calls)
        assertEquals(listOf("capture-0", "capture-1"), results.map { it.sessionId })
        assertTrue(results.all { it.chunks == 1L && it.bytes == 1L })
    }

    @Test fun offlineCaptureWithoutLivePcmDoesNotOpenProviderOrArchiveEmptyText() = runTest {
        val adapter = Adapter()
        val results = mutableListOf<PcmTranscript>()
        val sink = SttPcmSink(adapter, backgroundScope, { results += it }, { throw it })
        sink.onSessionStart("offline")
        sink.onSessionEnd("offline", "button", true)
        testScheduler.advanceTimeBy(1000)
        assertTrue(adapter.calls.isEmpty())
        assertTrue(results.isEmpty())
    }

    @Test fun disabledProviderReceivesNoAudio() = runTest {
        val adapter = Adapter()
        val sink = SttPcmSink(adapter, backgroundScope, { error("unexpected text") },
            { throw it }, canTranscribe = { false })
        sink.onSessionStart("private")
        sink.onPcm(byteArrayOf(1))
        sink.onSessionEnd("private", "button", false)
        testScheduler.advanceTimeBy(1000)
        assertTrue(adapter.calls.isEmpty())
    }

    @Test fun incompleteCommandsAreNeverRouted() = runTest {
        val results = mutableListOf<PcmTranscript>()
        val sink = SttPcmSink(Adapter(), backgroundScope, { results += it }, { throw it })
        for (reason in listOf("disconnected", "error", "timeout", "gap", "offline", "button")) {
            sink.onSessionStart(reason, "command", "button")
            sink.onPcm(byteArrayOf(1))
            if (reason == "gap") sink.onGap(1)
            sink.onSessionEnd(reason, if (reason in listOf("gap", "offline")) "button" else reason,
                reason == "offline")
        }
        testScheduler.advanceTimeBy(2000)
        assertEquals("button", results.single().sessionId)
    }

    @Test fun failedAudioIsReportedAndNextCaptureCanStart() = runTest {
        val adapter = Adapter().apply { failSend = true }
        val results = mutableListOf<PcmTranscript>()
        val errors = mutableListOf<Throwable>()
        val activity = mutableListOf<Pair<String, Boolean>>()
        val sink = SttPcmSink(adapter, backgroundScope, { results += it }, { errors += it },
            onFinalizing = { id, active -> activity += id to active })
        sink.onSessionStart("failed")
        sink.onPcm(byteArrayOf(1))
        sink.onSessionEnd("failed", "error", false)
        testScheduler.advanceTimeBy(1000)
        assertEquals(1, errors.size)
        assertTrue(results.isEmpty())
        adapter.failSend = false
        sink.onSessionStart("next")
        sink.onPcm(byteArrayOf(2))
        sink.onSessionEnd("next", "button", false)
        testScheduler.advanceTimeBy(1000)
        assertEquals("next", results.single().sessionId)
        assertEquals(listOf("failed" to true, "failed" to false, "next" to true, "next" to false), activity)
    }
}
