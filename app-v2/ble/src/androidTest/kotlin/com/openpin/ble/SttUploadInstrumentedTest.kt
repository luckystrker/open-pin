package com.openpin.ble

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openpin.protocol.stt.OpenAiCompatibleSttAdapter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.stt.Wav
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class SttUploadInstrumentedTest {
    private lateinit var server: MockWebServer
    private lateinit var config: CloudConfigStore

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        config = CloudConfigStore(InstrumentationRegistry.getInstrumentation().targetContext)
        config.save(server.url("/v1").toString(), "local-test-key", "test", "test", "test")
    }

    @After fun tearDown() {
        if (::config.isInitialized) config.clear()
        if (::server.isInitialized) server.shutdown()
    }

    @Test fun pcmIsUploadedAsMultipartWavOnlyAfterTheCaptureEnds() = runBlocking {
        server.enqueue(MockResponse().setBody("{\"text\":\"received the audio\"}"))
        val adapter = OpenAiCompatibleSttAdapter(
            OkHttpSttTransport(config, OkHttpHttpClient()), SttCapability.BATCH,
        )
        val first = ByteArray(240) { it.toByte() }
        val second = ByteArray(240) { (255 - it).toByte() }
        adapter.startSession()
        adapter.pushAudio(first)
        adapter.pushAudio(second)
        assertEquals(0, server.requestCount)
        assertEquals("received the audio", adapter.endSession())
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST", request.method)
        assertEquals("/v1/audio/transcriptions", request.path)
        assertEquals("Bearer local-test-key", request.getHeader("Authorization"))
        val contentType = request.getHeader("Content-Type")!!
        assertTrue(contentType.startsWith("multipart/form-data; boundary="))
        val boundary = contentType.substringAfter("boundary=")
        val body = request.body.readByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(body.startsWith("--$boundary\r\n"))
        assertTrue(body.endsWith("--$boundary--\r\n"))
        assertTrue(body.contains("name=\"file\"; filename=\"capture.wav\""))
        assertTrue(body.contains("Content-Type: audio/wav"))
        assertTrue(body.contains(Wav.wrap(first + second).toString(Charsets.ISO_8859_1)))
        assertTrue(body.contains("name=\"model\""))
        assertTrue(body.contains("whisper-1"))
        assertEquals(1, server.requestCount)
    }

    @Test fun providerFailureDoesNotBecomeATranscript() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("invalid upload"))
        val transport = OkHttpSttTransport(config, OkHttpHttpClient())
        try {
            transport.transcribeBatch(Wav.wrap(ByteArray(240)), "en")
            fail("Expected provider error")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("HTTP 400"))
        }
        assertEquals(1, server.requestCount)
    }
}
