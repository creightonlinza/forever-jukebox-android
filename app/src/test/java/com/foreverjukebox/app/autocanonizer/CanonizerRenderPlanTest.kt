package com.foreverjukebox.app.autocanonizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The first four cases are those of the web app's `canonizerRenderPlan.test.ts`. */
class CanonizerRenderPlanTest {

    @Test
    fun returnsNullWithoutBeats() {
        assertNull(planCanonizerRender(emptyList(), finishOutSong = false))
    }

    @Test
    fun plansOnePassOfBothVoicesWhenNotFinishingOut() {
        val beats = makeBeats(2.0, listOf(1.0, 1.0, 1.0, 1.0), listOf(2, 3, 0, 1))
        beats[1].otherGain = 0.5
        beats[2].otherGain = 0.5

        val plan = plan(beats, finishOutSong = false)

        assertEquals(4.0, plan.durationSeconds, TOLERANCE)
        assertSegments(listOf(plan.main), segment(0.0, 4.0, 2.0, 0.55))
        // The other voice runs on through sequential partners and restarts at the jump.
        assertSegments(
            plan.other,
            segment(0.0, 1.0, 4.0, 0.45),
            segment(1.0, 1.0, 4.0, 0.225),
            segment(2.0, 1.0, 0.0, 0.225),
            segment(3.0, 1.0, 0.0, 0.45)
        )
    }

    @Test
    fun endsTheMainVoiceAtTheFinalBeatAndPlaysTheOtherVoiceOut() {
        val beats = makeBeats(2.0, listOf(1.0, 1.0, 1.0, 1.0), listOf(2, 3, 0, 1))
        beats[1].otherGain = 0.5

        val plan = plan(beats, finishOutSong = true)

        assertEquals(6.0, plan.durationSeconds, TOLERANCE)
        assertSegments(listOf(plan.main), segment(0.0, 3.0, 2.0, 0.55))
        assertSegments(
            plan.other,
            segment(0.0, 1.0, 4.0, 0.45),
            segment(1.0, 1.0, 4.0, 0.225),
            segment(2.0, 1.0, 0.0, 0.45),
            // From the final beat's partner to the end of the track.
            segment(3.0, 1.0, 0.0, 0.225),
            segment(4.0, 1.0, 0.0, 0.45),
            segment(5.0, 1.0, 0.0, 0.45)
        )
    }

    @Test
    fun resyncsTheOtherVoiceOnceItDriftsPastTheSkewLimit() {
        val beats = makeBeats(0.0, listOf(1.0, 1.0, 1.0, 0.97, 0.97, 0.97), listOf(3, 4, 5, 3, 4, 5))

        val offsets = plan(beats, finishOutSong = false).other.map { it.sourceOffset }

        assertEquals(3.0, offsets[0], TOLERANCE)
        assertEquals(3.0, offsets[1], TOLERANCE)
        assertEquals(2.94, offsets[2], TOLERANCE)
    }

    @Test
    fun theOtherVoiceRunsOnThroughAFinalBeatWithAJump() {
        val beats = makeBeats(0.0, listOf(1.0, 1.0, 1.0, 1.0), listOf(1, 2, 3, 0))

        val plan = plan(beats, finishOutSong = false)

        assertEquals(listOf(1.0, 1.0, 1.0, 1.0), plan.other.map { it.sourceOffset })
    }

    @Test
    fun finishingOutPlaysOnFromWhereTheOtherVoiceIs() {
        // The other voice enters the final beat at 2 s, ahead of its partner beat 0.
        val beats = makeBeats(0.0, listOf(1.0, 1.0, 1.0, 1.0), listOf(3, 0, 1, 0))
        beats[2].otherGain = 0.5

        val plan = plan(beats, finishOutSong = true)

        assertEquals(5.0, plan.durationSeconds, TOLERANCE)
        assertSegments(
            plan.other.drop(3).filter { it.duration > 0.0 },
            segment(3.0, 1.0, -1.0, 0.225),
            segment(4.0, 1.0, -1.0, 0.45)
        )
    }

    @Test
    fun finishingOutASingleBeatPlaysOnlyTheOtherVoice() {
        val plan = plan(makeBeats(2.0, listOf(1.0), listOf(0)), finishOutSong = true)

        assertEquals(1.0, plan.durationSeconds, TOLERANCE)
        assertEquals(0.0, plan.main.duration, TOLERANCE)
        assertSegments(plan.other, segment(0.0, 1.0, 2.0, 0.45))
    }

    private fun plan(beats: List<AutocanonizerBeat>, finishOutSong: Boolean): CanonizerRenderPlan {
        return checkNotNull(planCanonizerRender(beats, finishOutSong))
    }

    // Contiguous linked beats; others[i] is the index beat i is paired with.
    private fun makeBeats(start: Double, durations: List<Double>, others: List<Int>): List<AutocanonizerBeat> {
        var cursor = start
        return durations.mapIndexed { index, duration ->
            AutocanonizerBeat(
                index = index,
                start = cursor,
                duration = duration,
                nextIndex = (index + 1).takeIf { it < durations.size },
                section = 0,
                indexInParent = index,
                overlappingSegments = emptyList(),
                otherIndex = others[index]
            ).also { cursor += duration }
        }
    }

    private fun segment(outputStart: Double, duration: Double, sourceOffset: Double, gain: Double) =
        CanonizerRenderSegment(outputStart, duration, sourceOffset, gain)

    private fun assertSegments(actual: List<CanonizerRenderSegment>, vararg expected: CanonizerRenderSegment) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (want, got) ->
            assertEquals(want.outputStart, got.outputStart, TOLERANCE)
            assertEquals(want.duration, got.duration, TOLERANCE)
            assertEquals(want.sourceOffset, got.sourceOffset, TOLERANCE)
            assertEquals(want.gain, got.gain, TOLERANCE)
        }
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
