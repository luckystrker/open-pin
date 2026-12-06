package com.openpin.protocol

/**
 * Uplink audio framing, byte-for-byte with `firmware-v2/core/op2_frame.h`.
 *
 * A notify payload is 244 bytes: `[seq:u16 LE][flags:u16 LE][240 B PCM]`.
 * 240 bytes is 120 samples, i.e. 7.5 ms of 16 kHz / 16-bit / mono audio, so a
 * healthy link delivers 133.3 notifications per second. The same framing is
 * reused on the TTS downlink characteristic.
 */
object Op2Frame {

    const val SAMPLE_RATE_HZ = 16000
    const val SAMPLE_BYTES = 2
    const val PCM_BYTES_PER_SECOND = SAMPLE_RATE_HZ * SAMPLE_BYTES
    const val NOTIFY_BYTES = 244
    const val HEADER_BYTES = 4
    const val PCM_BYTES = NOTIFY_BYTES - HEADER_BYTES
    const val CHUNK_SAMPLES = PCM_BYTES / SAMPLE_BYTES
    const val CHUNK_MICROS = 7500

    /** Frame flags (u16, little-endian). Unknown bits are ignored on receive. */
    const val FLAG_FIRST = 0x0001
    const val FLAG_LAST = 0x0002
    const val FLAG_GAP = 0x0004
    const val FLAG_OVERRUN = 0x0008
    const val FLAG_OFFLINE = 0x0010

    /** Build a 244-byte payload. [pcm] must be exactly [PCM_BYTES] long. */
    fun build(seq: Int, flags: Int, pcm: ByteArray): ByteArray {
        require(pcm.size == PCM_BYTES) { "pcm must be $PCM_BYTES bytes, got ${pcm.size}" }
        val out = ByteArray(NOTIFY_BYTES)
        out[0] = (seq and 0xFF).toByte()
        out[1] = ((seq shr 8) and 0xFF).toByte()
        out[2] = (flags and 0xFF).toByte()
        out[3] = ((flags shr 8) and 0xFF).toByte()
        pcm.copyInto(out, HEADER_BYTES)
        return out
    }

    /** Parse and validate a payload; null on a wrong size. */
    fun parse(data: ByteArray): Parsed? {
        if (data.size != NOTIFY_BYTES) return null
        val seq = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
        val flags = (data[2].toInt() and 0xFF) or ((data[3].toInt() and 0xFF) shl 8)
        return Parsed(seq, flags, data.copyOfRange(HEADER_BYTES, NOTIFY_BYTES))
    }

    class Parsed(val seq: Int, val flags: Int, val pcm: ByteArray) {
        val isFirst: Boolean get() = flags and FLAG_FIRST != 0
        val isLast: Boolean get() = flags and FLAG_LAST != 0
        val hasGap: Boolean get() = flags and FLAG_GAP != 0
        val overrun: Boolean get() = flags and FLAG_OVERRUN != 0
        val offline: Boolean get() = flags and FLAG_OFFLINE != 0
    }
}

/**
 * Sequence tracker with u16 wrap-around, mirroring `op2_seq_t`.
 *
 * The sender side takes the next sequence number and accumulates pending flag
 * bits; the receiver side accepts a sequence number and reports whether it was
 * in order. A forward jump counts as a gap, a backward jump as a duplicate and
 * is rejected.
 */
class Op2SeqTracker {

    private var started = false
    private var expected = 0
    private var pendingFlags = 0

    var frames: Long = 0
        private set
    var gapEvents: Long = 0
        private set
    var lostFrames: Long = 0
        private set
    var duplicates: Long = 0
        private set

    fun reset() {
        started = false
        expected = 0
        pendingFlags = 0
        frames = 0
        gapEvents = 0
        lostFrames = 0
        duplicates = 0
    }

    /** Sender: take the next sequence number and advance. */
    fun next(): Int {
        val seq = expected
        expected = (expected + 1) and 0xFFFF
        return seq
    }

    /** Sender: OR extra flag bits into the next frame. */
    fun addFlags(flags: Int) {
        pendingFlags = pendingFlags or (flags and 0xFFFF)
    }

    /** Sender: consume the pending flag bits. */
    fun takeFlags(): Int {
        val f = pendingFlags
        pendingFlags = 0
        return f
    }

    /**
     * Receiver: accept [seq]. Returns true when the frame is in order; a
     * forward jump is a gap (and the skipped frames are counted), a backward
     * jump is a duplicate and is rejected.
     */
    fun accept(seq: Int): Boolean {
        if (!started) {
            started = true
            expected = (seq + 1) and 0xFFFF
            frames++
            return true
        }
        val delta = (seq - expected) and 0xFFFF
        if (delta == 0) {
            expected = (seq + 1) and 0xFFFF
            frames++
            return true
        }
        // A forward jump is at most 0x7FFF ahead; anything larger is a
        // reorder or a duplicate, exactly like the firmware's half-range test.
        if (delta < 0x8000) {
            gapEvents++
            lostFrames += delta
            expected = (seq + 1) and 0xFFFF
            frames++
            return true
        }
        duplicates++
        return false
    }

    /** Expected next sequence number, exposed for the link-quality readout. */
    fun expectedNext(): Int = expected
}
