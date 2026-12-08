package com.openpin.archive

import com.openpin.protocol.gateway.AuditEntry
import com.openpin.protocol.gateway.Command
import com.openpin.protocol.gateway.CommandStatus
import com.openpin.protocol.gateway.ConfirmationPolicy
import com.openpin.protocol.gateway.GatewayStore
import com.openpin.protocol.gateway.AuditAction
import com.openpin.protocol.sync.SyncSession
import com.openpin.protocol.sync.SyncStore

/**
 * The gateway's command and audit storage on top of Room.
 *
 * Every audit row arrives already redacted: the gateway masks the auth values
 * before it writes them, so nothing sensitive reaches the database.
 */
class RoomGatewayStore(private val db: OpenPinDatabase) : GatewayStore {

    override fun createCommand(command: Command): Command {
        db.commandDao().upsert(command.toEntity())
        return command
    }

    override fun updateCommand(command: Command): Command {
        db.commandDao().upsert(command.toEntity())
        return command
    }

    override fun getCommand(id: String): Command? =
        db.commandDao().byId(id)?.toModel()

    override fun addAudit(entry: AuditEntry) {
        db.auditDao().insert(entry.toEntity())
    }

    override fun listAudit(commandId: String): List<AuditEntry> =
        db.auditDao().forCommand(commandId).map { it.toModel() }
}

/** The offline-sync progress on top of Room. */
class RoomSyncStore(
    private val db: OpenPinDatabase,
    private val payloadDir: java.io.File,
) : SyncStore {

    override fun load(sessionId: String): SyncSession? =
        db.syncStateDao().byId(sessionId)?.toModel()

    override fun inFlight(): SyncSession? = db.syncStateDao().inFlight()?.toModel()

    override fun save(session: SyncSession) {
        db.syncStateDao().upsert(session.toEntity())
    }

    override fun appendPayload(sessionId: String, offset: Long, bytes: ByteArray) {
        val file = payloadFile(sessionId)
        file.parentFile?.mkdirs()
        val out = open.getOrPut(sessionId) { java.io.RandomAccessFile(file, "rw") }
        if (offset < out.length()) out.setLength(offset)
        out.seek(offset)
        out.write(bytes)
    }

    override fun payload(sessionId: String): ByteArray {
        open.remove(sessionId)?.close()
        val file = payloadFile(sessionId)
        return if (file.exists()) file.readBytes() else ByteArray(0)
    }

    override fun clearPayload(sessionId: String) {
        open.remove(sessionId)?.let { runCatching { it.close() } }
        payloadFile(sessionId).delete()
    }

    override fun delete(sessionId: String) {
        clearPayload(sessionId)
        db.syncStateDao().delete(sessionId)
    }

    /** The partially downloaded ADPCM stream survives a process restart. */
    fun payloadFile(sessionId: String): java.io.File = java.io.File(payloadDir, "$sessionId.adpcm")

    private val open = HashMap<String, java.io.RandomAccessFile>()
}

private fun Command.toEntity() = CommandEntity(
    id = id,
    sessionId = sessionId,
    endpointId = endpointId,
    utterance = utterance,
    intent = intent,
    argsJson = argsJson,
    transcript = transcript,
    policy = policy.name,
    status = status.name,
    prompt = prompt,
    result = result,
    error = error,
    dispatchCount = dispatchCount,
    createdAtMs = createdAtMs,
)

/** Public so the hub can restore the command history after a restart. */
fun CommandEntity.toModel() = Command(
    id = id,
    sessionId = sessionId,
    endpointId = endpointId,
    utterance = utterance,
    intent = intent,
    argsJson = argsJson,
    transcript = transcript,
    policy = ConfirmationPolicy.valueOf(policy),
    status = CommandStatus.valueOf(status),
    prompt = prompt,
    result = result,
    error = error,
    dispatchCount = dispatchCount,
    createdAtMs = createdAtMs,
)

private fun AuditEntry.toEntity() = AuditEntryEntity(
    id = id,
    commandId = commandId,
    endpointId = endpointId,
    action = action.name,
    outcome = outcome,
    statusCode = statusCode,
    latencyMs = latencyMs,
    request = request,
    response = response,
    detail = detail,
    createdAtMs = createdAtMs,
)

private fun AuditEntryEntity.toModel() = AuditEntry(
    id = id,
    commandId = commandId,
    endpointId = endpointId,
    action = AuditAction.valueOf(action),
    outcome = outcome,
    statusCode = statusCode,
    latencyMs = latencyMs,
    request = request,
    response = response,
    detail = detail,
    createdAtMs = createdAtMs,
)

private fun SyncSession.toEntity() = SyncStateEntity(
    sessionId = sessionId,
    codec = codec,
    bytes = bytes,
    durationMs = durationMs,
    crc32 = crc32,
    offset = offset,
    failures = failures,
    synced = synced,
    corrupt = corrupt,
)

private fun SyncStateEntity.toModel() = SyncSession(
    sessionId = sessionId,
    codec = codec,
    bytes = bytes,
    durationMs = durationMs,
    crc32 = crc32,
    synced = synced,
    corrupt = corrupt,
    offset = offset,
    failures = failures,
)
