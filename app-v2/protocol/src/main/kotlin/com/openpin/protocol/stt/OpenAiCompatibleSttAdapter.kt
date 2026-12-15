package com.openpin.protocol.stt

import com.openpin.protocol.Op2Frame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The reference adapter: streaming when the provider declares it, batch
 * otherwise, with an explicit and visible fallback.
 *
 * Rules it keeps:
 *  - the capability flag comes from configuration and is never inferred;
 *  - a streaming failure falls back to batch and emits a [SttEvent.Mode] and a
 *    recoverable [SttEvent.Error], so the UI can say what happened;
 *  - a batch session buffers the audio and sends it once, at the end;
 *  - cancellation propagates and leaves no half-open session behind.
 */
class OpenAiCompatibleSttAdapter(
    private val transport: SttTransport,
    override val capability: SttCapability,
    private val scope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : SttAdapter {

    // replay keeps the current session's events for a screen that subscribes
    // after the session has started
    private val _events = MutableSharedFlow<SttEvent>(replay = 16, extraBufferCapacity = 64)
    override val events: Flow<SttEvent> = _events.asSharedFlow()

    private val lock = Mutex()
    private var stream: SttStream? = null
    private var forwarder: Job? = null
    private var buffer: java.io.ByteArrayOutputStream? = null
    private var sessionOpen = false
    private var language = "ru"
    private var effective: SttCapability = capability

    /** The mode actually in use; equals [capability] until a fallback happens. */
    val effectiveCapability: SttCapability get() = effective

    override suspend fun startSession(lang: String, sampleRate: Int) {
        lock.withLock {
            require(!sessionOpen) { "a session is already open" }
            language = lang
            effective = capability
            if (capability == SttCapability.STREAMING) {
                try {
                    val s = transport.openStream(lang, sampleRate)
                    stream = s
                    sessionOpen = true
                    // the provider's partials are the adapter's partials
                    forwarder = scope.launch { s.events.collect { _events.tryEmit(it) } }
                    return@withLock
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    effective = SttCapability.BATCH
                    _events.tryEmit(
                        SttEvent.Mode(SttCapability.BATCH, "streaming unavailable")
                    )
                    _events.tryEmit(
                        SttEvent.Error("STREAMING_UNAVAILABLE", recoverable = true)
                    )
                }
            }
            buffer = java.io.ByteArrayOutputStream()
            sessionOpen = true
        }
    }

    override suspend fun pushAudio(pcm: ByteArray) {
        val s = lock.withLock { stream }
        if (s != null) {
            s.send(pcm)
            return
        }
        val b = lock.withLock { buffer } ?: return
        synchronized(b) { b.write(pcm) }
    }

    override suspend fun endSession(): String {
        val (s, b, lang) = lock.withLock {
            val pair = Triple(stream, buffer, language)
            stream = null
            buffer = null
            sessionOpen = false
            forwarder?.cancel()
            forwarder = null
            pair
        }
        if (s != null) {
            return try {
                val text = s.close()
                _events.tryEmit(SttEvent.Final(text))
                text
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.tryEmit(SttEvent.Error("STREAM_CLOSE_FAILED", recoverable = true))
                ""
            }
        }
        val wav = b?.let { Wav.wrap(it.toByteArray()) } ?: return ""
        return try {
            val text = transport.transcribeBatch(wav, lang)
            _events.tryEmit(SttEvent.Final(text))
            text
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _events.tryEmit(SttEvent.Error("BATCH_FAILED", recoverable = false))
            ""
        }
    }

    /** Cancel without a final transcript; the session is closed cleanly. */
    suspend fun cancel() {
        val (s, b) = lock.withLock {
            val pair = stream to buffer
            stream = null
            buffer = null
            sessionOpen = false
            forwarder?.cancel()
            forwarder = null
            pair
        }
        s?.let { runCatching { it.close() } }
        b?.reset()
    }
}

/** Minimal RIFF/WAVE wrapper for 16 kHz, 16-bit, little-endian, mono PCM. */
object Wav {

    fun wrap(pcm: ByteArray, sampleRate: Int = Op2Frame.SAMPLE_RATE_HZ): ByteArray {
        val dataLen = pcm.size
        val out = ByteArray(44 + dataLen)
        fun ascii(at: Int, s: String) {
            for (i in s.indices) out[at + i] = s[i].code.toByte()
        }
        fun le32(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
            out[at + 2] = ((v shr 16) and 0xFF).toByte()
            out[at + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun le16(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = ((v shr 8) and 0xFF).toByte()
        }
        ascii(0, "RIFF")
        le32(4, 36 + dataLen)
        ascii(8, "WAVE")
        ascii(12, "fmt ")
        le32(16, 16)
        le16(20, 1)                      // PCM
        le16(22, 1)                      // mono
        le32(24, sampleRate)
        le32(28, sampleRate * 2)         // byte rate
        le16(32, 2)                      // block align
        le16(34, 16)                     // bits per sample
        ascii(36, "data")
        le32(40, dataLen)
        pcm.copyInto(out, 44)
        return out
    }
}
