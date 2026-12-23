package dev.kpui

import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [Scene3DScope.mendOverlaps]: triangles that the sort by their middles gets wrong. */
class Scene3DOverlapTest {
    private class Host(override val hasDepthBuffer: Boolean) : WindowHost by FakeHost()

    private class Stage(val content: Scene3DScope.() -> Unit) : View() {
        var frame by state(0)
        var camera = CAMERA
        var scope: Scene3DScope? = null

        override fun render(): Element = canvas({ size(SIZE.px) }) {
            frame.let { }
            scene3d(camera) { scope = this; content() }
        }

        val window = Window(Host(false), this)

        fun paint(): List<DrawOp.Triangles> {
            frame++
            window.draw(SIZE, SIZE)
            return window.scene.ops.filterIsInstance<DrawOp.Triangles>()
        }
    }

    // A bottle of a few tall faces in a ring of many small ones: its middles lie nearer than
    // those of the ring's faces, though the ring is around it.
    private val bottle = Mesh.lathe(listOf(Point(0.95f, -1.6f), Point(0.95f, 1.6f)), rgb(0xC9B037), segments = 9)
    private val ring = Mesh.lathe(listOf(Point(1.06f, -0.7f), Point(1.06f, -0.45f), Point(1.06f, -0.2f)), rgb(0x222222), segments = 40)

    private fun Scene3DScope.bottleInRing(turn: Float = 0f) {
        mesh(bottle, Transform3D().rotateY(turn))
        mesh(ring, Transform3D().rotateY(turn))
    }

    /** Which share of the picture shows a triangle that is not the nearest there, when all are drawn in order. */
    private fun wrongShare(op: DrawOp.Triangles): Float {
        val depths = op.depths!!
        val nearest = FloatArray(LOOKS * LOOKS) { Float.MAX_VALUE }
        val shown = FloatArray(LOOKS * LOOKS) { Float.MAX_VALUE }
        val step = SIZE / LOOKS
        for (t in 0 until op.count) {
            val i = t * 6
            val ax = op.xy[i]; val ay = op.xy[i + 1]; val bx = op.xy[i + 2]; val by = op.xy[i + 3]; val cx = op.xy[i + 4]; val cy = op.xy[i + 5]
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (area == 0f) continue
            val rows = max(0, (min(ay, min(by, cy)) / step).toInt() - 1)..min(LOOKS - 1, (max(ay, max(by, cy)) / step).toInt())
            val columns = max(0, (min(ax, min(bx, cx)) / step).toInt() - 1)..min(LOOKS - 1, (max(ax, max(bx, cx)) / step).toInt())
            for (row in rows) for (column in columns) {
                val x = (column + 0.37f) * step
                val y = (row + 0.41f) * step
                val b = ((x - ax) * (cy - ay) - (cx - ax) * (y - ay)) / area
                val c = ((bx - ax) * (y - ay) - (x - ax) * (by - ay)) / area
                if (b < 0f || c < 0f || b + c > 1f) continue
                val depth = depths[t * 3] + b * (depths[t * 3 + 1] - depths[t * 3]) + c * (depths[t * 3 + 2] - depths[t * 3])
                val at = row * LOOKS + column
                shown[at] = depth
                nearest[at] = min(nearest[at], depth)
            }
        }
        var covered = 0
        var wrong = 0
        for (at in nearest.indices) {
            if (nearest[at] == Float.MAX_VALUE) continue
            covered++
            if (shown[at] > nearest[at] + 0.002f) wrong++
        }
        return wrong / covered.toFloat()
    }

    @Test
    fun aRingLiesOverTheBottleInIt() {
        var turn = 0f
        val plain = Stage { bottleInRing(turn) }
        val mended = Stage { mendOverlaps = true; bottleInRing(turn) }
        for (step in 0 until 4) {
            turn = step * 11f
            val before = plain.paint().single()
            val after = mended.paint().single()
            assertTrue(wrongShare(before) > 0.01f, "at $turn the sort alone gets ${wrongShare(before)} wrong")
            assertTrue(wrongShare(after) < 0.0005f, "at $turn ${wrongShare(after)} is still wrong")
            // The same triangles, in another order.
            assertEquals(triangles(before), triangles(after))
        }
    }

    private fun triangles(op: DrawOp.Triangles): Set<List<Float>> =
        (0 until op.count).map { t -> List(6) { op.xy[t * 6 + it] } }.toSet()

    @Test
    fun itIsOffUntilAskedForAndWhereDepthsAreKept() {
        val plain = Stage { bottleInRing() }.paint().single()
        var mend = true
        val stage = Stage { if (mend) mendOverlaps = true; bottleInRing() }
        assertTrue(!stage.paint().single().xy.contentEquals(plain.xy))
        // The very same scene, without: not the last frame again, though nothing moved.
        repeat(3) { stage.paint() }
        assertTrue(stage.scope!!.unchangedFrames > 0, "a mended scene that stands still is not mended again")
        mend = false
        assertContentEquals(plain.xy, stage.paint().single().xy)
        mend = true
        assertTrue(!stage.paint().single().xy.contentEquals(plain.xy))

        val gpu = Stage { mendOverlaps = true; bottleInRing() }
        val window = Window(Host(true), gpu)
        window.draw(SIZE, SIZE)
        assertContentEquals(plain.xy, window.scene.ops.filterIsInstance<DrawOp.Triangles>().single().xy)
    }

    /** Most of the scene stands and a small thing moves before it, which the sort then puts between what it kept. */
    @Test
    fun whatMovesIsMendedWithWhatStands() {
        val ball = Mesh.sphere(0.2f, rgb(0x3B7DD8), segments = 8, rings = 6)
        var x = -1f
        val scene: Scene3DScope.() -> Unit = {
            mendOverlaps = true
            bottleInRing()
            for (i in 0 until 12) mesh(ring, Transform3D().translate(0f, 0.15f * i - 0.6f, 0f).scale(0.8f))
            mesh(ball, Transform3D().translate(x, 0f, 1.5f))
        }
        val stage = Stage(scene)
        repeat(8) {
            x += 0.2f
            val drawn = stage.paint().single()
            assertContentEquals(Stage(scene).paint().single().xy, drawn.xy)
            assertTrue(wrongShare(drawn) < 0.0005f)
        }
    }

    @Test
    fun layersTheGroundAndItsShadowsKeepTheirOrder() {
        val floor = Mesh.plane(6f, 6f, rgb(0x9CC484))
        val sign = Mesh.box(0.4f, 0.4f, 0.1f, rgb(0xFF0000))
        val stage = Stage {
            mendOverlaps = true
            ground(floor, Transform3D().translate(0f, -1.6f, 0f))
            // Behind the bottle and drawn over it all the same, as a higher layer is.
            mesh(sign, Transform3D().translate(0f, 0.8f, -2f), layer = 1)
            mesh(bottle, castsShadow = true)
            mesh(ring)
        }
        stage.camera = Camera(Point3D(0f, 1.5f, 6f), fieldOfView = 40f)
        val ops = stage.paint()
        assertEquals(3, ops.size, "the ground, the shadow and the rest")
        val rest = ops.last()
        val last = rest.colors[(rest.count - 1) * 3]
        assertTrue(Color(last).red > 0 && Color(last).green == 0, "the sign comes last")
    }

    /** Two sheets that cut through each other have no right order: it must come to an end, and give one of the two. */
    @Test
    fun whatCutsThroughEachOtherStaysWhole() {
        val sheets = List(12) { Mesh.plane(2f, 2f, Color(0xFF000000.toInt() or (it * 0x10203))) }
        val stage = Stage {
            mendOverlaps = true
            for ((i, sheet) in sheets.withIndex()) mesh(sheet, Transform3D().rotateY(i * 29f).rotateX(90f - i * 5f))
        }
        val plain = Stage { for ((i, sheet) in sheets.withIndex()) mesh(sheet, Transform3D().rotateY(i * 29f).rotateX(90f - i * 5f)) }
        val drawn = stage.paint().single()
        val sorted = plain.paint().single()
        assertEquals(sorted.count, drawn.count)
        assertEquals(triangles(sorted), triangles(drawn))
        assertTrue(wrongShare(drawn) <= wrongShare(sorted), "${wrongShare(drawn)} wrong, ${wrongShare(sorted)} before")
    }

    private companion object {
        const val SIZE = 300f
        const val LOOKS = 300
        val CAMERA = Camera(Point3D(0f, 1.4f, 6f), fieldOfView = 40f)
    }
}
