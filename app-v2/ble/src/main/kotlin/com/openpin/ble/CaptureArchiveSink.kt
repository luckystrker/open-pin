package com.openpin.ble

import com.openpin.archive.SessionEntity
import com.openpin.protocol.PcmSink
import com.openpin.protocol.stt.Wav
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Keeps a local WAV copy of every live capture while forwarding the same PCM
 * to speech-to-text.
 *
 * The recording is written to app-private storage before the transcript is
 * known, so a provider outage (or no configured provider at all) cannot lose
 * the audio. The archive row is created at end-of-capture; the transcript
 * callback later updates the same row and keeps [SessionEntity.audioPath].
 */
class CaptureArchiveSink(
    private val delegate: PcmSink,
    private val directory: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val onSaved: (SessionEntity) -> Unit,
    private val onError: (Throwable) -> Unit,
) : PcmSink {

    private var sessionId: String? = null
    private var mode = "dictation"
    private var trigger = "button"
    private var startedAt = 0L
    private var chunks = 0L
    private var bytes = 0L
    private var file: BufferedOutputStream? = null
    private var path: String? = null

    override fun onSessionStart(sessionId: String?) {
        onSessionStart(sessionId, null, null)
    }

    override fun onSessionStart(sessionId: String?, mode: String?, trigger: String?) {
        closeFile()
        val id = sessionId?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) }
            ?: java.util.UUID.randomUUID().toString()
        this.sessionId = id
        this.mode = mode ?: "dictation"
        this.trigger = trigger ?: "button"
        startedAt = clock()
        chunks = 0
        bytes = 0
        try {
            directory.mkdirs()
            val target = File(directory, "$id.wav")
            path = target.absolutePath
            val out = BufferedOutputStream(FileOutputStream(target), 16 * 1024)
            out.write(Wav.wrap(ByteArray(0)))
            file = out
        } catch (e: Exception) {
            onError(e)
            file = null
            path = null
        }
        delegate.onSessionStart(id, mode, trigger)
    }

    override fun onPcm(pcm: ByteArray) {
        try {
            file?.write(pcm)
        } catch (e: Exception) {
            onError(e)
            closeFile()
            path = null
        }
        chunks++
        bytes += pcm.size
        delegate.onPcm(pcm)
    }

    override fun onGap(lostFrames: Long) = delegate.onGap(lostFrames)

    override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) {
        val id = this.sessionId
        val ended = clock()
        closeFile()
        if (bytes > 0 && path != null && id != null) {
            val entity = SessionEntity(
                id = id,
                deviceId = null,
                startedAtMs = startedAt,
                endedAtMs = ended,
                mode = mode,
                trigger = trigger,
                durationMs = ended - startedAt,
                chunks = chunks,
                storedOffline = false,
                synced = true,
                transcript = null,
                audioPath = path,
            )
            try {
                onSaved(entity)
            } catch (e: Exception) {
                onError(e)
            }
        } else if (bytes == 0L) {
            path?.let { runCatching { File(it).delete() } }
        }
        // The transcript callback only updates an existing archive row.
        delegate.onSessionEnd(id, reason, storedOffline)
        this.sessionId = null
        path = null
        chunks = 0
        bytes = 0
    }

    /** Patches the RIFF and data lengths, then closes the file. */
    private fun closeFile() {
        val out = file ?: return
        file = null
        try {
            out.flush()
            out.close()
            val target = path?.let { File(it) } ?: return
            if (!target.exists()) return
            RandomAccessFile(target, "rw").use { patch ->
                patch.seek(4)
                patch.write(le32((36 + bytes).toInt()))
                patch.seek(40)
                patch.write(le32(bytes.toInt()))
            }
        } catch (e: Exception) {
            runCatching { out.close() }
            path = null
            onError(e)
        }
    }

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value shr 8) and 0xFF).toByte(),
        ((value shr 16) and 0xFF).toByte(),
        ((value shr 24) and 0xFF).toByte(),
    )
}
