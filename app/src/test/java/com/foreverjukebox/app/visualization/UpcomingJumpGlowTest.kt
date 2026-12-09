package com.foreverjukebox.app.visualization

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class UpcomingJumpGlowTest {
    @Test
    fun easesTheApproachLevelFromZeroAtTheReachToOneAtTheJump() {
        assertEquals(0f, approachLevel(12.0), 0f)
        assertEquals(0f, approachLevel(20.0), 0f)
        assertEquals(1f, approachLevel(0.0), 0f)
        assertEquals(1f, approachLevel(-1.0), 0f)
        assertEquals(0.25f, approachLevel(6.0), 1e-6f)
        var previous = -1f
        var beats = 12.0
        while (beats >= 0.0) {
            val level = approachLevel(beats)
            assertTrue(level >= previous)
            previous = level
            beats -= 0.5
        }
    }

    @Test
    fun strokesThreeWideningLayersAroundTheCore() {
        val level = approachLevel(4.0)
        val core = 1f + 2.5f * level
        val strokes = upcomingJumpGlowStrokes(level)
        assertEquals(listOf(core * 4f, core * 2f, core), strokes.map { it.second })
        assertEquals(listOf(0.12f * level, 0.3f * level, sqrt(level)), strokes.map { it.first })
    }

    @Test
    fun brightensThroughTheBeatByPhase() {
        assertEquals(approachLevel(4.0), upcomingJumpGlowLevel(fromIndex = 10, currentIndex = 6, phase = 0.0), 0f)
        assertEquals(approachLevel(3.5), upcomingJumpGlowLevel(fromIndex = 10, currentIndex = 6, phase = 0.5), 0f)
        assertEquals(1f, upcomingJumpGlowLevel(fromIndex = 10, currentIndex = 9, phase = 1.0), 0f)
    }

    @Test
    fun measuresTheBeatPhaseAndTreatsAZeroLengthBeatAsPlayedThrough() {
        assertEquals(1.0, beatPhase(elapsedMs = 0L, durationSeconds = 0.0), 0.0)
        assertEquals(0.5, beatPhase(elapsedMs = 250L, durationSeconds = 0.5), 1e-9)
        assertEquals(1.0, beatPhase(elapsedMs = 900L, durationSeconds = 0.5), 0.0)
        assertEquals(0.0, beatPhase(elapsedMs = -5L, durationSeconds = 0.5), 0.0)
    }

    @Test
    fun showsNothingPastTheJumpOrOutOfReach() {
        assertEquals(0f, upcomingJumpGlowLevel(fromIndex = 10, currentIndex = 11, phase = 0.0), 0f)
        assertEquals(0f, upcomingJumpGlowLevel(fromIndex = 10, currentIndex = 10, phase = 0.0), 0f)
        assertEquals(0f, upcomingJumpGlowLevel(fromIndex = 19, currentIndex = 0, phase = 0.5), 0f)
    }
}
