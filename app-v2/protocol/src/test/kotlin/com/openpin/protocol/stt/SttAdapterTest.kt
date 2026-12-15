package com.openpin.protocol.stt

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A scripted streaming session. */
class FakeSttStream(
    private val partials: List<String> = listOf("hello", "hello world"),
    private val finalText: String = "hello world",
    private val failOnSend: Boolean = false,
) : SttStream {
    private val _events = MutableSharedFlow<SttEvent>(replay = 16, extraBufferCapacity = 16)
    override val events: Flow<SttEvent> = _events.asSharedFlow()
    val sent = ArrayList<ByteArray>()
    var closed = false

    override suspend fun send(pcm: ByteArray) {
        if (failOnSend) throw IllegalStateException("stream broken")
        sent += pcm
        partials.forEach { _events.tryEmit(SttEvent.Partial(it, stable = false)) }
    }

    override suspend fun close(): String {
        closed = true
        return finalText
    }
}

class FakeSttTransport(
    var stream: SttStream? = FakeSttStream(),
    var openFails: Boolean = false,
    var batchText: String = "batch transcript",
    var batchFails: Boolean = false,
) : SttTransport {
    var language: String? = null
    var batchCalls = 0
    var lastWav: ByteArray? = null

    override suspend fun openStream(lang: String, sampleRate: Int): SttStream {
        if (openFails) throw IllegalStateException("streaming not supported")
        return stream ?: throw IllegalStateException("no stream")
    }

    override suspend fun transcribeBatch(wav: ByteArray, lang: String): String {
        language = lang
        batchCalls++
        lastWav = wav
        if (batchFails) throw IllegalStateException("provider error")
        return batchText
    }
}

class SttAdapterTest {

    private fun pcm(size: Int = 240) = ByteArray(size) { it.toByte() }

    @Test
    fun streamingPushesLiveChunksAndReturnsTheFinalText() = runTest {
        val stream = FakeSttStream()
        val transport = FakeSttTransport(stream)
        val adapter = OpenAiCompatibleSttAdapter(transport, SttCapability.STREAMING)

        runCurrent()
        adapter.startSession()
        adapter.pushAudio(pcm())
        adapter.pushAudio(pcm())
        val text = adapter.endSession()

        assertEquals("hello world", text)
        assertEquals(2, stream.sent.size)
        assertTrue(stream.closed)
        assertEquals(0, transport.batchCalls)
        assertEquals(SttCapability.STREAMING, adapter.effectiveCapability)
    }

    @Test
    fun partialsReachTheEventStream() = runTest {
        val stream = FakeSttStream(partials = listOf("one", "two"))
        val adapter = OpenAiCompatibleSttAdapter(
            FakeSttTransport(stream), SttCapability.STREAMING, backgroundScope
        )
        val seen = ArrayList<SttEvent>()
        val job = backgroundScope.launch {
            adapter.events.collect { seen += it }
        }
        runCurrent()
        adapter.startSession()
        runCurrent()          // let the forwarder subscribe to the provider
        adapter.pushAudio(pcm())
        runCurrent()          // let the forwarder deliver the partials
        adapter.endSession()
        runCurrent()
        job.cancel()
        assertTrue(seen.any { it is SttEvent.Partial && it.text == "one" })
    }

    @Test
    fun batchCapabilityBuffersAndUploadsAWav() = runTest {
        val transport = FakeSttTransport()
        val adapter = OpenAiCompatibleSttAdapter(transport, SttCapability.BATCH)
        runCurrent()
        adapter.startSession(lang = "en")
        adapter.pushAudio(pcm(480))
        val text = adapter.endSession()

        assertEquals("batch transcript", text)
        assertEquals(1, transport.batchCalls)
        assertEquals("en", transport.language)
        val wav = transport.lastWav!!
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))
        assertEquals(44 + 480, wav.size)
    }

    @Test
    fun aStreamingFailureFallsBackToBatchAndSaysSo() = runTest {
        val transport = FakeSttTransport(openFails = true)
        val adapter = OpenAiCompatibleSttAdapter(transport, SttCapability.STREAMING)
        val seen = ArrayList<SttEvent>()
        val job = backgroundScope.launch {
            adapter.events.collect { seen += it }
        }
        runCurrent()
        adapter.startSession()
        adapter.pushAudio(pcm())
        val text = adapter.endSession()
        runCurrent()
        job.cancel()

        assertEquals(SttCapability.BATCH, adapter.effectiveCapability)
        assertEquals("batch transcript", text)
        assertTrue(seen.any { it is SttEvent.Mode })
        assertTrue(seen.any { it is SttEvent.Error && it.code == "STREAMING_UNAVAILABLE" })
    }

    @Test
    fun theCapabilityFlagIsNeverInferred() = runTest {
        // a batch provider is not probed for streaming
        val transport = FakeSttTransport()
        val adapter = OpenAiCompatibleSttAdapter(transport, SttCapability.BATCH)
        runCurrent()
        adapter.startSession()
        adapter.pushAudio(pcm())
        adapter.endSession()
        assertEquals(1, transport.batchCalls)
        assertEquals(SttCapability.BATCH, adapter.effectiveCapability)
    }

    @Test
    fun aBatchFailureIsReportedAsAnError() = runTest {
        val transport = FakeSttTransport(batchFails = true)
        val adapter = OpenAiCompatibleSttAdapter(transport, SttCapability.BATCH)
        val seen = ArrayList<SttEvent>()
        val job = backgroundScope.launch {
            adapter.events.collect { seen += it }
        }
        runCurrent()
        adapter.startSession()
        adapter.pushAudio(pcm())
        val text = adapter.endSession()
        runCurrent()
        job.cancel()
        assertEquals("", text)
        assertTrue(seen.any { it is SttEvent.Error && it.code == "BATCH_FAILED" })
    }

    @Test
    fun aStreamCloseFailureIsReportedAsRecoverable() = runTest {
        val stream = object : SttStream {
            private val _e = MutableSharedFlow<SttEvent>(extraBufferCapacity = 4)
            override val events: Flow<SttEvent> = _e.asSharedFlow()
            override suspend fun send(pcm: ByteArray) = Unit
            override suspend fun close(): String = throw IllegalStateException("boom")
        }
        val adapter = OpenAiCompatibleSttAdapter(
            FakeSttTransport(stream), SttCapability.STREAMING
        )
        val seen = ArrayList<SttEvent>()
        val job = backgroundScope.launch {
            adapter.events.collect { seen += it }
        }
        runCurrent()
        adapter.startSession()
        val text = adapter.endSession()
        runCurrent()
        job.cancel()
        assertEquals("", text)
        assertTrue(seen.any { it is SttEvent.Error && it.recoverable })
    }

    @Test
    fun cancelClosesTheSessionWithoutATranscript() = runTest {
        val stream = FakeSttStream()
        val adapter = OpenAiCompatibleSttAdapter(
            FakeSttTransport(stream), SttCapability.STREAMING
        )
        runCurrent()
        adapter.startSession()
        adapter.pushAudio(pcm())
        adapter.cancel()
        assertTrue(stream.closed)
    }

    @Test
    fun openingTwoSessionsIsRefused() = runTest {
        val adapter = OpenAiCompatibleSttAdapter(
            FakeSttTransport(), SttCapability.BATCH
        )
        runCurrent()
        adapter.startSession()
        var threw = false
        try {
            runCurrent()
        adapter.startSession()
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun theWavHeaderDescribes16KilohertzMono16Bit() {
        val wav = Wav.wrap(ByteArray(320))
        fun le16(at: Int) = (wav[at].toInt() and 0xFF) or ((wav[at + 1].toInt() and 0xFF) shl 8)
        fun le32(at: Int) = (wav[at].toInt() and 0xFF) or
            ((wav[at + 1].toInt() and 0xFF) shl 8) or
            ((wav[at + 2].toInt() and 0xFF) shl 16) or
            ((wav[at + 3].toInt() and 0xFF) shl 24)
        assertEquals(1, le16(20))          // PCM
        assertEquals(1, le16(22))          // mono
        assertEquals(16000, le32(24))      // sample rate
        assertEquals(32000, le32(28))      // byte rate
        assertEquals(16, le16(34))         // bits per sample
        assertEquals(320, le32(40))        // data length
    }
}
