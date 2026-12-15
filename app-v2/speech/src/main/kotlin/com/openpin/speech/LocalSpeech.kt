package com.openpin.speech

import com.openpin.protocol.stt.SpeechResult
import com.openpin.protocol.stt.SttAdapter
import com.openpin.protocol.stt.SttCapability
import com.openpin.protocol.stt.SttEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Shared weights, independent stream state. No networking or cloud fallback.
 * Calls originate on the hub's IO workers. Never queue archive work on BLE. */
class LocalSpeech(private val files: ModelFiles, private val scope: CoroutineScope) : SttAdapter {
    override val capability = SttCapability.STREAMING
    override val events = MutableSharedFlow<SttEvent>(replay = 1, extraBufferCapacity = 8)
    private var model: GigaAm? = null
    private var live: GigaAm.Stream? = null
    private var last = ""
    private var active = 0
    private var idle: Job? = null

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion {
            // All hub workers have stopped, including any interrupted capture.
            live?.let(::release)
            live = null
            unload()
        }
    }

    @Synchronized
    private fun acquire(): GigaAm.Stream {
        idle?.cancel()
        val instance = model ?: try {
            GigaAm(files.verifiedDirectory()).also { model = it }
        } catch (e: LinkageError) {
            throw IllegalStateException("ONNX Runtime unavailable", e)
        }
        active++
        return instance.Stream()
    }

    @Synchronized
    private fun release(stream: GigaAm.Stream) {
        stream.close()
        if (--active == 0) idle = scope.launch {
            delay(60_000)
            synchronized(this@LocalSpeech) {
                if (active == 0) unload()
            }
        }
    }

    @Synchronized
    fun unload() {
        check(active == 0)
        idle?.cancel()
        idle = null
        model?.close()
        model = null
    }

    override suspend fun startSession(lang: String, sampleRate: Int) {
        require(sampleRate == 16000)
        live?.let(::release)
        live = null
        last = ""
        events.tryEmit(SttEvent.Partial("", false))
        live = acquire()
    }

    override suspend fun pushAudio(pcm: ByteArray) {
        val session = checkNotNull(live)
        try {
            session.push(pcm)
            val text = session.text
            if (text != last) {
                last = text
                events.tryEmit(SttEvent.Partial(text, false))
            }
        } catch (e: Exception) {
            live = null
            release(session)
            events.tryEmit(SttEvent.Partial("", false))
            throw e
        }
    }

    override suspend fun endSession(): String = endResult().text

    override suspend fun endResult(): SpeechResult {
        val session = live ?: return SpeechResult("")
        live = null
        return try {
            session.finish().also { events.tryEmit(SttEvent.Final(it.text)) }
        } catch (e: Exception) {
            events.tryEmit(SttEvent.Partial("", false))
            throw e
        } finally {
            release(session)
        }
    }

    /** The archive and sync paths both produce canonical 44-byte PCM WAV headers. */
    suspend fun transcribe(wav: ByteArray): SpeechResult {
        val header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        require(wav.size > 44 && wav.size % 2 == 0 &&
            header.getInt(0) == 0x46464952 && header.getInt(8) == 0x45564157 &&
            header.getInt(12) == 0x20746d66 && header.getInt(16) == 16 &&
            header.getInt(20) == 0x00010001 && header.getInt(24) == 16000 &&
            header.getShort(34).toInt() == 16 && header.getInt(36) == 0x61746164 &&
            header.getInt(40) == wav.size - 44) { "Expected 16 kHz mono PCM WAV" }
        val session = acquire()
        try {
            for (offset in 44 until wav.size step 20480) {
                currentCoroutineContext().ensureActive()
                session.push(wav, offset, minOf(offset + 20480, wav.size))
            }
            return session.finish()
        } finally {
            release(session)
        }
    }
}
