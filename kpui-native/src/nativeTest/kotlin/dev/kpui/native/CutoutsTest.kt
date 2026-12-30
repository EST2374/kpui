package dev.kpui.native

import dev.kpui.Edges
import dev.kpui.Rect
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a window keeps clear of the display's camera. */
class CutoutsTest {
    @Test
    fun aNotchKeepsTheStripItIsInClear() {
        assertEquals(Edges(30f, 0f, 0f, 0f), edgesAround(listOf(Rect(130f, 0f, 100f, 30f)), 360f, 800f))
    }

    @Test
    fun aHoleBelowTheEdgeCountsWithTheRoomAboveIt() {
        assertEquals(Edges(34f, 0f, 0f, 0f), edgesAround(listOf(Rect(168f, 10f, 24f, 24f)), 360f, 800f))
    }

    @Test
    fun turnedTheSameNotchTakesTheSide() {
        assertEquals(Edges(0f, 0f, 0f, 30f), edgesAround(listOf(Rect(0f, 130f, 30f, 100f)), 800f, 360f))
        assertEquals(Edges(0f, 30f, 0f, 0f), edgesAround(listOf(Rect(770f, 130f, 30f, 100f)), 800f, 360f))
    }

    @Test
    fun aHoleInACornerTakesTheNearerEdge() {
        assertEquals(Edges(40f, 0f, 0f, 0f), edgesAround(listOf(Rect(12f, 10f, 40f, 30f)), 360f, 800f))
    }

    @Test
    fun severalBoxesOfOneNotchCountOnce() {
        val boxes = listOf(Rect(130f, 0f, 100f, 20f), Rect(140f, 20f, 80f, 12f), Rect(0f, 790f, 360f, 10f))
        assertEquals(Edges(32f, 0f, 10f, 0f), edgesAround(boxes, 360f, 800f))
        assertEquals(Edges.Zero, edgesAround(emptyList(), 360f, 800f))
    }
}
