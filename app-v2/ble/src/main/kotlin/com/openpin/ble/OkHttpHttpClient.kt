package com.openpin.ble

import com.openpin.protocol.HttpClient
import com.openpin.protocol.HttpException
import com.openpin.protocol.HttpFailure
import com.openpin.protocol.HttpRequest
import com.openpin.protocol.HttpResponse
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The Android HTTP client behind the cloud paths.
 *
 * Timeouts come from the request, so a slow provider fails as a timeout
 * rather than hanging the capture pipeline. Cancellation propagates to the
 * call.
 */
class OkHttpHttpClient(
    private val base: OkHttpClient = OkHttpClient(),
) : HttpClient {

    override suspend fun execute(request: HttpRequest): HttpResponse =
        suspendCancellableCoroutine { cont ->
            val client = base.newBuilder()
                .callTimeout(request.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(request.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .build()
            val contentType = request.headers.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value?.toMediaType() ?: JSON
            val body = request.body.toRequestBody(contentType)
            val builder = Request.Builder().url(request.url)
            request.headers.forEach { (k, v) -> builder.header(k, v) }
            builder.method(request.method, if (request.method == "GET") null else body)
            val call = client.newCall(builder.build())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled) return
                    val kind = if (call.isCanceled()) {
                        HttpFailure.CANCELLED
                    } else {
                        HttpFailure.NETWORK
                    }
                    cont.resumeWithException(HttpException(kind, e.message ?: "network failure"))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        cont.resume(
                            HttpResponse(r.code, r.body?.bytes() ?: ByteArray(0))
                        )
                    }
                }
            })
        }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
