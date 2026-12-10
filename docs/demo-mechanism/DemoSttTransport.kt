package com.openpin.ble

import com.openpin.protocol.stt.SttEvent
import com.openpin.protocol.stt.SttStream
import com.openpin.protocol.stt.SttTransport
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * A scripted speech-to-text provider for the demo mode.
 *
 * It emits the same event sequence a streaming provider would - partials while
 * audio arrives, then a final transcript - so the live caption panel shows real
 * app output without a network call.
 */
class DemoSttTransport : SttTransport {

    private val words = listOf(
        "we", "agreed", "to", "move", "the", "design", "review", "to",
        "thursday", "morning",
    )
    private var index = 0
    private var sent = 0

    override suspend fun openStream(lang: String, sampleRate: Int): SttStream {
        index = 0
        sent = 0
        val events = MutableSharedFlow<SttEvent>(replay = 32, extraBufferCapacity = 32)
        return object : SttStream {
            override val events: Flow<SttEvent> = events.asSharedFlow()
            override suspend fun send(pcm: ByteArray) {
                // one word per ~2.5 s of audio, so partials build up like a
                // real streaming provider instead of all at once
                if (++sent % 350 == 0 && index < words.size) {
                    index++
                    events.tryEmit(
                        SttEvent.Partial(words.take(index).joinToString(" "), false)
                    )
                }
            }

            override suspend fun close(): String {
                val text = words.joinToString(" ")
                events.tryEmit(SttEvent.Final(text))
                return text
            }
        }
    }

    override suspend fun transcribeBatch(wav: ByteArray, lang: String): String =
        words.joinToString(" ")
}
