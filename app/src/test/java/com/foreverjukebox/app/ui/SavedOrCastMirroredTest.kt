package com.foreverjukebox.app.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SavedOrCastMirroredTest {

    @Test
    fun emitsTheSavedValueAtStart() = runTest(UnconfinedTestDispatcher()) {
        val applied = mutableListOf<Boolean>()
        val job = launch { MutableStateFlow(true).savedOrCastMirrored(MutableStateFlow(false)).collect(applied::add) }

        assertEquals(listOf(true), applied)
        job.cancel()
    }

    @Test
    fun aRepeatOfTheSavedValueIsNotAppliedAgain() = runTest(UnconfinedTestDispatcher()) {
        // A write to another preference key emits every saved value again.
        val saved = MutableSharedFlow<Boolean>()
        val applied = mutableListOf<Boolean>()
        val job = launch { saved.savedOrCastMirrored(MutableStateFlow(true)).collect(applied::add) }

        saved.emit(false)
        saved.emit(false)
        saved.emit(false)

        assertEquals(listOf(false), applied)
        job.cancel()
    }

    @Test
    fun aChangedSavedValueIsApplied() = runTest(UnconfinedTestDispatcher()) {
        val saved = MutableSharedFlow<Int>()
        val applied = mutableListOf<Int>()
        val job = launch { saved.savedOrCastMirrored(MutableStateFlow(true)).collect(applied::add) }

        saved.emit(1)
        saved.emit(4)

        assertEquals(listOf(1, 4), applied)
        job.cancel()
    }

    @Test
    fun theSavedValueReturnsWhenACastSessionStartsOrEnds() = runTest(UnconfinedTestDispatcher()) {
        val casting = MutableStateFlow(false)
        val applied = mutableListOf<Boolean>()
        val job = launch { MutableStateFlow(false).savedOrCastMirrored(casting).collect(applied::add) }

        casting.value = true
        casting.value = false

        assertEquals(listOf(false, false, false), applied)
        job.cancel()
    }

    @Test
    fun aRepeatOfTheCastingValueDoesNotApplyTheSavedValue() = runTest(UnconfinedTestDispatcher()) {
        // Every state update emits isCasting again.
        val casting = MutableSharedFlow<Boolean>()
        val applied = mutableListOf<Boolean>()
        val job = launch { MutableStateFlow(true).savedOrCastMirrored(casting).collect(applied::add) }

        casting.emit(true)
        casting.emit(true)

        assertEquals(listOf(true), applied)
        job.cancel()
    }
}
