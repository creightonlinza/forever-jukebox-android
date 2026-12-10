package com.foreverjukebox.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JukeboxEngineLookaheadTest {

    @Test
    fun announcesEachBranchJumpAndTakesItWithTheTrackAnchor() {
        announcesAndTakes {}
    }

    @Test
    fun announcesEachBranchJumpAndTakesItWithAPinnedAnchor() {
        announcesAndTakes { h ->
            h.engine.setUserAnchorEdge(h.graph.allEdges.first { it.src.which == 44 && it.dest.which == 28 })
        }
    }

    @Test
    fun announcesEachBranchJumpAndTakesItWithACustomAnchor() {
        announcesAndTakes { h -> assertTrue(h.engine.setCustomAnchor(50, 30)) }
    }

    // Force branch announces only the prepared jump, one beat ahead.
    @Test
    fun announcesEachBranchJumpAndTakesItWithForceBranch() {
        announcesAndTakes(reach = 1, notice = 1) { h -> h.engine.setForceBranch(true) }
    }

    @Test
    fun playsTheSameBeatsAsTheOneBeatAheadSelectionLoop() {
        for (seed in SEEDS) {
            val (trace, announced) = engineTrace(seed, 800)
            assertTrue("seed $seed: predictions ran", announced > 100)
            assertEquals("seed $seed", referenceTrace(seed, 800), trace)
        }
    }

    @Test
    fun keepsTheSeededStreamWhenATuningChangeDropsALivePlan() {
        for (seed in SEEDS) {
            val at = firstStepWithPlan(seed)
            val (trace, _) = engineTrace(seed, 800, at) {
                it.engine.updateConfig(JukeboxConfigUpdate(maxRandomBranchChance = 0.3, randomBranchChanceDelta = 0.05))
            }
            val reference = referenceTrace(seed, 800, at) {
                it.config = it.config.copy(maxRandomBranchChance = 0.3, randomBranchChanceDelta = 0.05)
            }
            assertEquals("seed $seed", reference, trace)
        }
    }

    @Test
    fun keepsTheSeededStreamWhenAnEdgeDeletionDropsALivePlan() {
        for (seed in SEEDS) {
            val at = firstStepWithPlan(seed)
            var engineAnchor: Int? = null
            val (trace, _) = engineTrace(seed, 800, at) { h ->
                h.engine.deleteEdge(h.graph.allEdges.first { it.src.which == 36 && it.dest.which == 28 })
                engineAnchor = h.graph.lastBranchPoint
            }
            var referenceAnchor: Int? = null
            val reference = referenceTrace(seed, 800, at) { ref ->
                ref.graph.allEdges.filter { it.src.which == 36 && it.dest.which == 28 }.forEach { it.deleted = true }
                ref.analysis.beats.forEach { beat ->
                    beat.neighbors = beat.neighbors.filter { !it.deleted }.toMutableList()
                }
                if (ref.graph.lastBranchPoint >= 0) {
                    ref.graph = ref.graph.copy(
                        lastBranchPoint = selectExistingAnchorSource(ref.analysis.beats, ref.config.minLongBranch) ?: -1
                    )
                }
                referenceAnchor = ref.graph.lastBranchPoint
            }
            assertNotNull(referenceAnchor)
            assertEquals(referenceAnchor, engineAnchor)
            assertEquals("seed $seed", reference, trace)
        }
    }

    @Test
    fun reportsTheComingJumpToItsListener() {
        val h = makeHarness(7)
        val seen = mutableListOf<UpcomingJump?>()
        h.engine.onUpdate { seen += it.upcomingJump }
        h.emitState()
        for (index in 0 until 60) {
            h.step(index)
            h.emitState()
        }
        assertNull(seen.first())
        assertTrue(seen.any { it != null })
        assertEquals(h.engine.getUpcomingJump(), seen.last())
    }

    @Test
    fun leavesRealBeatsBranchStateAndTheStreamUntouchedWhilePredicting() {
        val h = makeHarness(42)
        fun snapshot(): List<Any?> {
            val state = h.field<BranchState>("branchState")
            return listOf(
                h.beats.map { beat -> beat.neighbors.map { it.id } },
                h.field<Double>("curRandomBranchChance"),
                state.curRandomBranchChance,
                state.lastDestBySource?.toMap(),
                h.field<PeekableRng>("peekableRng").peek(0)
            )
        }
        var checked = 0
        var multiNeighborSeeds = 0
        for (index in 0 until 600) {
            h.advanceBeat(index.toDouble())
            val before = snapshot()
            val prediction = h.predict(h.currentIndex)
            if (prediction != null) {
                assertEquals(prediction, h.predict(h.currentIndex))
                assertEquals("step $index", before, snapshot())
                checked += 1
                if (h.beats[prediction.fromIndex].neighbors.size > 1) multiNeighborSeeds += 1
            }
            h.preparePendingAdvance(index + 1.0)
        }
        assertTrue(checked > 50)
        assertTrue(multiNeighborSeeds > 10)
    }

    @Test
    fun dropsThePlanOnEachChangeToWhatPlaysNext() {
        val changes: Map<String, (Harness) -> Unit> = mapOf(
            "seekToBeat" to { h -> h.engine.seekToBeat(10) },
            "setForceBranch(true)" to { h -> h.engine.setForceBranch(true) },
            "updateConfig" to { h -> h.engine.updateConfig(JukeboxConfigUpdate(maxRandomBranchChance = 0.4)) },
            "rebuildGraph" to { h -> h.engine.rebuildGraph() },
            "deleteEdge" to { h -> h.engine.deleteEdge(h.graph.allEdges[0]) },
            "clearDeletedEdges" to { h -> h.engine.clearDeletedEdges() },
            "setUserAnchorEdge" to { h ->
                h.engine.setUserAnchorEdge(h.graph.allEdges.first { !it.deleted && it.dest.which < it.src.which })
            },
            "setCustomAnchor" to { h -> assertTrue(h.engine.setCustomAnchor(50, 30)) },
            "resetStats" to { h -> h.engine.resetStats() },
            "syncToPlaybackPosition" to { h -> h.engine.syncToPlaybackPosition() },
            "loadAnalysis" to { h -> h.engine.loadAnalysis(makeAnalysisPayload(8)) },
            "applyAnchorParam custom" to { h ->
                assertTrue(h.engine.applyAnchorParam(AnchorParam.Custom(CustomAnchor(50, 30))))
            },
            "applyAnchorParam edge" to { h ->
                val backward = h.graph.allEdges.first { !it.deleted && it.dest.which < it.src.which }
                assertTrue(h.engine.applyAnchorParam(AnchorParam.EdgeId(backward.id)))
            }
        )
        for ((label, change) in changes) {
            val (h, _) = inSight()
            change(h)
            assertNull(label, h.engine.getUpcomingJump())
        }
    }

    @Test
    fun dropsThePlanOnClearCustomAnchor() {
        val h = makeHarness(7)
        assertTrue(h.engine.setCustomAnchor(50, 30))
        playUntilJumpInSight(h)
        h.engine.clearCustomAnchor()
        assertNull(h.engine.getUpcomingJump())
    }

    @Test
    fun dropsThePlanWhenTheNextBoundaryIsTooCloseToScheduleAJump() {
        val (h, next) = inSight()
        h.player.currentTime = { h.currentIndex + 0.99 }
        h.step(next)
        assertNull(h.engine.getUpcomingJump())
    }

    @Test
    fun dropsThePlanWhenThePlayerFailsToScheduleTheJump() {
        val (h, next) = inSight()
        val announced = h.engine.getUpcomingJump()!!
        h.player.scheduleResult = false
        h.player.scheduleCalls = 0
        var index = next
        while (h.currentIndex + 1 < announced.fromIndex) {
            h.step(index)
            index += 1
        }
        assertEquals(1, h.player.scheduleCalls)
        assertNull(h.engine.getUpcomingJump())
    }

    @Test
    fun keepsThePlanWhenSetForceBranchLeavesForceBranchUnchanged() {
        val (h, _) = inSight()
        val announced = h.engine.getUpcomingJump()
        h.engine.setForceBranch(false)
        assertEquals(announced, h.engine.getUpcomingJump())
    }

    @Test
    fun announcesAgainOnSetForceBranchFalseAfterTrue() {
        val (h, next) = inSight()
        h.engine.setForceBranch(true)
        h.engine.setForceBranch(false)
        assertAnnouncedJumpTaken(h, next)
    }

    // Plays 600 steps per seed: each branch jump is announced within `reach` beats, unchanged, then taken.
    private fun announcesAndTakes(
        reach: Int = JUMP_LOOKAHEAD_BEATS + 1,
        notice: Int = 8,
        setup: (Harness) -> Unit
    ) {
        for (seed in SEEDS) {
            val h = makeHarness(seed)
            setup(h)
            var announced: Pair<UpcomingJump, Int>? = null
            var jumps = 0
            var longestNotice = 0
            for (index in 0 until 600) {
                val before = h.currentIndex
                h.step(index)
                val now = h.currentIndex
                if (h.branchedAfter(before)) {
                    val (jump, atStep) =
                        requireNotNull(announced) { "seed $seed step $index: $before -> $now unannounced" }
                    assertEquals(listOf(jump.fromIndex, jump.toIndex), listOf(before + 1, now))
                    longestNotice = maxOf(longestNotice, index - atStep)
                    jumps += 1
                    announced = null
                } else if (announced != null) {
                    assertTrue("seed $seed step $index: passed the announced jump", now < announced.first.fromIndex)
                    assertEquals("seed $seed step $index: wrapped past the announced jump", before + 1, now)
                }
                val upcoming = h.engine.getUpcomingJump()
                if (upcoming != null && announced == null) {
                    announced = upcoming to index
                } else if (announced != null) {
                    assertEquals("seed $seed step $index: announced jump changed", announced.first, upcoming)
                }
                if (upcoming != null) {
                    assertTrue("seed $seed step $index: out of reach", upcoming.fromIndex - now in 1..reach)
                }
            }
            assertTrue("seed $seed: jumps $jumps", jumps > 10)
            assertTrue("seed $seed: longest notice $longestNotice", longestNotice >= notice)
        }
    }

    private fun makeHarness(seed: Int): Harness {
        val player = LookaheadPlayer()
        val engine = JukeboxEngine(
            player,
            JukeboxEngineOptions(randomMode = RandomMode.Seeded, seed = seed)
        ) { analysis, config ->
            wireEdges(analysis.beats)
            buildJumpGraph(analysis, config)
        }
        engine.loadAnalysis(makeAnalysisPayload(BEATS))
        return Harness(engine, player)
    }

    // Every fourth beat from 20 on offers two backward jumps.
    private fun wireEdges(beats: List<QuantumBase>) {
        if (beats.size != BEATS || beats[0].allNeighbors.isNotEmpty()) return
        var id = 0
        for (src in 20 until BEATS step 4) {
            beats[src].allNeighbors.add(Edge(id++, beats[src], beats[src - 16], 10.0, false))
            beats[src].allNeighbors.add(Edge(id++, beats[src], beats[src - 8], 10.0, false))
        }
        // Marks the neighbor lists as computed; too distant to become a jump.
        beats[0].allNeighbors.add(Edge(id, beats[0], beats[32], 79.0, false))
    }

    private fun inSight(): Pair<Harness, Int> {
        val h = makeHarness(7)
        val next = playUntilJumpInSight(h)
        assertNotNull(h.engine.getUpcomingJump())
        return h to next
    }

    // Plays from step `from` until a jump is in sight more than two beats ahead; returns the next step.
    private fun playUntilJumpInSight(h: Harness, from: Int = 0): Int {
        for (index in from until from + 400) {
            h.step(index)
            val upcoming = h.engine.getUpcomingJump()
            if (upcoming != null && upcoming.fromIndex - h.currentIndex > 2) return index + 1
        }
        throw AssertionError("no jump came into sight")
    }

    // Ticks on from `next` until a jump is in sight, then until it is taken; the taken jump is the announced one.
    private fun assertAnnouncedJumpTaken(h: Harness, next: Int) {
        val from = playUntilJumpInSight(h, next)
        val announced = h.engine.getUpcomingJump()!!
        for (index in from until from + 40) {
            val before = h.currentIndex
            h.step(index)
            if (h.branchedAfter(before)) {
                assertEquals(listOf(announced.fromIndex, announced.toIndex), listOf(before + 1, h.currentIndex))
                return
            }
        }
        throw AssertionError("the announced jump was not taken")
    }

    // The one-beat-ahead selection loop with a plain seeded rng.
    private fun referenceTrace(
        seed: Int,
        steps: Int,
        inputAt: Int = -1,
        input: ((Reference) -> Unit)? = null
    ): List<Int> {
        val source = makeHarness(seed).engine
        val ref = Reference(source.getAnalysis()!!, source.getGraphState()!!, source.getConfig())
        val rng = createRng(RandomMode.Seeded, seed)
        val state = BranchState(ref.config.minRandomBranchChance)
        var chance = ref.config.minRandomBranchChance
        var current = -1
        val trace = mutableListOf<Int>()
        for (index in 0 until steps) {
            var chosen = 0
            if (current >= 0) {
                val seedIndex = if (current + 1 >= BEATS) 0 else current + 1
                state.curRandomBranchChance = chance
                val selection = selectNextBeatIndex(
                    seed = ref.analysis.beats[seedIndex],
                    graph = ref.graph,
                    config = ref.config,
                    rng = rng,
                    state = state,
                    forceBranch = false
                )
                chance = state.curRandomBranchChance
                chosen = if (selection.second) selection.first else seedIndex
            }
            trace += chosen
            current = chosen
            if (index == inputAt) input?.invoke(ref)
        }
        return trace
    }

    private fun engineTrace(
        seed: Int,
        steps: Int,
        inputAt: Int = -1,
        input: ((Harness) -> Unit)? = null
    ): Pair<List<Int>, Int> {
        val h = makeHarness(seed)
        val trace = mutableListOf<Int>()
        var announced = 0
        for (index in 0 until steps) {
            h.advanceBeat(index.toDouble())
            trace += h.currentIndex
            if (input != null && index == inputAt) {
                assertNotNull("seed $seed: a plan is live at the input", h.engine.getUpcomingJump())
                input(h)
                assertNull(h.engine.getUpcomingJump())
            }
            h.preparePendingAdvance(index + 1.0)
            if (h.engine.getUpcomingJump() != null) announced += 1
        }
        return trace to announced
    }

    // The first step after 100 at which the engine holds a prediction.
    private fun firstStepWithPlan(seed: Int): Int {
        val h = makeHarness(seed)
        for (index in 0 until 400) {
            h.advanceBeat(index.toDouble())
            if (index >= 100 && h.engine.getUpcomingJump() != null) return index
            h.preparePendingAdvance(index + 1.0)
        }
        throw AssertionError("no plan after step 100")
    }

    private class Reference(val analysis: TrackAnalysis, var graph: JukeboxGraphState, var config: JukeboxConfig)

    private class Harness(val engine: JukeboxEngine, val player: LookaheadPlayer) {
        val currentIndex: Int get() = field("currentBeatIndex")
        val graph: JukeboxGraphState get() = engine.getGraphState()!!
        val beats: List<QuantumBase> get() = engine.getAnalysis()!!.beats

        fun advanceBeat(audioTime: Double) = call("advanceBeat", audioTime)
        fun preparePendingAdvance(audioTime: Double) = call("preparePendingAdvance", audioTime)
        fun emitState() = call("emitState", false)
        fun predict(playingNext: Int): UpcomingJump? = call("predictUpcomingJump", playingNext) as UpcomingJump?

        // One beat as tick plays it: commit the prepared advance, then prepare the next.
        fun step(index: Int) {
            advanceBeat(index.toDouble())
            preparePendingAdvance(index + 1.0)
        }

        // Whether the last step took a branch jump out of the beat after `before`.
        fun branchedAfter(before: Int): Boolean =
            before >= 0 && field<Boolean>("lastJumped") && field<Int?>("lastJumpFromIndex") == before + 1

        @Suppress("UNCHECKED_CAST")
        fun <T> field(name: String): T {
            val f = JukeboxEngine::class.java.getDeclaredField(name)
            f.isAccessible = true
            return f.get(engine) as T
        }

        private fun call(name: String, arg: Any): Any? {
            val type = when (arg) {
                is Double -> Double::class.javaPrimitiveType
                is Int -> Int::class.javaPrimitiveType
                else -> Boolean::class.javaPrimitiveType
            }
            val method = JukeboxEngine::class.java.getDeclaredMethod(name, type)
            method.isAccessible = true
            return method.invoke(engine, arg)
        }
    }

    private class LookaheadPlayer : JukeboxPlayer {
        var currentTime: () -> Double = { 0.0 }
        var scheduleResult = true
        var scheduleCalls = 0
        override fun play() = Unit
        override fun pause() = Unit
        override fun stop() = Unit
        override fun seek(time: Double) = Unit
        override fun scheduleJump(targetTime: Double, sourceStartTime: Double): Boolean {
            scheduleCalls += 1
            return scheduleResult
        }
        override fun cancelScheduledJump() = Unit
        override fun getCurrentTime(): Double = currentTime()
        override fun getAudioTime(): Double = 0.0
        override fun getPlaybackRate(): Double = 1.0
        override fun isPlaying(): Boolean = true
    }

    private companion object {
        const val BEATS = 64
        val SEEDS = listOf(1, 7, 42, 1337, 90210)
    }
}
