package com.openpin.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import com.openpin.protocol.stt.SpeechResult
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** Pinned v4 streaming RNN-T export, formatted (e2e) head. ORT sessions are
 * shared, but every recording owns its recurrent tensors and decoder history. */
internal class GigaAm(directory: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val graphs = mutableListOf<OrtSession>()
    private val tokens = directory.resolve("tokens.e2e.txt").readLines().mapIndexed { i, line ->
        require(line.substringAfterLast(' ').toInt() == i)
        line.substringBeforeLast(' ').replace('▁', ' ')
    }
    private val frontend: OrtSession
    private val encoder: OrtSession
    private val decoder: OrtSession
    private val joint: OrtSession

    init {
        require(tokens.size == 1025 && tokens.last() == "<blk>")
        fun graph(name: String, threads: Int) = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            options.setInterOpNumThreads(1)
            options.addConfigEntry("session.intra_op.allow_spinning", "0")
            env.createSession(directory.resolve("v4_rnnt_640ms_$name.onnx").path, options)
                .also { graphs.add(it) }
        }
        try {
            frontend = graph("stream_frontend", 1)
            encoder = graph("stream_step.int8", 3)
            decoder = graph("e2e_decoder", 1)
            joint = graph("e2e_joint", 1)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override fun close() {
        graphs.forEach { it.close() }
        graphs.clear()
    }

    private fun tensor(values: FloatArray, vararg shape: Long) =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
    private fun number(value: Int, vararg shape: Long) =
        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(value.toLong())), shape)

    /** Feed native state outputs directly into the next step. Only zero-initial
     * states and the current frame inputs belong to this call. */
    private fun runStep(
        session: OrtSession,
        previous: OrtSession.Result?,
        vararg inputs: OnnxTensor,
    ): OrtSession.Result {
        val owned = inputs.toMutableList()
        try {
            val feed = mutableMapOf<String, OnnxTensor>()
            session.inputNames.forEachIndexed { index, name ->
                feed[name] = inputs.getOrNull(index) ?: previous?.get(index) as? OnnxTensor ?: run {
                    val shape = (session.inputInfo.getValue(name).info as TensorInfo).shape
                    // The predictor declares a dynamic batch. Each recording runs alone.
                    for (axis in shape.indices) if (shape[axis] == -1L) shape[axis] = 1
                    val zero = if (name == "position" || name == "cache_valid") number(0, 1)
                    else tensor(FloatArray(shape.fold(1) { n, d -> n * d.toInt() }), *shape)
                    owned.add(zero)
                    zero
                }
            }
            return session.run(feed)
        } finally {
            owned.forEach { it.close() }
        }
    }

    inner class Stream : AutoCloseable {
        private var front: OrtSession.Result? = null
        private var step: OrtSession.Result? = null
        private var prediction: OrtSession.Result? = null
        private var label = tokens.lastIndex
        private val transcript = StringBuilder()
        private val timeline = SpeechTimeline()
        private var elapsedMs = 0L
        private val mel = LogMel(::advance)
        var text = ""
            private set

        fun push(bytes: ByteArray, offset: Int = 0, end: Int = bytes.size) =
            mel.push(bytes, offset, end)

        fun finish(): SpeechResult {
            mel.flush()
            return SpeechResult(text, timeline.finish())
        }

        private fun advance(features: FloatArray, frames: Int) {
            val nextFront = runStep(frontend, front, tensor(features, 1, 64, 64), number(frames, 1))
            front?.close()
            front = nextFront
            val next = encode(nextFront)
            step?.close()
            step = next
            val out = next[0] as OnnxTensor
            val count = (next[1] as OnnxTensor).longBuffer[0].toInt()
            val stride = out.info.shape[2].toInt()
            check(out.info.shape[1] == 768L && count in 0..stride)
            val oldLength = transcript.length
            val values = out.floatBuffer
            for (frame in 0 until count) {
                val signal = FloatArray(768) { values[it * stride + frame] }
                // Map emissions to the current 10 ms mel hops, including the short tail.
                val time = elapsedMs + frame * frames * 10L / count
                tensor(signal, 1, 768, 1).use { decode(it, time) }
            }
            elapsedMs += frames * 10L
            if (oldLength != transcript.length) text = transcript.toString().trim()
        }

        private fun encode(front: OrtSession.Result): OrtSession.Result {
            // Only copy features and lengths. Keep the recurrent tensors native.
            val features = front[0] as OnnxTensor
            val lengths = front[1] as OnnxTensor
            return runStep(encoder, step,
                OnnxTensor.createTensor(env, features.floatBuffer, features.info.shape),
                OnnxTensor.createTensor(env, lengths.longBuffer, lengths.info.shape))
        }

        private var needsPrediction = true

        private fun decode(signal: OnnxTensor, timeMs: Long) {
            repeat(10) {
                if (needsPrediction) {
                    val next = runStep(decoder, prediction, number(label, 1, 1))
                    prediction?.close()
                    prediction = next
                    needsPrediction = false
                }
                val dec = (checkNotNull(prediction)[0] as OnnxTensor).floatBuffer
                val best = OnnxTensor.createTensor(env, dec, longArrayOf(1, 320, 1)).use { vector ->
                    joint.run(mapOf("enc" to signal, "dec" to vector)).use { result ->
                        val scores = (result[0] as OnnxTensor).floatBuffer
                        var winner = 0
                        for (i in 1 until scores.limit()) if (scores[i] > scores[winner]) winner = i
                        winner
                    }
                }
                if (best == tokens.lastIndex) return
                if (best != 0) {
                    transcript.append(tokens[best])
                    timeline.append(tokens[best], timeMs)
                }
                label = best
                needsPrediction = true
            }
        }

        override fun close() {
            prediction?.close()
            step?.close()
            front?.close()
            prediction = null
            step = null
            front = null
        }
    }
}
