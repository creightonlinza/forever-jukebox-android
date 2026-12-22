package com.foreverjukebox.app.local

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

// finish() returns the backing array itself only when it is exactly full, which exposes the capacity.
class FloatArrayAccumulatorTest {
    private fun accumulator(initialCapacity: Int, maxSize: Int) =
        FloatArrayAccumulator(initialCapacity, maxSize) { throw AudioTooLargeException("too long") }

    private fun FloatArrayAccumulator.addRange(count: Int) = repeat(count) { add(size().toFloat()) }

    @Test
    fun growsByDoublingUnderTheCap() {
        val samples = accumulator(initialCapacity = 2, maxSize = 1_000)
        samples.addRange(5)
        assertNotSame(samples.finish(), samples.finish())

        samples.addRange(3)
        assertSame(samples.finish(), samples.finish())
        assertArrayEquals(FloatArray(8) { it.toFloat() }, samples.finish(), 0f)
    }

    @Test
    fun growthStopsAtTheCapThenThrowsTooLarge() {
        val samples = accumulator(initialCapacity = 4, maxSize = 6)
        samples.addRange(6)
        assertSame(samples.finish(), samples.finish())

        assertThrows(AudioTooLargeException::class.java) { samples.add(6f) }
        assertEquals(6, samples.size())
    }

    @Test
    fun initialCapacityIsClampedToTheCap() {
        val samples = accumulator(initialCapacity = 100, maxSize = 3)
        samples.addRange(3)
        assertSame(samples.finish(), samples.finish())
    }
}
