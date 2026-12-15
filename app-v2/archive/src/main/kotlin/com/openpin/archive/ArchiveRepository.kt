package com.openpin.archive

import com.openpin.protocol.archive.ArchiveHit
import com.openpin.protocol.archive.ArchiveQuery
import com.openpin.protocol.archive.ArchiveSql
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

/** One session with everything the detail screen shows. */
data class SessionDetail(
    val session: SessionEntity,
    val segments: List<TranscriptSegmentEntity>,
    val summaries: List<SummaryEntity>,
    val notes: List<NoteEntity>,
    val commands: List<CommandEntity>,
    val card: MeetingCardEntity?,
    val tasks: List<TaskEntity>,
    val memories: List<MemoryEntity>,
)

data class CommandDetail(
    val command: CommandEntity,
    val audit: List<AuditEntryEntity>,
)

/**
 * Read/write operations the screens need, kept in one place so the fragments
 * do not assemble five DAO calls themselves.
 *
 * Every method is blocking: callers run it on an IO dispatcher. Deletion is a
 * single transaction and also clears the full-text rows, notes, commands and
 * their audit entries, so "delete this recording" really removes the
 * conversation text instead of leaving it in the command log.
 */
class ArchiveRepository(private val db: OpenPinDatabase) {

    private val index = ArchiveIndex(db)

    fun recordings(query: String, limit: Int): kotlinx.coroutines.flow.Flow<List<RecordingPreview>> {
        val search = query.isNotBlank()
        val args: Array<Any> = if (search) {
            val match = ArchiveQuery.matchExpression(query)
                ?: return kotlinx.coroutines.flow.flowOf(emptyList())
            arrayOf(match, limit)
        } else arrayOf(limit)
        return db.sessionDao().recordings(androidx.sqlite.db.SimpleSQLiteQuery(ArchiveSql.recordings(search), args))
    }

    fun offline() = db.sessionDao().offline()
    fun textBytes() = db.sessionDao().textBytes()

    fun observeTranscript(id: String) = db.sessionDao().transcript(id)

    fun recentSessions(limit: Int = 100): List<SessionEntity> =
        db.sessionDao().recent(limit)

    fun sessionsBetween(startMs: Long, endMs: Long): List<SessionEntity> =
        db.sessionDao().between(startMs, endMs)

    fun sessionsBetween(startMs: Long, endMs: Long, limit: Int): List<SessionEntity> =
        db.sessionDao().betweenLimited(startMs, endMs, limit)

    fun session(id: String): SessionEntity? = db.sessionDao().byId(id)

    fun card(sessionId: String): MeetingCardEntity? =
        db.meetingCardDao().bySession(sessionId)

    fun cardsForSessions(ids: List<String>): Map<String, MeetingCardEntity> =
        if (ids.isEmpty()) emptyMap()
        else db.meetingCardDao().forSessions(ids).associateBy { it.sessionId }

    fun recentCards(limit: Int = 100): List<MeetingCardEntity> =
        db.meetingCardDao().recent(limit)

    fun tasks(sessionId: String): List<TaskEntity> =
        db.taskDao().forSession(sessionId)

    fun task(id: String): TaskEntity? = db.taskDao().byId(id)

    fun taskCountsForSessions(ids: List<String>): Map<String, TaskCount> =
        if (ids.isEmpty()) emptyMap()
        else db.taskDao().countsForSessions(ids)
            .mapNotNull { count -> count.sessionId?.let { it to count } }
            .toMap()

    fun recentTasks(limit: Int = 200): List<TaskEntity> =
        db.taskDao().recent(limit)

    fun tasksByStatus(status: String, limit: Int = 200): List<TaskEntity> =
        db.taskDao().byStatus(status, limit)

    fun memories(sessionId: String): List<MemoryEntity> =
        db.memoryDao().forSession(sessionId)

    fun memory(id: String): MemoryEntity? = db.memoryDao().byId(id)

    fun recentMemories(limit: Int = 200): List<MemoryEntity> =
        db.memoryDao().recent(limit)

    fun memoriesByStatus(status: String, limit: Int = 200): List<MemoryEntity> =
        db.memoryDao().byStatus(status, limit)

    fun upcomingReminders(nowMs: Long): List<MemoryEntity> =
        db.memoryDao().upcomingReminders(nowMs)

    fun digest(dayKey: String): DailyDigestEntity? =
        db.dailyDigestDao().byDay(dayKey)

    fun recentDigests(limit: Int = 30): List<DailyDigestEntity> =
        db.dailyDigestDao().recent(limit)

    fun chatMessages(limit: Int = 200): List<ChatMessageEntity> =
        db.chatMessageDao().recent(limit).reversed()

    fun mcpCalls(limit: Int = 100): List<McpCallEntity> =
        db.mcpCallDao().recent(limit)

    fun detail(id: String): SessionDetail? {
        val session = db.sessionDao().byId(id) ?: return null
        return SessionDetail(
            session = session,
            segments = db.transcriptDao().forSession(id),
            summaries = db.summaryDao().forSession(id),
            notes = db.noteDao().forSession(id),
            commands = db.commandDao().forSession(id),
            card = db.meetingCardDao().bySession(id),
            tasks = db.taskDao().forSession(id),
            memories = db.memoryDao().forSession(id),
        )
    }

    /** @return the WAV path the caller should delete, if any. */
    fun deleteSession(id: String): String? {
        val session = db.sessionDao().byId(id)
        val dayKey = session?.let {
            Instant.ofEpochMilli(it.startedAtMs)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
                .toString()
        }
        db.runInTransaction {
            index.deleteBySession(id)
            db.auditDao().deleteForSession(id)
            db.commandDao().deleteForSession(id)
            db.noteDao().deleteForSession(id)
            db.meetingCardDao().deleteForSession(id)
            db.taskDao().deleteAllForSession(id)
            db.memoryDao().deleteAllForSession(id)
            dayKey?.let { db.dailyDigestDao().delete(it) }
            db.syncStateDao().delete(id)
            db.sessionDao().delete(id)
        }
        return session?.audioPath
    }

    /**
     * Persists one analysed recording. The transaction re-checks that the
     * source still exists, preserves DONE/DISMISSED tasks by text, updates
     * matching suggested memories in place, and never duplicates a saved
     * memory. Suggested memories are not searchable until the user saves them.
     */
    fun saveAnalysis(
        card: MeetingCardEntity,
        tasks: List<TaskEntity>,
        memories: List<MemoryEntity>,
    ): Boolean {
        val cardRef = "${card.sessionId}:card"
        var saved = false
        db.runInTransaction {
            if (db.sessionDao().byId(card.sessionId) == null) return@runInTransaction

            val existingTasks = db.taskDao().forSession(card.sessionId)
            val doneByText = existingTasks
                .filter { it.source == "analysis" && it.status != "OPEN" }
                .associateBy { normalize(it.text) }
            val incomingTasks = tasks.map { draft ->
                val preserved = doneByText[normalize(draft.text)]
                if (preserved != null) {
                    draft.copy(id = preserved.id, status = preserved.status)
                } else {
                    draft
                }
            }

            existingTasks
                .filter { it.source == "analysis" && it.status == "OPEN" }
                .forEach {
                    index.deleteByRef(ArchiveSql.KIND_TASK, it.id)
                    db.taskDao().delete(it.id)
                }
            incomingTasks.forEach {
                db.taskDao().upsert(it)
                index.deleteByRef(ArchiveSql.KIND_TASK, it.id)
                index.insert(ArchiveSql.KIND_TASK, it.id, it.sessionId, it.text)
            }

            val existingMemories = db.memoryDao().forSession(card.sessionId)
            val memoryByText = existingMemories.associateBy { normalize(it.text) }
            val incomingMemoryTexts = mutableSetOf<String>()
            memories.forEach { draft ->
                val key = normalize(draft.text)
                incomingMemoryTexts += key
                val existing = memoryByText[key]
                when {
                    existing == null -> {
                        db.memoryDao().upsert(draft)
                    }
                    existing.status == "SUGGESTED" -> {
                        val updated = draft.copy(id = existing.id, status = "SUGGESTED")
                        db.memoryDao().upsert(updated)
                        index.deleteByRef(ArchiveSql.KIND_MEMORY, existing.id)
                    }
                    // A saved or archived memory is never duplicated or reopened.
                    else -> Unit
                }
            }
            existingMemories
                .filter {
                    it.status == "SUGGESTED" && normalize(it.text) !in incomingMemoryTexts
                }
                .forEach {
                    index.deleteByRef(ArchiveSql.KIND_MEMORY, it.id)
                    db.memoryDao().delete(it.id)
                }

            db.meetingCardDao().upsert(card)
            index.deleteByRef(ArchiveSql.KIND_CARD, cardRef)
            index.insert(
                ArchiveSql.KIND_CARD,
                cardRef,
                card.sessionId,
                "${card.title}\n${card.tldr}",
            )
            saved = true
        }
        return saved
    }

    fun saveTask(task: TaskEntity) {
        db.runInTransaction {
            db.taskDao().upsert(task)
            index.deleteByRef(ArchiveSql.KIND_TASK, task.id)
            index.insert(ArchiveSql.KIND_TASK, task.id, task.sessionId, task.text)
        }
    }

    fun saveMemory(memory: MemoryEntity) {
        db.runInTransaction {
            db.memoryDao().upsert(memory)
            index.deleteByRef(ArchiveSql.KIND_MEMORY, memory.id)
            if (memory.status == "SAVED") {
                index.insert(
                    ArchiveSql.KIND_MEMORY,
                    memory.id,
                    memory.sourceSessionId,
                    memory.text,
                )
            }
        }
    }

    /**
     * Updates a memory only when it still exists, inside one transaction. This
     * prevents a status/reminder edit that raced a delete from resurrecting the
     * row. Returns the stored row, or null when the memory is gone.
     */
    fun updateMemory(
        id: String,
        transform: (MemoryEntity) -> MemoryEntity,
    ): MemoryEntity? {
        var result: MemoryEntity? = null
        db.runInTransaction {
            val existing = db.memoryDao().byId(id) ?: return@runInTransaction
            val next = transform(existing)
            db.memoryDao().upsert(next)
            index.deleteByRef(ArchiveSql.KIND_MEMORY, id)
            if (next.status == "SAVED") {
                index.insert(
                    ArchiveSql.KIND_MEMORY,
                    id,
                    next.sourceSessionId,
                    next.text,
                )
            }
            result = next
        }
        return result
    }

    fun setMemoryStatus(id: String, status: String): MemoryEntity? {
        val memory = db.memoryDao().byId(id) ?: return null
        val updated = memory.copy(status = status)
        saveMemory(updated)
        return updated
    }

    fun deleteMemory(id: String): MemoryEntity? {
        val memory = db.memoryDao().byId(id)
        db.runInTransaction {
            index.deleteByRef(ArchiveSql.KIND_MEMORY, id)
            db.memoryDao().delete(id)
        }
        return memory
    }

    fun saveDigest(digest: DailyDigestEntity) {
        db.dailyDigestDao().upsert(digest)
    }

    fun saveChatMessage(message: ChatMessageEntity) {
        db.runInTransaction {
            db.chatMessageDao().upsert(message)
            index.deleteByRef(ArchiveSql.KIND_CHAT, message.id)
            index.insert(
                ArchiveSql.KIND_CHAT,
                message.id,
                null,
                message.text,
            )
        }
    }

    fun clearChat() {
        db.runInTransaction {
            index.deleteByKind(ArchiveSql.KIND_CHAT)
            db.chatMessageDao().clear()
        }
    }

    fun recordMcpCall(call: McpCallEntity) {
        db.mcpCallDao().insert(call)
        db.mcpCallDao().prune(500)
    }

    fun pruneMcpCalls(keep: Int = 500) {
        db.mcpCallDao().prune(keep)
    }

    fun clearMcpCalls() {
        db.mcpCallDao().clear()
    }

    fun search(question: String, limit: Int = 20, excludeChat: Boolean = false): List<ArchiveHit> {
        val match = ArchiveQuery.matchExpression(question) ?: return emptyList()
        return index.search(match, limit, excludeChat)
    }

    fun saveSummary(sessionId: String, text: String, model: String): SummaryEntity {
        val summary = SummaryEntity(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            createdAtMs = System.currentTimeMillis(),
            text = text,
            model = model,
        )
        val refId = "$sessionId:summary"
        db.runInTransaction {
            db.summaryDao().upsert(summary)
            index.deleteByRef(ArchiveSql.KIND_SUMMARY, refId)
            index.insert(ArchiveSql.KIND_SUMMARY, refId, sessionId, text)
        }
        return summary
    }

    fun saveTranscript(sessionId: String, text: String, startedAtMs: Long,
                       cues: List<com.openpin.protocol.stt.SpeechCue> = emptyList()): Boolean {
        val refId = "$sessionId:final"
        var saved = false
        db.runInTransaction {
            val session = db.sessionDao().byId(sessionId) ?: return@runInTransaction
            db.sessionDao().upsert(session.copy(transcript = text, synced = true))
            db.transcriptDao().clear(sessionId)
            if (cues.isEmpty()) {
                db.transcriptDao().upsert(TranscriptSegmentEntity(refId, sessionId, 0, startedAtMs, text, true))
            } else {
                cues.forEachIndexed { i, cue ->
                    db.transcriptDao().upsert(TranscriptSegmentEntity(
                        "$sessionId:cue:$i", sessionId, i, session.startedAtMs + cue.offsetMs, cue.text, true
                    ))
                }
            }
            index.deleteByRef(ArchiveSql.KIND_TRANSCRIPT, refId)
            index.insert(ArchiveSql.KIND_TRANSCRIPT, refId, sessionId, text)
            saved = true
        }
        return saved
    }

    fun recentCommands(limit: Int = 50): List<CommandEntity> =
        db.commandDao().recent(limit)

    fun commandDetail(id: String): CommandDetail? {
        val command = db.commandDao().byId(id) ?: return null
        return CommandDetail(command, db.auditDao().forCommand(id))
    }

    fun commandDao(): CommandDao = db.commandDao()

    private fun normalize(text: String): String =
        text.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
}
