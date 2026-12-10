package com.openpin.mcp

import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

sealed interface McpServerState {
    data object Stopped : McpServerState
    data class Running(val port: Int) : McpServerState
    data class Error(val message: String) : McpServerState
}

data class McpCallLog(
    val method: String?,
    val tool: String?,
    val clientName: String?,
    val status: String,
    val latencyMs: Int,
)

/**
 * Streamable-HTTP MCP endpoint with bearer auth. One POST /mcp, one JSON
 * response (no server-initiated SSE in v1). The server is pure JVM so the
 * protocol can be exercised on a desktop; Android owns the service lifecycle.
 *
 * The server is restart-safe: each start creates a fresh bounded worker pool.
 */
class McpHttpServer(
    private val token: String,
    private val port: Int = DEFAULT_PORT,
    private val bindAddress: String = "0.0.0.0",
    private val coreProvider: () -> McpServerCore,
    private val onCall: (McpCallLog) -> Unit = {},
) {

    private val running = AtomicBoolean(false)
    private val tokenLimiter = RateLimiter(MAX_REQUESTS_PER_MINUTE, 60_000)
    private val unauthLimiter = RateLimiter(MAX_UNAUTH_REQUESTS_PER_MINUTE, 60_000)
    private val clientsByIp = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null

    @Volatile
    private var workers: ThreadPoolExecutor? = null

    private val _state = MutableStateFlow<McpServerState>(McpServerState.Stopped)
    val state: StateFlow<McpServerState> = _state.asStateFlow()

    /** The actual port, including an ephemeral port when [port] is 0. */
    val boundPort: Int get() = serverSocket?.localPort ?: -1

    @Synchronized
    fun start(): Boolean {
        if (running.get()) return true
        if (token.isBlank()) {
            _state.value = McpServerState.Error("MCP token is empty")
            return false
        }
        val executor = ThreadPoolExecutor(
            2,
            4,
            30,
            TimeUnit.SECONDS,
            ArrayBlockingQueue(32),
        ) { runnable ->
            Thread(runnable, "open-pin-mcp").apply { isDaemon = true }
        }
        return try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(
                InetSocketAddress(InetAddress.getByName(bindAddress), port),
                16,
            )
            serverSocket = socket
            workers = executor
            running.set(true)
            _state.value = McpServerState.Running(socket.localPort)
            acceptThread = Thread({ acceptLoop(socket, executor) }, "open-pin-mcp-accept").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            executor.shutdownNow()
            workers = null
            _state.value = McpServerState.Error(e.message ?: "Could not start MCP server")
            false
        }
    }

    @Synchronized
    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.let { thread ->
            runCatching { thread.join(500) }
        }
        acceptThread = null
        workers?.shutdownNow()
        workers = null
        _state.value = McpServerState.Stopped
    }

    private fun acceptLoop(socket: ServerSocket, executor: ThreadPoolExecutor) {
        while (running.get()) {
            try {
                val client = socket.accept()
                try {
                    executor.execute { handleClient(client) }
                } catch (e: RejectedExecutionException) {
                    runCatching { client.close() }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    _state.value = McpServerState.Error(e.message ?: "MCP accept failed")
                }
                return
            }
        }
    }

    private fun handleClient(socket: Socket) {
        val startedAt = System.currentTimeMillis()
        var method: String? = null
        var tool: String? = null
        var clientName: String? = null
        var status = "error"
        var audit = true
        var logged = false
        val clientIp = runCatching { socket.inetAddress.hostAddress }
            .getOrNull()
            .orEmpty()
        fun logCall() {
            if (!audit || logged) return
            logged = true
            onCall(
                McpCallLog(
                    method = method,
                    tool = tool,
                    clientName = clientName,
                    status = status,
                    latencyMs = (System.currentTimeMillis() - startedAt).toInt(),
                )
            )
        }

        val input: BufferedInputStream
        val output: OutputStream
        try {
            socket.soTimeout = REQUEST_TIMEOUT_MS
            input = BufferedInputStream(socket.getInputStream())
            output = socket.getOutputStream()
        } catch (e: Exception) {
            runCatching { socket.close() }
            logCall()
            return
        }

        try {
            val deadline = startedAt + REQUEST_TIMEOUT_MS
            val requestLine = readLine(input, deadline) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) {
                writeResponse(output, 400, "text/plain", "Bad request")
                return
            }
            val httpMethod = parts[0].uppercase()
            val path = parts[1].substringBefore('?')
            val headers = readHeaders(input, deadline)

            when {
                httpMethod == "GET" && path == "/health" -> {
                    audit = false
                    if (!unauthLimiter.allow(clientIp)) {
                        writeResponse(output, 429, "text/plain", "Too many requests")
                        status = "rate_limited"
                    } else {
                        writeResponse(
                            output,
                            200,
                            "application/json",
                            """{"ok":true,"name":"open-pin","version":"$OPEN_PIN_VERSION"}""",
                        )
                        status = "health"
                    }
                }

                httpMethod == "OPTIONS" && path == "/mcp" -> {
                    audit = false
                    if (!unauthLimiter.allow(clientIp)) {
                        writeResponse(output, 429, "text/plain", "Too many requests")
                        status = "rate_limited"
                    } else {
                        output.write(
                            (
                                "HTTP/1.1 204 No Content\r\n" +
                                    "Allow: POST, OPTIONS\r\n" +
                                    "Connection: close\r\n\r\n"
                                ).toByteArray(StandardCharsets.US_ASCII)
                        )
                        output.flush()
                        status = "options"
                    }
                }

                path != "/mcp" -> {
                    audit = false
                    writeResponse(output, 404, "text/plain", "Not found")
                    status = "not_found"
                }

                httpMethod != "POST" -> {
                    audit = false
                    writeResponse(output, 405, "text/plain", "Method not allowed", "Allow: POST")
                    status = "method_not_allowed"
                }

                !authorized(headers["authorization"]) -> {
                    if (!unauthLimiter.allow(clientIp)) {
                        audit = false
                        writeResponse(output, 429, "text/plain", "Too many requests")
                        status = "rate_limited"
                    } else {
                        writeResponse(
                            output,
                            401,
                            "application/json",
                            """{"jsonrpc":"2.0","id":null,"error":{"code":-32001,"message":"Unauthorized"}}""",
                        )
                        status = "unauthorized"
                    }
                }

                !tokenLimiter.allow(token) -> {
                    audit = false
                    writeResponse(output, 429, "text/plain", "Too many requests")
                    status = "rate_limited"
                }

                else -> {
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    if (length > MAX_BODY_BYTES) {
                        writeResponse(output, 413, "text/plain", "Request too large")
                        status = "too_large"
                        return
                    }
                    if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
                        output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                        output.flush()
                    }
                    val body = readBody(input, length, deadline) ?: return
                    val meta = readMeta(body)
                    method = meta.method
                    tool = meta.tool
                    if (method == "initialize" && meta.clientName != null) {
                        clientsByIp[clientIp] = meta.clientName
                    }
                    clientName = if (method == "initialize") {
                        meta.clientName
                    } else {
                        clientsByIp[clientIp]
                    }
                    val response = try {
                        coreProvider().handle(body)
                    } catch (e: Exception) {
                        """{"jsonrpc":"2.0","id":null,"error":{"code":-32603,"message":"Internal error"}}"""
                    }
                    if (response == null) {
                        status = "accepted"
                        logCall()
                        output.write(
                            "HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                .toByteArray(StandardCharsets.US_ASCII)
                        )
                        output.flush()
                    } else {
                        status = statusOf(response)
                        logCall()
                        writeResponse(output, 200, "application/json", response)
                    }
                }
            }
        } catch (e: RequestException) {
            status = "bad_request"
            runCatching { writeResponse(output, e.code, "text/plain", e.message.orEmpty()) }
        } catch (e: Exception) {
            status = "error"
        } finally {
            logCall()
            runCatching { socket.close() }
        }
    }

    private fun authorized(header: String?): Boolean {
        if (header == null) return false
        val prefix = "Bearer "
        if (!header.startsWith(prefix, ignoreCase = true)) return false
        val supplied = header.substring(prefix.length).trim()
        return MessageDigest.isEqual(
            supplied.toByteArray(StandardCharsets.UTF_8),
            token.toByteArray(StandardCharsets.UTF_8),
        )
    }

    private fun readMeta(body: String): Meta {
        return try {
            val root = Json.parse(body).asObjectOrNull() ?: return Meta()
            val method = root.entries["method"]?.asStringOrNull()
            val params = root.entries["params"]?.asObjectOrNull()
            val tool = params?.entries?.get("name")?.asStringOrNull()
            val client = params?.entries?.get("clientInfo")?.asObjectOrNull()
                ?.entries?.get("name")?.asStringOrNull()
            Meta(method, tool, client)
        } catch (e: Exception) {
            Meta()
        }
    }

    private fun statusOf(response: String): String {
        return try {
            val root = Json.parse(response).asObjectOrNull()
            val error = root?.entries?.get("error") != null
            val isError = root?.entries?.get("result")?.asObjectOrNull()
                ?.entries?.get("isError")?.asBoolOrNull() == true
            when {
                error -> "jsonrpc_error"
                isError -> "tool_error"
                else -> "ok"
            }
        } catch (e: Exception) {
            "ok"
        }
    }

    private fun readHeaders(input: BufferedInputStream, deadline: Long): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        var total = 0
        while (true) {
            val line = readLine(input, deadline) ?: break
            total += line.length
            if (total > MAX_HEADER_BYTES || headers.size > MAX_HEADERS) {
                throw RequestException(431, "Headers too large")
            }
            if (line.isEmpty()) break
            val index = line.indexOf(':')
            if (index <= 0) continue
            headers[line.substring(0, index).trim().lowercase()] =
                line.substring(index + 1).trim()
        }
        return headers
    }

    private fun readBody(input: BufferedInputStream, length: Int, deadline: Long): String? {
        if (length <= 0) return ""
        val bytes = ByteArray(length)
        var offset = 0
        while (offset < length) {
            if (System.currentTimeMillis() > deadline) throw RequestException(408, "Request timeout")
            val read = input.read(bytes, offset, length - offset)
            if (read <= 0) return null
            offset += read
        }
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun readLine(input: BufferedInputStream, deadline: Long): String? {
        val builder = StringBuilder()
        while (true) {
            if (System.currentTimeMillis() > deadline) throw RequestException(408, "Request timeout")
            val value = input.read()
            if (value < 0) return if (builder.isEmpty()) null else builder.toString()
            val char = value.toChar()
            if (char == '\n') return builder.toString().trimEnd('\r')
            if (builder.length > MAX_LINE_BYTES) throw RequestException(431, "Line too large")
            builder.append(char)
        }
    }

    private fun writeResponse(
        output: OutputStream,
        code: Int,
        contentType: String,
        body: String,
        extraHeaders: String = "",
    ) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $code ${statusText(code)}\r\n")
            append("Content-Type: $contentType; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            if (extraHeaders.isNotBlank()) append(extraHeaders).append("\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(head.toByteArray(StandardCharsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        202 -> "Accepted"
        204 -> "No Content"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"
        else -> "Error"
    }

    private data class Meta(
        val method: String? = null,
        val tool: String? = null,
        val clientName: String? = null,
    )

    private class RequestException(val code: Int, message: String) : Exception(message)

    private class RateLimiter(
        private val limit: Int,
        private val windowMs: Long,
    ) {
        private data class Window(val startMs: Long, var count: Int)

        private val windows = java.util.concurrent.ConcurrentHashMap<String, Window>()

        fun allow(key: String): Boolean {
            val now = System.currentTimeMillis()
            val window = windows.compute(key) { _, old ->
                if (old == null || now - old.startMs > windowMs) {
                    Window(now, 1)
                } else {
                    old.apply { count++ }
                }
            }!!
            return window.count <= limit
        }
    }

    companion object {
        const val DEFAULT_PORT = 8765
        private const val MAX_BODY_BYTES = 1_048_576
        private const val MAX_LINE_BYTES = 8_192
        private const val MAX_HEADER_BYTES = 16_384
        private const val MAX_HEADERS = 64
        private const val MAX_REQUESTS_PER_MINUTE = 120
        private const val MAX_UNAUTH_REQUESTS_PER_MINUTE = 60
        private const val REQUEST_TIMEOUT_MS = 5_000
    }
}
