package com.foreverjukebox.app.visualization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SpectrumStripTest {

    @Test
    fun barRangesAreAscendingNonOverlappingAndInBounds() {
        val ranges = buildBarBinRanges(barCount = 40, binCount = 1024, sampleRate = 48000)

        assertEquals(40, ranges.size)
        ranges.forEachIndexed { i, range ->
            assertTrue(range.first <= range.last)
            assertTrue(range.last < 1024)
            if (i > 0) assertEquals(ranges[i - 1].last + 1, range.first)
        }
    }

    @Test
    fun higherBarsSpanMoreBinsOnTheLogScale() {
        val ranges = buildBarBinRanges(barCount = 40, binCount = 1024, sampleRate = 48000)

        assertTrue(ranges[38].count() > ranges[1].count())
    }

    @Test
    fun topBarEndsNearSixteenKilohertz() {
        val ranges = buildBarBinRanges(barCount = 24, binCount = 1024, sampleRate = 44100)

        // 16 kHz at 44.1 kHz over 1024 bins: round(16000 / 22050 * 1024) = 743.
        assertEquals(743, ranges.last().last)
    }

    @Test
    fun barCountIsOnePerSixteenDpWithinTwentyFourToSixtyFour() {
        assertEquals(24, barCountForWidth(375f))
        assertEquals(50, barCountForWidth(800f))
        assertEquals(64, barCountForWidth(1920f))
    }

    @Test
    fun levelsAttackAtOnceAndReleaseInSteps() {
        val bars = SpectrumBarLevels()
        val bytes = IntArray(1024)

        bytes.fill(255)
        bars.update(bytes, barCount = 24, sampleRate = 44100)
        assertTrue(bars.levels.all { it == 1f })

        bytes.fill(0)
        bars.update(bytes, barCount = 24, sampleRate = 44100)
        assertTrue(bars.levels.all { abs(it - 0.93f) < 1e-6f })

        repeat(20) { bars.update(bytes, barCount = 24, sampleRate = 44100) }
        assertTrue(bars.levels.all { it == 0f })
    }

    @Test
    fun levelsTakeThePeakByteOfEachBar() {
        val bars = SpectrumBarLevels()
        val bytes = IntArray(1024)
        val ranges = buildBarBinRanges(barCount = 24, binCount = 1024, sampleRate = 44100)
        bytes[ranges[10].last] = 51

        bars.update(bytes, barCount = 24, sampleRate = 44100)

        assertEquals(0.2f, bars.levels[10], 1e-6f)
        assertEquals(0f, bars.levels[9], 0f)
    }

    @Test
    fun aNewBarCountStartsFromZeroLevels() {
        val bars = SpectrumBarLevels()
        val bytes = IntArray(1024) { 255 }
        bars.update(bytes, barCount = 24, sampleRate = 44100)

        bars.update(IntArray(1024), barCount = 30, sampleRate = 44100)

        assertEquals(30, bars.levels.size)
        assertTrue(bars.levels.all { it == 0f })
    }
}
