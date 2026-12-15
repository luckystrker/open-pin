package com.openpin.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/** GigaAM v4. Periodic Hann, 320 samples, 160 hop, unnormalised power, HTK mel.
 * Accumulate 64 frames (640 ms) and retain only the half-window overlap. */
internal class LogMel(private val emit: (FloatArray, Int) -> Unit) {
    private val samples = FloatArray(320)
    private val block = FloatArray(64 * 64)
    private val power = FloatArray(161)
    private var filled = 0
    private var frames = 0

    fun push(bytes: ByteArray, offset: Int = 0, end: Int = bytes.size) {
        require((end - offset) % 2 == 0)
        for (i in offset until end step 2) {
            samples[filled++] = ((bytes[i].toInt() and 255) or (bytes[i+1].toInt() shl 8)) / 32768f
            if (filled == 320) {
                transform()
                samples.copyInto(samples, 0, 160, 320)
                filled = 160
                if (++frames == 64) flush()
            }
        }
    }

    fun flush() {
        if (frames > 0) emit(block, frames)
        block.fill(0f)
        frames = 0
    }

    private fun transform() {
        // Precomputed DFT avoids an extra native FFT dependency, ~5M MAC pairs/s.
        for (k in power.indices) {
            val a = real[k]
            val b = imag[k]
            var re = 0f
            var im = 0f
            for (i in samples.indices) {
                re += samples[i] * a[i]
                im += samples[i] * b[i]
            }
            power[k] = re * re + im * im
        }
        for (j in filters.indices) {
            var sum = 0f
            val filter = filters[j]
            for (k in power.indices) sum += power[k] * filter[k]
            block[j * 64 + frames] = ln(sum.coerceIn(1e-9f, 1e9f))
        }
    }

    companion object {
        private fun window(i: Int) = 0.5 - 0.5 * cos(2 * PI * i / 320)
        private val real = Array(161) { k ->
            FloatArray(320) { i -> (window(i) * cos(2 * PI * k * i / 320)).toFloat() }
        }
        private val imag = Array(161) { k ->
            FloatArray(320) { i -> (window(i) * sin(2 * PI * k * i / 320)).toFloat() }
        }
        private val hz = DoubleArray(66) { 700 * ((1 + 8000.0 / 700).pow(it / 65.0) - 1) }
        private val filters = Array(64) { j ->
            FloatArray(161) { k ->
                val f = 50.0 * k
                minOf((f - hz[j]) / (hz[j+1] - hz[j]), (hz[j+2] - f) / (hz[j+2] - hz[j+1]))
                    .coerceAtLeast(0.0).toFloat()
            }
        }
    }
}
