package com.openpin.protocol.stt

import kotlinx.coroutines.flow.Flow

/**
 * Streaming speech-to-text adapter.
 *
 * The capability flag is explicit configuration, never a guess: a provider is
 * either declared to support streaming or it is not. When a streaming session
 * cannot be opened the adapter falls back to batch and says so through
 * [SttEvent.Mode], so the UI can show "live" versus "after recording"
 * instead of silently degrading.
 */
enum class SttCapability { STREAMING, BATCH }

sealed interface SttEvent {
    /** Live caption; [stable] marks a partial that will not change any more. */
    data class Partial(val text: String, val stable: Boolean) : SttEvent

    data class Final(val text: String) : SttEvent

    data class Error(val code: String, val recoverable: Boolean) : SttEvent

    /** Emitted when the adapter changes mode, e.g. a streaming fallback. */
    data class Mode(val capability: SttCapability, val reason: String) : SttEvent
}

data class SpeechCue(val offsetMs: Long, val text: String)
data class SpeechResult(val text: String, val cues: List<SpeechCue> = emptyList())

interface SttAdapter {
    /** The provider capability declared in configuration. */
    val capability: SttCapability

    suspend fun startSession(lang: String = "ru", sampleRate: Int = 16000)

    /** Live chunks when streaming, buffered when batch. */
    suspend fun pushAudio(pcm: ByteArray)

    val events: Flow<SttEvent>

    /** The final transcript; empty when nothing was recognised. */
    suspend fun endSession(): String
    suspend fun endResult(): SpeechResult = SpeechResult(endSession())
}

/** One open streaming session with a provider. */
interface SttStream {
    suspend fun send(pcm: ByteArray)
    val events: Flow<SttEvent>
    /** Close the stream and return the final transcript. */
    suspend fun close(): String
}

/** The provider side of the adapter; implemented over HTTP in `:ble`. */
interface SttTransport {
    suspend fun openStream(lang: String, sampleRate: Int): SttStream

    /** Upload a whole recording; [wav] is a complete RIFF/WAVE file. */
    suspend fun transcribeBatch(wav: ByteArray, lang: String): String
}
