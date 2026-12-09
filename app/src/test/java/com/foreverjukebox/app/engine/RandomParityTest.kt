package com.foreverjukebox.app.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class RandomParityTest {

    @Test
    fun seededModeMatchesExpectedWebSequenceForSeed1337() {
        val rng = createRng(RandomMode.Seeded, seed = 1337)
        val expected = listOf(
            0.184411832597,
            0.189989251317,
            0.810471992241,
            0.643748822156,
            0.430774615612
        )
        for (value in expected) {
            assertEquals(value, rng(), 1e-12)
        }
    }

    @Test
    fun deterministicModeMatchesExpectedWebSequenceForSeed1337() {
        val rng = createRng(RandomMode.Deterministic, seed = 1337)
        val expected = listOf(
            0.184411832597,
            0.189989251317,
            0.810471992241,
            0.643748822156,
            0.430774615612
        )
        for (value in expected) {
            assertEquals(value, rng(), 1e-12)
        }
    }

    @Test
    fun peekableRngReturnsTheWrappedSequenceWhateverWasPeeked() {
        val reference = createRng(RandomMode.Seeded, seed = 99)
        val expected = List(40) { reference() }
        val peekable = PeekableRng(createRng(RandomMode.Seeded, seed = 99))
        val actual = List(40) { i ->
            if (i % 3 == 0) peekable.peek(i % 7)
            peekable.next()
        }
        assertEquals(expected, actual)
    }

    @Test
    fun peekableRngPeeksTheValueNextReturnsAtThatOffset() {
        val reference = createRng(RandomMode.Seeded, seed = 5)
        val expected = List(6) { reference() }
        val peekable = PeekableRng(createRng(RandomMode.Seeded, seed = 5))
        assertEquals(expected[3], peekable.peek(3), 0.0)
        assertEquals(expected[0], peekable.peek(0), 0.0)
        assertEquals(expected[0], peekable.next(), 0.0)
        assertEquals(expected[1], peekable.peek(0), 0.0)
        assertEquals(expected[5], peekable.peek(4), 0.0)
        assertEquals(expected.drop(1), List(5) { peekable.next() })
    }

    @Test
    fun peekableRngDrawsNothingFromTheWrappedRngUntilAsked() {
        var draws = 0
        val peekable = PeekableRng {
            draws += 1
            draws.toDouble()
        }
        assertEquals(0, draws)
        assertEquals(3.0, peekable.peek(2), 0.0)
        assertEquals(3, draws)
        assertEquals(1.0, peekable.next(), 0.0)
        assertEquals(3, draws)
    }
}
