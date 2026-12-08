package com.openpin.protocol.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AdpcmTest {

    private fun hex(s: String): ByteArray =
        ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    /**
     * Vector produced by the firmware's own encoder/decoder
     * (`firmware-v2/core/op2_adpcm.c`) for 16 samples. If the Kotlin decoder
     * drifts, offline archive playback stops matching the pin.
     */
    @Test
    fun decodesTheFirmwareVector() {
        val decoded = Adpcm.decode(hex("707ff7f78399f7f7"))
        assertEquals(16, decoded.size)
        assertArrayEquals(
            shortArrayOf(
                0, 11, -19, 44, 180, -113, 518, -839,
                519, 343, -137, -573, 1414, -2846, 6285, -13293,
            ),
            decoded,
        )
    }

    @Test
    fun emptyInputProducesNoSamples() {
        assertEquals(0, Adpcm.decode(ByteArray(0)).size)
        assertEquals(0, Adpcm.decodeToPcm16Le(ByteArray(0)).size)
    }

    @Test
    fun pcmOutputIsLittleEndian() {
        val pcm = Adpcm.decodeToPcm16Le(hex("707ff7f7"))
        // first decoded sample is 0; second is 11 -> 0b 00
        assertEquals(0, pcm[0].toInt())
        assertEquals(0, pcm[1].toInt())
        assertEquals(11, pcm[2].toInt())
        assertEquals(0, pcm[3].toInt())
    }
}
