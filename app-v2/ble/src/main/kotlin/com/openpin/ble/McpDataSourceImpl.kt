package com.openpin.ble

import com.openpin.archive.ArchiveRepository
import com.openpin.archive.MemoryEntity
import com.openpin.archive.SessionEntity
import com.openpin.mcp.McpDataSource
import com.openpin.mcp.McpJson
import com.openpin.protocol.Json
import com.openpin.protocol.JsonValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Read-only projection of the local archive for MCP. No cloud calls, no audio
 * bytes, no writes. Unconfirmed suggested memories are not exposed by default.
 */
class McpDataSourceImpl(
    private val archive: ArchiveRepository,
) : McpDataSource {

    override fun call(name: String, arguments: JsonValue?): String {
        val args = arguments?.asObjectOrNull()
        return when (name) {
            "list_recordings" -> listRecordings(args)
            "get_recording" -> getRecording(args)
            "search_archive" -> searchArchive(args)
            "list_tasks" -> listTasks(args)
            "list_memories" -> listMemories(args)
            "get_day_digest" -> getDayDigest(args)
            "get_archive_stats" -> stats()
            else -> throw IllegalArgumentException("unknown tool: $name")
        }
    }

    private fun listRecordings(args: JsonValue.Obj?): String {
        val limit = intArg(args, "limit", 50, 1, 100)
        val from = dateStart(args?.string("from"))
        val to = dateEnd(args?.string("to"))
        val sessions = if (from != null || to != null) {
            archive.sessionsBetween(from ?: 0L, to ?: Long.MAX_VALUE, limit)
        } else {
            archive.recentSessions(limit)
        }
        val selected = sessions
            .asSequence()
            .filter { from == null || it.startedAtMs >= from }
            .filter { to == null || it.startedAtMs < to }
            .take(limit)
            .toList()
        val ids = selected.map { it.id }
        val cards = archive.cardsForSessions(ids)
        val counts = archive.taskCountsForSessions(ids)
        val recordings = selected.map { session ->
            recordingSummary(session, cards[session.id], counts[session.id])
        }
        return McpJson.write(McpJson.obj("recordings" to McpJson.arr(recordings)))
    }

    private fun recordingSummary(
        session: SessionEntity,
        card: com.openpin.archive.MeetingCardEntity?,
        count: com.openpin.archive.TaskCount?,
    ): JsonValue {
        val open = count?.openCount ?: 0
        val total = count?.total ?: 0
        return McpJson.obj(
            "id" to McpJson.str(session.id),
            "title" to McpJson.str(card?.title ?: "Recording"),
            "startedAt" to McpJson.str(Instant.ofEpochMilli(session.startedAtMs).toString()),
            "startedAtMs" to McpJson.num(session.startedAtMs),
            "durationMs" to McpJson.num(session.durationMs),
            "status" to McpJson.str(
                when {
                    session.transcript.isNullOrBlank() && session.audioPath != null -> "audio_only"
                    card == null -> "unprocessed"
                    else -> "ready"
                }
            ),
            "summary" to McpJson.str(card?.tldr ?: session.transcript?.take(240).orEmpty()),
            "taskCount" to McpJson.num(total.toLong()),
            "openTaskCount" to McpJson.num(open.toLong()),
        )
    }

    private fun getRecording(args: JsonValue.Obj?): String {
        val id = stringArg(args, "id")
        val includeTranscript = boolArg(args, "includeTranscript", true)
        val session = archive.session(id) ?: throw IllegalArgumentException("recording not found")
        val card = archive.card(id)
        val tasks = archive.tasks(id).map { taskJson(it) }
        val memories = archive.memories(id)
            .filter { it.status == "SAVED" }
            .map { memoryJson(it) }
        val transcript = if (includeTranscript) {
            session.transcript.orEmpty().take(MAX_TRANSCRIPT_CHARS)
        } else {
            ""
        }
        val result = McpJson.obj(
            "id" to McpJson.str(session.id),
            "title" to McpJson.str(card?.title ?: "Recording"),
            "startedAt" to McpJson.str(Instant.ofEpochMilli(session.startedAtMs).toString()),
            "durationMs" to McpJson.num(session.durationMs),
            "source" to McpJson.str(if (session.storedOffline) "offline" else "pin"),
            "summary" to McpJson.str(card?.tldr.orEmpty()),
            "keyPoints" to jsonArray(card?.keyPointsJson),
            "decisions" to jsonArray(card?.decisionsJson),
            "openQuestions" to jsonArray(card?.questionsJson),
            "topics" to jsonArray(card?.topicsJson),
            "tasks" to McpJson.arr(tasks),
            "memories" to McpJson.arr(memories),
            "transcript" to McpJson.str(transcript),
            "truncated" to McpJson.bool(
                includeTranscript && (session.transcript?.length ?: 0) > MAX_TRANSCRIPT_CHARS
            ),
        )
        return McpJson.write(result)
    }

    private fun searchArchive(args: JsonValue.Obj?): String {
        val query = stringArg(args, "query")
        val limit = intArg(args, "limit", 20, 1, 50)
        val results = archive.search(query, limit)
        val hits = results.map {
            McpJson.obj(
                "kind" to McpJson.str(it.kind),
                "sessionId" to McpJson.strOrNull(it.sessionId),
                "text" to McpJson.str(it.text.take(2_000)),
                "rank" to JsonValue.Num(it.rank),
            )
        }
        val citations = results.mapNotNull { it.sessionId }.distinct()
        return McpJson.write(
            McpJson.obj(
                "query" to McpJson.str(query),
                "hits" to McpJson.arr(hits),
                "citations" to McpJson.arr(citations.map { McpJson.str(it) }),
            )
        )
    }

    private fun listTasks(args: JsonValue.Obj?): String {
        val status = args?.string("status")?.lowercase() ?: "open"
        val tasks = when (status) {
            "done" -> archive.tasksByStatus("DONE")
            "all" -> archive.recentTasks()
            else -> archive.tasksByStatus("OPEN")
        }.map { taskJson(it) }
        return McpJson.write(McpJson.obj("tasks" to McpJson.arr(tasks)))
    }

    private fun listMemories(args: JsonValue.Obj?): String {
        val status = args?.string("status")?.lowercase() ?: "saved"
        val query = args?.string("query")?.trim().orEmpty()
        val memories = when (status) {
            "suggested" -> archive.memoriesByStatus("SUGGESTED")
            "archived" -> archive.memoriesByStatus("ARCHIVED")
            "all" -> archive.recentMemories()
            else -> archive.memoriesByStatus("SAVED")
        }.filter {
            query.isBlank() || it.text.contains(query, ignoreCase = true)
        }.map { memoryJson(it) }
        return McpJson.write(McpJson.obj("memories" to McpJson.arr(memories)))
    }

    private fun getDayDigest(args: JsonValue.Obj?): String {
        val date = args?.string("date")?.take(10)
            ?: throw IllegalArgumentException("date is required (YYYY-MM-DD)")
        val digest = archive.digest(date)
            ?: return McpJson.write(
                McpJson.obj(
                    "dayKey" to McpJson.str(date),
                    "headline" to McpJson.str(""),
                    "summary" to McpJson.str(""),
                    "highlights" to JsonValue.Arr(emptyList()),
                    "openTasks" to JsonValue.Arr(emptyList()),
                    "found" to McpJson.bool(false),
                )
            )
        return McpJson.write(
            McpJson.obj(
                "dayKey" to McpJson.str(date),
                "headline" to McpJson.str(digest.headline),
                "summary" to McpJson.str(digest.summary),
                "highlights" to jsonArray(digest.highlightsJson),
                "openTasks" to jsonArray(digest.openTasksJson),
                "createdAt" to McpJson.str(
                    Instant.ofEpochMilli(digest.createdAtMs).toString()
                ),
                "found" to McpJson.bool(true),
            )
        )
    }

    private fun stats(): String {
        val sessions = archive.recentSessions(1000)
        val last = sessions.firstOrNull()?.startedAtMs
        return McpJson.write(
            McpJson.obj(
                "recordings" to McpJson.num(sessions.size.toLong()),
                "tasksOpen" to McpJson.num(archive.tasksByStatus("OPEN", 1000).size.toLong()),
                "memoriesSaved" to McpJson.num(archive.memoriesByStatus("SAVED", 1000).size.toLong()),
                "lastRecordingAt" to (
                    last?.let { McpJson.str(Instant.ofEpochMilli(it).toString()) }
                        ?: JsonValue.Null
                    ),
            )
        )
    }

    private fun taskJson(task: com.openpin.archive.TaskEntity): JsonValue = McpJson.obj(
        "id" to McpJson.str(task.id),
        "text" to McpJson.str(task.text),
        "owner" to McpJson.strOrNull(task.owner),
        "status" to McpJson.str(task.status),
        "dueAt" to (
            task.dueAtMs?.let { McpJson.str(Instant.ofEpochMilli(it).toString()) }
                ?: JsonValue.Null
            ),
        "dueText" to McpJson.strOrNull(task.dueText),
        "sessionId" to McpJson.strOrNull(task.sessionId),
    )

    private fun memoryJson(memory: MemoryEntity): JsonValue = McpJson.obj(
        "id" to McpJson.str(memory.id),
        "text" to McpJson.str(memory.text),
        "kind" to McpJson.str(memory.kind),
        "status" to McpJson.str(memory.status),
        "remindAt" to (
            memory.remindAtMs?.let { McpJson.str(Instant.ofEpochMilli(it).toString()) }
                ?: JsonValue.Null
            ),
        "sessionId" to McpJson.strOrNull(memory.sourceSessionId),
    )

    private fun jsonArray(raw: String?): JsonValue = try {
        if (raw.isNullOrBlank()) JsonValue.Arr(emptyList())
        else Json.parse(raw).let { it as? JsonValue.Arr ?: JsonValue.Arr(emptyList()) }
    } catch (e: Exception) {
        JsonValue.Arr(emptyList())
    }

    private fun stringArg(args: JsonValue.Obj?, key: String): String =
        args?.string(key)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("$key is required")

    private fun intArg(
        args: JsonValue.Obj?,
        key: String,
        default: Int,
        min: Int,
        max: Int,
    ): Int = (args?.entries?.get(key)?.asLongOrNull()?.toInt() ?: default).coerceIn(min, max)

    private fun boolArg(args: JsonValue.Obj?, key: String, default: Boolean): Boolean =
        args?.entries?.get(key)?.asBoolOrNull() ?: default

    private fun dateStart(raw: String?): Long? = raw?.take(10)?.let {
        runCatching {
            LocalDate.parse(it)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    /** Exclusive upper bound: the start of the requested date. */
    private fun dateEnd(raw: String?): Long? = raw?.take(10)?.let {
        runCatching {
            LocalDate.parse(it)
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    private fun JsonValue.Obj.string(key: String): String? =
        entries[key]?.asStringOrNull()?.trim()

    private companion object {
        const val MAX_TRANSCRIPT_CHARS = 100_000
    }
}
