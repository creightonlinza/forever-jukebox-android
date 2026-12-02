package com.foreverjukebox.app.autocanonizer

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutocanonizerControllerTest {
    @Test
    fun startFailsWhenPlayerIsNotReady() = runTest {
        val player = FakeAutocanonizerPlayer(ready = false)
        val controller = AutocanonizerController(player, this)
        controller.setData(sampleData())

        val started = controller.startAtIndex(0)

        assertFalse(started)
        assertFalse(controller.isRunning())
    }

    @Test
    fun finishOutSongContinuesSecondarySequence() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val player = FakeAutocanonizerPlayer(ready = true)
        val controller = AutocanonizerController(player, scope)
        controller.setData(sampleData())
        controller.setFinishOutSong(true)

        val beats = mutableListOf<Int>()
        val cursorTimes = mutableListOf<AutocanonizerCursorTimes>()
        var ended = 0
        controller.setOnBeat { index, _, _, times ->
            beats.add(index)
            cursorTimes.add(times)
        }
        controller.setOnEnded {
            ended += 1
        }

        val started = controller.startAtIndex(3)
        scope.advanceUntilIdle()

        assertTrue(started)
        assertEquals(listOf(3, 1, 2, 3), beats)
        assertEquals(
            listOf(
                AutocanonizerCursorTimes(mainSeconds = 3.0, otherSeconds = 1.0),
                AutocanonizerCursorTimes(mainSeconds = 3.0, otherSeconds = 1.0),
                AutocanonizerCursorTimes(mainSeconds = 3.0, otherSeconds = 2.0),
                AutocanonizerCursorTimes(mainSeconds = 3.0, otherSeconds = 3.0)
            ),
            cursorTimes
        )
        assertEquals(1, ended)
    }

    @Test
    fun loopsBackToStartWhenFinishOutSongIsOff() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val player = FakeAutocanonizerPlayer(ready = true)
        val controller = AutocanonizerController(player, scope)
        controller.setData(sampleData())

        val beats = mutableListOf<Int>()
        var ended = 0
        controller.setOnBeat { index, _, _, _ ->
            beats.add(index)
        }
        controller.setOnEnded {
            ended += 1
        }

        val started = controller.startAtIndex(3)
        scope.testScheduler.advanceTimeBy(3)

        assertTrue(started)
        assertTrue(controller.isRunning())
        assertEquals(listOf(3, 0, 1), beats)
        assertEquals(0, ended)
        assertEquals(0, player.stopMainCalls)
        assertEquals(0, player.playOtherOnlyCalls)

        controller.stop()
    }

    @Test
    fun normalBeatEmitsMainAndOtherBeatStarts() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val controller = AutocanonizerController(
            player = FakeAutocanonizerPlayer(ready = true),
            scope = scope
        )
        controller.setData(sampleData())
        val cursorTimes = mutableListOf<AutocanonizerCursorTimes>()
        controller.setOnBeat { _, _, _, times ->
            cursorTimes.add(times)
        }

        val started = controller.startAtIndex(3)
        scope.testScheduler.advanceTimeBy(1)

        assertTrue(started)
        assertEquals(
            listOf(AutocanonizerCursorTimes(mainSeconds = 3.0, otherSeconds = 1.0)),
            cursorTimes
        )

        controller.stop()
    }

    @Test
    fun tracksTileColorOverridesForVisualization() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val player = FakeAutocanonizerPlayer(ready = true)
        val controller = AutocanonizerController(player, scope)
        controller.setData(sampleData())

        val started = controller.startAtIndex(0)
        scope.testScheduler.advanceTimeBy(4)

        assertTrue(started)
        val overrides = controller.getTileColorOverrides()
        assertTrue(overrides.isNotEmpty())
        assertEquals(AutocanonizerController.OTHER_TILE_COLOR_HEX, overrides[0])
        assertNotNull(overrides[3])

        controller.stop()
    }

    @Test
    fun tileColorOverridesAreReadableWhileTheTickLoopWrites() {
        val beatCount = 1500
        val beats = List(beatCount) { index ->
            AutocanonizerBeat(
                index = index,
                start = index.toDouble(),
                duration = 1.0,
                nextIndex = (index + 1).takeIf { it < beatCount },
                section = 0,
                indexInParent = index,
                overlappingSegments = emptyList(),
                otherIndex = index
            )
        }
        val scope = CoroutineScope(Dispatchers.Default)
        val controller = AutocanonizerController(FakeAutocanonizerPlayer(ready = true), scope)
        controller.setData(
            AutocanonizerData(
                beats = beats,
                trackDuration = beatCount.toDouble(),
                sections = listOf(AutocanonizerSection(0.0, beatCount.toDouble()))
            )
        )
        controller.setFinishOutSong(true)
        val ended = CountDownLatch(1)
        controller.setOnEnded { ended.countDown() }

        try {
            assertTrue(controller.startAtIndex(0))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
            while (ended.count > 0 && System.nanoTime() < deadline) {
                controller.getTileColorOverrides().toMap()
            }
            assertEquals(0L, ended.count)
            assertEquals(beatCount, controller.getTileColorOverrides().size)
        } finally {
            controller.stop()
            scope.cancel()
        }
    }

    @Test
    fun pauseAndResumeTogglesControllerState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val player = FakeAutocanonizerPlayer(ready = true)
        val controller = AutocanonizerController(player, scope)
        controller.setData(sampleData())

        val started = controller.startAtIndex(0)
        assertTrue(started)
        assertTrue(controller.isRunning())
        assertFalse(controller.isPaused())

        controller.pause()

        assertFalse(controller.isRunning())
        assertTrue(controller.isPaused())
        assertEquals(1, player.pauseCalls)

        val resumed = controller.resume()
        assertTrue(resumed)
        assertTrue(controller.isRunning())
        assertFalse(controller.isPaused())
        assertEquals(1, player.resumeCalls)

        controller.stop()
    }

    @Test
    fun fullResetClearsSyncedAudio() = runTest {
        val player = FakeAutocanonizerPlayer(ready = true)
        val controller = AutocanonizerController(player, this)
        controller.setData(sampleData())

        controller.reset()

        assertEquals(1, player.clearSyncedAudioCalls)
        assertFalse(controller.isReady())
    }

    private fun sampleData(): AutocanonizerData {
        val beats = listOf(
            AutocanonizerBeat(index = 0, start = 0.0, duration = 1.0, nextIndex = 1, section = 0, indexInParent = 0, overlappingSegments = emptyList(), otherIndex = 0),
            AutocanonizerBeat(index = 1, start = 1.0, duration = 1.0, nextIndex = 2, section = 0, indexInParent = 1, overlappingSegments = emptyList(), otherIndex = 1),
            AutocanonizerBeat(index = 2, start = 2.0, duration = 1.0, nextIndex = 3, section = 0, indexInParent = 2, overlappingSegments = emptyList(), otherIndex = 2),
            AutocanonizerBeat(index = 3, start = 3.0, duration = 1.0, nextIndex = null, section = 0, indexInParent = 3, overlappingSegments = emptyList(), otherIndex = 1)
        )
        return AutocanonizerData(
            beats = beats,
            trackDuration = 4.0,
            sections = listOf(AutocanonizerSection(0.0, 4.0))
        )
    }
}

private class FakeAutocanonizerPlayer(
    private val ready: Boolean
) : AutocanonizerPlayer {
    var pauseCalls = 0
    var resumeCalls = 0
    var clearSyncedAudioCalls = 0
    var stopMainCalls = 0
    var playOtherOnlyCalls = 0

    override fun isReady(): Boolean = ready

    override fun syncAudioFromMain(): Boolean = ready

    override fun clearSyncedAudio() {
        clearSyncedAudioCalls += 1
    }

    override fun setVolume(volume: Double) = Unit

    override fun setDucking(active: Boolean) = Unit

    override fun reset() = Unit

    override fun pause() {
        pauseCalls += 1
    }

    override fun resume() {
        resumeCalls += 1
    }

    override fun stop() = Unit

    override fun stopMain() {
        stopMainCalls += 1
    }

    override fun playBeat(beat: AutocanonizerBeat, beats: List<AutocanonizerBeat>): Double = 0.001

    override fun playOtherOnly(beat: AutocanonizerBeat, beats: List<AutocanonizerBeat>): Double {
        playOtherOnlyCalls += 1
        return 0.001
    }

    override fun release() = Unit
}
