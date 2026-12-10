package com.openpin.mcp

import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

class McpHttpServerTest {

    private val token = "test-token"
    private val calls = CopyOnWriteArrayList<McpCallLog>()
    private lateinit var server: McpHttpServer

    @Before
    fun setUp() {
        val core = McpServerCore(
            tools = listOf(
                McpTool(
                    "list_recordings",
                    "List recordings",
                    JsonValue.Obj(linkedMapOf("type" to JsonValue.Str("object"))),
                )
            ),
            handler = McpToolHandler { _, _ -> """{"recordings":[]}""" },
        )
        server = McpHttpServer(
            token = token,
            port = 0,
            coreProvider = { core },
            onCall = { calls += it },
        )
        assertTrue(server.start())
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun healthNeedsNoAuth() {
        val response = get("/health")
        assertEquals(200, response.code)
        assertTrue(response.body.contains("\"ok\":true"))
    }

    @Test
    fun initializeRequiresBearerToken() {
        val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
        val unauthorized = post("/mcp", body, null)
        assertEquals(401, unauthorized.code)

        val okay = post("/mcp", body, token)
        assertEquals(200, okay.code)
        assertTrue(okay.body.contains("\"protocolVersion\":\"2025-03-26\""))
        assertTrue(calls.any { it.status == "ok" && it.method == "initialize" })
    }

    @Test
    fun serverCanRestartAfterStop() {
        server.stop()
        assertTrue(server.start())
        val response = get("/health")
        assertEquals(200, response.code)
        val body = """{"jsonrpc":"2.0","id":9,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
        assertEquals(200, post("/mcp", body, token).code)
    }

    @Test
    fun unauthenticatedFloodDoesNotBlockValidToken() {
        val body = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}"""
        var sawRateLimit = false
        repeat(65) {
            if (post("/mcp", body, null).code == 429) sawRateLimit = true
        }
        assertTrue(sawRateLimit)
        assertEquals(200, post("/mcp", body, token).code)
    }

    @Test
    fun oversizedBodyReturns413() {
        val response = rawRequest(
            "POST /mcp HTTP/1.1\r\n" +
                "Host: 127.0.0.1\r\n" +
                "Authorization: Bearer $token\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: 1048577\r\n" +
                "Connection: close\r\n\r\n"
        )
        assertTrue(response.startsWith("HTTP/1.1 413"))
    }

    private fun rawRequest(headers: String): String {
        java.net.Socket("127.0.0.1", server.boundPort).use { socket ->
            val output = socket.getOutputStream()
            output.write(headers.toByteArray(StandardCharsets.US_ASCII))
            output.flush()
            return socket.getInputStream().bufferedReader().readText()
        }
    }

    @Test
    fun healthDoesNotCreateAuditRows() {
        repeat(3) { get("/health") }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun toolsCallIsLogged() {
        val body = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"list_recordings","arguments":{}}}"""
        val response = post("/mcp", body, token)
        assertEquals(200, response.code)
        assertTrue(response.body.contains("recordings"))
        assertTrue(calls.any { it.tool == "list_recordings" })
    }

    @Test
    fun clientNameIsRetainedPerRemoteAddress() {
        val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","clientInfo":{"name":"tester"}}}"""
        assertEquals(200, post("/mcp", init, token).code)
        val call = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"list_recordings","arguments":{}}}"""
        assertEquals(200, post("/mcp", call, token).code)
        assertTrue(calls.any { it.tool == "list_recordings" && it.clientName == "tester" })
    }

    private fun get(path: String): Response {
        val connection = URL("http://127.0.0.1:${server.boundPort}$path").openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        return read(connection)
    }

    private fun post(path: String, body: String, token: String?): Response {
        val connection = URL("http://127.0.0.1:${server.boundPort}$path").openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.connectTimeout = 2_000
        connection.readTimeout = 2_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        runCatching {
            connection.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
        }
        return read(connection)
    }

    private fun read(connection: HttpURLConnection): Response {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        connection.disconnect()
        return Response(code, body)
    }

    private data class Response(val code: Int, val body: String)
}
