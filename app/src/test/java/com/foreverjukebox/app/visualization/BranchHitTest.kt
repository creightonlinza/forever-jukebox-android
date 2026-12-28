package com.foreverjukebox.app.visualization

import androidx.compose.ui.geometry.Offset
import com.foreverjukebox.app.engine.Edge
import com.foreverjukebox.app.engine.QuantumBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BranchHitTest {

    private val center = Offset(100f, 100f)
    private val beats = List(4) { QuantumBase(start = it.toDouble(), duration = 1.0, confidence = null, which = it) }

    private fun edge(id: Int, src: Int, dest: Int) =
        Edge(id, beats[src], beats[dest], distance = 0.0, deleted = false)

    private fun hit(
        x: Float,
        y: Float,
        positions: List<VizPoint>,
        vararg edges: Edge,
        routing: EdgeRouting = EdgeRouting.Auto
    ) = findNearestEdge(Offset(x, y), positions, edges.toList(), center, routing, maxDistance = 16f)?.id

    // Corners of a square, so no beat lies near a side and every branch is a straight line.
    private val square = listOf(VizPoint(0f, 0f), VizPoint(200f, 0f), VizPoint(200f, 200f), VizPoint(0f, 200f))

    @Test
    fun picksTheNearestStraightBranchWithinReach() {
        val top = edge(1, 1, 0)
        val right = edge(2, 2, 1)

        assertEquals(1, hit(100f, 10f, square, top, right))
        assertEquals(2, hit(190f, 100f, square, top, right))
        assertNull(hit(100f, 17f, square, top, right))
    }

    @Test
    fun pairedBranchesOnOneLineGiveTheFirst() {
        assertEquals(1, hit(100f, 0f, square, edge(1, 1, 0), edge(2, 0, 1)))
    }

    @Test
    fun theArcLayoutFollowsTheCurveAndSeparatesPairedBranches() {
        val line = listOf(VizPoint(0f, 100f), VizPoint(66f, 100f), VizPoint(133f, 100f), VizPoint(200f, 100f))
        val back = edge(1, 3, 0)
        val forward = edge(2, 0, 3)

        // Lift is capped by the canvas at 96, and a curve peaks at half its control point.
        assertEquals(1, hit(100f, 148f, line, back, forward, routing = EdgeRouting.ArcDiagram))
        assertEquals(2, hit(100f, 52f, line, back, forward, routing = EdgeRouting.ArcDiagram))
        assertNull(hit(100f, 100f, line, back, forward, routing = EdgeRouting.ArcDiagram))
    }

    @Test
    fun aTapAnywhereOnAWideCurveHitsIt() {
        val wide = listOf(VizPoint(0f, 100f), VizPoint(1000f, 100f), VizPoint(2000f, 100f), VizPoint(3000f, 100f))

        // Every x lies on the arc: its height is 192 * t * (1 - t) at x = 3000 * t.
        for (x in 0..3000 step 10) {
            val t = x / 3000f
            val y = 100f + 192f * t * (1 - t)
            assertEquals("x=$x", 1, hit(x.toFloat(), y, wide, edge(1, 3, 0), routing = EdgeRouting.ArcDiagram))
        }
    }
}
