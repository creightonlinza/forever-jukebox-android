package com.foreverjukebox.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class SpectrumAnalyzerTest {

    @Test
    fun matchesAWindowedDirectDftScaledAsAnalyserBytes() {
        val size = 64
        val analyzer = SpectrumAnalyzer(fftSize = size, smoothing = 0f)
        val random = Random(7)
        for (i in 0 until size) analyzer.samples[i] = random.nextFloat() * 2f - 1f
        val input = analyzer.samples.copyOf()

        analyzer.analyze()

        assertBytesClose(referenceBytes(input, previous = null, smoothing = 0.0), analyzer.bytes)
    }

    @Test
    fun smoothingBlendsWithThePreviousCall() {
        val size = 64
        val analyzer = SpectrumAnalyzer(fftSize = size, smoothing = 0.65f)
        val first = FloatArray(size) { sin(2.0 * PI * 5 * it / size).toFloat() }
        first.copyInto(analyzer.samples)
        analyzer.analyze()
        analyzer.samples.fill(0f)

        analyzer.analyze()

        val expected = referenceBytes(FloatArray(size), previous = magnitudes(first, 0.65), smoothing = 0.65)
        assertBytesClose(expected, analyzer.bytes)
    }

    @Test
    fun fullScaleSinePeaksAtItsBin() {
        val analyzer = SpectrumAnalyzer(smoothing = 0f)
        val bin = 100
        for (i in 0 until analyzer.fftSize) {
            analyzer.samples[i] = sin(2.0 * PI * bin * i / analyzer.fftSize).toFloat()
        }
        analyzer.analyze()
        assertEquals(255, analyzer.bytes[bin])
        assertTrue(analyzer.bytes[bin + 20] < 100)
    }

    @Test
    fun resetDropsTheSmoothingHistory() {
        val analyzer = SpectrumAnalyzer(smoothing = 0.9f)
        for (i in 0 until analyzer.fftSize) analyzer.samples[i] = sin(0.3 * i).toFloat()
        analyzer.analyze()

        analyzer.reset()
        analyzer.samples.fill(0f)
        analyzer.analyze()

        assertTrue(analyzer.bytes.all { it == 0 })
    }

    // Float FFT against a double DFT: a value on a byte boundary may floor one step apart.
    private fun assertBytesClose(expected: IntArray, actual: IntArray) {
        assertEquals(expected.size, actual.size)
        expected.indices.forEach { k ->
            assertTrue("bin $k: ${expected[k]} vs ${actual[k]}", abs(expected[k] - actual[k]) <= 1)
        }
        assertTrue(expected.any { it > 0 })
    }

    private fun magnitudes(input: FloatArray, previousWeight: Double, previous: DoubleArray? = null): DoubleArray {
        val n = input.size
        return DoubleArray(n / 2) { k ->
            var re = 0.0
            var im = 0.0
            for (i in 0 until n) {
                val windowed = input[i] * blackman(i, n)
                re += windowed * cos(2.0 * PI * k * i / n)
                im -= windowed * sin(2.0 * PI * k * i / n)
            }
            val magnitude = sqrt(re * re + im * im) / n
            previousWeight * (previous?.get(k) ?: 0.0) + (1.0 - previousWeight) * magnitude
        }
    }

    private fun referenceBytes(input: FloatArray, previous: DoubleArray?, smoothing: Double): IntArray {
        val smoothed = magnitudes(input, smoothing, previous)
        return IntArray(smoothed.size) { k ->
            if (smoothed[k] <= 0.0) return@IntArray 0
            val decibels = 20.0 * log10(smoothed[k])
            val minDb = SpectrumAnalyzer.MIN_DECIBELS.toDouble()
            val range = SpectrumAnalyzer.MAX_DECIBELS - SpectrumAnalyzer.MIN_DECIBELS
            floor(255.0 * (decibels - minDb) / range).coerceIn(0.0, 255.0).toInt()
        }
    }

    private fun blackman(i: Int, n: Int): Double {
        val x = 2.0 * PI * i / n
        return 0.42 - 0.5 * cos(x) + 0.08 * cos(2.0 * x)
    }
}
