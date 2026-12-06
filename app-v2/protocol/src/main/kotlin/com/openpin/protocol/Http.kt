package com.openpin.protocol

/**
 * The smallest HTTP surface the cloud paths need.
 *
 * Keeping it abstract is what makes the speech-to-text adapter, the cloud
 * client and the agent gateway unit-testable on the JVM: the Android
 * implementation lives in `:ble`, the tests use a scripted fake.
 */
data class HttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray = ByteArray(0),
    val timeoutMs: Int = 8000,
)

data class HttpResponse(
    val statusCode: Int,
    val body: ByteArray,
) {
    val text: String get() = String(body, Charsets.UTF_8)
    val isSuccess: Boolean get() = statusCode in 200..299
}

enum class HttpFailure { TIMEOUT, NETWORK, CANCELLED }

class HttpException(val kind: HttpFailure, message: String) : Exception(message)

interface HttpClient {
    /** @throws HttpException on a transport failure; HTTP errors are returned. */
    suspend fun execute(request: HttpRequest): HttpResponse
}

/** Resolves a secret reference at call time; never stores the value. */
interface SecretResolver {
    fun resolve(ref: String?): String?
}

/** A resolver backed by a plain map, used by the tests. */
class MapSecretResolver(private val values: Map<String, String>) : SecretResolver {
    override fun resolve(ref: String?): String? = ref?.let { values[it] }
}
