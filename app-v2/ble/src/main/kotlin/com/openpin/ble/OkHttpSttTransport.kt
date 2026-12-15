package com.openpin.ble

import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.Json
import com.openpin.protocol.stt.SttEvent
import com.openpin.protocol.stt.SttStream
import com.openpin.protocol.stt.SttTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * The provider side of the speech-to-text adapter.
 *
 * Batch is the portable path: one multipart upload of the whole recording.
 * Streaming opens a WebSocket and pushes the live chunks; the message shape is
 * the one this app expects, and no provider has been called from this
 * environment, so the streaming path is unverified against a real service.
 */
class OkHttpSttTransport(
    private val config: CloudConfigStore,
    private val http: HttpClient,
    private val streamPath: String = "/audio/transcriptions/stream",
) : SttTransport {

    private val client = OkHttpClient.Builder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    override suspend fun openStream(lang: String, sampleRate: Int): SttStream {
        val base = config.baseUrl.trimEnd('/')
        val url = base.replaceFirst(Regex("^http"), "ws") + streamPath
        val key = config.resolve(config.config().apiKeyRef)?.takeIf { it.isNotBlank() }
            ?: error("No speech provider key")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $key")
            .build()
        val stream = OkHttpSttStream(client, request)
        stream.connect()
        return stream
    }

    override suspend fun transcribeBatch(wav: ByteArray, lang: String): String {
        val key = config.resolve(config.config().apiKeyRef)?.takeIf { it.isNotBlank() }
            ?: error("No speech provider key")
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", "capture.wav", wav.toRequestBody(WAV))
            .addFormDataPart("model", config.sttModel)
            .addFormDataPart("language", lang)
            .build()
        val response = http.execute(
            HttpRequest(
                method = "POST",
                url = config.baseUrl.trimEnd('/') + "/audio/transcriptions",
                headers = mapOf(
                    "Authorization" to "Bearer $key",
                    "Content-Type" to body.contentType().toString(),
                ),
                body = bodyBytes(body),
                timeoutMs = 30_000,
            )
        )
        if (!response.isSuccess) {
            throw IllegalStateException("transcription failed: HTTP ${response.statusCode}")
        }
        val root = Json.parse(response.text).asObjectOrNull()
        return root?.entries?.get("text")?.asStringOrNull().orEmpty()
    }

    private fun bodyBytes(body: MultipartBody): ByteArray {
        val buffer = okio.Buffer()
        body.writeTo(buffer)
        return buffer.readByteArray()
    }

    private companion object {
        val WAV = "audio/wav".toMediaType()
    }
}

/** One WebSocket session with the provider. */
private class OkHttpSttStream(
    private val client: OkHttpClient,
    private val request: Request,
) : SttStream {

    private val _events = MutableSharedFlow<SttEvent>(replay = 16, extraBufferCapacity = 64)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    private val opened = CompletableDeferred<Unit>()
    private var socket: WebSocket? = null
    @Volatile private var finalText = ""

    suspend fun connect() {
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                socket = webSocket
                opened.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { Json.parse(text).asObjectOrNull() }.getOrNull()
                val value = obj?.entries?.get("text")?.asStringOrNull().orEmpty()
                val isFinal = obj?.entries?.get("final")?.asBoolOrNull() ?: false
                if (isFinal) {
                    finalText = value
                    _events.tryEmit(SttEvent.Final(value))
                } else if (value.isNotEmpty()) {
                    _events.tryEmit(SttEvent.Partial(value, stable = false))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _events.tryEmit(SttEvent.Error("STREAM_FAILED", recoverable = true))
                opened.completeExceptionally(t)
            }
        }
        val ws = client.newWebSocket(request, listener)
        try {
            check(kotlinx.coroutines.withTimeoutOrNull(8_000) { opened.await() } != null)
        } catch (e: Exception) {
            ws.cancel()
            throw e
        }
    }

    override suspend fun send(pcm: ByteArray) {
        opened.await()
        check(socket?.send(okio.ByteString.of(*pcm)) == true) { "Speech stream closed" }
    }

    override suspend fun close(): String {
        socket?.close(1000, "done")
        socket = null
        return finalText
    }
}
