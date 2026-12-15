package com.openpin.archive

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

data class OfflineRecording(
    val id: String,
    val startedAtMs: Long,
    val durationMs: Long,
    val hasText: Boolean,
    val hasAudio: Boolean,
)

data class RecordingPreview(
    val id: String,
    val startedAtMs: Long,
    val durationMs: Long,
    val preview: String?,
    val excerpt: String?,
    val title: String?,
    val tldr: String?,
    val taskCount: Int,
    val total: Int,
)

@Dao
interface SessionDao {
    @Query("""SELECT id, startedAtMs, durationMs, length(trim(coalesce(transcript, ''))) > 0 AS hasText,
              audioPath IS NOT NULL AS hasAudio FROM sessions WHERE storedOffline = 1 AND synced = 1
              ORDER BY startedAtMs DESC""")
    fun offline(): kotlinx.coroutines.flow.Flow<List<OfflineRecording>>

    @Query("SELECT coalesce(sum(length(CAST(transcript AS BLOB))), 0) FROM sessions")
    fun textBytes(): Long


    @androidx.room.RawQuery(observedEntities = [SessionEntity::class, MeetingCardEntity::class,
        TaskEntity::class, MemoryEntity::class, TranscriptSegmentEntity::class, NoteEntity::class,
        SummaryEntity::class])
    fun recordings(query: androidx.sqlite.db.SupportSQLiteQuery):
        kotlinx.coroutines.flow.Flow<List<RecordingPreview>>

    @Query("SELECT transcript FROM sessions WHERE id = :id")
    fun transcript(id: String): kotlinx.coroutines.flow.Flow<String?>


    // SQLite REPLACE deletes the parent and cascades to segments and summaries.
    @androidx.room.Upsert
    fun upsert(session: SessionEntity)

    @Query("SELECT * FROM sessions ORDER BY startedAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 50): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun byId(id: String): SessionEntity?

    @Query(
        "SELECT * FROM sessions WHERE startedAtMs >= :start AND startedAtMs < :end " +
            "ORDER BY startedAtMs DESC"
    )
    fun between(start: Long, end: Long): List<SessionEntity>

    @Query(
        "SELECT * FROM sessions WHERE startedAtMs >= :start AND startedAtMs < :end " +
            "ORDER BY startedAtMs DESC LIMIT :limit"
    )
    fun betweenLimited(start: Long, end: Long, limit: Int): List<SessionEntity>

    @Query("DELETE FROM sessions WHERE id = :id")
    fun delete(id: String)
}

@Dao
interface TranscriptDao {
    @Query("DELETE FROM transcript_segments WHERE sessionId = :id")
    fun clear(id: String)


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(segment: TranscriptSegmentEntity)

    @Query("SELECT * FROM transcript_segments WHERE sessionId = :sessionId ORDER BY ordinal")
    fun forSession(sessionId: String): List<TranscriptSegmentEntity>
}

@Dao
interface SummaryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(summary: SummaryEntity)

    @Query("SELECT * FROM summaries WHERE sessionId = :sessionId ORDER BY createdAtMs DESC")
    fun forSession(sessionId: String): List<SummaryEntity>
}

@Dao
interface NoteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(note: NoteEntity)

    @Query("SELECT * FROM notes ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 100): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE sessionId = :sessionId ORDER BY createdAtMs")
    fun forSession(sessionId: String): List<NoteEntity>

    @Query("DELETE FROM notes WHERE id = :id")
    fun delete(id: String)

    @Query("DELETE FROM notes WHERE sessionId = :sessionId")
    fun deleteForSession(sessionId: String)
}

@Dao
interface DeviceDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(device: DeviceEntity)

    @Query("SELECT * FROM devices ORDER BY lastSeenMs DESC")
    fun all(): List<DeviceEntity>
}

@Dao
interface CommandDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(command: CommandEntity)

    @Query("SELECT * FROM commands WHERE id = :id")
    fun byId(id: String): CommandEntity?

    @Query("SELECT * FROM commands ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 50): List<CommandEntity>

    @Query("SELECT * FROM commands WHERE sessionId = :sessionId ORDER BY createdAtMs")
    fun forSession(sessionId: String): List<CommandEntity>

    @Query("DELETE FROM commands WHERE sessionId = :sessionId")
    fun deleteForSession(sessionId: String)
}

@Dao
interface AuditDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(entry: AuditEntryEntity)

    @Query("SELECT * FROM audit_entries WHERE commandId = :commandId ORDER BY createdAtMs")
    fun forCommand(commandId: String): List<AuditEntryEntity>

    @Query(
        "DELETE FROM audit_entries WHERE commandId IN " +
            "(SELECT id FROM commands WHERE sessionId = :sessionId)"
    )
    fun deleteForSession(sessionId: String)
}

@Dao
interface SyncStateDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(state: SyncStateEntity)

    @Query("SELECT * FROM sync_state WHERE sessionId = :sessionId")
    fun byId(sessionId: String): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE offset > 0 AND synced = 0 AND corrupt = 0 LIMIT 1")
    fun inFlight(): SyncStateEntity?

    @Query("DELETE FROM sync_state WHERE sessionId = :sessionId")
    fun delete(sessionId: String)
}

data class TaskCount(
    val sessionId: String?,
    val total: Int,
    val openCount: Int,
)

@Dao
interface MeetingCardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(card: MeetingCardEntity)

    @Query("SELECT * FROM meeting_cards WHERE sessionId = :sessionId")
    fun bySession(sessionId: String): MeetingCardEntity?

    @Query("SELECT * FROM meeting_cards WHERE sessionId IN (:ids)")
    fun forSessions(ids: List<String>): List<MeetingCardEntity>

    @Query("SELECT * FROM meeting_cards ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 100): List<MeetingCardEntity>

    @Query("DELETE FROM meeting_cards WHERE sessionId = :sessionId")
    fun deleteForSession(sessionId: String)
}

@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(task: TaskEntity)

    @Query("SELECT * FROM tasks WHERE id = :id")
    fun byId(id: String): TaskEntity?

    @Query("SELECT * FROM tasks ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 200): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE sessionId = :sessionId ORDER BY createdAtMs")
    fun forSession(sessionId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE status = :status ORDER BY createdAtMs DESC LIMIT :limit")
    fun byStatus(status: String, limit: Int = 200): List<TaskEntity>

    @Query(
        "SELECT sessionId, COUNT(*) AS total, " +
            "SUM(CASE WHEN status = 'OPEN' THEN 1 ELSE 0 END) AS openCount " +
            "FROM tasks WHERE sessionId IN (:ids) GROUP BY sessionId"
    )
    fun countsForSessions(ids: List<String>): List<TaskCount>

    @Query("DELETE FROM tasks WHERE sessionId = :sessionId AND source = :source")
    fun deleteForSession(sessionId: String, source: String)

    @Query("DELETE FROM tasks WHERE sessionId = :sessionId")
    fun deleteAllForSession(sessionId: String)

    @Query("DELETE FROM tasks WHERE id = :id")
    fun delete(id: String)
}

@Dao
interface MemoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(memory: MemoryEntity)

    @Query("SELECT * FROM memories WHERE id = :id")
    fun byId(id: String): MemoryEntity?

    @Query("SELECT * FROM memories ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 200): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE status = :status ORDER BY createdAtMs DESC LIMIT :limit")
    fun byStatus(status: String, limit: Int = 200): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE sourceSessionId = :sessionId ORDER BY createdAtMs")
    fun forSession(sessionId: String): List<MemoryEntity>

    @Query(
        "SELECT * FROM memories WHERE status = 'SAVED' AND remindAtMs IS NOT NULL " +
            "AND remindAtMs > :now ORDER BY remindAtMs"
    )
    fun upcomingReminders(now: Long): List<MemoryEntity>

    @Query("DELETE FROM memories WHERE sourceSessionId = :sessionId AND status = 'SUGGESTED'")
    fun deleteSuggestedForSession(sessionId: String)

    @Query("DELETE FROM memories WHERE sourceSessionId = :sessionId")
    fun deleteAllForSession(sessionId: String)

    @Query("DELETE FROM memories WHERE id = :id")
    fun delete(id: String)
}

@Dao
interface DailyDigestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(digest: DailyDigestEntity)

    @Query("SELECT * FROM daily_digests WHERE dayKey = :dayKey")
    fun byDay(dayKey: String): DailyDigestEntity?

    @Query("SELECT * FROM daily_digests ORDER BY dayKey DESC LIMIT :limit")
    fun recent(limit: Int = 30): List<DailyDigestEntity>

    @Query("DELETE FROM daily_digests WHERE dayKey = :dayKey")
    fun delete(dayKey: String)
}

@Dao
interface ChatMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(message: ChatMessageEntity)

    @Query("SELECT * FROM chat_messages ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 200): List<ChatMessageEntity>

    @Query("DELETE FROM chat_messages")
    fun clear()
}

@Dao
interface McpCallDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(call: McpCallEntity)

    @Query("SELECT * FROM mcp_calls ORDER BY createdAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 100): List<McpCallEntity>

    @Query(
        "DELETE FROM mcp_calls WHERE id NOT IN " +
            "(SELECT id FROM mcp_calls ORDER BY createdAtMs DESC LIMIT :keep)"
    )
    fun prune(keep: Int)

    @Query("DELETE FROM mcp_calls")
    fun clear()
}
