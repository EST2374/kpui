package dev.kpui.gpu

import dev.kpui.Color
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathClip
import dev.kpui.PathGradient
import dev.kpui.PathPaint
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the atlas makes of a path with a paint, on the CPU: the colours of a gradient, and how much of it its clips leave. */
class MaskPainterTest {
    /** Fills the box around a path's points, moved to whole pixels: enough to see where a mask is. */
    private class Boxes : PathRasterizer {
        override fun rasterize(
            path: Path, scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float,
            stroke: Boolean, strokeWidth: Float, into: GlyphBitmap,
        ): Boolean {
            val xs = (0 until path.coordinateCount step 2).map { path.coordinate(it) * scaleX }
            val ys = (1 until path.coordinateCount step 2).map { path.coordinate(it) * scaleY }
            val width = (xs.max() - xs.min()).toInt()
            val height = (ys.max() - ys.min()).toInt()
            if (width <= 0 || height <= 0) return false
            into.reset(width, height, color = false)
            into.left = xs.min().toInt()
            into.top = ys.min().toInt()
            into.pixels.fill(0xFF.toByte(), 0, width * height)
            return true
        }
    }

    private fun box(x: Float, y: Float, width: Float, height: Float) = Path().moveTo(x, y).lineTo(x + width, y).lineTo(x + width, y + height).lineTo(x, y + height).close()

    private val stops = listOf(
        LinearGradient.Stop(0f, Color(0xFFFAC74D.toInt())), LinearGradient.Stop(0.5f, Color(0xFFE8574F.toInt())), LinearGradient.Stop(1f, Color(0x4059338C)),
    )

    @Test
    fun aGradientHasTheColoursItHadBeforeItWasMadeFaster() {
        val painter = MaskPainter(MaskBlur())
        val random = Random(11)
        val gradients = listOf(
            // Straight down, across, slanted, around a point, the same skewed, and one without any length.
            PathGradient.linear(3f, 2f, 3f, 31f, stops), PathGradient.linear(3f, 40f, 3f, -6f, stops), PathGradient.linear(-4f, 9f, 28f, 9f, stops),
            PathGradient.linear(1f, 2f, 22f, 37f, stops), PathGradient.radial(12f, 9f, 17f, stops),
            PathGradient.radial(0f, 0f, 1f, stops).mapped(30f, 20f, -8f, 12f, 14f, 11f), PathGradient.linear(5f, 5f, 5f, 5f, stops),
            // Other colours on the same ways, and the same colours in a list of their own.
            PathGradient.linear(3f, 2f, 3f, 31f, stops.reversed()), PathGradient.linear(-4f, 9f, 28f, 9f, stops.take(2)), PathGradient.radial(12f, 9f, 17f, stops.toList()),
        )
        repeat(700) { round ->
            val gradient = gradients[random.nextInt(gradients.size)]
            val bitmap = GlyphBitmap()
            bitmap.reset(1 + random.nextInt(40), 1 + random.nextInt(30), color = false)
            bitmap.left = random.nextInt(-20, 20)
            bitmap.top = random.nextInt(-20, 20)
            val size = bitmap.width * bitmap.height
            // Much of a shape is covered fully or not at all, and its edge in between.
            for (i in 0 until size) bitmap.pixels[i] = when (random.nextInt(4)) { 0 -> 0; 1 -> -1; else -> random.nextInt(256).toByte() }
            val scaleX = listOf(1f, 2f, 0.645f, 3.5f)[random.nextInt(4)]
            val scaleY = if (random.nextBoolean()) scaleX else 1.25f
            val subpixelX = random.nextInt(4) / 4f
            val subpixelY = random.nextInt(4) / 4f
            val expected = before(bitmap, gradient, scaleX, scaleY, subpixelX, subpixelY)
            assertTrue(painter.paint(Boxes(), bitmap, PathPaint(gradient), scaleX, scaleY, subpixelX, subpixelY))
            assertTrue(bitmap.color)
            assertContentEquals(expected, bitmap.pixels.copyOf(size * 4), "round $round")
        }
    }

    /** How a gradient was filled in until it was made faster: every pixel by itself. */
    private fun before(bitmap: GlyphBitmap, gradient: PathGradient, scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float): ByteArray {
        val steps = 1024
        fun times(a: Int, b: Int): Int = (a * b + 127) / 255
        fun premultiplied(argb: Int): Int {
            val a = argb ushr 24
            return (a shl 24) or (times((argb ushr 16) and 0xFF, a) shl 16) or (times((argb ushr 8) and 0xFF, a) shl 8) or times(argb and 0xFF, a)
        }
        val ramp = IntArray(steps) { premultiplied(gradient.colorAt(it / (steps - 1f)).argb) }
        val width = bitmap.width
        val height = bitmap.height
        val out = ByteArray(width * height * 4)
        val extent = gradient.hasExtent
        val last = premultiplied(gradient.stops.last().color.argb)
        val det = if (extent) 1f / (gradient.a * gradient.d - gradient.b * gradient.c) else 0f
        val stepX = 1f / scaleX
        for (y in 0 until height) {
            val py = (bitmap.top + y + 0.5f - subpixelY) / scaleY - gradient.ty
            for (x in 0 until width) {
                val i = y * width + x
                val alpha = bitmap.pixels[i].toInt() and 0xFF
                if (alpha == 0) continue
                var color = last
                if (extent) {
                    val px = (bitmap.left + x + 0.5f - subpixelX) * stepX - gradient.tx
                    val u = (gradient.d * px - gradient.c * py) * det
                    val t = if (gradient.isRadial) {
                        val v = (gradient.a * py - gradient.b * px) * det
                        sqrt(u * u + v * v)
                    } else {
                        u
                    }
                    color = ramp[(t * (steps - 1) + 0.5f).toInt().coerceIn(0, steps - 1)]
                }
                out[4 * i] = times((color ushr 16) and 0xFF, alpha).toByte()
                out[4 * i + 1] = times((color ushr 8) and 0xFF, alpha).toByte()
                out[4 * i + 2] = times(color and 0xFF, alpha).toByte()
                out[4 * i + 3] = times(color ushr 24, alpha).toByte()
            }
        }
        return out
    }

    @Test
    fun whatAClipHidesTakesNoRoomInTheAtlas() {
        val atlas = GlyphAtlas(BlockRasterizer(), pageSize = 256, paths = Boxes())
        atlas.beginFrame()
        // A band much wider than the window it is seen through, as the water of a Lottie is.
        val band = box(-100f, 10f, 600f, 40f)
        val blue = Color(0xFF2F6FEB.toInt())
        fun tiles(vararg clips: PathClip, scale: Float = 1f) = atlas.mask(band, scale, scale, 0, 0, stroke = false, strokeWidth = 0f, PathPaint(blue, clips = clips.toList()))
        fun IntArray.room() = listOf(minOf { atlas.tileLeft(it) }, minOf { atlas.tileTop(it) }, sumOf { atlas.tileWidth(it) * atlas.tileHeight(it) })

        val seen = assertNotNull(tiles(PathClip(listOf(box(20f, 0f, 60f, 30f)))))
        assertEquals(listOf(20, 10, 60 * 20), seen.room())
        // Every pixel of it is covered: the page holds nothing else of the band.
        val tile = seen.single()
        val page = atlas.pages[atlas.tilePage(tile)]
        for (y in 0 until 20) for (x in 0 until 60) assertEquals(-1, page.pixels[(atlas.tileY(tile) + y) * 256 + atlas.tileX(tile) + x])

        // Two shapes: the box around both. Twice as large, twice as far.
        assertEquals(listOf(20, 10, 180 * 30), assertNotNull(tiles(PathClip(listOf(box(20f, 0f, 60f, 30f), box(150f, 20f, 50f, 20f))))).room())
        assertEquals(listOf(40, 20, 120 * 40), assertNotNull(tiles(PathClip(listOf(box(20f, 0f, 60f, 30f))), scale = 2f)).room())
        // Two clips, one after the other: what both let through.
        assertEquals(listOf(50, 25, 30 * 5), assertNotNull(tiles(PathClip(listOf(box(20f, 0f, 60f, 30f))), PathClip(listOf(box(50f, 25f, 100f, 100f))))).room())
        // A hole says nothing about where the rest is.
        assertEquals(600 * 40, assertNotNull(tiles(PathClip(holes = listOf(box(20f, 0f, 60f, 30f))))).room()[2])
        assertEquals(600 * 40, assertNotNull(tiles(PathClip(listOf(box(20f, 0f, 60f, 30f)), listOf(box(30f, 0f, 10f, 30f))))).room()[2])
        // Beside the band, or no shape at all: nothing is left of it.
        assertNull(tiles(PathClip(listOf(box(20f, 60f, 60f, 30f)))))
        assertNull(tiles(PathClip()))
    }

    @Test
    fun aGradientOfAClippedShapeStartsWhereTheShapeDoes() {
        // Cut down to its clip, a shape keeps the colours it has there, and not those of its own left edge.
        val painter = MaskPainter(MaskBlur())
        val gradient = PathGradient.linear(0f, 0f, 200f, 0f, stops)
        fun painted(vararg clips: PathClip): GlyphBitmap {
            val bitmap = GlyphBitmap()
            Boxes().rasterize(box(0f, 0f, 200f, 10f), 1f, 1f, 0f, 0f, false, 0f, bitmap)
            assertTrue(painter.paint(Boxes(), bitmap, PathPaint(gradient, clips.toList()), 1f, 1f, 0f, 0f))
            return bitmap
        }
        val whole = painted()
        val part = painted(PathClip(listOf(box(120f, 2f, 30f, 6f))))
        assertEquals(listOf(120, 2, 30, 6), listOf(part.left, part.top, part.width, part.height))
        for (y in 0 until 6) for (x in 0 until 30) for (c in 0 until 4) {
            assertEquals(whole.pixels[((y + 2) * 200 + x + 120) * 4 + c], part.pixels[(y * 30 + x) * 4 + c])
        }
    }
}
