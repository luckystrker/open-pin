package com.openpin.speech

import com.openpin.protocol.stt.SpeechResult
import com.openpin.protocol.stt.SttAdapter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.stt.SttEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.file.Files

class SpeechRouterTest {
    @Test fun noProviderOnLocalFailure() = runBlocking {
        val temp = Files.createTempDirectory("speech").toFile()
        try {
            val local = LocalSpeech(ModelFiles(temp), this)
            var sent = 0
            var selected = true
            val router = SpeechRouter(this, { selected }, { local }, { sent++; error("cloud") },
                { bytes, _ -> local.transcribe(bytes) }, { _, _ -> sent++; "remote" })
            assertTrue(runCatching { router.startSession() }.isFailure)
            assertTrue(runCatching { router.transcribe(ByteArray(45), "ru") }.isFailure)
            assertEquals(0, sent)
            router.configure { selected = false }
            assertTrue(runCatching { router.transcribe(ByteArray(2), "ru", phoneOnly = true) }.isFailure)
            assertEquals(0, sent)
            assertEquals("remote", router.transcribe(ByteArray(2), "ru").text)
            assertEquals(1, sent)
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun routesLivePartialsAndLocksSelection() = runBlocking {
        val engine = object : SttAdapter {
            override val capability = SttCapability.STREAMING
            override val events = MutableSharedFlow<SttEvent>()
            override suspend fun startSession(lang: String, sampleRate: Int) = Unit
            override suspend fun pushAudio(pcm: ByteArray) {
                events.emit(SttEvent.Partial("тест", false))
            }
            override suspend fun endSession() = "тест."
        }
        val router = SpeechRouter(this, { true }, { engine }, { error("provider") },
            { _, _ -> SpeechResult("file") }, { _, _ -> error("upload") })
        router.startSession()
        assertTrue(runCatching { router.configure {} }.isFailure)
        router.pushAudio(ByteArray(240))
        assertEquals(SttEvent.Partial("тест", false), router.events.replayCache.single())
        assertEquals("тест.", router.endSession())
        assertEquals(SttEvent.Final("тест."), router.events.replayCache.single())
        router.configure {}
        assertEquals("file", router.transcribe(ByteArray(44), "ru").text)
    }

    @Test fun corruptedDownloadIsNeverPublished() = runBlocking {
        val temp = Files.createTempDirectory("speech").toFile()
        try {
            val store = ModelFiles(temp)
            val result = runCatching {
                store.install({}) { ByteArrayInputStream(ByteArray(9982)) }
            }
            assertTrue(result.isFailure)
            assertFalse(store.present())
            assertTrue(temp.listFiles()!!.isEmpty())
        } finally {
            temp.deleteRecursively()
        }
    }
}
