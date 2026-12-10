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

/**
 * The structured result of analysing one recording. JSON columns keep the
 * schema tolerant when a provider adds a field; the repository never parses
 * them without the protocol-side parser.
 */
@Entity(tableName = "meeting_cards")
data class MeetingCardEntity(
    @PrimaryKey val sessionId: String,
    val title: String,
    val tldr: String,
    val keyPointsJson: String,
    val decisionsJson: String,
    val questionsJson: String,
    val topicsJson: String,
    val model: String,
    val createdAtMs: Long,
)

@Entity(
    tableName = "tasks",
    indices = [Index("sessionId"), Index("status")],
)
data class TaskEntity(
    @PrimaryKey val id: String,
    val sessionId: String?,
    val text: String,
    val owner: String?,
    val dueAtMs: Long?,
    val dueText: String?,
    val status: String,
    val source: String,
    val createdAtMs: Long,
)

@Entity(
    tableName = "memories",
    indices = [Index("sourceSessionId"), Index("status")],
)
data class MemoryEntity(
    @PrimaryKey val id: String,
    val text: String,
    val kind: String,
    val sourceSessionId: String?,
    val sourceQuote: String?,
    val status: String,
    val remindAtMs: Long?,
    val createdAtMs: Long,
)

@Entity(tableName = "daily_digests")
data class DailyDigestEntity(
    @PrimaryKey val dayKey: String,
    val headline: String,
    val summary: String,
    val highlightsJson: String,
    val openTasksJson: String,
    val model: String,
    val createdAtMs: Long,
)

@Entity(tableName = "chat_messages", indices = [Index("createdAtMs")])
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val role: String,
    val text: String,
    val citationsJson: String,
    val createdAtMs: Long,
)

@Entity(tableName = "mcp_calls", indices = [Index("tool"), Index("createdAtMs")])
data class McpCallEntity(
    @PrimaryKey val id: String,
    val clientName: String?,
    val tool: String?,
    val status: String,
    val latencyMs: Int,
    val detail: String?,
    val createdAtMs: Long,
)
