package dev.kpui

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [Scene3DScope.smoothEdges]: a band along each mesh's outline, a pixel wide, that fades outwards. */
class Scene3DSmoothTest {
    private class Stage(val content: Scene3DScope.() -> Unit) : View() {
        var frame by state(0)
        var camera = Camera(Point3D(0f, 0f, 5f), fieldOfView = 90f)
        var scope: Scene3DScope? = null
        val window = Window(FakeHost(), this)

        override fun render(): Element = canvas({ size(100.px) }) {
            frame.let { }
            scene3d(camera) { scope = this; content() }
        }

        fun paint(scale: Float = 1f): List<DrawOp.Triangles> {
            frame++
            window.draw(100f, 100f, scale)
            return window.scene.ops.filterIsInstance<DrawOp.Triangles>()
        }
    }

    private fun DrawOp.Triangles.isBand(t: Int) = colors[t * 3 + 2] ushr 24 == 0
    private fun DrawOp.Triangles.bands() = (0 until count).filter { isBand(it) }
    private fun DrawOp.Triangles.corner(t: Int, k: Int) = Point(xy[t * 6 + k * 2], xy[t * 6 + k * 2 + 1])
    private fun distance(a: Point, b: Point) = sqrt((a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y))

    // A square of 40 by 40 pixels facing the camera, a little turned: 2 by 2 units, 2.5 away.
    private val sheet = Mesh.plane(2f, 2f, rgb(0x3366CC))
    private fun Scene3DScope.square() = mesh(sheet, Transform3D().translate(0f, 0f, 2.5f).rotateZ(20f).rotateX(90f), lit = false)

    @Test
    fun aSheetGetsABandAPixelWideOnEachSide() {
        for (scale in listOf(1f, 2.5f)) {
            val drawn = Stage { smoothEdges = true; square() }.paint(scale).single()
            assertEquals(2 + 4 * 2, drawn.count)
            val bands = drawn.bands()
            assertEquals(8, bands.size)
            for (t in bands) {
                // Two or one of its corners lie on the square, 20 √2 from the middle, the others outside.
                val on = (0..2).filter { drawn.colors[t * 3 + it] ushr 24 == 255 }
                assertTrue(on.isNotEmpty() && 2 !in on)
                for (k in 0..2) {
                    assertEquals(0x3366CC, drawn.colors[t * 3 + k] and 0xFFFFFF, "it fades and does not darken")
                    val out = distance(drawn.corner(t, k), Point(50f, 50f)) - 20f * sqrt(2f)
                    if (k in on) assertEquals(0f, out, 0.01f) else assertTrue(out > 0.5f / scale, "$out")
                }
            }
            // The first of each two ends beside its second corner, a pixel of the screen away.
            for (t in bands) if (drawn.colors[t * 3 + 1] ushr 24 == 255) {
                assertEquals(1f / scale, distance(drawn.corner(t, 1), drawn.corner(t, 2)), 0.01f)
            }
        }
        assertEquals(2, Stage { square() }.paint().single().count, "none unless asked for")
    }

    @Test
    fun onlyTheOutlineOfABodyHasOne() {
        val cube = Mesh.box(1f, 1f, 1f, rgb(0x3366CC))
        val drawn = Stage { smoothEdges = true; mesh(cube, Transform3D().rotateX(30f).rotateY(40f)) }.paint().single()
        // Three faces show, and six of the nine edges between their corners are the outline.
        assertEquals(3 * 2 + 6 * 2, drawn.count)
        assertEquals(12, drawn.bands().size)
    }

    @Test
    fun itHoldsForWhatIsDrawnFromThereOn() {
        var first = false
        val stage = Stage {
            smoothEdges = first
            mesh(sheet, Transform3D().rotateX(90f))
            smoothEdges = true
            softShadow(0f, 0f, 1f)
            mesh(sheet, Transform3D().translate(0f, 0f, 1f).rotateX(90f))
        }
        val plain = Stage { mesh(sheet, Transform3D().rotateX(90f)); softShadow(0f, 0f, 1f); mesh(sheet, Transform3D().translate(0f, 0f, 1f).rotateX(90f)) }.paint().single()
        // Also when the calls are the last frame's: turned on, the first is not copied from it.
        for (frame in 0 until 8) {
            first = frame >= 5
            assertEquals(plain.count + (if (first) 16 else 8), stage.paint().single().count, "frame $frame")
        }
        assertTrue(stage.scope!!.copiedCalls == 3)
        assertEquals(plain.count + 16, stage.paint(scale = 2f).single().count)
        val fresh = Stage(stage.content).paint(scale = 2f).single()
        assertContentEquals(fresh.xy, stage.paint(scale = 2f).single().xy, "another screen has other pixels")
    }

    /** Where a mesh goes through the near plane, what is cut off is no outline. */
    @Test
    fun aCutIsNoOutline() {
        val road = Mesh.plane(2f, 40f, rgb(0x808080), segments = 8)
        val stage = Stage { smoothEdges = true; ground(road, Transform3D().translate(0f, -1f, 0f)) }
        val drawn = stage.paint().single()
        assertTrue(drawn.bands().isNotEmpty(), "its sides and its far end are edges all the same")
        for (k in 0 until drawn.count * 6) assertTrue(drawn.xy[k].isFinite())
        // A band along the cut would lie far below the canvas, where the near plane is.
        for (band in drawn.bands()) for (k in 0..2) assertTrue(abs(drawn.corner(band, k).y - 50f) < 45f)
    }

    /**
     * A sheet whose sides run along the canvas' rows and columns has no steps to smooth, and goes
     * without bands while it is pixels further in every frame. A slanting one keeps them, and
     * so do one that goes slowly, one that is thin, and each of them once it stands.
     */
    @Test
    fun whatFliesByHasBandsOnlyOnItsSlantingEdges() {
        // 20 pixels are a unit where the sheets are.
        for ((way, height, turn, bands) in listOf(listOf(0.5f, 2f, 0f, 0f), listOf(0.5f, 2f, 20f, 8f), listOf(0.1f, 2f, 0f, 8f), listOf(0.5f, 0.1f, 0f, 4f))) {
            val sheet = Mesh.plane(2f, height, rgb(0x3366CC))
            var x = -1f
            val stage = Stage { smoothEdges = true; mesh(sheet, Transform3D().translate(x, 0f, 2.5f).rotateZ(turn).rotateX(90f)) }
            assertEquals(8, stage.paint().single().bands().size, "the first frame")
            for (frame in 0 until 4) {
                x += way
                assertEquals(bands.toInt(), stage.paint().single().bands().size, "frame $frame of $way, $height high, turned by $turn")
            }
            repeat(3) { assertEquals(8, stage.paint().single().bands().size, "once it stands") }
            // It is kept by now; a jump after that may be the last one.
            x = 0f
            stage.paint()
            repeat(3) { assertEquals(8, stage.paint().single().bands().size, "after a jump") }
        }
    }

    /** The cap hides the neck's open rim, and so its band, which lies nearer than the neck's middle. */
    @Test
    fun whatHidesATriangleHidesItsBand() {
        val neck = Mesh.lathe(listOf(Point(0.5f, -1f), Point(0.5f, 0.5f)), rgb(0xFFFF00), segments = 24)
        val cap = Mesh.lathe(listOf(Point(0.56f, 0.2f), Point(0.56f, 0.7f), Point(0f, 0.7f)), rgb(0x800000), segments = 24)
        for (mend in listOf(false, true)) {
            val drawn = Stage { smoothEdges = true; mendOverlaps = mend; mesh(neck, lit = false); mesh(cap, lit = false) }.paint().single()
            // The last of the cap's faces come after every band of the neck near the middle.
            val yellow = drawn.bands().filter { t -> drawn.colors[t * 3] and 0xFFFFFF == 0xFFFF00 && abs(drawn.corner(t, 0).x - 50f) < 3f && drawn.corner(t, 0).y < 49f }
            assertTrue(yellow.isNotEmpty())
            for (t in yellow) {
                val at = drawn.corner(t, 0)
                val over = (t + 1 until drawn.count).any { drawn.colors[it * 3] and 0xFFFFFF == 0x800000 && !drawn.isBand(it) && covers(drawn, it, at) }
                assertTrue(over, "the band at $at shows through the cap")
            }
        }
    }

    private fun covers(op: DrawOp.Triangles, t: Int, p: Point): Boolean {
        val a = op.corner(t, 0); val b = op.corner(t, 1); val c = op.corner(t, 2)
        fun side(a: Point, b: Point) = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
        val s = side(a, b); val u = side(b, c); val v = side(c, a)
        return (s >= 0 && u >= 0 && v >= 0) || (s <= 0 && u <= 0 && v <= 0)
    }
}
