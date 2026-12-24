package dev.kpui.web

import dev.kpui.Path
import dev.kpui.gpu.GlyphBitmap
import kotlin.test.Test
import kotlin.math.abs
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [Coverage] gives each pixel the share of it that a polygon covers. */
class CoverageTest {
    private fun cover(width: Int, height: Int, vararg points: Float): IntArray {
        val polylines = Polylines(0.1f)
        polylines.moveTo(points[0], points[1])
        for (i in 2 until points.size step 2) polylines.lineTo(points[i], points[i + 1])
        polylines.close()
        val coverage = Coverage()
        coverage.reset(width, height)
        fill(polylines, coverage, 1f, 0f, 0f, 1f, 0f, 0f)
        val bytes = ByteArray(width * height)
        coverage.write(bytes)
        return IntArray(bytes.size) { bytes[it].toInt() and 0xFF }
    }

    @Test
    fun aSquareOnThePixels() {
        assertContentEquals(
            intArrayOf(
                0, 0, 0, 0,
                0, 255, 255, 0,
                0, 255, 255, 0,
                0, 0, 0, 0,
            ),
            cover(4, 4, 1f, 1f, 3f, 1f, 3f, 3f, 1f, 3f),
        )
    }

    @Test
    fun aSquareBetweenThem() {
        // A pixel's area, a quarter in each of four.
        assertContentEquals(intArrayOf(64, 64, 0, 64, 64, 0), cover(3, 2, 0.5f, 0.5f, 1.5f, 0.5f, 1.5f, 1.5f, 0.5f, 1.5f))
    }

    @Test
    fun aHoleByTheEvenOddRule() {
        // A square in a square that runs the same way round, over half of a pixel on its left.
        val path = Path.svg("M1 1H6V6H1z M2.5 2H5V5H2.5z")
        fun row(path: Path): List<Int> {
            val into = GlyphBitmap()
            assertTrue(WebPathRasterizer().rasterize(path, 1f, 1f, 0f, 0f, false, 0f, into))
            return List(7) { into.pixels[(3 - into.top) * into.width + it - into.left].toInt() and 0xFF }
        }
        assertEquals(listOf(0, 255, 255, 255, 255, 255, 0), row(path))
        assertEquals(listOf(0, 255, 128, 0, 0, 255, 0), row(path.evenOdd()))
    }

    @Test
    fun windingEitherWayCovers() {
        // A triangle drawn the other way round: half of each pixel on its diagonal, give or take
        // the rounding of floats summed along a row.
        val actual = cover(2, 2, 0f, 0f, 0f, 2f, 2f, 2f)
        val expected = intArrayOf(128, 0, 255, 128)
        for (i in expected.indices) assertTrue(abs(expected[i] - actual[i]) <= 1, "pixel $i: ${actual.toList()}")
    }
}
