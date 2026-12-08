package com.openpin.protocol.gateway

import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue

/**
 * Pure helpers for the gateway: argument sanitisation, payload templating,
 * the JSONPath subset used by `result_extract`, and auth redaction.
 *
 * They are the same rules the reviewed v1 backend applies, ported to Kotlin.
 */
object GatewayHelpers {

    private val PLACEHOLDER = Regex("\\{\\{\\s*([a-z_]+)\\s*\\}\\}")

    val PLACEHOLDERS = listOf("utterance", "intent", "args_json", "session_id", "transcript")

    /**
     * String, number and boolean values only, with per-field size caps.
     * Nulls, arrays and objects are dropped; a non-finite number is dropped.
     */
    fun sanitizeArgs(
        args: Map<String, Any?>?,
        maxString: Int = GatewayLimits.ARG_STRING_CHARS,
        maxFields: Int = GatewayLimits.ARG_FIELDS,
    ): Map<String, Any> {
        if (args == null) return emptyMap()
        val out = LinkedHashMap<String, Any>()
        for ((k, v) in args) {
            if (out.size >= maxFields) break
            if (k.isEmpty()) continue
            when (v) {
                is Boolean -> out[k] = v
                is Int -> out[k] = v
                is Long -> out[k] = v
                is Double -> if (v.isFinite()) out[k] = v
                is Float -> if (v.isFinite()) out[k] = v.toDouble()
                is String -> out[k] = if (v.length > maxString) v.substring(0, maxString) else v
                else -> Unit   // null, list, map and anything else: dropped
            }
        }
        return out
    }

    /** `{"a":1}` for the sanitised arguments. */
    fun argsToJson(args: Map<String, Any>): String = Json.write(
        JsonValue.Obj(args.mapValues { (k, v) -> toJson(v) })
    )

    private fun toJson(v: Any): JsonValue = when (v) {
        is Boolean -> JsonValue.Bool(v)
        is Int -> JsonValue.Num(v.toDouble())
        is Long -> JsonValue.Num(v.toDouble())
        is Double -> JsonValue.Num(v)
        is String -> JsonValue.Str(v)
        else -> JsonValue.Null
    }

    private fun escape(s: String): String =
        Json.write(JsonValue.Str(s)).let { it.substring(1, it.length - 1) }

    /**
     * Render a webhook payload. An unknown placeholder is an error, never an
     * empty string, so a typo cannot silently send a malformed body.
     */
    fun renderPayload(
        template: String?,
        utterance: String,
        intent: String,
        args: Map<String, Any>,
        sessionId: String?,
        transcript: String,
    ): String {
        val values = mapOf(
            "utterance" to escape(utterance),
            "intent" to escape(intent),
            "args_json" to argsToJson(args),
            "session_id" to escape(sessionId ?: ""),
            "transcript" to escape(transcript),
        )
        if (template.isNullOrEmpty()) {
            return Json.write(
                JsonValue.Obj(
                    linkedMapOf(
                        "text" to JsonValue.Str(utterance),
                        "intent" to JsonValue.Str(intent),
                        "args" to JsonValue.Obj(args.mapValues { toJson(it.value) }),
                        "session_id" to JsonValue.Str(sessionId ?: ""),
                        "transcript" to JsonValue.Str(transcript),
                    )
                )
            )
        }
        return PLACEHOLDER.replace(template) { m ->
            val key = m.groupValues[1]
            values[key] ?: throw GatewayException("BAD_TEMPLATE", "unknown template placeholder: {{$key}}")
        }
    }

    /** The JSONPath subset the endpoint configuration may use. */
    fun jsonPathGet(data: JsonValue, path: String): JsonValue {
        if (path.isEmpty() || path == "$") return data
        if (!path.startsWith("$")) throw GatewayException("BAD_PATH", "path must start with $")
        var cur = data
        var pos = 1
        while (pos < path.length) {
            when (path[pos]) {
                '.' -> {
                    val m = Regex("\\.([A-Za-z_][A-Za-z0-9_]*)").find(path.substring(pos))
                        ?: throw GatewayException("BAD_PATH", "bad path at $pos")
                    cur = cur.asObjectOrNull()?.entries?.get(m.groupValues[1])
                        ?: throw GatewayException("BAD_PATH", "missing key ${m.groupValues[1]}")
                    pos += m.value.length
                }
                '[' -> {
                    val end = path.indexOf(']', pos)
                    if (end < 0) throw GatewayException("BAD_PATH", "unclosed [")
                    val inner = path.substring(pos + 1, end).trim()
                    cur = if (inner.all { it.isDigit() }) {
                        val arr = cur.asArrayOrNull()
                            ?: throw GatewayException("BAD_PATH", "not an array at $pos")
                        arr.items.getOrNull(inner.toInt())
                            ?: throw GatewayException("BAD_PATH", "index $inner out of range")
                    } else {
                        val key = inner.trim('\'', '"')
                        cur.asObjectOrNull()?.entries?.get(key)
                            ?: throw GatewayException("BAD_PATH", "missing key $key")
                    }
                    pos = end + 1
                }
                else -> throw GatewayException("BAD_PATH", "bad path at $pos")
            }
        }
        return cur
    }

    /** Mask the auth values before anything is written to the audit log. */
    fun redactHeaders(headers: Map<String, String>, auth: AuthConfig?): Map<String, String> {
        val sensitive = HashSet<String>()
        sensitive.add("authorization")
        if (auth?.type == AuthType.HEADER) {
            auth.headerName?.lowercase()?.let { sensitive.add(it) }
        }
        return headers.mapValues { (k, v) ->
            if (k.lowercase() in sensitive) "****" else v
        }
    }

    /** True when the JSON text is an object, i.e. a well-formed envelope. */
    fun isJsonObject(text: String): Boolean = try {
        Json.parse(text).asObjectOrNull() != null
    } catch (e: Exception) {
        false
    }
}

class GatewayException(val code: String, message: String) : Exception(message)
