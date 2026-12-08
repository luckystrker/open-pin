package com.openpin.protocol

/**
 * Where reassembled uplink PCM goes.
 *
 * The next stage plugs a streaming speech-to-text adapter in here; this stage
 * only guarantees that the bytes are 16 kHz, 16-bit, little-endian, mono and
 * that every gap is reported.
 */
interface PcmSink {

    /** 16 kHz s16le mono, one 7.5 ms chunk (240 bytes) unless stated otherwise. */
    fun onPcm(pcm: ByteArray)

    /** A gap was detected before this chunk; [lostFrames] chunks never arrived. */
    fun onGap(lostFrames: Long)

    /** The pin signalled the start of a capture session. */
    fun onSessionStart(sessionId: String?)

    /**
     * The richer form: the pin also says whether the button press was a
     * dictation or a command and what triggered it. Implementations that only
     * care about the id keep overriding [onSessionStart].
     */
    fun onSessionStart(sessionId: String?, mode: String?, trigger: String?) =
        onSessionStart(sessionId)

    /** The pin signalled the end of a capture session. */
    fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean)

    /** A sink that drops everything, used until the next stage is wired in. */
    object Noop : PcmSink {
        override fun onPcm(pcm: ByteArray) = Unit
        override fun onGap(lostFrames: Long) = Unit
        override fun onSessionStart(sessionId: String?) = Unit
        override fun onSessionEnd(sessionId: String?, reason: String?, storedOffline: Boolean) = Unit
    }
}

/**
 * Uplink audio reassembly: 244-byte notify chunks in, PCM and gap reports out.
 *
 * The chunk layout and the sequence semantics are the firmware's: a forward
 * jump is a gap and is counted, a backward jump is a duplicate and is dropped.
 * The firmware also sets a GAP flag on the first frame after a loss; both
 * signals are surfaced so the next stage can decide what to do.
 */
class AudioUplink(sink: PcmSink = PcmSink.Noop) {

    /** Replaced when the cloud speech configuration changes. */
    var sink: PcmSink = sink
        set(value) {
            field = value
        }

    private val tracker = Op2SeqTracker()

    var chunks: Long = 0
        private set
    var bytes: Long = 0
        private set
    var droppedFrames: Long = 0
        private set
    var gapEvents: Long = 0
        private set
    var duplicates: Long = 0
        private set
    var overrunEvents: Long = 0
        private set

    /** Notify rate over the last second, for the link-quality readout. */
    var notifyRateHz: Double = 0.0
        private set
    private var windowStartMs = -1L
    private var windowCount = 0

    var recording: Boolean = false
        private set
    var sessionId: String? = null
        private set
    var sessionMode: String? = null
        private set
    var sessionTrigger: String? = null
        private set
    private var controlStarted = false
    private var acceptingFrames = true

    fun startSession(
        sessionId: String?,
        mode: String? = null,
        trigger: String? = null,
    ) {
        val id = sessionId?.takeIf { it.isNotEmpty() }
        if (recording) {
            if (this.sessionId == null || id == null || this.sessionId == id) {
                this.sessionId = this.sessionId ?: id
                if (mode != null) this.sessionMode = mode
                if (trigger != null) this.sessionTrigger = trigger
                controlStarted = true
                return
            }
            endSession(this.sessionId, "superseded")
        } else if (id != null && this.sessionId == id) {
            return
        }
        openSession(id, fromControl = true, mode = mode, trigger = trigger)
    }

    fun endSession(sessionId: String?, reason: String? = null, storedOffline: Boolean = false) {
        val id = sessionId?.takeIf { it.isNotEmpty() }
        if (!recording || (this.sessionId != null && this.sessionId != id)) return
        this.sessionId = this.sessionId ?: id
        recording = false
        acceptingFrames = false
        sink.onSessionEnd(this.sessionId, reason, storedOffline)
    }

    fun disconnect() {
        endSession(sessionId, "disconnected")
        sessionId = null
        sessionMode = null
        sessionTrigger = null
        controlStarted = false
        acceptingFrames = false
    }

    fun reset() {
        endSession(sessionId, "reset")
        resetCapture()
        sessionId = null
        sessionMode = null
        sessionTrigger = null
        controlStarted = false
        acceptingFrames = true
    }

    private fun openSession(
        id: String?,
        fromControl: Boolean,
        mode: String? = null,
        trigger: String? = null,
    ) {
        resetCapture()
        sessionId = id
        sessionMode = mode
        sessionTrigger = trigger
        recording = true
        controlStarted = fromControl
        acceptingFrames = true
        sink.onSessionStart(id, mode, trigger)
    }

    private fun resetCapture() {
        tracker.reset()
        chunks = 0
        bytes = 0
        droppedFrames = 0
        gapEvents = 0
        duplicates = 0
        overrunEvents = 0
        notifyRateHz = 0.0
        windowStartMs = -1L
        windowCount = 0
    }

    /**
     * Feed one AA01 notification.
     *
     * @return true when the chunk was accepted and forwarded to the sink.
     */
    fun onNotify(payload: ByteArray, nowMs: Long): Boolean {
        val frame = Op2Frame.parse(payload) ?: return false
        if (frame.isFirst && !recording && !controlStarted) openSession(null, fromControl = false)
        if (!acceptingFrames) return false
        val gapsBefore = tracker.gapEvents
        val lostBefore = tracker.lostFrames
        val inOrder = tracker.accept(frame.seq)
        if (!inOrder) {
            duplicates = tracker.duplicates
            droppedFrames = tracker.lostFrames + tracker.duplicates
            return false
        }
        chunks++
        bytes += frame.pcm.size
        gapEvents = tracker.gapEvents
        duplicates = tracker.duplicates
        droppedFrames = tracker.lostFrames + tracker.duplicates
        if (frame.overrun) overrunEvents++

        val newGap = tracker.gapEvents > gapsBefore || frame.hasGap
        if (newGap) {
            sink.onGap(tracker.lostFrames - lostBefore)
        }
        sink.onPcm(frame.pcm)
        updateRate(nowMs)
        // Control-owned sessions wait for AUDIO_END to preserve the reason and offline flag.
        if (frame.isLast && recording && !controlStarted) {
            endSession(sessionId, storedOffline = frame.offline)
        }
        return true
    }

    /** Total frames the pin produced that never arrived, plus duplicates. */
    fun lostFrames(): Long = tracker.lostFrames

    fun duplicateFrames(): Long = tracker.duplicates

    private fun updateRate(nowMs: Long) {
        if (windowStartMs < 0L) {
            windowStartMs = nowMs
            windowCount = 0
        }
        windowCount++
        val elapsed = nowMs - windowStartMs
        if (elapsed >= 1000L) {
            notifyRateHz = windowCount * 1000.0 / elapsed
            windowStartMs = nowMs
            windowCount = 0
        }
    }
}
