package com.foreverjukebox.app.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Rendered-output tap of a local player; every call is made from the main thread. */
interface SpectrumTap {
    /** Starts the tap; each call needs one [releaseSpectrumTap]. */
    fun acquireSpectrumTap()

    fun releaseSpectrumTap()

    /** Fills [out] with the latest mono output frames, oldest first; false until enough have played. */
    fun readSpectrumTap(out: FloatArray): Boolean

    fun getSampleRate(): Int
}

/**
 * Byte frequency data as the Web Audio AnalyserNode computes it: Blackman window, FFT,
 * magnitude / N, per-call smoothing over time, then dB from [MIN_DECIBELS] to [MAX_DECIBELS] as 0..255.
 */
class SpectrumAnalyzer(val fftSize: Int = DEFAULT_FFT_SIZE, private val smoothing: Float) {
    val binCount = fftSize / 2

    /** Time-domain input, oldest first; fill it before each [analyze]. */
    val samples = FloatArray(fftSize)

    /** Output of the last [analyze], 0..255 per bin. */
    val bytes = IntArray(binCount)

    private val window = FloatArray(fftSize) { blackman(it, fftSize) }
    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val smoothed = FloatArray(binCount)
    private val cosTable = FloatArray(fftSize / 2) { cos(2.0 * PI * it / fftSize).toFloat() }
    private val sinTable = FloatArray(fftSize / 2) { sin(2.0 * PI * it / fftSize).toFloat() }
    private val bitReversed = IntArray(fftSize) { reverseBits(it, Integer.numberOfTrailingZeros(fftSize)) }

    init {
        require(fftSize >= 2 && fftSize and (fftSize - 1) == 0) { "fftSize must be a power of two" }
    }

    fun analyze() {
        for (i in 0 until fftSize) {
            real[bitReversed[i]] = samples[i] * window[i]
            imag[i] = 0f
        }
        fft()
        val scale = 1f / fftSize
        val byteRange = MAX_DECIBELS - MIN_DECIBELS
        for (k in 0 until binCount) {
            val magnitude = sqrt(real[k] * real[k] + imag[k] * imag[k]) * scale
            val value = smoothing * smoothed[k] + (1f - smoothing) * magnitude
            smoothed[k] = if (value.isFinite()) value else 0f
            val decibels = 20f * log10(smoothed[k])
            val scaled = floor(BYTE_MAX * (decibels - MIN_DECIBELS) / byteRange)
            bytes[k] = scaled.coerceIn(0f, BYTE_MAX).toInt()
        }
    }

    /** Clears the smoothing history. */
    fun reset() {
        smoothed.fill(0f)
        bytes.fill(0)
    }

    // In-place iterative radix-2 FFT over [real]/[imag], input already in bit-reversed order.
    private fun fft() {
        var size = 2
        while (size <= fftSize) {
            val half = size / 2
            val step = fftSize / size
            var start = 0
            while (start < fftSize) {
                for (j in 0 until half) {
                    val wr = cosTable[j * step]
                    val wi = -sinTable[j * step]
                    val a = start + j
                    val b = a + half
                    val tr = real[b] * wr - imag[b] * wi
                    val ti = real[b] * wi + imag[b] * wr
                    real[b] = real[a] - tr
                    imag[b] = imag[a] - ti
                    real[a] += tr
                    imag[a] += ti
                }
                start += size
            }
            size *= 2
        }
    }

    companion object {
        private const val DEFAULT_FFT_SIZE = 2048
        internal const val MIN_DECIBELS = -100f
        internal const val MAX_DECIBELS = -30f
        internal const val BYTE_MAX = 255f
        private const val BLACKMAN_A0 = 0.42
        private const val BLACKMAN_A1 = 0.5
        private const val BLACKMAN_A2 = 0.08

        private fun blackman(i: Int, n: Int): Float {
            val x = 2.0 * PI * i / n
            return (BLACKMAN_A0 - BLACKMAN_A1 * cos(x) + BLACKMAN_A2 * cos(2.0 * x)).toFloat()
        }

        private fun reverseBits(value: Int, bits: Int): Int {
            var result = 0
            var v = value
            repeat(bits) {
                result = (result shl 1) or (v and 1)
                v = v shr 1
            }
            return result
        }
    }
}
