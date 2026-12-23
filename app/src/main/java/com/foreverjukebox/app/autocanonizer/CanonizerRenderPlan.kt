package com.foreverjukebox.app.autocanonizer

import kotlin.math.abs

/** Share of the mix given to the main voice; the other voice gets the rest. */
const val CANONIZER_MASTER_BLEND = 0.55

/** Seconds the other voice may drift from the main beats before it resyncs. */
const val CANONIZER_MAX_SKEW_DELTA = 0.05

/** One stretch of a voice at a fixed gain; the source position is output time plus [sourceOffset]. */
data class CanonizerRenderSegment(
    val outputStart: Double,
    val duration: Double,
    val sourceOffset: Double,
    val gain: Double
) {
    val outputEnd: Double get() = outputStart + duration
}

data class CanonizerRenderPlan(
    val durationSeconds: Double,
    val main: CanonizerRenderSegment,
    val other: List<CanonizerRenderSegment>
)

/**
 * One pass of the canon from the first beat, timed as [BufferedAutocanonizerPlayer] plays it on an
 * exact clock. Matches the web app's `planCanonizerRender`, except that the other voice runs on
 * through the final beat, as it does in this app's playback. Null without beats.
 */
fun planCanonizerRender(beats: List<AutocanonizerBeat>, finishOutSong: Boolean): CanonizerRenderPlan? {
    if (beats.isEmpty()) return null
    val mainOffset = beats.first().start
    val other = mutableListOf<CanonizerRenderSegment>()
    var time = 0.0
    var otherOffset = beats[beats.first().otherIndex].start
    var skew = 0.0

    // [clockOffset] belongs to the voice whose position times the beat.
    fun playOther(beat: AutocanonizerBeat, clockOffset: Double) {
        val duration = (beat.start + beat.duration - (time + clockOffset)).coerceAtLeast(0.0)
        other += CanonizerRenderSegment(
            outputStart = time,
            duration = duration,
            sourceOffset = otherOffset,
            gain = (1.0 - CANONIZER_MASTER_BLEND) * beat.otherGain.coerceIn(0.0, 1.0)
        )
        time += duration
    }

    // Finishing out stops the main voice as the final beat begins.
    val mainBeats = if (finishOutSong) beats.dropLast(1) else beats
    var previous: AutocanonizerBeat? = null
    for (beat in mainBeats) {
        val partner = beats[beat.otherIndex]
        if (previous != null && beat.nextIndex != null &&
            (beats[previous.otherIndex].nextIndex != beat.otherIndex || abs(skew) > CANONIZER_MAX_SKEW_DELTA)
        ) {
            skew = 0.0
            otherOffset = partner.start - time
        }
        skew += beat.duration - partner.duration
        playOther(beat, mainOffset)
        previous = beat
    }
    val main = CanonizerRenderSegment(
        outputStart = 0.0,
        duration = time,
        sourceOffset = mainOffset,
        gain = CANONIZER_MASTER_BLEND
    )

    if (finishOutSong) {
        // The other voice alone plays on, from where it is, to the end of the track.
        for (beat in beats.drop(beats.last().otherIndex)) {
            playOther(beat, otherOffset)
        }
    }

    return CanonizerRenderPlan(durationSeconds = time, main = main, other = other)
}
