package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [mergeContours], by the areas of what it makes and by points inside and outside. */
class PathMergeTest {
    private fun polygon(vararg xy: Float, closed: Boolean = true): Contour {
        val n = xy.size / 2
        val out = ArrayList<Float>()
        out.add(xy[0]); out.add(xy[1])
        for (k in 1..(if (closed) n else n - 1)) {
            val from = 2 * (k - 1)
            val to = 2 * (k % n)
            // Handles on the ends, as After Effects writes a corner.
            for (at in intArrayOf(from, to, to)) { out.add(xy[at]); out.add(xy[at + 1]) }
        }
        return Contour(out.toFloatArray(), closed)
    }

    private fun box(x: Float, y: Float, w: Float, h: Float) = polygon(x, y, x + w, y, x + w, y + h, x, y + h)

    private fun circle(x: Float, y: Float, r: Float): Contour {
        val k = 0.5522848f * r
        return Contour(
            floatArrayOf(
                x, y - r,
                x + k, y - r, x + r, y - k, x + r, y,
                x + r, y + k, x + k, y + r, x, y + r,
                x - k, y + r, x - r, y + k, x - r, y,
                x - r, y - k, x - k, y - r, x, y - r,
            ),
            true,
        )
    }

    private fun flat(contour: Contour): FloatArray {
        val p = contour.points
        val out = ArrayList<Float>()
        for (c in 0 until contour.curves) for (s in 0 until STEPS) {
            val t = s.toFloat() / STEPS
            val u = 1f - t
            for (axis in 0..1) {
                val i = 6 * c + axis
                out.add(u * u * u * p[i] + 3f * u * u * t * p[i + 2] + 3f * u * t * t * p[i + 4] + t * t * t * p[i + 6])
            }
        }
        out.add(p[p.size - 2]); out.add(p[p.size - 1])
        return out.toFloatArray()
    }

    /** The area the contours enclose, holes taken off. */
    private fun area(contours: List<Contour>): Float {
        var twice = 0.0
        for (contour in contours) {
            val p = flat(contour)
            val n = p.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                twice += p[2 * i].toDouble() * p[2 * j + 1] - p[2 * j].toDouble() * p[2 * i + 1]
            }
        }
        return (twice / 2).toFloat()
    }

    /** How often the contours go round ([x], [y]), and how near they come to it. */
    private fun around(contours: List<FloatArray>, x: Float, y: Float): Pair<Int, Float> {
        var winding = 0
        var near = Float.MAX_VALUE
        for (p in contours) {
            val n = p.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                val ax = p[2 * i] - x; val ay = p[2 * i + 1] - y
                val bx = p[2 * j] - x; val by = p[2 * j + 1] - y
                val dx = bx - ax; val dy = by - ay
                val length = dx * dx + dy * dy
                val t = if (length == 0f) 0f else (-(ax * dx + ay * dy) / length).coerceIn(0f, 1f)
                near = minOf(near, abs(ax + dx * t) + abs(ay + dy * t))
                if (ay <= 0f != by <= 0f) {
                    val cross = ax * by - ay * bx
                    if (by > ay && cross > 0f) winding++
                    if (by <= ay && cross < 0f) winding--
                }
            }
        }
        return winding to near
    }

    private fun merge(merge: ShapeMerge, vararg shapes: Contour) = mergeContours(shapes.map { listOf(it) }, merge)

    private fun assertArea(expected: Float, contours: List<Contour>, within: Float = 0.05f) =
        assertTrue(abs(expected - area(contours)) <= within, "area ${area(contours)}, not $expected")

    @Test
    fun twoSquaresInEveryWay() {
        val a = box(0f, 0f, 10f, 10f)
        val b = box(5f, 5f, 10f, 10f)
        assertArea(175f, merge(ShapeMerge.Unite, a, b))
        assertArea(75f, merge(ShapeMerge.Subtract, a, b))
        assertArea(25f, merge(ShapeMerge.Intersect, a, b))
        assertArea(150f, merge(ShapeMerge.Exclude, a, b))
        // One outline with a corner for each of theirs outside the other and for where they met.
        val united = merge(ShapeMerge.Unite, a, b)
        assertEquals(1, united.size)
        assertEquals(8, united[0].curves)
        assertTrue(united[0].closed)
    }

    @Test
    fun aHoleRunsTheOtherWayRound() {
        val ring = merge(ShapeMerge.Subtract, circle(0f, 0f, 20f), circle(0f, 0f, 10f))
        assertEquals(2, ring.size)
        assertEquals(listOf(-1, 1), ring.map { if (area(listOf(it)) > 0f) 1 else -1 }.sorted())
        // Whichever way the shapes ran, what is outside runs clockwise.
        val reversed = polygon(0f, 10f, 10f, 10f, 10f, 0f, 0f, 0f)
        assertArea(100f, merge(ShapeMerge.Unite, reversed, reversed))
    }

    @Test
    fun curvesStayCurves() {
        // Two half moons: each circle's outline is cut in two places only.
        val both = merge(ShapeMerge.Unite, circle(0f, 0f, 20f), circle(20f, 0f, 20f))
        assertEquals(1, both.size)
        assertTrue(both[0].curves <= 8, "${both[0].curves} curves")
        // One that is not cut comes back with its own four.
        val alone = merge(ShapeMerge.Subtract, circle(0f, 0f, 20f), circle(100f, 0f, 20f))
        assertEquals(4, alone.single().curves)
        assertArea(area(listOf(circle(0f, 0f, 20f))), alone)
    }

    @Test
    fun edgesOnEachOther() {
        val left = box(0f, 0f, 10f, 10f)
        val right = box(10f, 0f, 10f, 10f)
        assertEquals(1, merge(ShapeMerge.Unite, left, right).size)
        assertArea(200f, merge(ShapeMerge.Unite, left, right))
        assertEquals(emptyList(), merge(ShapeMerge.Intersect, left, right))
        assertEquals(emptyList(), merge(ShapeMerge.Exclude, left, left))
        assertEquals(emptyList(), merge(ShapeMerge.Subtract, circle(3f, 4f, 7f), circle(3f, 4f, 7f)))
        assertArea(100f, merge(ShapeMerge.Intersect, left, left))
        // Two that only touch in a corner stay two.
        assertEquals(2, merge(ShapeMerge.Unite, left, box(10f, 10f, 10f, 10f)).size)
    }

    @Test
    fun openEmptyAndEndlessShapes() {
        // An open run is closed with a line, as it is when it is filled.
        assertArea(50f, merge(ShapeMerge.Intersect, polygon(0f, 0f, 10f, 0f, 10f, 10f, closed = false), box(0f, 0f, 10f, 10f)))
        assertEquals(emptyList(), mergeContours(emptyList(), ShapeMerge.Unite))
        assertEquals(emptyList(), mergeContours(listOf(emptyList(), listOf(box(0f, 0f, 9f, 9f))), ShapeMerge.Intersect))
        assertArea(81f, mergeContours(listOf(listOf(box(0f, 0f, 9f, 9f)), emptyList()), ShapeMerge.Subtract))
        assertArea(81f, merge(ShapeMerge.Unite, box(0f, 0f, 9f, 9f), box(0f, 0f, Float.NaN, 9f)))
        assertEquals(emptyList(), merge(ShapeMerge.Unite, box(0f, 0f, 9f, 0f)))
    }

    /** Shapes of all kinds, turned, crossing themselves and lying on each other: every point must be right. */
    @Test
    fun anyShapesPointByPoint() {
        val random = Random(20)
        fun star(): Contour {
            val points = 3 + random.nextInt(9)
            val step = 1 + random.nextInt(3)
            val cx = random.nextFloat() * 60f
            val cy = random.nextFloat() * 60f
            val turn = random.nextFloat() * 6f
            return polygon(*FloatArray(points * 2) {
                val angle = turn + 2f * PI.toFloat() * step * (it / 2) / points
                val r = 10f + 30f * random.nextFloat()
                if (it % 2 == 0) cx + r * cos(angle) else cy + r * sin(angle)
            })
        }
        fun shape(): Contour = when (random.nextInt(4)) {
            0 -> circle(random.nextInt(60).toFloat(), random.nextInt(60).toFloat(), 5f + random.nextInt(30))
            1 -> box(5f * random.nextInt(8), 5f * random.nextInt(8), 5f + 5f * random.nextInt(8), 5f + 5f * random.nextInt(8))
            2 -> Contour(FloatArray(2 + 6 * 3) { random.nextFloat() * 70f }, true)
            else -> star()
        }
        repeat(400) { case ->
            val shapes = List(2 + random.nextInt(3)) { List(1 + random.nextInt(2)) { shape() } }
            val flat = shapes.map { contours -> contours.map { flat(it) } }
            for (merge in ShapeMerge.entries) {
                val merged = mergeContours(shapes, merge)
                val mergedFlat = merged.map { flat(it) }
                repeat(60) {
                    val x = random.nextFloat() * 90f - 10f
                    val y = random.nextFloat() * 90f - 10f
                    val each = flat.map { around(it, x, y) }
                    // Next to an outline, the grid and the straight pieces decide.
                    if (each.all { it.second > 0.1f }) {
                        val expected = when (merge) {
                            ShapeMerge.Unite -> each.any { it.first != 0 }
                            ShapeMerge.Subtract -> each[0].first != 0 && each.drop(1).all { it.first == 0 }
                            ShapeMerge.Intersect -> each.all { it.first != 0 }
                            ShapeMerge.Exclude -> each.count { it.first != 0 } % 2 == 1
                        }
                        // Once round what is inside, and not at all round the rest.
                        assertEquals(if (expected) 1 else 0, around(mergedFlat, x, y).first, "case $case, $merge at ($x, $y)")
                    }
                }
            }
        }
    }

    private companion object {
        const val STEPS = 48
    }
}
