package com.openpin.protocol.audio

/**
 * IMA-ADPCM decoder, a direct port of `firmware-v2/core/op2_adpcm.c`.
 *
 * The on-flash offline format is one continuous ADPCM stream with the sample
 * 2k in the low nibble of byte k and the sample 2k+1 in the high nibble. The
 * predictor and step index start at zero for every session, exactly like the
 * firmware encoder, so a decoded session matches what the pin recorded.
 */
object Adpcm {

    private val STEP = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
        19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
        337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
        876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
        2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
        5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )

    private val INDEX_DELTA = intArrayOf(
        -1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8,
    )

    /** Decoded 16-bit samples, two per input byte. */
    fun decode(encoded: ByteArray): ShortArray {
        val out = ShortArray(encoded.size * 2)
        var predictor = 0
        var index = 0
        var n = 0
        for (b in encoded) {
            val low = b.toInt() and 0x0F
            predictor = step(predictor, index, low)
            index = clampIndex(index + INDEX_DELTA[low])
            out[n++] = predictor.toShort()

            val high = (b.toInt() shr 4) and 0x0F
            predictor = step(predictor, index, high)
            index = clampIndex(index + INDEX_DELTA[high])
            out[n++] = predictor.toShort()
        }
        return out
    }

    /** Decoded PCM as little-endian signed 16-bit bytes, ready for a WAV header. */
    fun decodeToPcm16Le(encoded: ByteArray): ByteArray {
        val samples = decode(encoded)
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = samples[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun step(predictor: Int, index: Int, nibble: Int): Int {
        val step = STEP[index]
        var diff = step shr 3
        if (nibble and 4 != 0) diff += step
        if (nibble and 2 != 0) diff += step shr 1
        if (nibble and 1 != 0) diff += step shr 2
        if (nibble and 8 != 0) diff = -diff
        val next = predictor + diff
        return when {
            next > 32767 -> 32767
            next < -32768 -> -32768
            else -> next
        }
    }

    private fun clampIndex(i: Int): Int = when {
        i < 0 -> 0
        i > STEP.size - 1 -> STEP.size - 1
        else -> i
    }
}
