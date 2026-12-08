package com.openpin.archive

import com.openpin.protocol.archive.ArchiveHit
import com.openpin.protocol.archive.ArchiveQuery
import com.openpin.protocol.archive.ArchiveSql
import java.util.UUID

/** One session with everything the detail screen shows. */
data class SessionDetail(
    val session: SessionEntity,
    val segments: List<TranscriptSegmentEntity>,
    val summaries: List<SummaryEntity>,
    val notes: List<NoteEntity>,
    val commands: List<CommandEntity>,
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

    fun recentSessions(limit: Int = 100): List<SessionEntity> =
        db.sessionDao().recent(limit)

    fun session(id: String): SessionEntity? = db.sessionDao().byId(id)

    fun detail(id: String): SessionDetail? {
        val session = db.sessionDao().byId(id) ?: return null
        return SessionDetail(
            session = session,
            segments = db.transcriptDao().forSession(id),
            summaries = db.summaryDao().forSession(id),
            notes = db.noteDao().forSession(id),
            commands = db.commandDao().forSession(id),
        )
    }

    /** @return the WAV path the caller should delete, if any. */
    fun deleteSession(id: String): String? {
        val session = db.sessionDao().byId(id)
        db.runInTransaction {
            index.deleteBySession(id)
            db.auditDao().deleteForSession(id)
            db.commandDao().deleteForSession(id)
            db.noteDao().deleteForSession(id)
            db.syncStateDao().delete(id)
            db.sessionDao().delete(id)
        }
        return session?.audioPath
    }

    fun search(question: String, limit: Int = 20): List<ArchiveHit> {
        val match = ArchiveQuery.matchExpression(question) ?: return emptyList()
        return index.search(match, limit)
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

    fun saveTranscript(sessionId: String, text: String, startedAtMs: Long) {
        val refId = "$sessionId:final"
        db.runInTransaction {
            db.sessionDao().byId(sessionId)?.let { session ->
                db.sessionDao().upsert(session.copy(transcript = text, synced = true))
            }
            db.transcriptDao().upsert(
                TranscriptSegmentEntity(
                    id = refId,
                    sessionId = sessionId,
                    ordinal = 0,
                    startedAtMs = startedAtMs,
                    text = text,
                    isFinal = true,
                )
            )
            index.deleteByRef(ArchiveSql.KIND_TRANSCRIPT, refId)
            index.insert(ArchiveSql.KIND_TRANSCRIPT, refId, sessionId, text)
        }
    }

    fun recentCommands(limit: Int = 50): List<CommandEntity> =
        db.commandDao().recent(limit)

    fun commandDetail(id: String): CommandDetail? {
        val command = db.commandDao().byId(id) ?: return null
        return CommandDetail(command, db.auditDao().forCommand(id))
    }

    fun commandDao(): CommandDao = db.commandDao()
}
