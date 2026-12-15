package com.openpin.protocol

/**
 * The 16-byte status struct on AA04, byte-for-byte with
 * `firmware-v2/core/op2_status.h`.
 *
 * ```
 * off 0   state:u8          0 idle, 1 capturing, 2 waiting, 3 playing,
 *                            4 confirm_wait, 5 syncing, 6 error
 * off 1   battery_mv:u16
 * off 3   battery_pct:u8
 * off 4   buffer_used_pct:u8
 * off 5   flags:u8          bit0 bonded, bit1 charging, bit2 led_ok, bit3 link_2m, bit4 authenticated
 * off 6   fw_major:u8
 * off 7   fw_minor:u8
 * off 8   uptime_s:u32
 * off 12  reserved:u16
 * off 14  pad:u16 (always 0)
 * ```
 *
 * The named fields sum to 14 bytes while the contract line says 16; the two
 * trailing bytes are zero padding, exactly as the firmware packs them.
 */
object Op2Status {

    const val BYTES = 16

    const val OFF_STATE = 0
    const val OFF_BATTERY_MV = 1
    const val OFF_BATTERY_PCT = 3
    const val OFF_BUFFER_PCT = 4
    const val OFF_FLAGS = 5
    const val OFF_FW_MAJOR = 6
    const val OFF_FW_MINOR = 7
    const val OFF_UPTIME_S = 8
    const val OFF_RESERVED = 12
    const val OFF_PAD = 14

    const val FLAG_BONDED = 0x01
    const val FLAG_CHARGING = 0x02
    const val FLAG_LED_OK = 0x04
    const val FLAG_LINK_2M = 0x08
    const val FLAG_AUTHED = 0x10

    enum class State(val code: Int) {
        IDLE(0),
        CAPTURING(1),
        WAITING(2),
        PLAYING(3),
        CONFIRM_WAIT(4),
        SYNCING(5),
        ERROR(6),
        UNKNOWN(-1);

        companion object {
            fun fromCode(code: Int): State = values().firstOrNull { it.code == code }
                ?: UNKNOWN
        }
    }

    data class Status(
        val state: State,
        val batteryMv: Int,
        val batteryPct: Int,
        val bufferUsedPct: Int,
        val flags: Int,
        val fwMajor: Int,
        val fwMinor: Int,
        val uptimeS: Long,
        val reserved: Int = 0,
    ) {
        val bonded: Boolean get() = flags and FLAG_BONDED != 0
        val authenticated: Boolean get() = flags and FLAG_AUTHED != 0
        val charging: Boolean get() = flags and FLAG_CHARGING != 0
        val ledOk: Boolean get() = flags and FLAG_LED_OK != 0
        val link2m: Boolean get() = flags and FLAG_LINK_2M != 0
        val firmware: String get() = "$fwMajor.$fwMinor"
    }

    fun pack(s: Status): ByteArray {
        val out = ByteArray(BYTES)
        out[OFF_STATE] = s.state.code.toByte()
        out[OFF_BATTERY_MV] = (s.batteryMv and 0xFF).toByte()
        out[OFF_BATTERY_MV + 1] = ((s.batteryMv shr 8) and 0xFF).toByte()
        out[OFF_BATTERY_PCT] = s.batteryPct.toByte()
        out[OFF_BUFFER_PCT] = s.bufferUsedPct.toByte()
        out[OFF_FLAGS] = s.flags.toByte()
        out[OFF_FW_MAJOR] = s.fwMajor.toByte()
        out[OFF_FW_MINOR] = s.fwMinor.toByte()
        for (i in 0 until 4) {
            out[OFF_UPTIME_S + i] = ((s.uptimeS shr (8 * i)) and 0xFF).toByte()
        }
        out[OFF_RESERVED] = (s.reserved and 0xFF).toByte()
        out[OFF_RESERVED + 1] = ((s.reserved shr 8) and 0xFF).toByte()
        // off 14..15 stay zero
        return out
    }

    /** Unpack 16 bytes; null when the buffer is the wrong size. */
    fun unpack(data: ByteArray): Status? {
        if (data.size != BYTES) return null
        fun u8(off: Int) = data[off].toInt() and 0xFF
        fun u16(off: Int) = u8(off) or (u8(off + 1) shl 8)
        fun u32(off: Int): Long = (u8(off).toLong()) or (u8(off + 1).toLong() shl 8) or
            (u8(off + 2).toLong() shl 16) or (u8(off + 3).toLong() shl 24)
        return Status(
            state = State.fromCode(u8(OFF_STATE)),
            batteryMv = u16(OFF_BATTERY_MV),
            batteryPct = u8(OFF_BATTERY_PCT),
            bufferUsedPct = u8(OFF_BUFFER_PCT),
            flags = u8(OFF_FLAGS),
            fwMajor = u8(OFF_FW_MAJOR),
            fwMinor = u8(OFF_FW_MINOR),
            uptimeS = u32(OFF_UPTIME_S),
            reserved = u16(OFF_RESERVED),
        )
    }
}
