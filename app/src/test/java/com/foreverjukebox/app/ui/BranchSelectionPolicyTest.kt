package com.foreverjukebox.app.ui

import com.foreverjukebox.app.engine.Edge
import com.foreverjukebox.app.engine.QuantumBase
import com.foreverjukebox.app.engine.VisualizationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BranchSelectionPolicyTest {

    private val beats = List(4) { QuantumBase(start = it.toDouble(), duration = 1.0, confidence = null, which = it) }

    private fun playback(selected: Int?) = PlaybackState(
        vizData = VisualizationData(
            beats = beats,
            edges = listOf(3, 7, 9).map { Edge(it, beats[3], beats[0], 0.0, deleted = false) }.toMutableList()
        ),
        selectedEdgeId = selected
    )

    @Test
    fun steppingFollowsTheDrawnOrderAndWraps() {
        assertEquals(9, playback(7).adjacentEdgeId(1))
        assertEquals(3, playback(9).adjacentEdgeId(1))
        assertEquals(9, playback(3).adjacentEdgeId(-1))
    }

    @Test
    fun aBranchMissingFromTheVisualizationIsNotSelected() {
        assertEquals(7, playback(7).selectedEdge()?.id)
        assertNull(playback(8).selectedEdge())
        assertNull(playback(8).adjacentEdgeId(1))
        assertNull(playback(null).adjacentEdgeId(1))
    }

    @Test
    fun aRebuildKeepsTheSelectionOnlyWhileTheBranchExists() {
        val selected = playback(7)
        val without = VisualizationData(beats = beats, edges = mutableListOf())

        assertEquals(7, selected.withRebuiltVizData(selected.vizData).selectedEdgeId)
        assertNull(selected.withRebuiltVizData(without).selectedEdgeId)
    }

    @Test
    fun aNewTrackClearsTheSelection() {
        assertNull(playback(7).resetForNewTrack(keepLoadVisible = false).selectedEdgeId)
    }
}
