package com.openpin.speech

import com.openpin.protocol.stt.SpeechCue

/** RNN-T emits word pieces after hearing speech. Include a short lead-in for
 * playback. Only break at word boundaries, never in the middle of a token. */
internal class SpeechTimeline {
    private val cues = mutableListOf<SpeechCue>()
    private val phrase = StringBuilder()
    private var start = 0L
    private var last = 0L

    fun append(piece: String, timeMs: Long) {
        if (piece.isEmpty()) return
        if (piece.first().isWhitespace() && phrase.isNotEmpty() &&
            (phrase.last() in ".!?" || timeMs - last >= 800 || timeMs - start >= 5000) &&
            timeMs - start >= 500) flush()
        if (phrase.isEmpty()) {
            if (piece.isBlank()) return
            start = timeMs
        }
        phrase.append(piece)
        last = timeMs
    }

    private fun flush() {
        val text = phrase.toString().trim()
        if (text.isNotEmpty()) cues.add(SpeechCue((start - 480L).coerceAtLeast(0L), text))
        phrase.clear()
    }

    fun finish(): List<SpeechCue> {
        flush()
        return cues.toList()
    }
}
