package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.rgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The map's tiles as the native programs draw them, by how much of each pixel a shape covers. */
class TilePainterTest {
    private val painter = TilePainter()

    // White on black: a pixel's red is how much of it is covered.
    private fun paint(vararg shapes: TileShape): Array<IntArray> {
        val bytes = painter.paint(TilePicture(16, Color.Black, shapes.toList(), emptyList()))
        assertEquals(16 * 16 * 4, bytes.size)
        assertTrue((0 until 256).all { bytes[4 * it + 3] == (-1).toByte() }, "nothing shows through")
        return Array(16) { y -> IntArray(16) { x -> bytes[4 * (16 * y + x)].toInt() and 0xFF } }
    }

    private fun filled(vararg rings: FloatArray, color: Color = Color.White) = shape(color, null, 0f, 0f, true, rings)

    private fun lined(width: Float, vararg lines: FloatArray, dash: Float = 0f, closed: Boolean = false) = shape(null, Color.White, width, dash, closed, lines)

    private fun shape(fill: Color?, stroke: Color?, width: Float, dash: Float, closed: Boolean, lines: Array<out FloatArray>): TileShape {
        var count = 0
        val ends = IntArray(lines.size) { count += lines[it].size / 2; count }
        return TileShape(fill, stroke, width, dash, closed, FloatArray(count * 2).also { all ->
            var at = 0
            for (line in lines) { line.copyInto(all, at); at += line.size }
        }, ends)
    }

    private fun area(pixels: Array<IntArray>): Float = pixels.sumOf { it.sum() } / 255f

    private fun box(x0: Float, y0: Float, x1: Float, y1: Float) = floatArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)

    @Test
    fun aBoxCoversItsPixelsAndPartsOfThoseAtItsEdge() {
        val drawn = paint(filled(box(2f, 3.5f, 6.25f, 8f)))
        assertEquals(255, drawn[5][3])
        assertEquals(128, drawn[3][3], "half a row")
        assertEquals(64, drawn[5][6], "a quarter of a column")
        assertEquals(0, drawn[5][1])
        assertEquals(0, drawn[5][7])
        assertEquals(0, drawn[8][3])
        // Which way round makes no difference.
        val other = paint(filled(floatArrayOf(2f, 3.5f, 2f, 8f, 6.25f, 8f, 6.25f, 3.5f)))
        for (y in 0 until 16) assertEquals(drawn[y].toList(), other[y].toList())
    }

    @Test
    fun aRingTheOtherWayIsAHoleAndWhatLiesTwiceCountsOnce() {
        val hole = paint(filled(box(1f, 1f, 11f, 11f), floatArrayOf(4f, 4f, 4f, 8f, 8f, 8f, 8f, 4f)))
        assertEquals(255, hole[2][2])
        assertEquals(0, hole[5][5])
        assertEquals(84f, area(hole), 0.01f)
        assertEquals(100f + 100f - 25f, area(paint(filled(box(1f, 1f, 11f, 11f), box(6f, 6f, 16f, 16f)))), 0.01f)
    }

    @Test
    fun slantedEdgesCoverTheirArea() {
        assertEquals(6.3f * 12.7f / 2, area(paint(filled(floatArrayOf(1.3f, 1.1f, 7.6f, 1.1f, 2.2f, 13.8f)))), 0.2f)
        assertEquals(12.7f * 6.3f / 2, area(paint(filled(floatArrayOf(1.1f, 1.3f, 1.1f, 7.6f, 13.8f, 2.2f)))), 0.2f)
    }

    @Test
    fun whatReachesPastThePictureIsCutOff() {
        assertEquals(256f, area(paint(filled(box(-40f, -40f, 60f, 60f)))), 0.01f)
        // A diamond around the picture's middle, much of it outside: its corners would be at -4 and 20.
        val drawn = paint(filled(floatArrayOf(8f, -4f, 20f, 8f, 8f, 20f, -4f, 8f)))
        assertEquals(256f - 4 * 4 * 4 / 2, area(drawn), 0.3f)
        assertEquals(0, drawn[0][0])
        assertEquals(255, drawn[0][8])
        assertEquals(255, drawn[8][0])
        assertEquals(255, drawn[8][15])
        for (away in listOf(box(-9f, 2f, -3f, 9f), box(17f, 2f, 30f, 9f), box(2f, -9f, 9f, -1f), box(2f, 16f, 9f, 40f))) {
            assertEquals(0f, area(paint(filled(away))))
        }
    }

    @Test
    fun aLineHasItsWidthRoundEndsAndNoGapsAtItsCorners() {
        val straight = paint(lined(2f, floatArrayOf(4f, 8f, 12f, 8f)))
        assertEquals(255, straight[7][6])
        assertEquals(255, straight[8][6])
        assertEquals(0, straight[9][6])
        assertEquals(16f + PI.toFloat(), area(straight), 0.2f)
        // A point on a straight line changes nothing, and neither does the way it is drawn.
        assertEquals(area(straight), area(paint(lined(2f, floatArrayOf(4f, 8f, 7f, 8f, 12f, 8f)))), 0.02f)
        assertEquals(area(straight), area(paint(lined(2f, floatArrayOf(12f, 8f, 4f, 8f)))), 0.02f)
        // Around a corner, to either side: two arms of 8 by 4, less where they meet, with a quarter disc outside and two round ends.
        val bend = 2 * 8 * 4 - 4 + PI.toFloat() * 4 / 4 + PI.toFloat() * 4
        for (line in listOf(floatArrayOf(4f, 12f, 4f, 4f, 12f, 4f), floatArrayOf(12f, 4f, 4f, 4f, 4f, 12f))) {
            val drawn = paint(lined(4f, line))
            assertEquals(bend, area(drawn), 0.4f)
            assertEquals(255, drawn[4][4])
            assertEquals(255, drawn[3][3])
        }
    }

    @Test
    fun aClosedLineGoesAllAroundAndDashesLeaveGaps() {
        // A ring of 10 by 10, 2 wide: each corner is a box less what its rounding cuts off.
        val ring = paint(lined(2f, box(3f, 3f, 13f, 13f), closed = true))
        assertEquals(80f - 4 * (1 - PI.toFloat() / 4), area(ring), 0.2f)
        assertEquals(0, ring[8][8])
        val dashed = paint(lined(2f, floatArrayOf(1f, 8f, 13f, 8f), dash = 3f))
        assertEquals(listOf(0, 255, 255, 255, 0, 0, 0, 255, 255, 255, 0, 0, 0), dashed[7].take(13))
    }

    @Test
    fun colorsLieOverEachOther() {
        val half = Color(0x80FFFFFF.toInt())
        val drawn = paint(filled(box(0f, 0f, 16f, 16f), color = rgb(0x202020)), filled(box(0f, 0f, 8f, 16f), color = half))
        assertEquals(0x20, drawn[3][12])
        assertTrue(abs(drawn[3][3] - (0x20 + (0xFF - 0x20) * 0x80 / 0xFF)) <= 1, "${drawn[3][3]}")
        // The same painter draws the next picture anew, of another size too.
        assertEquals(8 * 8 * 4, painter.paint(TilePicture(8, Color.White, emptyList(), emptyList())).size)
        assertEquals(0f, area(paint()))
    }
}
