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
class AudioUplink(private val sink: PcmSink = PcmSink.Noop) {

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

    private var sessionOpen = false

    fun reset() {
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
        sessionOpen = false
    }

    /**
     * Feed one AA01 notification.
     *
     * @return true when the chunk was accepted and forwarded to the sink.
     */
    fun onNotify(payload: ByteArray, nowMs: Long): Boolean {
        val frame = Op2Frame.parse(payload) ?: return false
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
        if (frame.isFirst && !sessionOpen) {
            sessionOpen = true
            sink.onSessionStart(null)
        }
        sink.onPcm(frame.pcm)
        if (frame.isLast && sessionOpen) {
            sessionOpen = false
            sink.onSessionEnd(null, null, false)
        }
        updateRate(nowMs)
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
