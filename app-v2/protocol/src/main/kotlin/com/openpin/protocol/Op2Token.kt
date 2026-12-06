package com.openpin.protocol

/**
 * The 32-byte app token and the gate around it, mirroring
 * `firmware-v2/core/op2_bond.h`.
 *
 * The token is written to AA06 over an encrypted link and must be presented
 * again in every `hello`. The pin has no display and no keyboard, so pairing
 * is LE Secure Connections with Just Works and offers no MITM protection; the
 * firmware does not claim any and neither does this module.
 */
object Op2Token {

    const val BYTES = 32
    const val HEX_LEN = BYTES * 2
    const val PAIRING_WINDOW_MS = 60_000L
    const val FACTORY_HOLD_MS = 10_000L

    private const val HEX = "0123456789abcdef"

    fun hexEncode(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v shr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    /** Decode exactly [outLen] bytes from a hex string; null when malformed. */
    fun hexDecode(text: String, outLen: Int = BYTES): ByteArray? {
        if (text.length != outLen * 2) return null
        val out = ByteArray(outLen)
        for (i in 0 until outLen) {
            val hi = hexValue(text[i * 2])
            val lo = hexValue(text[i * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /** Constant-time comparison, so a mismatch cannot be probed byte by byte. */
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }

    /**
     * The `hello` gate, byte-for-byte with `op2_bond_hello_ok`.
     *
     * @return [HelloGate.OK] when the session may start, [HelloGate.PENDING]
     *   when the pin has no token yet (capture stays locked until one is
     *   written to AA06 and presented again), [HelloGate.REJECTED] on a
     *   mismatch or a missing token on a provisioned pin.
     */
    enum class HelloGate { OK, PENDING, REJECTED }

    fun helloGate(provisioned: ByteArray?, presented: ByteArray?): HelloGate {
        if (provisioned == null) {
            return HelloGate.PENDING
        }
        if (presented == null || presented.size != BYTES) return HelloGate.REJECTED
        return if (constantTimeEquals(provisioned, presented)) HelloGate.OK
        else HelloGate.REJECTED
    }

    /** 16 raw bytes <-> a 36-character lowercase uuid4 string. */
    fun uuidToString(sid: ByteArray): String {
        require(sid.size == 16) { "session id must be 16 bytes" }
        val hex = hexEncode(sid)
        return buildString(36) {
            append(hex, 0, 8).append('-')
            append(hex, 8, 12).append('-')
            append(hex, 12, 16).append('-')
            append(hex, 16, 20).append('-')
            append(hex, 20, 32)
        }
    }

    fun uuidFromString(text: String): ByteArray? {
        if (text.length != 36) return null
        val sb = StringBuilder(32)
        for (i in text.indices) {
            val c = text[i]
            if (c == '-') {
                if (i != 8 && i != 13 && i != 18 && i != 23) return null
                continue
            }
            if (hexValue(c) < 0) return null
            sb.append(c)
        }
        if (sb.length != 32) return null
        return hexDecode(sb.toString(), 16)
    }
}
