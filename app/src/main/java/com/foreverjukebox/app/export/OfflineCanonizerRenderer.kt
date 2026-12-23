package com.foreverjukebox.app.export

import com.foreverjukebox.app.autocanonizer.CanonizerRenderPlan
import com.foreverjukebox.app.autocanonizer.CanonizerRenderSegment
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.yield

/**
 * Mixes a planned canon from the track's own PCM, one chunk at a time, so memory use does not
 * grow with the track. [readSource] fills the buffer with interleaved PCM from a source frame on,
 * and with silence past the end of the track.
 */
class OfflineCanonizerRenderer(
    private val plan: CanonizerRenderPlan,
    private val sampleRate: Int,
    private val channelCount: Int,
    private val readSource: (startFrame: Long, buffer: ShortArray, frames: Int) -> Unit
) {
    private val source = ShortArray(CHUNK_FRAMES * channelCount)
    private val mix = FloatArray(CHUNK_FRAMES * channelCount)
    private val output = ShortArray(CHUNK_FRAMES * channelCount)

    /** Feeds the whole canon to [onPcmChunk] as interleaved 16-bit PCM. */
    suspend fun render(
        onPcmChunk: (buffer: ShortArray, frames: Int) -> Unit,
        onProgress: (renderedFrames: Long, totalFrames: Long) -> Unit
    ) {
        val totalFrames = frameAt(plan.durationSeconds)
        var chunkStart = 0L
        while (chunkStart < totalFrames) {
            yield()
            val chunkEnd = min(chunkStart + CHUNK_FRAMES, totalFrames)
            mix.fill(0f)
            addSegment(plan.main, chunkStart, chunkEnd)
            plan.other.forEach { addSegment(it, chunkStart, chunkEnd) }
            val frames = (chunkEnd - chunkStart).toInt()
            for (sample in 0 until frames * channelCount) {
                output[sample] = mix[sample].roundToInt()
                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            onPcmChunk(output, frames)
            chunkStart = chunkEnd
            onProgress(chunkStart, totalFrames)
        }
    }

    private fun addSegment(segment: CanonizerRenderSegment, chunkStart: Long, chunkEnd: Long) {
        val start = maxOf(chunkStart, frameAt(segment.outputStart))
        val frames = (min(chunkEnd, frameAt(segment.outputEnd)) - start).toInt()
        if (frames <= 0) return
        readSource(start + frameAt(segment.sourceOffset), source, frames)
        val gain = segment.gain.toFloat()
        val mixStart = (start - chunkStart).toInt() * channelCount
        for (sample in 0 until frames * channelCount) {
            mix[mixStart + sample] += source[sample] * gain
        }
    }

    private fun frameAt(seconds: Double): Long = (seconds * sampleRate).roundToLong()

    private companion object {
        const val CHUNK_FRAMES = 8192
    }
}
