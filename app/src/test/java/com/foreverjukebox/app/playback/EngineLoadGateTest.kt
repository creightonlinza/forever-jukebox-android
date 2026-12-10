package com.foreverjukebox.app.playback

import com.foreverjukebox.app.engine.JukeboxEngine
import com.foreverjukebox.app.engine.JukeboxPlayer
import com.foreverjukebox.app.engine.makeAnalysisPayload
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// runBlocking's thread plays the main thread; the work runs on Dispatchers.Default.
class EngineLoadGateTest {

    private val gate = EngineLoadGate()
    private val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val started = CountDownLatch(1)
    private val release = CountDownLatch(1)

    private fun blockingWork(name: String): () -> String = {
        events += "$name start"
        started.countDown()
        check(release.await(5, TimeUnit.SECONDS))
        events += "$name end"
        name
    }

    private fun awaitStarted() = check(started.await(5, TimeUnit.SECONDS))

    @Test
    fun resetWithNoWorkRunsAtOnce() {
        gate.reset { events += "reset" }

        assertEquals(listOf("reset"), events)
    }

    @Test
    fun tokenStaysCurrentUntilAReset() = runBlocking {
        val token = gate.token()
        gate.run { "rebuild" }
        assertTrue(gate.isCurrent(token))

        gate.reset { events += "reset" }

        assertFalse(gate.isCurrent(token))
    }

    @Test
    fun aResetDuringWorkMakesTheTokenStaleBeforeTheWorkEnds() = runBlocking {
        val token = gate.token()
        val load = async(start = CoroutineStart.UNDISPATCHED) { gate.run(blockingWork("load")) }
        awaitStarted()

        gate.reset { events += "reset" }

        assertFalse(gate.isCurrent(token))
        release.countDown()
        assertNull(load.await())
    }

    @Test
    fun uninterruptedWorkReturnsItsResult() = runBlocking {
        assertEquals("load", gate.run { "load" })
    }

    @Test
    fun resetDuringWorkWaitsForItAndSupersedesIt() = runBlocking {
        val load = async(start = CoroutineStart.UNDISPATCHED) { gate.run(blockingWork("load")) }
        awaitStarted()

        gate.reset { events += "reset" }
        assertEquals(listOf("load start"), events)
        release.countDown()

        assertNull(load.await())
        assertEquals(listOf("load start", "load end", "reset"), events)
    }

    @Test
    fun cancelledCallerStillRunsTheResetAfterTheWork() = runBlocking {
        val load = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(blockingWork("load")) }
        awaitStarted()

        gate.reset { events += "reset" }
        load.cancel()
        assertEquals(listOf("load start"), events)
        release.countDown()
        load.join()

        assertTrue(load.isCancelled)
        assertEquals(listOf("load start", "load end", "reset"), events)
    }

    @Test
    fun failedWorkStillRunsTheReset() = runBlocking {
        val load = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { gate.run { blockingWork("load")(); error("bad analysis") } }
        }
        awaitStarted()

        gate.reset { events += "reset" }
        release.countDown()

        assertTrue(load.await().exceptionOrNull() is IllegalStateException)
        assertEquals(listOf("load start", "load end", "reset"), events)
    }

    @Test
    fun nextWorkStartsAfterTheRunningWorkAndItsReset() = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.run(blockingWork("first")) }
        awaitStarted()
        gate.reset { events += "reset" }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            gate.run { events += "second"; "second" }
        }
        release.countDown()

        assertNull(first.await())
        assertEquals("second", second.await())
        assertEquals(listOf("first start", "first end", "reset", "second"), events)
    }

    @Test
    fun resetSupersedesAWorkThatIsStillWaiting() = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.run(blockingWork("first")) }
        awaitStarted()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            gate.run { events += "waiting ran"; "waiting" }
        }
        gate.reset { events += "reset" }
        release.countDown()

        assertNull(first.await())
        assertNull(waiting.await())
        assertEquals(listOf("first start", "first end", "reset"), events)
    }

    @Test
    fun aThrowingResetDoesNotSkipTheNextOne() = runBlocking {
        val load = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { gate.run(blockingWork("load")) }
        }
        awaitStarted()
        gate.reset { error("reset failed") }
        gate.reset { events += "second reset" }
        release.countDown()

        assertTrue(load.await().exceptionOrNull() is IllegalStateException)
        assertEquals(listOf("load start", "load end", "second reset"), events)
    }

    @Test
    fun engineClearedDuringALoadHoldsNoAnalysisAfterIt() = runBlocking {
        val engine = JukeboxEngine(SilentPlayer())
        val load = async(start = CoroutineStart.UNDISPATCHED) {
            gate.run {
                engine.loadAnalysis(makeAnalysisPayload(16))
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                engine.getGraphState()?.allEdges?.size ?: 0
            }
        }
        awaitStarted()

        gate.reset(engine::clearAnalysis)
        assertNotNull(engine.getAnalysis())
        release.countDown()

        assertNull(load.await())
        assertNull(engine.getAnalysis())
        assertNull(engine.getGraphState())
    }

    private class SilentPlayer : JukeboxPlayer {
        override fun play() = Unit
        override fun pause() = Unit
        override fun stop() = Unit
        override fun seek(time: Double) = Unit
        override fun scheduleJump(targetTime: Double, sourceStartTime: Double) = false
        override fun cancelScheduledJump() = Unit
        override fun getCurrentTime() = 0.0
        override fun getAudioTime() = 0.0
        override fun getPlaybackRate() = 1.0
        override fun isPlaying() = false
    }
}
