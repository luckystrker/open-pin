package com.openpin.protocol.cloud

import com.openpin.protocol.HttpException
import com.openpin.protocol.HttpFailure
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import com.openpin.protocol.Json
import com.openpin.protocol.MapSecretResolver
import com.openpin.protocol.Op2Frame
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeHttp(private val responder: (HttpRequest) -> HttpResponse) :
    com.openpin.protocol.HttpClient {
    val calls = ArrayList<HttpRequest>()
    var failWith: HttpFailure? = null

    override suspend fun execute(request: HttpRequest): HttpResponse {
        calls += request
        failWith?.let { throw HttpException(it, "simulated") }
        return responder(request)
    }
}

class CloudClientTest {

    private val config = CloudConfig(
        baseUrl = "https://cloud.invalid/v1",
        apiKeyRef = "CLOUD_KEY",
        chatModel = "chat-model",
        ttsModel = "speech-model",
        ttsVoice = "voice-a",
    )

    private fun client(http: FakeHttp) =
        CloudClient(http, MapSecretResolver(mapOf("CLOUD_KEY" to "sk-secret")), config)

    @Test
    fun chatCompletionSendsTheOpenAiCompatibleBody() = runTest {
        val http = FakeHttp {
            HttpResponse(200, """{"choices":[{"message":{"content":"hi"}}]}""".toByteArray())
        }
        val text = client(http).chatCompletion("system", "user")

        assertEquals("hi", text)
        assertEquals(1, http.calls.size)
        val call = http.calls[0]
        assertEquals("POST", call.method)
        assertEquals("https://cloud.invalid/v1/chat/completions", call.url)
        assertEquals("Bearer sk-secret", call.headers["Authorization"])
        val body = Json.parse(String(call.body, Charsets.UTF_8)).asObjectOrNull()!!
        assertEquals("chat-model", body.entries["model"]!!.asStringOrNull())
    }

    @Test
    fun aMissingKeyFailsBeforeAnyNetworkCall() = runTest {
        val http = FakeHttp { HttpResponse(200, "{}".toByteArray()) }
        val c = CloudClient(http, MapSecretResolver(emptyMap()), config)
        var threw = false
        try {
            c.chatCompletion("s", "u")
        } catch (e: CloudException) {
            threw = e.code == "NO_API_KEY"
        }
        assertTrue(threw)
        assertEquals(0, http.calls.size)
    }

    @Test
    fun anHttpErrorIsSurfacedWithItsCode() = runTest {
        val http = FakeHttp { HttpResponse(429, "slow down".toByteArray()) }
        var code = ""
        try {
            client(http).chatCompletion("s", "u")
        } catch (e: CloudException) {
            code = e.code
        }
        assertEquals("HTTP_429", code)
    }

    @Test
    fun aTransportFailureIsSurfaced() = runTest {
        val http = FakeHttp { HttpResponse(200, "{}".toByteArray()) }
        http.failWith = HttpFailure.TIMEOUT
        var code = ""
        try {
            client(http).chatCompletion("s", "u")
        } catch (e: CloudException) {
            code = e.code
        }
        assertEquals("TIMEOUT", code)
    }

    @Test
    fun aMalformedResponseIsRejected() = runTest {
        val http = FakeHttp { HttpResponse(200, "not json".toByteArray()) }
        var code = ""
        try {
            client(http).chatCompletion("s", "u")
        } catch (e: CloudException) {
            code = e.code
        }
        assertEquals("BAD_RESPONSE", code)
    }

    @Test
    fun pinSpeechPreservesDurationAndSignedSamples() {
        val input = byteArrayOf(0, -128, 0, 0, -1, 127)
        val out = TtsDownlink.from24kHz(input)
        assertEquals(4, out.size)
        assertEquals(-21845, java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.LITTLE_ENDIAN).short.toInt())
        assertEquals(32000, TtsDownlink.from24kHz(ByteArray(48000)).size)
    }

    @Test
    fun speechAsksForRawPcm() = runTest {
        val http = FakeHttp { HttpResponse(200, ByteArray(1000) { 7 }) }
        val pcm = client(http).speech("hello")
        assertEquals(1000, pcm.size)
        val body = Json.parse(String(http.calls[0].body, Charsets.UTF_8)).asObjectOrNull()!!
        assertEquals("pcm", body.entries["response_format"]!!.asStringOrNull())
        assertEquals("speech-model", body.entries["model"]!!.asStringOrNull())
    }
}

class FakeTtsLink : TtsLink {
    val control = ArrayList<String>()
    val frames = ArrayList<ByteArray>()

    override fun sendControl(json: String): Boolean {
        control += json
        return true
    }

    override fun writeChunk(frame: ByteArray): Boolean {
        frames += frame
        return true
    }
}

class TtsDownlinkTest {

    @Test
    fun audioIsFramedAndBookendedByTtsStartAndTtsEnd() {
        val link = FakeTtsLink()
        val pcm = ByteArray(600) { it.toByte() }
        val result = TtsDownlink(link).play("pb-1", pcm)

        assertEquals(3, result.chunks)               // 600 / 240 rounded up
        assertEquals(600, result.bytes)
        assertTrue(result.started && result.ended)
        assertEquals(2, link.control.size)
        assertTrue(link.control[0].contains("tts_start"))
        assertTrue(link.control[1].contains("tts_end"))

        val first = Op2Frame.parse(link.frames[0])!!
        val last = Op2Frame.parse(link.frames[2])!!
        assertTrue(first.isFirst)
        assertTrue(last.isLast)
        assertEquals(0, first.seq)
        assertEquals(2, last.seq)
    }

    @Test
    fun aNormalEndOmitsTheOkField() {
        val link = FakeTtsLink()
        TtsDownlink(link).play("pb-1", ByteArray(240))
        assertFalse(link.control[1].contains("\"ok\""))
    }

    @Test
    fun aFailedChunkIsReportedAsAFailedEnd() {
        val link = object : TtsLink {
            val control = ArrayList<String>()
            override fun sendControl(json: String): Boolean {
                control += json
                return true
            }

            override fun writeChunk(frame: ByteArray): Boolean = false
        }
        val result = TtsDownlink(link).play("pb-1", ByteArray(240))
        assertTrue(link.control[1].contains("\"ok\":false"))
        assertTrue(result.ended)
    }

    @Test
    fun anEmptyBufferStillSendsOneFrame() {
        val link = FakeTtsLink()
        val result = TtsDownlink(link).play("pb-1", ByteArray(0))
        assertEquals(1, result.chunks)
        assertEquals(1, link.frames.size)
    }
}
