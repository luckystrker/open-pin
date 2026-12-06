package com.openpin.protocol

/**
 * Offline-sync framing on AA05 and CRC-32, byte-for-byte with
 * `firmware-v2/core/op2_sync.h`.
 *
 * Bulk frame (pin -> phone notify):
 * `[session_id:16][offset:u32][len:u16][crc32:u32][payload]`, 26-byte header
 * plus up to 218 bytes of payload at MTU 247.
 *
 * The write direction is different: AA05 takes a 20-byte binary resume
 * request, `[session_id:16][offset:u32]`. The `offline_list`, `sync_ack` and
 * `delete_session` envelopes travel on AA02 like every other control envelope.
 */
object Op2Sync {

    const val SID_BYTES = 16
    const val HEADER_BYTES = 26
    const val PAYLOAD_MAX = 218
    const val RESUME_REQUEST_BYTES = SID_BYTES + 4

    data class Header(
        val sessionId: ByteArray,
        val offset: Long,
        val len: Int,
        val crc32: Long,
    )

    class Parsed(val header: Header, val payload: ByteArray)

    /**
     * Build a bulk frame; null when the payload is too long or the frame does
     * not fit [cap]. The CRC is computed over the payload, exactly like the
     * firmware, so the caller's [Header.crc32] is not trusted here.
     */
    fun build(h: Header, payload: ByteArray, cap: Int): ByteArray? {
        if (payload.size > PAYLOAD_MAX) return null
        if (HEADER_BYTES + payload.size > cap) return null
        require(h.sessionId.size == SID_BYTES) { "session id must be 16 bytes" }
        val out = ByteArray(HEADER_BYTES + payload.size)
        h.sessionId.copyInto(out, 0)
        putU32(out, 16, h.offset)
        out[20] = (payload.size and 0xFF).toByte()
        out[21] = ((payload.size shr 8) and 0xFF).toByte()
        putU32(out, 22, crc32(payload))
        payload.copyInto(out, HEADER_BYTES)
        return out
    }

    /** Parse a bulk frame; null on a short frame, a length mismatch or a bad CRC. */
    fun parse(data: ByteArray, verifyCrc: Boolean = true): Parsed? {
        if (data.size < HEADER_BYTES) return null
        val sid = data.copyOfRange(0, SID_BYTES)
        val offset = getU32(data, 16)
        val len = (data[20].toInt() and 0xFF) or ((data[21].toInt() and 0xFF) shl 8)
        val crc = getU32(data, 22)
        if (len > PAYLOAD_MAX || HEADER_BYTES + len != data.size) return null
        val payload = data.copyOfRange(HEADER_BYTES, HEADER_BYTES + len)
        if (verifyCrc && crc32(payload) != crc) return null
        return Parsed(Header(sid, offset, len, crc), payload)
    }

    /** The 20-byte AA05 write: resume a session from [offset]. */
    fun resumeRequest(sessionId: ByteArray, offset: Long): ByteArray {
        require(sessionId.size == SID_BYTES) { "session id must be 16 bytes" }
        val out = ByteArray(RESUME_REQUEST_BYTES)
        sessionId.copyInto(out, 0)
        putU32(out, SID_BYTES, offset)
        return out
    }

    fun parseResumeRequest(data: ByteArray): Header? {
        if (data.size != RESUME_REQUEST_BYTES) return null
        return Header(data.copyOfRange(0, SID_BYTES), getU32(data, SID_BYTES), 0, 0)
    }

    private fun putU32(out: ByteArray, at: Int, v: Long) {
        out[at] = (v and 0xFF).toByte()
        out[at + 1] = ((v shr 8) and 0xFF).toByte()
        out[at + 2] = ((v shr 16) and 0xFF).toByte()
        out[at + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun getU32(data: ByteArray, at: Int): Long =
        (data[at].toLong() and 0xFF) or ((data[at + 1].toLong() and 0xFF) shl 8) or
            ((data[at + 2].toLong() and 0xFF) shl 16) or
            ((data[at + 3].toLong() and 0xFF) shl 24)

    /** CRC-32 (IEEE 802.3, reflected, polynomial 0xEDB88320). */
    fun crc32(data: ByteArray): Long = crc32Update(0L, data)

    /**
     * Incremental CRC-32 over a running register. The register is inverted on
     * entry and on exit, so chaining two calls equals one call over the
     * concatenation - the same contract as `op2_crc32_update`.
     */
    fun crc32Update(crc: Long, data: ByteArray): Long {
        var c = (crc.inv()) and 0xFFFFFFFFL
        for (b in data) {
            c = c xor (b.toLong() and 0xFF)
            for (i in 0 until 8) {
                c = if (c and 1L != 0L) (c shr 1) xor 0xEDB88320L else c shr 1
            }
        }
        return (c.inv()) and 0xFFFFFFFFL
    }
}
