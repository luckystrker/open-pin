package com.openpin.mcp

import com.openpin.protocol.Json
import com.openpin.protocol.JsonException
import com.openpin.protocol.JsonValue

/**
 * Small, dependency-free MCP core. It speaks JSON-RPC 2.0 over a single HTTP
 * POST and exposes a read-only tool registry. The Android adapter lives in
 * `:ble`; this module is pure JVM so the protocol is testable without a phone.
 */
data class McpTool(
    val name: String,
    val description: String,
    val inputSchema: JsonValue,
)

fun interface McpToolHandler {
    /** Returns a JSON string that becomes the text content of the tool result. */
    fun call(name: String, arguments: JsonValue?): String
}

class McpProtocolException(val code: Int, message: String) : Exception(message)

class McpServerCore(
    private val serverName: String = "open-pin",
    private val serverVersion: String = OPEN_PIN_VERSION,
    private val tools: List<McpTool>,
    private val handler: McpToolHandler,
) {

    private val toolByName = tools.associateBy { it.name }

    /**
     * @return JSON-RPC response text, or null for a notification (HTTP 202).
     */
    fun handle(body: String): String? {
        val root = try {
            Json.parse(body)
        } catch (e: JsonException) {
            return errorResponse(null, -32700, "Parse error")
        }
        val obj = root.asObjectOrNull()
            ?: return errorResponse(null, -32600, "Invalid Request")
        val method = obj.entries["method"]?.asStringOrNull()
            ?: return errorResponse(idOf(obj), -32600, "Invalid Request")
        val id = idOf(obj)
        if (id == null && method.startsWith("notifications/")) return null

        return try {
            when (method) {
                "initialize" -> successResponse(id, initialize(obj))
                "notifications/initialized" -> null
                "ping" -> successResponse(id, JsonValue.Obj(emptyMap()))
                "tools/list" -> successResponse(id, listTools())
                "tools/call" -> successResponse(id, callTool(obj))
                else -> errorResponse(id, -32601, "Method not found")
            }
        } catch (e: McpProtocolException) {
            errorResponse(id, e.code, e.message ?: "Protocol error")
        } catch (e: Exception) {
            errorResponse(id, -32603, "Internal error")
        }
    }

    private fun initialize(request: JsonValue.Obj): JsonValue {
        val params = request.entries["params"]?.asObjectOrNull()
        val requested = params?.entries?.get("protocolVersion")?.asStringOrNull()
        val protocol = if (requested == "2024-11-05" || requested == "2025-03-26") {
            requested
        } else {
            "2025-03-26"
        }
        return JsonValue.Obj(
            linkedMapOf(
                "protocolVersion" to JsonValue.Str(protocol),
                "capabilities" to JsonValue.Obj(
                    linkedMapOf(
                        "tools" to JsonValue.Obj(linkedMapOf("listChanged" to JsonValue.Bool(false)))
                    )
                ),
                "serverInfo" to JsonValue.Obj(
                    linkedMapOf(
                        "name" to JsonValue.Str(serverName),
                        "version" to JsonValue.Str(serverVersion),
                    )
                ),
                "instructions" to JsonValue.Str(
                    "Read-only access to the user's local open-pin archive. " +
                        "Use list_recordings, get_recording, search_archive, list_tasks, " +
                        "list_memories, get_day_digest and get_archive_stats."
                ),
            )
        )
    }

    private fun listTools(): JsonValue = JsonValue.Obj(
        linkedMapOf(
            "tools" to JsonValue.Arr(
                tools.map { tool ->
                    JsonValue.Obj(
                        linkedMapOf(
                            "name" to JsonValue.Str(tool.name),
                            "description" to JsonValue.Str(tool.description),
                            "inputSchema" to tool.inputSchema,
                        )
                    )
                }
            )
        )
    )

    private fun callTool(request: JsonValue.Obj): JsonValue {
        val params = request.entries["params"]?.asObjectOrNull()
            ?: throw McpProtocolException(-32602, "params must be an object")
        val name = params.entries["name"]?.asStringOrNull()
            ?: throw McpProtocolException(-32602, "tool name is required")
        val tool = toolByName[name] ?: throw McpProtocolException(-32602, "unknown tool: $name")
        val arguments = params.entries["arguments"] ?: JsonValue.Obj(emptyMap())
        validateArguments(tool, arguments)
        val text = try {
            handler.call(name, arguments)
        } catch (e: Exception) {
            return JsonValue.Obj(
                linkedMapOf(
                    "content" to JsonValue.Arr(
                        listOf(
                            JsonValue.Obj(
                                linkedMapOf(
                                    "type" to JsonValue.Str("text"),
                                    "text" to JsonValue.Str(e.message ?: "Tool failed"),
                                )
                            )
                        )
                    ),
                    "isError" to JsonValue.Bool(true),
                )
            )
        }
        return JsonValue.Obj(
            linkedMapOf(
                "content" to JsonValue.Arr(
                    listOf(
                        JsonValue.Obj(
                            linkedMapOf(
                                "type" to JsonValue.Str("text"),
                                "text" to JsonValue.Str(text),
                            )
                        )
                    )
                ),
                "isError" to JsonValue.Bool(false),
            )
        )
    }

    private fun validateArguments(tool: McpTool, arguments: JsonValue) {
        val args = when (arguments) {
            JsonValue.Null -> JsonValue.Obj(emptyMap())
            is JsonValue.Obj -> arguments
            else -> throw McpProtocolException(-32602, "arguments must be an object")
        }
        val schema = tool.inputSchema.asObjectOrNull() ?: return
        val properties = schema.entries["properties"]?.asObjectOrNull()?.entries.orEmpty()
        val required = schema.entries["required"]?.asArrayOrNull()?.items
            ?.mapNotNull { it.asStringOrNull() }
            .orEmpty()
        required.forEach { key ->
            if (args.entries[key] == null || args.entries[key] is JsonValue.Null) {
                throw McpProtocolException(-32602, "missing required argument: $key")
            }
        }
        args.entries.forEach { (key, value) ->
            val property = properties[key]?.asObjectOrNull()
                ?: throw McpProtocolException(-32602, "unknown argument: $key")
            val type = property.entries["type"]?.asStringOrNull()
            when (type) {
                "string" -> {
                    val text = value.asStringOrNull()
                        ?: throw McpProtocolException(-32602, "$key must be a string")
                    val enum = property.entries["enum"]?.asArrayOrNull()?.items
                        ?.mapNotNull { it.asStringOrNull() }
                    if (!enum.isNullOrEmpty() && text !in enum) {
                        throw McpProtocolException(-32602, "$key must be one of ${enum.joinToString()}")
                    }
                }
                "integer" -> {
                    val number = value.asLongOrNull()
                        ?: throw McpProtocolException(-32602, "$key must be an integer")
                    val min = property.entries["minimum"]?.asLongOrNull()
                    val max = property.entries["maximum"]?.asLongOrNull()
                    if (min != null && number < min) {
                        throw McpProtocolException(-32602, "$key must be >= $min")
                    }
                    if (max != null && number > max) {
                        throw McpProtocolException(-32602, "$key must be <= $max")
                    }
                }
                "boolean" -> if (value.asBoolOrNull() == null) {
                    throw McpProtocolException(-32602, "$key must be a boolean")
                }
            }
        }
    }

    private fun idOf(obj: JsonValue.Obj): JsonValue? = obj.entries["id"]

    private fun successResponse(id: JsonValue?, result: JsonValue): String = Json.write(
        JsonValue.Obj(
            linkedMapOf(
                "jsonrpc" to JsonValue.Str("2.0"),
                "id" to (id ?: JsonValue.Null),
                "result" to result,
            )
        )
    )

    private fun errorResponse(id: JsonValue?, code: Int, message: String): String = Json.write(
        JsonValue.Obj(
            linkedMapOf(
                "jsonrpc" to JsonValue.Str("2.0"),
                "id" to (id ?: JsonValue.Null),
                "error" to JsonValue.Obj(
                    linkedMapOf(
                        "code" to JsonValue.Num(code.toDouble()),
                        "message" to JsonValue.Str(message),
                    )
                ),
            )
        )
    )
}
