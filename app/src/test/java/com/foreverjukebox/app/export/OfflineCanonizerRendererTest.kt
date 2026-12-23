package com.foreverjukebox.app.export

import com.foreverjukebox.app.autocanonizer.CanonizerRenderPlan
import com.foreverjukebox.app.autocanonizer.CanonizerRenderSegment
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCanonizerRendererTest {

    @Test
    fun sumsTheVoicesAtTheirGains() {
        val plan = CanonizerRenderPlan(
            durationSeconds = 2.0,
            main = segment(0.0, 2.0, 0.0, 0.5),
            other = listOf(segment(0.0, 1.0, 2.0, 0.25), segment(1.0, 1.0, -1.0, 0.5))
        )

        val rendered = render(plan, makeSource(2000, 4000, 8000))

        assertEquals(2 * SAMPLE_RATE * CHANNELS, rendered.size)
        assertEquals(listOf(3000, -1500), frameAt(rendered, 0.5))
        assertEquals(listOf(3000, -1500), frameAt(rendered, 1.5))
        assertEquals(listOf(3000, -1500), frameAt(rendered, 0.0))
    }

    @Test
    fun changesSegmentOnTheExactFrame() {
        val plan = CanonizerRenderPlan(
            durationSeconds = 2.0,
            main = segment(0.0, 0.0, 0.0, 0.5),
            other = listOf(segment(0.0, 1.0, 0.0, 0.5), segment(1.0, 1.0, 1.0, 1.0))
        )

        val rendered = render(plan, makeSource(2000, 2000, 6000))

        assertEquals(1000, rendered[(SAMPLE_RATE - 1) * CHANNELS].toInt())
        assertEquals(6000, rendered[SAMPLE_RATE * CHANNELS].toInt())
    }

    @Test
    fun mixesLongOutputInBoundedChunksAndReportsProgress() {
        val seconds = 3
        val plan = CanonizerRenderPlan(
            durationSeconds = seconds.toDouble(),
            main = segment(0.0, seconds.toDouble(), 0.0, 0.5),
            other = emptyList()
        )
        val chunkFrames = mutableListOf<Int>()
        val progress = mutableListOf<Long>()

        val rendered = render(
            plan,
            makeSource(*IntArray(seconds) { it * 1000 }),
            onChunk = chunkFrames::add,
            onProgress = progress::add
        )

        assertTrue(chunkFrames.size > 1)
        assertTrue(chunkFrames.all { it <= 8192 })
        assertEquals(seconds.toLong() * SAMPLE_RATE, progress.last())
        for (second in 0 until seconds) {
            assertEquals(listOf(second * 500, second * -250), frameAt(rendered, second + 0.5))
        }
    }

    private fun segment(outputStart: Double, duration: Double, sourceOffset: Double, gain: Double) =
        CanonizerRenderSegment(outputStart, duration, sourceOffset, gain)

    // One second per value: left carries the value, right carries its negative half.
    private fun makeSource(vararg values: Int): ShortArray {
        return ShortArray(values.size * SAMPLE_RATE * CHANNELS) { sample ->
            val value = values[sample / CHANNELS / SAMPLE_RATE]
            (if (sample % CHANNELS == 0) value else -value / 2).toShort()
        }
    }

    private fun frameAt(pcm: ShortArray, seconds: Double): List<Int> {
        val start = Math.round(seconds * SAMPLE_RATE).toInt() * CHANNELS
        return (0 until CHANNELS).map { pcm[start + it].toInt() }
    }

    private fun render(
        plan: CanonizerRenderPlan,
        source: ShortArray,
        onChunk: (frames: Int) -> Unit = {},
        onProgress: (renderedFrames: Long) -> Unit = {}
    ): ShortArray {
        val rendered = mutableListOf<Short>()
        runTest {
            OfflineCanonizerRenderer(plan, SAMPLE_RATE, CHANNELS) { startFrame, buffer, frames ->
                for (sample in 0 until frames * CHANNELS) {
                    buffer[sample] = source[startFrame.toInt() * CHANNELS + sample]
                }
            }.render(
                onPcmChunk = { buffer, frames ->
                    onChunk(frames)
                    for (sample in 0 until frames * CHANNELS) rendered += buffer[sample]
                },
                onProgress = { frames, _ -> onProgress(frames) }
            )
        }
        return rendered.toShortArray()
    }

    private companion object {
        const val SAMPLE_RATE = 8000
        const val CHANNELS = 2
    }
}
