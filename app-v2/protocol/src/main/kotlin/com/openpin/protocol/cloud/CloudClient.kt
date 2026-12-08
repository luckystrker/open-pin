package com.openpin.protocol.cloud

import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpException
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import com.openpin.protocol.SecretResolver

/**
 * The OpenAI-compatible cloud path: chat completions and speech synthesis.
 *
 * The base URL and the key reference are configuration; the key itself is
 * resolved from Keystore-backed storage at call time and is never stored in
 * this object, never logged and never sent to the pin.
 */
data class CloudConfig(
    val baseUrl: String,
    val apiKeyRef: String,
    val chatModel: String = "gpt-4o-mini",
    val ttsModel: String = "tts-1",
    val ttsVoice: String = "alloy",
    val timeoutMs: Int = 8000,
)

class CloudException(val code: String, message: String) : Exception(message)

class CloudClient(
    private val http: HttpClient,
    private val secrets: SecretResolver,
    private val configProvider: () -> CloudConfig,
) {

    /** Kept for callers that have a fixed configuration. */
    constructor(http: HttpClient, secrets: SecretResolver, config: CloudConfig) :
        this(http, secrets, { config })

    private val config: CloudConfig get() = configProvider()

    /** One chat completion; returns the assistant message content. */
    suspend fun chatCompletion(
        system: String,
        user: String,
        model: String = config.chatModel,
    ): String {
        val key = requireKey()
        val messages = JsonValue.Arr(
            listOf(
                JsonValue.Obj(
                    linkedMapOf(
                        "role" to JsonValue.Str("system"),
                        "content" to JsonValue.Str(system),
                    )
                ),
                JsonValue.Obj(
                    linkedMapOf(
                        "role" to JsonValue.Str("user"),
                        "content" to JsonValue.Str(user),
                    )
                ),
            )
        )
        val body = Json.write(
            JsonValue.Obj(
                linkedMapOf(
                    "model" to JsonValue.Str(model),
                    "messages" to messages,
                )
            )
        )
        val response = post("/chat/completions", body, key, config.timeoutMs)
        return extractContent(response)
    }

    /**
     * Speech synthesis. The response format is requested as raw PCM so the
     * bytes can be framed straight onto AA03; a provider that only returns a
     * container needs a decoder, which is the next stage's job.
     */
    suspend fun speech(
        text: String,
        voice: String = config.ttsVoice,
        model: String = config.ttsModel,
    ): ByteArray {
        val key = requireKey()
        val body = Json.write(
            JsonValue.Obj(
                linkedMapOf(
                    "model" to JsonValue.Str(model),
                    "input" to JsonValue.Str(text),
                    "voice" to JsonValue.Str(voice),
                    "response_format" to JsonValue.Str("pcm"),
                )
            )
        )
        return post("/audio/speech", body, key, config.timeoutMs)
    }

    private fun requireKey(): String =
        secrets.resolve(config.apiKeyRef)
            ?: throw CloudException("NO_API_KEY", "no API key is configured")

    private suspend fun post(
        path: String,
        body: String,
        key: String,
        timeoutMs: Int,
    ): ByteArray {
        val url = config.baseUrl.trimEnd('/') + path
        val request = HttpRequest(
            method = "POST",
            url = url,
            headers = mapOf(
                "Authorization" to "Bearer $key",
                "Content-Type" to "application/json",
            ),
            body = body.toByteArray(Charsets.UTF_8),
            timeoutMs = timeoutMs,
        )
        val response = try {
            http.execute(request)
        } catch (e: HttpException) {
            throw CloudException(e.kind.name, e.message ?: "transport failure")
        }
        if (!response.isSuccess) {
            throw CloudException("HTTP_${response.statusCode}", "provider returned an error")
        }
        return response.body
    }

    private fun extractContent(body: ByteArray): String {
        val root = try {
            Json.parse(String(body, Charsets.UTF_8))
        } catch (e: Exception) {
            throw CloudException("BAD_RESPONSE", "provider response is not JSON")
        }
        val choices = root.asObjectOrNull()?.entries?.get("choices")?.asArrayOrNull()
            ?: throw CloudException("BAD_RESPONSE", "no choices in the response")
        val first = choices.items.firstOrNull()?.asObjectOrNull()
            ?: throw CloudException("BAD_RESPONSE", "empty choices")
        val message = first.entries["message"]?.asObjectOrNull()
            ?: throw CloudException("BAD_RESPONSE", "no message in the choice")
        return message.entries["content"]?.asStringOrNull().orEmpty()
    }
}
