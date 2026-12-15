package com.openpin.protocol.stt

import com.openpin.protocol.PcmSink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.UUID

data class PcmTranscript(
    val sessionId: String,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val chunks: Long,
    val bytes: Long,
    val storedOffline: Boolean,
    val mode: String = "dictation",
    val trigger: String = "button",
    val cues: List<SpeechCue> = emptyList(),
)

class SttPcmSink(
    private val adapter: SttAdapter,
    scope: CoroutineScope,
    private val onTranscript: suspend (PcmTranscript) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onCaptureStarted: (String, String, String, Long) -> Unit = { _, _, _, _ -> },
    private val language: () -> String = { "ru" },
    private val canTranscribe: () -> Boolean = { true },
    private val onCommandSkipped: (String) -> Unit = {},
    private val onFinalizing: (String, Boolean) -> Unit = { _, _ -> },
    private val onCaptureEnded: (String, String?) -> Unit = { _, _ -> },
) : PcmSink {
    private sealed interface Event {
        data object Gap : Event
        data class Start(
            val id: String,
            val time: Long,
            val mode: String,
            val trigger: String,
        ) : Event
        data class Audio(val pcm: ByteArray) : Event
        data class End(
            val id: String?,
            val time: Long,
            val storedOffline: Boolean,
            val reason: String?,
        ) : Event
    }

    // BLE callbacks cannot suspend; a single consumer preserves start/PCM/end order.
    private val events = Channel<Event>(Channel.UNLIMITED)
    private var session: Event.Start? = null
    private var incomplete = false
    private var started = false
    private var failed = false
    private var chunks = 0L
    private var bytes = 0L

    init {
        scope.launch {
            try {
                for (event in events) {
                    try {
                        consume(event)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                        onError(e)
                    }
                }
            } finally {
                events.cancel()
            }
        }
    }

    override fun onSessionStart(sessionId: String?) {
        onSessionStart(sessionId, null, null)
    }

    override fun onSessionStart(sessionId: String?, mode: String?, trigger: String?) {
        events.trySend(Event.Start(
            sessionId ?: UUID.randomUUID().toString(),
            clock(),
            mode ?: "dictation",
            trigger ?: "button",
        ))
    }

    override fun onPcm(pcm: ByteArray) {
        events.trySend(Event.Audio(pcm.copyOf()))
    }

    override fun onGap(lostFrames: Long) { events.trySend(Event.Gap) }

    override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
        events.trySend(Event.End(sessionId, clock(), storedOffline, reason))
    }

    private suspend fun consume(event: Event) {
        when (event) {
            Event.Gap -> incomplete = true
            is Event.Start -> {
                incomplete = false
                session = event
                chunks = 0
                bytes = 0
                started = false
                failed = !canTranscribe()
                onCaptureStarted(event.id, event.mode, event.trigger, event.time)
            }
            is Event.Audio -> {
                if (session == null || failed) return
                if (!started) {
                    adapter.startSession(lang = language())
                    started = true
                }
                adapter.pushAudio(event.pcm)
                chunks++
                bytes += event.pcm.size
            }
            is Event.End -> {
                val capture = session ?: return
                session = null
                val finalizing = started
                if (finalizing) onFinalizing(capture.id, true)
                onCaptureEnded(capture.id, event.reason)
                val command = capture.mode == "command"
                val complete = !incomplete && !event.storedOffline &&
                    event.reason == "button" && event.id == capture.id
                var delivered = false
                try {
                    if (!started) return
                    started = false
                    val result = adapter.endResult()
                    val text = result.text
                    if (failed || text.isBlank() || (command && !complete)) return
                    onTranscript(PcmTranscript(
                        capture.id, text, capture.time, event.time,
                        chunks, bytes, event.storedOffline, capture.mode, capture.trigger, result.cues,
                    ))
                    delivered = true
                } finally {
                    if (finalizing) onFinalizing(capture.id, false)
                    if (command && !delivered && !event.storedOffline &&
                        event.reason in listOf("button", "timeout")) onCommandSkipped(capture.id)
                }
            }
        }
    }
}
