package com.openpin.protocol.cloud

import com.openpin.protocol.Op2Envelope
import com.openpin.protocol.Op2Frame

/** The pin side of the TTS downlink. */
interface TtsLink {
    /** Control envelopes travel on AA02. */
    fun sendControl(json: String): Boolean

    /** One 244-byte frame on AA03, write-without-response. */
    fun writeChunk(frame: ByteArray): Boolean
}

/**
 * Pushes synthesised speech to the pin.
 *
 * The framing is the firmware's: 244-byte chunks of `[seq:u16][flags:u16]`
 * plus 240 bytes of 16 kHz s16le mono PCM, with the FIRST flag on the opening
 * chunk and the LAST flag on the closing one. `tts_start` goes out before the
 * first chunk and `tts_end` after the last; `ok` is omitted on a normal end,
 * because the pin reads an absent field as success.
 */
class TtsDownlink(private val link: TtsLink) {

    companion object {
        /** OpenAI raw speech is 24 kHz mono s16le. Average each 1.5-sample
         * interval into one 16 kHz sample before handing it to the pin. */
        fun from24kHz(input: ByteArray): ByteArray {
            require(input.size % 2 == 0) { "Truncated speech sample" }
            val out = ByteArray((input.size / 3) * 2)
            fun sample(i: Int) = (input[i].toInt() and 255) or (input[i + 1].toInt() shl 8)
            for (i in out.indices step 2) {
                val j = (i / 4) * 6
                val value = if (i % 4 == 0) (2 * sample(j) + sample(j + 2)) / 3
                    else (sample(j + 2) + 2 * sample(j + 4)) / 3
                out[i] = value.toByte()
                out[i + 1] = (value shr 8).toByte()
            }
            return out
        }
    }

    class Result(val chunks: Int, val bytes: Int, val started: Boolean, val ended: Boolean)

    fun play(playbackId: String, pcm: ByteArray, reason: String = "answer"): Result {
        val started = link.sendControl(Op2Envelope.ttsStart(playbackId, reason))
        if (!started) return Result(0, 0, false, false)
        var seq = 0
        var sent = 0
        var chunks = 0
        var ok = true
        while (sent < pcm.size || chunks == 0) {
            val end = minOf(sent + Op2Frame.PCM_BYTES, pcm.size)
            val body = ByteArray(Op2Frame.PCM_BYTES)
            pcm.copyInto(body, 0, sent, end)
            val flags = (if (chunks == 0) Op2Frame.FLAG_FIRST else 0) or
                (if (end >= pcm.size) Op2Frame.FLAG_LAST else 0)
            val frame = Op2Frame.build(seq and 0xFFFF, flags, body)
            if (!link.writeChunk(frame)) {
                ok = false
                break
            }
            seq++
            chunks++
            sent = end
            if (end >= pcm.size) break
        }
        val ended = link.sendControl(Op2Envelope.ttsEnd(playbackId, if (ok) null else false))
        return Result(chunks, sent, started, ended)
    }
}
