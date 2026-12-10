package com.openpin.mcp

import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpServerCoreTest {

    private val core = McpServerCore(
        tools = listOf(
            McpTool(
                name = "list_recordings",
                description = "List recordings",
                inputSchema = JsonValue.Obj(
                    linkedMapOf(
                        "type" to JsonValue.Str("object"),
                        "properties" to JsonValue.Obj(emptyMap()),
                    )
                ),
            )
        ),
        handler = McpToolHandler { name, _ ->
            assertEquals("list_recordings", name)
            """{"recordings":[]}"""
        },
    )

    @Test
    fun initializeNegotiatesProtocol() {
        val response = core.handle(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","clientInfo":{"name":"test"}}}"""
        )!!
        val root = Json.parse(response).asObjectOrNull()!!
        val result = root.entries["result"]!!.asObjectOrNull()!!
        assertEquals("2025-03-26", result.entries["protocolVersion"]!!.asStringOrNull())
        assertEquals("open-pin", result.entries["serverInfo"]!!.asObjectOrNull()!!
            .entries["name"]!!.asStringOrNull())
    }

    @Test
    fun toolsListReturnsSchema() {
        val response = core.handle("""{"jsonrpc":"2.0","id":"a","method":"tools/list"}""")!!
        val root = Json.parse(response).asObjectOrNull()!!
        val tools = root.entries["result"]!!.asObjectOrNull()!!
            .entries["tools"]!!.asArrayOrNull()!!
        assertEquals(1, tools.items.size)
        assertEquals("list_recordings", tools.items[0].asObjectOrNull()!!
            .entries["name"]!!.asStringOrNull())
    }

    @Test
    fun toolsCallReturnsContent() {
        val response = core.handle(
            """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"list_recordings","arguments":{}}}"""
        )!!
        val root = Json.parse(response).asObjectOrNull()!!
        val content = root.entries["result"]!!.asObjectOrNull()!!
            .entries["content"]!!.asArrayOrNull()!!.items[0].asObjectOrNull()!!
        assertEquals("text", content.entries["type"]!!.asStringOrNull())
        assertTrue(content.entries["text"]!!.asStringOrNull()!!.contains("recordings"))
    }

    @Test
    fun notificationHasNoResponse() {
        assertNull(
            core.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        )
    }

    @Test
    fun unknownMethodReturnsError() {
        val response = core.handle("""{"jsonrpc":"2.0","id":3,"method":"nope"}""")!!
        val error = Json.parse(response).asObjectOrNull()!!.entries["error"]!!.asObjectOrNull()!!
        assertEquals(JsonValue.Num(-32601.0), error.entries["code"])
    }

    @Test
    fun malformedJsonReturnsParseError() {
        val response = core.handle("{")!!
        val error = Json.parse(response).asObjectOrNull()!!.entries["error"]!!.asObjectOrNull()!!
        assertEquals(JsonValue.Num(-32700.0), error.entries["code"])
    }

    @Test
    fun missingRequiredArgumentIsInvalidParams() {
        val response = McpServerCore(
            tools = McpTools.all,
            handler = McpToolHandler { _, _ -> "{}" },
        ).handle(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_recording","arguments":{}}}"""
        )!!
        val error = Json.parse(response).asObjectOrNull()!!.entries["error"]!!.asObjectOrNull()!!
        assertEquals(JsonValue.Num(-32602.0), error.entries["code"])
    }

    @Test
    fun outOfRangeIntegerIsInvalidParams() {
        val response = McpServerCore(
            tools = McpTools.all,
            handler = McpToolHandler { _, _ -> "{}" },
        ).handle(
            """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"list_recordings","arguments":{"limit":0}}}"""
        )!!
        val error = Json.parse(response).asObjectOrNull()!!.entries["error"]!!.asObjectOrNull()!!
        assertEquals(JsonValue.Num(-32602.0), error.entries["code"])
    }

    @Test
    fun invalidEnumIsInvalidParams() {
        val response = McpServerCore(
            tools = McpTools.all,
            handler = McpToolHandler { _, _ -> "{}" },
        ).handle(
            """{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"list_tasks","arguments":{"status":"nope"}}}"""
        )!!
        val error = Json.parse(response).asObjectOrNull()!!.entries["error"]!!.asObjectOrNull()!!
        assertEquals(JsonValue.Num(-32602.0), error.entries["code"])
    }
}
