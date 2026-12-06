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
class RoomSyncStore(private val db: OpenPinDatabase) : SyncStore {

    override fun load(sessionId: String): SyncSession? =
        db.syncStateDao().byId(sessionId)?.toModel()

    override fun inFlight(): SyncSession? = db.syncStateDao().inFlight()?.toModel()

    override fun save(session: SyncSession) {
        db.syncStateDao().upsert(session.toEntity())
    }

    override fun appendPayload(sessionId: String, offset: Long, bytes: ByteArray) {
        val payload = payload(sessionId)
        val out = java.io.ByteArrayOutputStream(payload.size + bytes.size)
        out.write(payload)
        out.write(bytes)
        payloads[sessionId] = out.toByteArray()
    }

    override fun payload(sessionId: String): ByteArray = payloads[sessionId] ?: ByteArray(0)

    override fun clearPayload(sessionId: String) {
        payloads.remove(sessionId)
    }

    override fun delete(sessionId: String) {
        payloads.remove(sessionId)
        db.syncStateDao().delete(sessionId)
    }

    // The decoded payload is held in memory until the session is acknowledged;
    // persisting it is the audio-archive stage's job.
    private val payloads = HashMap<String, ByteArray>()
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

private fun CommandEntity.toModel() = Command(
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
