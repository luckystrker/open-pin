package com.openpin.mcp

import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue

/** Read-only tool registry for the local archive. */
object McpTools {

    private fun str(value: String) = JsonValue.Str(value)
    private fun num(value: Int) = JsonValue.Num(value.toDouble())
    private fun obj(vararg pairs: Pair<String, JsonValue>) = JsonValue.Obj(linkedMapOf(*pairs))
    private fun arr(values: List<JsonValue>) = JsonValue.Arr(values)

    private fun stringProperty(description: String) = obj(
        "type" to str("string"),
        "description" to str(description),
    )

    private fun intProperty(description: String, min: Int, max: Int) = obj(
        "type" to str("integer"),
        "description" to str(description),
        "minimum" to num(min),
        "maximum" to num(max),
    )

    private fun boolProperty(description: String) = obj(
        "type" to str("boolean"),
        "description" to str(description),
    )

    private fun enumProperty(description: String, values: List<String>) = obj(
        "type" to str("string"),
        "description" to str(description),
        "enum" to arr(values.map { str(it) }),
    )

    private fun schema(
        properties: Map<String, JsonValue> = emptyMap(),
        required: List<String> = emptyList(),
    ) = obj(
        "type" to str("object"),
        "properties" to JsonValue.Obj(linkedMapOf(*properties.toList().toTypedArray())),
        "required" to arr(required.map { str(it) }),
        "additionalProperties" to JsonValue.Bool(false),
    )

    val all: List<McpTool> = listOf(
        McpTool(
            name = "list_recordings",
            description = "List local recordings, newest first. Returns id, title, start time, duration, status and a short summary.",
            inputSchema = schema(
                properties = mapOf(
                    "limit" to intProperty("Maximum number of recordings (1-100).", 1, 100),
                    "from" to stringProperty("Include recordings on or after this local date, YYYY-MM-DD."),
                    "to" to stringProperty("Include recordings before this local date, YYYY-MM-DD."),
                ),
            ),
        ),
        McpTool(
            name = "get_recording",
            description = "Read one recording: summary, decisions, tasks, memories and (optionally) the full transcript.",
            inputSchema = schema(
                properties = mapOf(
                    "id" to stringProperty("Recording id from list_recordings."),
                    "includeTranscript" to boolProperty("Include the transcript text. Default true."),
                ),
                required = listOf("id"),
            ),
        ),
        McpTool(
            name = "search_archive",
            description = "Full-text search over transcripts, cards, tasks and memories. Returns ranked hits with recording ids. Ranking scans at most the first 1,000 FTS matches on very large archives.",
            inputSchema = schema(
                properties = mapOf(
                    "query" to stringProperty("Words to search for."),
                    "limit" to intProperty("Maximum hits (1-50).", 1, 50),
                ),
                required = listOf("query"),
            ),
        ),
        McpTool(
            name = "list_tasks",
            description = "List extracted tasks. Status can be open, done or all.",
            inputSchema = schema(
                properties = mapOf(
                    "status" to enumProperty("Task status filter.", listOf("open", "done", "all")),
                ),
            ),
        ),
        McpTool(
            name = "list_memories",
            description = "List saved and suggested facts, promises and decisions. Optional text filter.",
            inputSchema = schema(
                properties = mapOf(
                    "status" to enumProperty(
                        "Memory status filter.",
                        listOf("suggested", "saved", "archived", "all"),
                    ),
                    "query" to stringProperty("Optional text filter."),
                ),
            ),
        ),
        McpTool(
            name = "get_day_digest",
            description = "Read the saved day recap for a local date, YYYY-MM-DD.",
            inputSchema = schema(
                properties = mapOf(
                    "date" to stringProperty("Local date, YYYY-MM-DD."),
                ),
                required = listOf("date"),
            ),
        ),
        McpTool(
            name = "get_archive_stats",
            description = "Small counts and the last recording time for the local archive.",
            inputSchema = schema(),
        ),
    )
}

/** Implemented on Android by the hub; the MCP module stays platform-free. */
fun interface McpDataSource {
    /** @return a JSON string that becomes the text content of the tool result. */
    fun call(name: String, arguments: JsonValue?): String
}

object McpJson {
    fun obj(vararg pairs: Pair<String, JsonValue>): JsonValue =
        JsonValue.Obj(linkedMapOf(*pairs))

    fun str(value: String?): JsonValue = JsonValue.Str(value.orEmpty())
    fun strOrNull(value: String?): JsonValue = value?.let { JsonValue.Str(it) } ?: JsonValue.Null
    fun num(value: Long): JsonValue = JsonValue.Num(value.toDouble())
    fun bool(value: Boolean): JsonValue = JsonValue.Bool(value)
    fun arr(values: List<JsonValue>): JsonValue = JsonValue.Arr(values)
    fun write(value: JsonValue): String = Json.write(value)
}
