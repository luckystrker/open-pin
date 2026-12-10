package com.openpin.protocol.smart

import com.openpin.protocol.Json
import com.openpin.protocol.JsonException
import com.openpin.protocol.JsonValue
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class SmartParseException(message: String) : Exception(message)

data class TaskDraft(
    val text: String,
    val owner: String? = null,
    val dueText: String? = null,
    val dueAtMs: Long? = null,
)

data class MemoryDraft(
    val text: String,
    val kind: String,
    val remindAtMs: Long? = null,
)

data class MeetingAnalysis(
    val title: String,
    val tldr: String,
    val keyPoints: List<String>,
    val decisions: List<String>,
    val openQuestions: List<String>,
    val topics: List<String>,
    val tasks: List<TaskDraft>,
    val memories: List<MemoryDraft>,
)

data class DailyDigestDraft(
    val headline: String,
    val summary: String,
    val highlights: List<String>,
    val openTasks: List<String>,
)

/**
 * Tolerant reader for the model's JSON. Providers occasionally wrap the object
 * in a markdown fence or add an `analysis` key; both are accepted. Bad JSON is
 * rejected instead of being half-saved.
 */
object MeetingAnalysisParser {

    private val allowedKinds = setOf("fact", "promise", "decision", "idea", "contact", "date")

    fun parse(raw: String): MeetingAnalysis {
        val root = rootObject(raw)
        val source = root.entries["analysis"]?.asObjectOrNull() ?: root
        val tldr = string(source, "tldr", "summary", "abstract").take(800)
        val keyPoints = stringList(source, "keyPoints", "key_points", "points")
        val decisions = stringList(source, "decisions", "agreements")
        val openQuestions = stringList(source, "openQuestions", "open_questions", "questions")
        val topics = stringList(source, "topics", "tags")
        val tasks = objectList(source, "tasks").mapNotNull(::task)
        val memories = objectList(source, "memories", "memory").mapNotNull(::memory)

        if (tldr.isBlank() && keyPoints.isEmpty() && decisions.isEmpty() &&
            tasks.isEmpty() && memories.isEmpty() && openQuestions.isEmpty()
        ) {
            throw SmartParseException("analysis has no usable content")
        }
        return MeetingAnalysis(
            title = string(source, "title", "name").take(120),
            tldr = tldr,
            keyPoints = keyPoints,
            decisions = decisions,
            openQuestions = openQuestions,
            topics = topics,
            tasks = tasks,
            memories = memories,
        )
    }

    private fun rootObject(raw: String): JsonValue.Obj {
        val text = stripFence(raw)
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw SmartParseException("no JSON object")
        return try {
            Json.parse(text.substring(start, end + 1)).asObjectOrNull()
                ?: throw SmartParseException("root is not an object")
        } catch (e: JsonException) {
            throw SmartParseException("invalid JSON: ${e.message}")
        }
    }

    private fun stripFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstLine = trimmed.indexOf('\n')
        val lastFence = trimmed.lastIndexOf("```")
        if (firstLine < 0 || lastFence <= firstLine) return trimmed
        return trimmed.substring(firstLine + 1, lastFence).trim()
    }

    private fun string(obj: JsonValue.Obj, vararg keys: String): String =
        keys.firstNotNullOfOrNull { key ->
            obj.entries[key]?.asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        }.orEmpty()

    private fun stringList(obj: JsonValue.Obj, vararg keys: String): List<String> {
        val value = keys.firstNotNullOfOrNull { obj.entries[it] } ?: return emptyList()
        val items = when (value) {
            is JsonValue.Arr -> value.items
            is JsonValue.Str -> listOf(value)
            else -> return emptyList()
        }
        return items.mapNotNull { item ->
            val text = when (item) {
                is JsonValue.Str -> item.value
                is JsonValue.Obj -> item.entries["text"]?.asStringOrNull()
                else -> null
            }?.trim()?.takeIf { it.isNotEmpty() }?.take(400)
            text
        }.distinct().take(16)
    }

    private fun objectList(obj: JsonValue.Obj, vararg keys: String): List<JsonValue.Obj> {
        val value = keys.firstNotNullOfOrNull { obj.entries[it] } ?: return emptyList()
        val items = when (value) {
            is JsonValue.Arr -> value.items
            is JsonValue.Obj -> listOf(value)
            else -> return emptyList()
        }
        return items.mapNotNull { item ->
            when (item) {
                is JsonValue.Obj -> item
                is JsonValue.Str -> JsonValue.Obj(
                    linkedMapOf("text" to JsonValue.Str(item.value))
                )
                else -> null
            }
        }.take(20)
    }

    private fun task(obj: JsonValue.Obj): TaskDraft? {
        val text = string(obj, "text", "title", "task").ifBlank { return null }.take(500)
        val dueText = string(obj, "dueText", "due_text", "due", "deadline")
            .takeIf { it.isNotBlank() }?.take(80)
        val due = epochAtStart(obj, "dueDate", "due_date", "dueAt", "due_at")
        val numeric = obj.entries["dueAtMs"]?.asLongOrNull()
        return TaskDraft(
            text = text,
            owner = string(obj, "owner", "assignee").takeIf { it.isNotBlank() }?.take(80),
            dueText = dueText,
            dueAtMs = numeric ?: due,
        )
    }

    private fun memory(obj: JsonValue.Obj): MemoryDraft? {
        val text = string(obj, "text", "memory", "fact").ifBlank { return null }.take(500)
        val kindRaw = string(obj, "kind", "type").lowercase()
        val kind = if (kindRaw in allowedKinds) kindRaw else "fact"
        val remind = epochAtStart(obj, "remindAt", "remind_at", "remindDate")
        val numeric = obj.entries["remindAtMs"]?.asLongOrNull()
        return MemoryDraft(text = text, kind = kind, remindAtMs = numeric ?: remind)
    }

    /** Parses an ISO local date at 10:00 local time so reminders are visible. */
    private fun epochAtStart(obj: JsonValue.Obj, vararg keys: String): Long? {
        val raw = keys.firstNotNullOfOrNull { key ->
            obj.entries[key]?.asStringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        } ?: return null
        return try {
            LocalDate.parse(raw.take(10))
                .atTime(LocalTime.of(10, 0))
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        } catch (e: Exception) {
            null
        }
    }
}

object DailyDigestParser {
    fun parse(raw: String): DailyDigestDraft {
        val text = raw.trim()
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw SmartParseException("no JSON object")
        val root = try {
            Json.parse(text.substring(start, end + 1)).asObjectOrNull()
                ?: throw SmartParseException("root is not an object")
        } catch (e: JsonException) {
            throw SmartParseException("invalid JSON: ${e.message}")
        }
        val source = root.entries["digest"]?.asObjectOrNull() ?: root
        fun strings(vararg keys: String): List<String> {
            val value = keys.firstNotNullOfOrNull { source.entries[it] } ?: return emptyList()
            val items = (value as? JsonValue.Arr)?.items ?: return emptyList()
            return items.mapNotNull { (it as? JsonValue.Str)?.value?.trim() }
                .filter { it.isNotEmpty() }
                .take(12)
        }
        val summary = source.entries["summary"]?.asStringOrNull()?.trim().orEmpty()
        if (summary.isBlank()) throw SmartParseException("digest has no summary")
        return DailyDigestDraft(
            headline = source.entries["headline"]?.asStringOrNull()?.trim().orEmpty().take(120),
            summary = summary.take(800),
            highlights = strings("highlights", "keyPoints", "key_points"),
            openTasks = strings("openTasks", "open_tasks", "tasks"),
        )
    }
}
