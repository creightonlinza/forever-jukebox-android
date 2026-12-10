package com.foreverjukebox.app.visualization

import com.foreverjukebox.app.engine.QuantumBase
import com.foreverjukebox.app.engine.VisualizationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionersTest {

    private fun data(count: Int) = VisualizationData(
        beats = List(count) { i -> QuantumBase(start = i.toDouble(), duration = 1.0, confidence = null, which = i) },
        edges = mutableListOf()
    )

    // The index is the Cast `vizIndex` wire value; this order is VISUALIZATION_LABELS in the web app.
    @Test
    fun layoutOrderMatchesTheWebList() {
        assertEquals(
            listOf("Arc", "Classic", "Galaxy", "Grid", "Infinite", "Wave", "Spiral"),
            visualizationIds
        )
        assertEquals(1, defaultVisualizationIndex)
    }

    @Test
    fun spiralUsesTheDefaultEdgeRoutingAspectAndNoTiles() {
        val index = visualizationIds.indexOf("Spiral")
        assertEquals(EdgeRouting.Auto, edgeRoutingForVisualization(index))
        assertFalse(prefersWideAspectForVisualization(index))
        assertFalse(beatTilesForVisualization(index))
    }

    @Test
    fun spiralStartsAtTheTopOfTheInnerRadius() {
        val points = positioners[visualizationIds.indexOf("Spiral")](data(4), 100f, 100f)
        assertEquals(4, points.size)
        assertEquals(50f, points[0].x, 1e-4f)
        assertEquals(42f, points[0].y, 1e-4f)
    }

    @Test
    fun spiralPointsAreFiniteAndInsideTheCanvas() {
        val positioner = positioners[visualizationIds.indexOf("Spiral")]
        for ((width, height) in listOf(400f to 300f, 300f to 800f)) {
            val points = positioner(data(500), width, height)
            assertEquals(500, points.size)
            for (point in points) {
                assertTrue(point.x in 0f..width && point.y in 0f..height)
            }
        }
        assertTrue(positioner(data(0), 400f, 300f).isEmpty())
    }
}
