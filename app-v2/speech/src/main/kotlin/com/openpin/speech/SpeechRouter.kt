package com.openpin.speech

import com.openpin.protocol.stt.SpeechResult
import com.openpin.protocol.stt.SttAdapter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.stt.SttEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** One routing decision for the lifetime of a capture or WAV request. Switching
 * providers is blocked while work is in flight. Local failures never retry online. */
class SpeechRouter(
    private val scope: CoroutineScope,
    private val usePhone: () -> Boolean,
    private val phone: () -> SttAdapter,
    private val provider: () -> SttAdapter,
    private val phoneFile: suspend (ByteArray, String) -> SpeechResult,
    private val providerFile: suspend (ByteArray, String) -> String,
) : SttAdapter {
    private var requests = 0
    private var session: SttAdapter? = null
    private var observer: Job? = null
    override val events = MutableSharedFlow<SttEvent>(replay = 1, extraBufferCapacity = 16)
    override val capability: SttCapability get() = session?.capability ?: route().capability

    private fun route() = if (usePhone()) phone() else provider()

    @Synchronized
    fun configure(action: () -> Unit) {
        check(requests == 0) { "Speech session active" }
        action()
    }

    @Synchronized private fun begin() { requests++ }
    @Synchronized private fun done() { requests-- }

    suspend fun transcribe(wav: ByteArray, lang: String, phoneOnly: Boolean = false): SpeechResult {
        begin()
        try {
            if (usePhone()) return phoneFile(wav, lang)
            check(!phoneOnly) { "Phone mode required" }
            return SpeechResult(providerFile(wav, lang))
        } finally {
            done()
        }
    }

    override suspend fun startSession(lang: String, sampleRate: Int) {
        check(session == null)
        begin()
        try {
            val engine = route()
            engine.startSession(lang, sampleRate)
            session = engine
            observer = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                engine.events.collect { if (it !is SttEvent.Final) events.emit(it) }
            }
        } catch (e: Throwable) {
            done()
            throw e
        }
    }

    override suspend fun pushAudio(pcm: ByteArray) = checkNotNull(session).pushAudio(pcm)

    override suspend fun endSession(): String = endResult().text

    override suspend fun endResult(): SpeechResult {
        val engine = session ?: return SpeechResult("")
        session = null
        try {
            val result = engine.endResult()
            observer?.cancelAndJoin()
            events.emit(SttEvent.Final(result.text))
            return result
        } finally {
            observer?.cancel()
            observer = null
            done()
        }
    }
}
