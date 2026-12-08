package com.openpin.protocol.gateway

import com.openpin.protocol.Json
import com.openpin.protocol.JsonException
import com.openpin.protocol.JsonValue

enum class RouteKind { NOTE, QUESTION, COMMAND }

/**
 * One routing decision for a finished command-mode transcript.
 *
 * [endpointId] is always one of the ids that were offered to the model, or
 * null. The router cannot invent a URL: an unknown id is downgraded to a note,
 * and the gateway would reject it anyway.
 */
data class RouteDecision(
    val kind: RouteKind,
    val endpointId: String? = null,
    val utterance: String = "",
    val args: Map<String, Any?> = emptyMap(),
    val raw: String? = null,
)

/**
 * Maps a spoken command to a note, an archive question or one of the user's
 * configured endpoints.
 *
 * The model only ever sees the endpoint ids, names and types; the URL, auth
 * and headers stay on the device. Its answer must be strict JSON. Anything
 * that does not parse is treated as a note, so a provider failure can never
 * dispatch a command by accident.
 */
class TranscriptRouter(
    private val chat: suspend (system: String, user: String) -> String,
) {

    suspend fun route(transcript: String, endpoints: List<Endpoint>): RouteDecision {
        val clean = transcript.trim().take(GatewayLimits.TRANSCRIPT_CHARS)
        if (clean.isEmpty()) return RouteDecision(RouteKind.NOTE, raw = null)
        val enabled = endpoints.filter { it.enabled }
        if (enabled.isEmpty()) return RouteDecision(RouteKind.NOTE, raw = null)

        val catalogue = Json.write(
            JsonValue.Arr(
                enabled.map { e ->
                    JsonValue.Obj(
                        linkedMapOf(
                            "id" to JsonValue.Str(e.id),
                            "name" to JsonValue.Str(e.name.ifBlank { e.id }),
                            "type" to JsonValue.Str(e.type.name.lowercase()),
                        )
                    )
                }
            )
        )
        val answer = chat(systemPrompt(catalogue), clean)
        return parse(answer, clean, enabled)
    }

    private fun systemPrompt(catalogue: String): String = """
        Ты — маршрутизатор голосовых команд открытого ассистента open-pin.
        Тебе дают распознанную речь и список разрешённых endpoint'ов.
        Реши, что это:
          - "command": просьба выполнить действие на одном из endpoint'ов;
          - "question": вопрос к личному архиву записей;
          - "note": заметка или всё остальное.
        Нельзя придумывать endpoint'ы и URL. Используй только id из списка.
        Для command выбери ровно один endpoint_id и сформулируй короткую
        utterance — саму команду без слов «включи/выполни» там, где это уместно.
        Аргументы можно вернуть объектом args (только строки, числа, булевы).
        Ответь ТОЛЬКО строгим JSON без markdown:
        {"kind":"command|question|note","endpoint_id":"...|null",
         "utterance":"...","args":{}}
        Список endpoint'ов: $catalogue
    """.trimIndent()

    private fun parse(answer: String, transcript: String, enabled: List<Endpoint>): RouteDecision {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        if (start < 0 || end <= start) {
            return RouteDecision(RouteKind.NOTE, raw = answer)
        }
        val obj = try {
            Json.parse(answer.substring(start, end + 1)).asObjectOrNull()
        } catch (e: JsonException) {
            null
        } ?: return RouteDecision(RouteKind.NOTE, raw = answer)

        val kind = when (obj.entries["kind"]?.asStringOrNull()?.lowercase()) {
            "command" -> RouteKind.COMMAND
            "question" -> RouteKind.QUESTION
            else -> RouteKind.NOTE
        }
        if (kind != RouteKind.COMMAND) {
            return RouteDecision(kind, utterance = transcript, raw = answer)
        }
        val id = obj.entries["endpoint_id"]?.asStringOrNull()
        val endpoint = enabled.firstOrNull { it.id == id }
            ?: return RouteDecision(RouteKind.NOTE, utterance = transcript, raw = answer)
        val utterance = obj.entries["utterance"]?.asStringOrNull()
            ?.trim()
            ?.take(GatewayLimits.UTTERANCE_CHARS)
            ?.takeIf { it.isNotEmpty() }
            ?: transcript
        return RouteDecision(
            kind = RouteKind.COMMAND,
            endpointId = endpoint.id,
            utterance = utterance,
            args = readArgs(obj.entries["args"]),
            raw = answer,
        )
    }

    private fun readArgs(value: JsonValue?): Map<String, Any?> {
        val obj = value?.asObjectOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Any?>()
        for ((key, item) in obj.entries) {
            if (out.size >= GatewayLimits.ARG_FIELDS) break
            when (item) {
                is JsonValue.Str -> out[key] = item.value.take(GatewayLimits.ARG_STRING_CHARS)
                is JsonValue.Bool -> out[key] = item.value
                is JsonValue.Num -> {
                    val long = item.asLongOrNull()
                    out[key] = long ?: item.value
                }
                is JsonValue.Null -> out[key] = null
                else -> Unit
            }
        }
        return out
    }
}
