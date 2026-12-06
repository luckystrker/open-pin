package com.openpin.protocol

/**
 * Link parameters and the degrade rule, byte-for-byte with
 * `firmware-v2/core/op2_link.h`.
 *
 * Live 16 kHz PCM uplink needs LE 2M PHY, DLE 251, ATT MTU 247 (notify payload
 * 244), a 15 ms connection interval, slave latency 0 during capture and a 4 s
 * supervision timeout. If the negotiated MTU is below 247 or only the 1M PHY
 * is available, the link cannot carry 32 kB/s: the pin routes the capture to
 * the offline path and notifies `link_degraded`, so the phone must expect
 * offline buffering rather than live audio.
 */
object Op2Link {

    const val MTU_REQUIRED = 247
    const val NOTIFY_PAYLOAD_MAX = MTU_REQUIRED - 3
    const val DLE_OCTETS = 251
    const val DLE_TIME_US = 2120
    const val CONN_INTERVAL_UNITS = 12
    const val CONN_LATENCY = 0
    const val SUPERVISION_UNITS = 400

    enum class DegradeReason { NONE, MTU_SMALL, PHY_1M }

    data class Params(
        val mtu: Int,
        val dleOctets: Int = 0,
        val phy2m: Boolean = false,
    )

    /** The reason the link cannot carry live audio, or [DegradeReason.NONE]. */
    fun eval(p: Params): DegradeReason = when {
        p.mtu < MTU_REQUIRED -> DegradeReason.MTU_SMALL
        !p.phy2m -> DegradeReason.PHY_1M
        else -> DegradeReason.NONE
    }

    /** `mtu_<n>` / `phy_1m` / `""` - the `reason` field of `link_degraded`. */
    fun reasonString(p: Params, reason: DegradeReason = eval(p)): String =
        when (reason) {
            DegradeReason.MTU_SMALL -> "mtu_${p.mtu}"
            DegradeReason.PHY_1M -> "phy_1m"
            DegradeReason.NONE -> ""
        }

    /** True when [bytes] fit the negotiated MTU (MTU - 3). */
    fun notifyFits(p: Params, bytes: Int): Boolean =
        p.mtu >= 4 && bytes <= p.mtu - 3

    /** True when the link can carry live audio. */
    fun liveAudioPossible(p: Params): Boolean = eval(p) == DegradeReason.NONE
}
