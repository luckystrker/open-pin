package com.openpin.archive

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The local archive. Everything stays in app-private storage; no cloud sync in
 * this stage.
 */

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val deviceId: String?,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val mode: String,
    val trigger: String,
    val durationMs: Long,
    val chunks: Long,
    val storedOffline: Boolean,
    val synced: Boolean,
    val transcript: String?,
    /** App-private WAV path for a session fetched from the pin's offline ring. */
    val audioPath: String? = null,
)

@Entity(
    tableName = "transcript_segments",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("sessionId")],
)
data class TranscriptSegmentEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val ordinal: Int,
    val startedAtMs: Long,
    val text: String,
    val isFinal: Boolean,
)

@Entity(
    tableName = "summaries",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("sessionId")],
)
data class SummaryEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val createdAtMs: Long,
    val text: String,
    val model: String,
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val sessionId: String?,
    val createdAtMs: Long,
    val text: String,
    val pinned: Boolean = false,
)

@Entity(tableName = "commands", indices = [Index("sessionId"), Index("endpointId")])
data class CommandEntity(
    @PrimaryKey val id: String,
    val sessionId: String?,
    val endpointId: String?,
    val utterance: String,
    val intent: String,
    val argsJson: String,
    val transcript: String,
    val policy: String,
    val status: String,
    val prompt: String,
    val result: String?,
    val error: String?,
    val dispatchCount: Int,
    val createdAtMs: Long,
)

@Entity(tableName = "audit_entries", indices = [Index("commandId")])
data class AuditEntryEntity(
    @PrimaryKey val id: String,
    val commandId: String,
    val endpointId: String?,
    val action: String,
    val outcome: String,
    val statusCode: Int?,
    val latencyMs: Int?,
    val request: String?,
    val response: String?,
    val detail: String?,
    val createdAtMs: Long,
)

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val address: String,
    val name: String?,
    val firmware: String?,
    val board: String?,
    val lastSeenMs: Long,
    val bonded: Boolean,
)

/** The resume state of an offline session that is being synced. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val sessionId: String,
    val codec: String,
    val bytes: Long,
    val durationMs: Long,
    val crc32: Long,
    val offset: Long,
    val failures: Int,
    val synced: Boolean,
    val corrupt: Boolean,
)
