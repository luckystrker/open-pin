package com.openpin.protocol.gateway

import com.openpin.protocol.Json
import com.openpin.protocol.JsonException
import com.openpin.protocol.JsonValue

/**
 * The on-disk representation of the endpoint allowlist.
 *
 * Only secret *references* are stored here. The secret values themselves live
 * in Keystore-backed storage and are resolved at dispatch time, so exporting
 * this JSON never leaks a token.
 *
 * The decoder is deliberately forgiving about fields added in a newer build
 * (they are ignored) but strict about the ones the safety rules depend on: a
 * malformed policy or auth type makes the whole list unreadable rather than
 * silently falling back to a different confirmation rule.
 */
object EndpointJson {

    fun encode(endpoints: List<Endpoint>): String =
        Json.write(JsonValue.Arr(endpoints.map { encodeOne(it) }))

    private fun encodeOne(e: Endpoint): JsonValue {
        val m = LinkedHashMap<String, JsonValue>()
        m["id"] = JsonValue.Str(e.id)
        m["name"] = JsonValue.Str(e.name)
        m["type"] = JsonValue.Str(e.type.name.lowercase())
        m["enabled"] = JsonValue.Bool(e.enabled)
        e.confirmation?.let { m["confirmation"] = JsonValue.Str(it.name.lowercase()) }
        m["method"] = JsonValue.Str(e.method.uppercase())
        m["url"] = JsonValue.Str(e.url)
        m["base_url"] = JsonValue.Str(e.baseUrl)
        m["model"] = JsonValue.Str(e.model)
        m["timeout_ms"] = JsonValue.Num(e.timeoutMs.toDouble())
        m["tts_result"] = JsonValue.Bool(e.ttsResult)
        if (e.headers.isNotEmpty()) {
            m["headers"] = JsonValue.Obj(
                e.headers.entries.associate { it.key to JsonValue.Str(it.value) }
            )
        }
        e.auth?.let { auth ->
            val a = LinkedHashMap<String, JsonValue>()
            a["type"] = JsonValue.Str(auth.type.name.lowercase())
            auth.tokenRef?.let { a["token_ref"] = JsonValue.Str(it) }
            auth.headerName?.let { a["header_name"] = JsonValue.Str(it) }
            auth.user?.let { a["user"] = JsonValue.Str(it) }
            auth.passwordRef?.let { a["password_ref"] = JsonValue.Str(it) }
            m["auth"] = JsonValue.Obj(a)
        }
        e.payloadTemplate?.let { m["payload_template"] = JsonValue.Str(it) }
        e.resultExtract?.let { m["result_extract"] = JsonValue.Str(it) }
        e.systemPrompt?.let { m["system_prompt"] = JsonValue.Str(it) }
        e.apiKeyRef?.let { m["api_key_ref"] = JsonValue.Str(it) }
        return JsonValue.Obj(m)
    }

    /** @throws IllegalArgumentException when the JSON is not a readable endpoint list. */
    fun decode(text: String): List<Endpoint> {
        if (text.isBlank()) return emptyList()
        val root = try {
            Json.parse(text)
        } catch (e: JsonException) {
            throw IllegalArgumentException("endpoint list is not valid JSON", e)
        }
        val array = root.asArrayOrNull()
            ?: throw IllegalArgumentException("endpoint list must be a JSON array")
        return array.items.mapIndexed { index, value -> decodeOne(value, index) }
    }

    private fun decodeOne(value: JsonValue, index: Int): Endpoint {
        val o = value.asObjectOrNull()
            ?: throw IllegalArgumentException("endpoint $index is not an object")
        val id = o.entries["id"].text()
            ?: throw IllegalArgumentException("endpoint $index has no id")
        if (id.isBlank()) throw IllegalArgumentException("endpoint $index has an empty id")
        val type = when (o.entries["type"].text()?.lowercase()) {
            "webhook" -> EndpointType.WEBHOOK
            "openai_compatible", "openai-compatible", "agent" -> EndpointType.OPENAI_COMPATIBLE
            else -> throw IllegalArgumentException("endpoint $index has an unknown type")
        }
        val confirmation = when (o.entries["confirmation"].text()?.lowercase()) {
            null -> null
            "none" -> ConfirmationPolicy.NONE
            "app" -> ConfirmationPolicy.APP
            "voice" -> ConfirmationPolicy.VOICE
            else -> throw IllegalArgumentException("endpoint $index has an unknown policy")
        }
        val headers = o.entries["headers"]?.asObjectOrNull()?.entries
            ?.mapNotNull { (k, v) -> v.asStringOrNull()?.let { k to it } }
            ?.toMap()
            .orEmpty()
        val authObj = o.entries["auth"]?.asObjectOrNull()
        val auth = authObj?.let { a ->
            val authType = when (a.entries["type"].text()?.lowercase()) {
                null, "none" -> AuthType.NONE
                "bearer" -> AuthType.BEARER
                "header" -> AuthType.HEADER
                "basic" -> AuthType.BASIC
                else -> throw IllegalArgumentException("endpoint $index has an unknown auth type")
            }
            AuthConfig(
                type = authType,
                tokenRef = a.entries["token_ref"].text(),
                headerName = a.entries["header_name"].text(),
                user = a.entries["user"].text(),
                passwordRef = a.entries["password_ref"].text(),
            )
        }
        return Endpoint(
            id = id,
            name = o.entries["name"].text().orEmpty(),
            type = type,
            enabled = o.entries["enabled"]?.asBoolOrNull() ?: true,
            confirmation = confirmation,
            method = (o.entries["method"].text() ?: "POST").uppercase(),
            url = o.entries["url"].text().orEmpty(),
            headers = headers,
            auth = auth,
            payloadTemplate = o.entries["payload_template"].text(),
            resultExtract = o.entries["result_extract"].text(),
            baseUrl = o.entries["base_url"].text().orEmpty(),
            model = o.entries["model"].text() ?: "gpt-4o-mini",
            systemPrompt = o.entries["system_prompt"].text(),
            apiKeyRef = o.entries["api_key_ref"].text(),
            timeoutMs = (o.entries["timeout_ms"]?.asLongOrNull() ?: 8000L)
                .toInt().coerceIn(1_000, 120_000),
            ttsResult = o.entries["tts_result"]?.asBoolOrNull() ?: true,
        )
    }

    private fun JsonValue?.text(): String? = this?.asStringOrNull()
}
