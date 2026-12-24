package dev.kpui.web

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How much of each pixel a set of polygons covers, computed exactly from their area as FreeType's
 * and Skia's anti-aliasing rasterisers compute it (the accumulation method of font-rs). Each
 * line adds the signed area it encloses to the pixels it crosses; a running sum along the rows
 * then gives the winding of every pixel, of which the absolute value, at most 1, is the coverage:
 * the non-zero rule. [write] knows the even-odd rule too.
 *
 * Drawn in pure Kotlin rather than by the browser's canvas, whose anti-aliasing differs between
 * browsers and even between a browser's modes (headless or not, with a GPU or without), so the
 * same page draws the same pixels everywhere.
 */
internal class Coverage {
    var width = 0
        private set
    var height = 0
        private set
    private var cells = FloatArray(0)

    /** Starts an empty mask of [width] by [height] pixels. */
    fun reset(width: Int, height: Int) {
        this.width = width
        this.height = height
        // One extra cell: a line may touch the right edge of the last pixel of a row.
        val size = width * height + 2
        if (cells.size < size) cells = FloatArray(max(size, cells.size * 2)) else cells.fill(0f, 0, size)
    }

    /** Adds the line from (x0, y0) to (x1, y1), in pixels, y downwards. */
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) {
        if (y0 == y1) return
        val direction = if (y0 < y1) 1f else -1f
        val (ax, ay, bx, by) = if (y0 < y1) Quad(x0, y0, x1, y1) else Quad(x1, y1, x0, y0)
        val slope = (bx - ax) / (by - ay)
        val top = max(ay, 0f)
        val bottom = min(by, height.toFloat())
        if (top >= bottom) return
        var x = ax + (top - ay) * slope
        var row = floor(top).toInt()
        while (row < bottom) {
            val rowTop = max(row.toFloat(), top)
            val rowBottom = min(row + 1f, bottom)
            val dy = rowBottom - rowTop
            val xNext = x + slope * dy
            val d = dy * direction
            val start = row * width
            val left = min(x, xNext).coerceIn(0f, width - 0.001f)
            val right = max(x, xNext).coerceIn(0f, width - 0.001f)
            val leftFloor = floor(left)
            val leftIndex = leftFloor.toInt()
            val rightCeil = ceil(right)
            val rightIndex = rightCeil.toInt()
            if (rightIndex <= leftIndex + 1) {
                // Within one pixel: split by where the line is on average.
                val middle = 0.5f * (left + right) - leftFloor
                cells[start + leftIndex] += d - d * middle
                cells[start + leftIndex + 1] += d * middle
            } else {
                val s = 1f / (right - left)
                val leftFraction = left - leftFloor
                val a0 = 0.5f * s * (1f - leftFraction) * (1f - leftFraction)
                val rightFraction = right - rightCeil + 1f
                val am = 0.5f * s * rightFraction * rightFraction
                cells[start + leftIndex] += d * a0
                if (rightIndex == leftIndex + 2) {
                    cells[start + leftIndex + 1] += d * (1f - a0 - am)
                } else {
                    val a1 = s * (1.5f - leftFraction)
                    cells[start + leftIndex + 1] += d * (a1 - a0)
                    for (i in leftIndex + 2 until rightIndex - 1) cells[start + i] += d * s
                    val a2 = a1 + (rightIndex - leftIndex - 3) * s
                    cells[start + rightIndex - 1] += d * (1f - a2 - am)
                }
                cells[start + rightIndex] += d * am
            }
            x = xNext
            row++
        }
    }

    /**
     * Writes the coverage, 0 to 255 a pixel, into [into]; returns whether any pixel is covered.
     * With [evenOdd], what is covered twice is a hole; otherwise it is as full as once.
     */
    fun write(into: ByteArray, evenOdd: Boolean = false): Boolean {
        var sum = 0f
        var any = false
        for (i in 0 until width * height) {
            sum += cells[i]
            var covered = abs(sum)
            if (evenOdd) {
                // Folded, as FreeType does: up to one layer of ink, back to none with the second.
                covered %= 2f
                if (covered > 1f) covered = 2f - covered
            }
            val a = (min(covered, 1f) * 255f + 0.5f).toInt()
            if (a != 0) any = true
            into[i] = a.toByte()
        }
        return any
    }

    private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
}

/**
 * Collects polygons (closed polylines) in points of some unit, to fill or to stroke them. Curves
 * are cut into lines finer than [tolerance] units.
 */
internal class Polylines(private val tolerance: Float) {
    /** x and y of the points of every polyline, one after the other. */
    var points = FloatArray(256)
        private set
    var count = 0
        private set

    /** Where each polyline starts in [points] (in points), and whether it is closed. */
    val starts = ArrayList<Int>()
    val closed = ArrayList<Boolean>()

    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f

    fun clear() {
        count = 0
        starts.clear()
        closed.clear()
    }

    fun moveTo(x: Float, y: Float) {
        starts.add(count)
        closed.add(false)
        add(x, y)
        startX = x; startY = y
    }

    fun lineTo(x: Float, y: Float) {
        if (starts.isEmpty()) moveTo(lastX, lastY)
        if (x == lastX && y == lastY) return
        add(x, y)
    }

    fun quadTo(cx: Float, cy: Float, x: Float, y: Float) {
        val x0 = lastX
        val y0 = lastY
        // A polyline of n pieces is off a quadratic by about |p0 − 2p1 + p2| / (8 n²).
        val bend = hypot(x0 - 2 * cx + x, y0 - 2 * cy + y)
        val n = ceil(sqrt(bend / (8f * tolerance))).toInt().coerceIn(1, 100)
        for (i in 1..n) {
            val t = i.toFloat() / n
            val u = 1 - t
            lineTo(u * u * x0 + 2 * u * t * cx + t * t * x, u * u * y0 + 2 * u * t * cy + t * t * y)
        }
    }

    fun cubicTo(c1x: Float, c1y: Float, c2x: Float, c2y: Float, x: Float, y: Float) {
        val x0 = lastX
        val y0 = lastY
        val bend = max(hypot(x0 - 2 * c1x + c2x, y0 - 2 * c1y + c2y), hypot(c1x - 2 * c2x + x, c1y - 2 * c2y + y))
        val n = ceil(sqrt(3f * bend / (4f * tolerance))).toInt().coerceIn(1, 100)
        for (i in 1..n) {
            val t = i.toFloat() / n
            val u = 1 - t
            val a = u * u * u
            val b = 3 * u * u * t
            val c = 3 * u * t * t
            val d = t * t * t
            lineTo(a * x0 + b * c1x + c * c2x + d * x, a * y0 + b * c1y + c * c2y + d * y)
        }
    }

    fun close() {
        if (starts.isEmpty()) return
        closed[closed.size - 1] = true
        lastX = startX; lastY = startY
    }

    /** The number of points of polyline [index]. */
    fun size(index: Int): Int = (if (index + 1 < starts.size) starts[index + 1] else count) - starts[index]

    private fun add(x: Float, y: Float) {
        if (2 * count + 2 > points.size) points = points.copyOf(points.size * 2)
        points[2 * count] = x
        points[2 * count + 1] = y
        count++
        lastX = x; lastY = y
    }
}

private fun hypot(x: Float, y: Float): Float = sqrt(x * x + y * y)

/**
 * Fills the polylines into [coverage], each as a closed polygon, with every point mapped by
 * x' = [a]·x + [c]·y + [e], y' = [b]·x + [d]·y + [f].
 */
internal fun fill(polylines: Polylines, coverage: Coverage, a: Float, b: Float, c: Float, d: Float, e: Float, f: Float) {
    val p = polylines.points
    for (index in polylines.starts.indices) {
        val start = polylines.starts[index]
        val n = polylines.size(index)
        if (n < 2) continue
        var px = a * p[2 * (start + n - 1)] + c * p[2 * (start + n - 1) + 1] + e
        var py = b * p[2 * (start + n - 1)] + d * p[2 * (start + n - 1) + 1] + f
        for (i in start until start + n) {
            val x = a * p[2 * i] + c * p[2 * i + 1] + e
            val y = b * p[2 * i] + d * p[2 * i + 1] + f
            coverage.line(px, py, x, y)
            px = x; py = y
        }
    }
}

/**
 * The outline of the polylines' stroke, [width] wide, with round caps and joins as the Skia
 * renderer strokes: for each polyline its left side forwards and its right side backwards (the
 * left side of the reversed line), joined by half circles at open ends. Outer corners get arcs,
 * inner ones pass through the corner point, which leaves loops the non-zero rule fills.
 * [arcTolerance] is how far an arc's chords may stray from it, in the polylines' units.
 */
internal fun stroke(source: Polylines, width: Float, arcTolerance: Float, into: Polylines) {
    into.clear()
    val r = width / 2f
    val step = if (r > arcTolerance) 2f * acos(1f - arcTolerance / r) else PI.toFloat() / 2f
    val p = source.points
    for (index in source.starts.indices) {
        val start = source.starts[index]
        var n = source.size(index)
        var closed = source.closed[index]
        // A closed polyline repeats its first point at its end.
        if (closed && n > 1 && p[2 * start] == p[2 * (start + n - 1)] && p[2 * start + 1] == p[2 * (start + n - 1) + 1]) n--
        if (n < 2) {
            // A dot: a round cap on either side is a circle.
            val x = p[2 * start]
            val y = p[2 * start + 1]
            into.moveTo(x + r, y)
            arc(into, x, y, r, 0f, 2f * PI.toFloat(), step)
            into.close()
            continue
        }
        if (n == 2) closed = false
        val xs = FloatArray(n) { p[2 * (start + it)] }
        val ys = FloatArray(n) { p[2 * (start + it) + 1] }
        val rxs = xs.reversedArray()
        val rys = ys.reversedArray()
        if (closed) {
            side(into, xs, ys, r, step, closed = true, first = true)
            into.close()
            side(into, rxs, rys, r, step, closed = true, first = true)
            into.close()
        } else {
            side(into, xs, ys, r, step, closed = false, first = true)
            // The cap at the end: from the left side round to the right.
            val a = atan2(ys[n - 1] - ys[n - 2], xs[n - 1] - xs[n - 2])
            arc(into, xs[n - 1], ys[n - 1], r, a + PI.toFloat() / 2f, a - PI.toFloat() / 2f, step)
            side(into, rxs, rys, r, step, closed = false, first = false)
            val b = atan2(rys[n - 1] - rys[n - 2], rxs[n - 1] - rxs[n - 2])
            arc(into, rxs[n - 1], rys[n - 1], r, b + PI.toFloat() / 2f, b - PI.toFloat() / 2f, step)
            into.close()
        }
    }
}

/**
 * Adds the side of the polyline ([xs], [ys]) at the right of its direction in a y-down system
 * (its left in y-up terms, the side the normal (−dy, dx) rotated points to), [r] away.
 */
private fun side(into: Polylines, xs: FloatArray, ys: FloatArray, r: Float, step: Float, closed: Boolean, first: Boolean) {
    val n = xs.size
    val segments = if (closed) n else n - 1
    fun normalX(i: Int): Float {
        val j = (i + 1) % n
        val l = hypot(xs[j] - xs[i], ys[j] - ys[i])
        return if (l == 0f) 0f else -(ys[j] - ys[i]) / l * r
    }
    fun normalY(i: Int): Float {
        val j = (i + 1) % n
        val l = hypot(xs[j] - xs[i], ys[j] - ys[i])
        return if (l == 0f) 0f else (xs[j] - xs[i]) / l * r
    }
    for (s in 0 until segments) {
        val j = (s + 1) % n
        val nx = normalX(s)
        val ny = normalY(s)
        if (s == 0) {
            if (closed) {
                // Starts with the join at the first point, coming from the last segment.
                join(into, xs[0], ys[0], normalX(segments - 1), normalY(segments - 1), nx, ny, r, step, moveFirst = first)
            } else if (first) {
                into.moveTo(xs[0] + nx, ys[0] + ny)
            } else {
                into.lineTo(xs[0] + nx, ys[0] + ny)
            }
        }
        into.lineTo(xs[j] + nx, ys[j] + ny)
        if (s + 1 < segments) join(into, xs[j], ys[j], nx, ny, normalX(s + 1), normalY(s + 1), r, step, moveFirst = false)
    }
}

/** Turns at ([x], [y]) from the offset ([n1x], [n1y]) to ([n2x], [n2y]): an arc outside, the corner inside. */
private fun join(
    into: Polylines, x: Float, y: Float,
    n1x: Float, n1y: Float, n2x: Float, n2y: Float,
    r: Float, step: Float, moveFirst: Boolean,
) {
    if (moveFirst) into.moveTo(x + n1x, y + n1y) else into.lineTo(x + n1x, y + n1y)
    val cross = n1x * n2y - n1y * n2x
    val dot = n1x * n2x + n1y * n2y
    // The line turns towards the side the offsets are on when the normals turn positively:
    // then this side is inside. Otherwise the offsets part, and an arc closes the gap.
    if (cross < 0f || (cross == 0f && dot < 0f)) {
        val a0 = atan2(n1y, n1x)
        var a1 = atan2(n2y, n2x)
        if (a1 > a0) a1 -= 2f * PI.toFloat()
        arc(into, x, y, r, a0, a1, step)
    } else {
        into.lineTo(x, y)
        into.lineTo(x + n2x, y + n2y)
    }
}

/** Adds the arc around ([x], [y]) from angle [from] to [to], either way round, without its first point. */
private fun arc(into: Polylines, x: Float, y: Float, r: Float, from: Float, to: Float, step: Float) {
    val n = ceil(abs(to - from) / step).toInt().coerceIn(1, 256)
    for (i in 1..n) {
        val a = from + (to - from) * i / n
        into.lineTo(x + r * cos(a), y + r * sin(a))
    }
}
