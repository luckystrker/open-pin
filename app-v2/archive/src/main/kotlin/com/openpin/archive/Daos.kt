package com.openpin.archive

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(session: SessionEntity)

    @Query("SELECT * FROM sessions ORDER BY startedAtMs DESC LIMIT :limit")
    fun recent(limit: Int = 50): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun byId(id: String): SessionEntity?

    @Query("DELETE FROM sessions WHERE id = :id")
    fun delete(id: String)
}

@Dao
interface TranscriptDao {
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
