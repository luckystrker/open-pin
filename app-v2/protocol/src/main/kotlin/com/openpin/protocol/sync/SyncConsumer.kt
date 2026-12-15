package com.openpin.protocol.sync

import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Sync
import com.openpin.protocol.Op2Token

/** One stored session as the pin lists it. */
data class SyncSession(
    val sessionId: String,
    val codec: String,
    val bytes: Long,
    val durationMs: Long,
    val crc32: Long,
    val synced: Boolean = false,
    val corrupt: Boolean = false,
    /** Resume point; 0 for a session that has never been fetched. */
    val offset: Long = 0,
    /** Consecutive failed frames or acknowledgements. */
    val failures: Int = 0,
)

/** The BLE side of the sync protocol. */
interface SyncLink {
    /** Control envelopes on AA02. */
    fun sendControl(json: String): Boolean

    /** The 20-byte binary resume request on AA05. */
    fun sendResumeRequest(sessionId: ByteArray, offset: Long): Boolean
}

/** Where the consumer keeps its progress; the Room implementation is next. */
interface SyncStore {
    fun load(sessionId: String): SyncSession?

    /** The session that was in flight when the process stopped, if any. */
    fun inFlight(): SyncSession?
    fun save(session: SyncSession)
    fun appendPayload(sessionId: String, offset: Long, bytes: ByteArray)
    fun payload(sessionId: String): ByteArray
    fun clearPayload(sessionId: String)
    fun delete(sessionId: String)
}

interface SyncListener {
    fun onListComplete() = Unit
    fun onListed(sessions: List<SyncSession>) = Unit
    fun onProgress(sessionId: String, received: Long, total: Long) = Unit
    fun onSynced(sessionId: String) = Unit
    fun onCorrupt(sessionId: String) = Unit
    fun onError(code: String, message: String) = Unit
}

/**
 * The offline-sync consumer.
 *
 * It walks the paginated `offline_list`, resumes from the persisted offset,
 * verifies the per-frame CRC-32 and the whole-session CRC-32, acknowledges
 * with `crc_ok`, and only then asks for the session to be deleted. A failure
 * re-requests from the last good offset; three consecutive failures mark the
 * session corrupt and alert the user. A disconnect never restarts a session
 * from zero.
 */
class SyncConsumer(
    private val link: SyncLink,
    private val store: SyncStore,
    private val listener: SyncListener = object : SyncListener {},
    private val maxFailures: Int = 3,
) {

    companion object {
        const val WINDOW_FRAMES = 8 // OP2_SYNC_MAX_FRAMES in op2_core.h
    }

    private var framesLeft = 0
    private var current: String? = null
    private var listing = false

    /** Ask for the first page of the session list. */
    @Synchronized
    fun requestList(offset: Long = 0) {
        listing = link.sendControl(Op2Envelope.offlineListRequest(offset))
        if (!listing) listener.onError("LINK", "Could not request the offline list")
    }

    /**
     * Handle an `offline_list` reply. Returns the page; when the pin set
     * `next`, the next page is requested automatically.
     */
    @Synchronized
    fun onListReply(envelope: Op2Envelope.Envelope): List<SyncSession> {
        val page = envelope.sessions.orEmpty().mapNotNull { info ->
            if (Op2Token.uuidFromString(info.sessionId) == null || info.bytes <= 0 ||
                info.bytes > 8 * 1024 * 1024L) return@mapNotNull null
            val known = store.load(info.sessionId)
            SyncSession(
                sessionId = info.sessionId,
                codec = info.codec,
                bytes = info.bytes,
                durationMs = info.durationMs,
                crc32 = info.crc32,
                // A pin can retain an ACKed session if the delete was lost.
                // Re-verify a local copy before attempting deletion again.
                synced = false,
                corrupt = known?.corrupt ?: false,
                offset = known?.offset ?: 0,
                failures = known?.failures ?: 0,
            )
        }
        page.forEach { store.save(it) }
        listener.onListed(page)
        val next = envelope.next ?: 0
        if (listing && next > 0) {
            requestList(next)
        } else {
            listing = false
            listener.onListComplete()
        }
        return page
    }

    /** User-requested recovery. Discard only the incomplete phone transfer.
     * The pin retains the original until the usual CRC and durable save. */
    @Synchronized
    fun retryCorrupt(sessionId: String): Boolean {
        if (current != null || listing || Op2Token.uuidFromString(sessionId) == null) return false
        val row = store.load(sessionId) ?: return false
        if (!row.corrupt || row.synced) return false
        store.clearPayload(sessionId)
        store.save(row.copy(offset = 0, failures = 0, corrupt = false))
        return startSession(sessionId)
    }

    /** Start (or resume) a session from its persisted offset. */
    @Synchronized
    fun startSession(sessionId: String): Boolean {
        val session = store.load(sessionId) ?: return false
        if (session.corrupt || session.synced) return false
        if (current != null && current != sessionId) return false
        if (Op2Token.uuidFromString(sessionId) == null) return false
        current = sessionId
        if (session.offset == session.bytes) return finish(session)
        return requestWindow(session)
    }

    private fun requestWindow(session: SyncSession): Boolean {
        framesLeft = WINDOW_FRAMES
        val sid = Op2Token.uuidFromString(session.sessionId) ?: return false
        if (link.sendResumeRequest(sid, session.offset)) return true
        current = null
        listener.onError("LINK", "Could not request more audio")
        return false
    }

    /**
     * Resume the session that was in flight. After a process restart the
     * consumer has no memory of it, so the store is asked which session has a
     * persisted offset and is neither synced nor corrupt.
     */
    @Synchronized
    fun resume(): Boolean {
        val id = current ?: store.inFlight()?.sessionId ?: return false
        return startSession(id)
    }

    /** A link drop keeps the persisted offset; nothing is restarted. */
    @Synchronized
    fun onDisconnect() {
        listing = false
        current = null
    }

    /**
     * Feed one AA05 notification. Returns true when the frame was accepted.
     */
    @Synchronized
    fun onBulkFrame(data: ByteArray): Boolean {
        val id = current ?: return false
        val session = store.load(id) ?: return false
        val frame = Op2Sync.parse(data, verifyCrc = true)
        if (frame == null) {
            return fail(session, "FRAME_CRC", "a bulk frame failed its CRC check")
        }
        val frameSid = Op2Token.uuidToString(frame.header.sessionId)
        if (frameSid != id) {
            listener.onError("WRONG_SESSION", "a frame for another session arrived")
            return false
        }
        if (frame.header.offset != session.offset) {
            // a duplicate or a gap: re-request from the last good offset
            if (frame.header.offset > session.offset) requestWindow(session)
            return false
        }
        if (frame.payload.isEmpty() || frame.payload.size > session.bytes - session.offset) {
            return fail(session, "FRAME_LENGTH", "invalid payload length")
        }
        store.appendPayload(id, session.offset, frame.payload)
        val received = session.offset + frame.payload.size
        val updated = session.copy(offset = received)
        store.save(updated)
        listener.onProgress(id, received, session.bytes)
        if (received < session.bytes) {
            framesLeft--
            return framesLeft > 0 || requestWindow(updated)
        }
        return finish(updated)
    }

    private fun finish(session: SyncSession): Boolean {
        val id = session.sessionId
        val received = session.offset
        val payload = store.payload(id)
        val ok = payload.size.toLong() == session.bytes &&
            Op2Sync.crc32(payload) == session.crc32
        if (!ok) {
            link.sendControl(Op2Envelope.syncAck(id, received, crcOk = false))
            // every frame passed its own CRC, so the accumulated payload is
            // suspect as a whole: start again from the beginning of the session
            store.clearPayload(id)
            return fail(
                session.copy(offset = 0), "SESSION_CRC",
                "the session CRC does not match"
            )
        }
        // The listener must durably commit the WAV and archive record first.
        // On failure keep the complete local payload for a no-radio retry.
        try {
            listener.onSynced(id)
        } catch (e: Exception) {
            current = null
            listener.onError("ARCHIVE", e.message ?: "Could not save recording")
            return false
        }
        if (!link.sendControl(Op2Envelope.syncAck(id, received, crcOk = true)) ||
            !link.sendControl(Op2Envelope.deleteSession(id))) {
            current = null
            listener.onError("LINK", "Recording saved, pin cleanup pending")
            return false
        }
        store.delete(id)
        current = null
        return true
    }

    private fun fail(session: SyncSession, code: String, message: String): Boolean {
        val failures = session.failures + 1
        if (failures >= maxFailures) {
            val corrupt = session.copy(corrupt = true, failures = failures)
            store.save(corrupt)
            listener.onCorrupt(session.sessionId)
            listener.onError("CORRUPT", "session ${session.sessionId} is corrupt")
            current = null
            return false
        }
        val updated = session.copy(failures = failures)
        store.save(updated)
        listener.onError(code, message)
        requestWindow(updated)
        return false
    }

    @Synchronized
    fun currentSession(): String? = current
}
