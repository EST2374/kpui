package dev.kpui.editor.svg

import dev.kpui.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Moves, turns and stretches points: x' = [a] x + [c] y + [e] and y' = [b] x + [d] y + [f], as SVG's `matrix` does. */
internal class Affine(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
    fun x(x: Float, y: Float): Float = a * x + c * y + e
    fun y(x: Float, y: Float): Float = b * x + d * y + f

    /** First [inner], then this. */
    operator fun times(inner: Affine): Affine = Affine(
        a * inner.a + c * inner.b, b * inner.a + d * inner.b,
        a * inner.c + c * inner.d, b * inner.c + d * inner.d,
        a * inner.e + c * inner.f + e, b * inner.e + d * inner.f + f,
    )

    /** How much larger a shape gets, taken over both directions. */
    val scale: Float get() = sqrt(abs(a * d - b * c))

    /** [path] with every point moved. */
    fun map(path: Path): Path {
        val out = Path()
        var i = 0
        fun p(at: Int) = path.coordinate(i + at)
        for (v in 0 until path.verbCount) when (path.verb(v)) {
            Path.Verb.Move -> { out.moveTo(x(p(0), p(1)), y(p(0), p(1))); i += 2 }
            Path.Verb.Line -> { out.lineTo(x(p(0), p(1)), y(p(0), p(1))); i += 2 }
            Path.Verb.Quad -> { out.quadTo(x(p(0), p(1)), y(p(0), p(1)), x(p(2), p(3)), y(p(2), p(3))); i += 4 }
            Path.Verb.Cubic -> {
                out.cubicTo(x(p(0), p(1)), y(p(0), p(1)), x(p(2), p(3)), y(p(2), p(3)), x(p(4), p(5)), y(p(4), p(5)))
                i += 6
            }
            Path.Verb.Close -> out.close()
        }
        return out
    }

    companion object {
        val Same = Affine(1f, 0f, 0f, 1f, 0f, 0f)
        fun moved(x: Float, y: Float) = Affine(1f, 0f, 0f, 1f, x, y)
        fun scaled(x: Float, y: Float) = Affine(x, 0f, 0f, y, 0f, 0f)
        fun turned(degrees: Float): Affine {
            val radians = degrees * PI.toFloat() / 180f
            return Affine(cos(radians), sin(radians), -sin(radians), cos(radians), 0f, 0f)
        }
        fun skewed(x: Float, y: Float) =
            Affine(1f, tan(y * PI.toFloat() / 180f), tan(x * PI.toFloat() / 180f), 1f, 0f, 0f)
    }
}

/**
 * One piece of a path with its curves cut into straight lines: x and y of [count] points.
 * [onCurve] says which of them lie inside a curve, where the piece has no corner.
 */
internal class Polyline(val points: FloatArray, val count: Int, val onCurve: BooleanArray, val closed: Boolean)

/** The pieces of [path], no line farther than [tolerance] from its curve. */
internal fun flattened(path: Path, tolerance: Float): List<Polyline> {
    val out = ArrayList<Polyline>()
    var points = FloatArray(32)
    var smooth = BooleanArray(16)
    var count = 0
    fun put(x: Float, y: Float, inside: Boolean) {
        // Two points in one place have no direction between them.
        if (count > 0 && points[2 * count - 2] == x && points[2 * count - 1] == y) return
        if (2 * count + 2 > points.size) {
            points = points.copyOf(points.size * 2)
            smooth = smooth.copyOf(smooth.size * 2)
        }
        points[2 * count] = x
        points[2 * count + 1] = y
        smooth[count++] = inside
    }
    fun end(closed: Boolean) {
        if (closed && count > 1 && points[0] == points[2 * count - 2] && points[1] == points[2 * count - 1]) count--
        if (count > 0) out.add(Polyline(points.copyOf(2 * count), count, smooth.copyOf(count), closed))
        count = 0
    }
    // A long path has curves nobody sees one by one.
    val most = (MOST_POINTS / maxOf(1, path.verbCount)).coerceIn(1, 256).toFloat()
    // Half of how far a curve swings away from its handles tells into how many lines it goes.
    fun parts(swing: Float, share: Float): Int = ceil(sqrt(share * swing / tolerance)).let { if (it.isNaN()) 1 else it.coerceIn(1f, most).toInt() }
    var x = 0f
    var y = 0f
    var startX = 0f
    var startY = 0f
    var i = 0
    for (v in 0 until path.verbCount) {
        val verb = path.verb(v)
        if (verb != Path.Verb.Move && verb != Path.Verb.Close && count == 0) put(x, y, false)
        fun p(at: Int) = path.coordinate(i + at)
        when (verb) {
            Path.Verb.Move -> {
                end(closed = false)
                x = p(0); y = p(1); startX = x; startY = y
                put(x, y, false)
                i += 2
            }
            Path.Verb.Line -> { x = p(0); y = p(1); put(x, y, false); i += 2 }
            Path.Verb.Quad -> {
                val cx = p(0); val cy = p(1); val ex = p(2); val ey = p(3)
                val n = parts(hypot(x - 2 * cx + ex, y - 2 * cy + ey), 0.25f)
                for (k in 1..n) {
                    if (k == n) { put(ex, ey, false); break }
                    val t = k.toFloat() / n
                    val s = 1f - t
                    put(s * s * x + 2 * s * t * cx + t * t * ex, s * s * y + 2 * s * t * cy + t * t * ey, true)
                }
                x = ex; y = ey
                i += 4
            }
            Path.Verb.Cubic -> {
                val ax = p(0); val ay = p(1); val bx = p(2); val by = p(3); val ex = p(4); val ey = p(5)
                val n = parts(maxOf(hypot(x - 2 * ax + bx, y - 2 * ay + by), hypot(ax - 2 * bx + ex, ay - 2 * by + ey)), 0.75f)
                for (k in 1..n) {
                    if (k == n) { put(ex, ey, false); break }
                    val t = k.toFloat() / n
                    val s = 1f - t
                    val q0 = s * s * s; val q1 = 3 * s * s * t; val q2 = 3 * s * t * t; val q3 = t * t * t
                    put(q0 * x + q1 * ax + q2 * bx + q3 * ex, q0 * y + q1 * ay + q2 * by + q3 * ey, true)
                }
                x = ex; y = ey
                i += 6
            }
            Path.Verb.Close -> { end(closed = true); x = startX; y = startY }
        }
    }
    end(closed = false)
    return out
}

private const val MOST_POINTS = 2_000_000

/** The box around some points; [isEmpty] until one was [add]ed. */
internal class Bounds {
    var left = Float.POSITIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    val isEmpty: Boolean get() = left > right
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun add(x: Float, y: Float) {
        if (x < left) left = x
        if (x > right) right = x
        if (y < top) top = y
        if (y > bottom) bottom = y
    }

    fun add(line: Polyline) {
        for (i in 0 until line.count) add(line.points[2 * i], line.points[2 * i + 1])
    }

    companion object {
        fun of(path: Path, tolerance: Float): Bounds = Bounds().also { box -> flattened(path, tolerance).forEach(box::add) }
    }
}

/**
 * [path] filled by the even-odd rule, as one that looks the same filled by the other: kpui's
 * renderers fill whatever a path winds around. A piece that lies in an odd number of others is
 * a hole and goes the other way round. That is all of it where pieces lie in each other, which
 * is how holes are drawn; pieces that cross, or one that crosses itself, keep no hole there.
 */
internal fun evenOddAsWinding(path: Path, tolerance: Float): Path {
    val pieces = flattened(path, tolerance)
    if (pieces.size < 2 || pieces.size.toLong() * pieces.sumOf { it.count } > MOST_TESTS) return path
    val boxes = pieces.map { Bounds().apply { add(it) } }
    val out = Path()
    for ((i, piece) in pieces.withIndex()) {
        if (piece.count < 3) continue
        // A point on the way, since corners are where pieces touch.
        val x = (piece.points[0] + piece.points[2]) / 2f
        val y = (piece.points[1] + piece.points[3]) / 2f
        var around = 0
        for ((k, other) in pieces.withIndex()) {
            val box = boxes[k]
            if (k != i && other.count > 2 && x >= box.left && x <= box.right && y >= box.top && y <= box.bottom && holds(other, x, y)) around++
        }
        val forward = area(piece) > 0f == (around % 2 == 0)
        for (n in 0 until piece.count) {
            val at = if (forward) n else piece.count - 1 - n
            if (n == 0) out.moveTo(piece.points[2 * at], piece.points[2 * at + 1]) else out.lineTo(piece.points[2 * at], piece.points[2 * at + 1])
        }
        out.close()
    }
    return out
}

private const val MOST_TESTS = 50_000_000L

private fun area(line: Polyline): Float {
    var sum = 0f
    var k = line.count - 1
    for (i in 0 until line.count) {
        sum += line.points[2 * k] * line.points[2 * i + 1] - line.points[2 * i] * line.points[2 * k + 1]
        k = i
    }
    return sum
}

private fun holds(line: Polyline, x: Float, y: Float): Boolean {
    var inside = false
    var k = line.count - 1
    for (i in 0 until line.count) {
        val yi = line.points[2 * i + 1]
        val yk = line.points[2 * k + 1]
        if (yi > y != yk > y && x < (line.points[2 * k] - line.points[2 * i]) * (y - yi) / (yk - yi) + line.points[2 * i]) inside = !inside
        k = i
    }
    return inside
}

/** How the ends of a line look. */
internal enum class LineCap { Butt, Round, Square }

/** How the corners of a line look. */
internal enum class LineJoin { Miter, Round, Bevel }

/** How a line along a path is drawn. */
internal class Pen(
    val width: Float,
    val cap: LineCap = LineCap.Butt,
    val join: LineJoin = LineJoin.Miter,
    val miterLimit: Float = 4f,
    val dashes: FloatArray? = null,
    val dashOffset: Float = 0f,
)

/**
 * The line that [pen] draws along [path], as a shape to be filled: the renderers' own lines have
 * round ends and corners only, and no gradients.
 */
internal fun lineAsShape(path: Path, pen: Pen, tolerance: Float): Path = LineShaper(pen, tolerance).draw(path)

private class LineShaper(private val pen: Pen, private val tolerance: Float) {
    private val half = pen.width / 2f
    private val out = Path()

    fun draw(path: Path): Path {
        if (!(half > 0f)) return out
        for (line in flattened(path, tolerance)) {
            val dashes = pen.dashes
            if (dashes == null) along(line) else dashed(line, dashes)
        }
        return out
    }

    // The dashes of [line], each a line of its own.
    private fun dashed(line: Polyline, dashes: FloatArray) {
        val whole = dashes.sum()
        val length = lengthOf(line)
        // More dashes than anybody sees apart are a line.
        if (!(whole > 0f) || length / whole * dashes.size > MOST_DASHES) return along(line)
        var which = 0
        var left = pen.dashOffset % whole
        if (left < 0f) left += whole
        while (left > 0f && left >= dashes[which]) {
            left -= dashes[which]
            which = (which + 1) % dashes.size
        }
        left = dashes[which] - left
        var points = FloatArray(2 * (line.count + 2))
        var smooth = BooleanArray(line.count + 2)
        var count = 0
        // On a closed line the first dash waits for the last, which may go on in it.
        var waits = line.closed && which % 2 == 0
        var first: Polyline? = null
        fun put(x: Float, y: Float, inside: Boolean) {
            if (count > 0 && points[2 * count - 2] == x && points[2 * count - 1] == y) return
            points[2 * count] = x
            points[2 * count + 1] = y
            smooth[count++] = inside
        }
        fun end() {
            if (count > 0) {
                val dash = Polyline(points.copyOf(2 * count), count, smooth.copyOf(count), closed = false)
                if (waits) first = dash else along(dash)
            }
            waits = false
            count = 0
        }
        if (which % 2 == 0) put(line.points[0], line.points[1], false)
        for (i in 1 until line.count + if (line.closed) 1 else 0) {
            val from = i - 1
            val to = i % line.count
            val x = line.points[2 * from]
            val y = line.points[2 * from + 1]
            val dx = line.points[2 * to] - x
            val dy = line.points[2 * to + 1] - y
            val step = hypot(dx, dy)
            var gone = 0f
            while (step - gone > left) {
                gone += left
                val t = gone / step
                if (which % 2 == 0) {
                    if (left > 0f || count == 0) put(x + dx * t, y + dy * t, false)
                    end()
                } else {
                    put(x + dx * t, y + dy * t, false)
                }
                which = (which + 1) % dashes.size
                left = dashes[which]
            }
            left -= step - gone
            if (which % 2 == 0) put(line.points[2 * to], line.points[2 * to + 1], line.onCurve[to])
        }
        val begun = first
        if (begun != null && which % 2 == 0 && count > 0) {
            points = points.copyOf(2 * (count + begun.count))
            smooth = smooth.copyOf(count + begun.count)
            for (i in 0 until begun.count) put(begun.points[2 * i], begun.points[2 * i + 1], begun.onCurve[i])
        } else if (begun != null) {
            along(begun)
        }
        waits = false
        if (which % 2 == 0) end()
    }

    private fun lengthOf(line: Polyline): Float {
        var sum = 0f
        for (i in 1 until line.count + if (line.closed) 1 else 0) {
            val to = i % line.count
            sum += hypot(line.points[2 * to] - line.points[2 * i - 2], line.points[2 * to + 1] - line.points[2 * i - 1])
        }
        return sum
    }

    // Goes along [line] as far as it bends gently and draws that as one shape. At a corner a new
    // one begins and what the corner needs is drawn over both, so nothing has to be cut.
    private fun along(line: Polyline) {
        val n = line.count
        fun x(i: Int) = line.points[2 * (i % n)]
        fun y(i: Int) = line.points[2 * (i % n) + 1]
        if (n == 1) return dot(x(0), y(0))
        // Two points and back again are a line, whether it is closed or not.
        val closed = line.closed && n > 2
        val steps = if (closed) n else n - 1
        val dx = FloatArray(steps)
        val dy = FloatArray(steps)
        val length = FloatArray(steps)
        for (i in 0 until steps) {
            val lx = x(i + 1) - x(i)
            val ly = y(i + 1) - y(i)
            length[i] = hypot(lx, ly)
            dx[i] = if (length[i] > 0f) lx / length[i] else 1f
            dy[i] = if (length[i] > 0f) ly / length[i] else 0f
        }
        // Where a gentle bend's two sides are, as a way from its point; NaN where it is a corner.
        val sideX = FloatArray(n)
        val sideY = FloatArray(n)
        for (i in 0 until n) {
            if (!closed && (i == 0 || i == n - 1)) { sideX[i] = Float.NaN; continue }
            val before = (i + steps - 1) % steps
            val cross = dx[before] * dy[i] - dy[before] * dx[i]
            val dot = dx[before] * dx[i] + dy[before] * dy[i]
            val lean = abs(cross) / (1f + dot)
            if (dot < GENTLE || half * lean > minOf(length[before], length[i])) { sideX[i] = Float.NaN; continue }
            sideX[i] = (dy[before] + dy[i]) / (1f + dot) * half
            sideY[i] = -(dx[before] + dx[i]) / (1f + dot) * half
        }
        var from = 0
        // A closed line begins at a corner if it has one.
        if (closed) while (from < n && !sideX[from].isNaN()) from++
        if (from == n) from = 0
        var start = from
        for (i in from + 1..from + steps) {
            val at = i % n
            if (i < from + steps && !sideX[at].isNaN()) continue
            run(start, i, line, dx, dy, sideX, sideY, steps)
            if (closed && sideX[at].isNaN() || i < from + steps) {
                corner(x(at), y(at), dx[(i - 1) % steps], dy[(i - 1) % steps], dx[i % steps], dy[i % steps], line.onCurve[at])
            }
            start = i
        }
        if (!closed) {
            cap(x(0), y(0), -dx[0], -dy[0])
            cap(x(n - 1), y(n - 1), dx[steps - 1], dy[steps - 1])
        }
    }

    private fun run(
        first: Int, last: Int, line: Polyline,
        dx: FloatArray, dy: FloatArray, sideX: FloatArray, sideY: FloatArray, steps: Int,
    ) {
        val n = sideX.size
        fun away(i: Int, vertical: Boolean): Float {
            val at = i % n
            if (!sideX[at].isNaN()) return if (vertical) sideY[at] else sideX[at]
            val step = (if (i == last) i - 1 else i) % steps
            return if (vertical) -dx[step] * half else dy[step] * half
        }
        for (i in first..last) {
            val at = i % n
            val px = line.points[2 * at] + away(i, false)
            val py = line.points[2 * at + 1] + away(i, true)
            if (i == first) out.moveTo(px, py) else out.lineTo(px, py)
        }
        // What a corner adds begins in its point, so that has to be on this shape's edge as well:
        // beside a point that lies only almost on it, a trace of the ground shows through.
        fun point(i: Int) {
            val at = i % n
            if (sideX[at].isNaN()) out.lineTo(line.points[2 * at], line.points[2 * at + 1])
        }
        point(last)
        for (i in last downTo first) out.lineTo(line.points[2 * (i % n)] - away(i, false), line.points[2 * (i % n) + 1] - away(i, true))
        point(first)
        out.close()
    }

    // What is missing on the outer side of a corner.
    private fun corner(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float, onCurve: Boolean) {
        val cross = ax * by - ay * bx
        val dot = ax * bx + ay * by
        if (cross == 0f && dot > 0f) return
        // The outer side is the left one where the line turns right.
        val side = if (cross > 0f) half else -half
        val x0 = x + ay * side
        val y0 = y - ax * side
        val x1 = x + by * side
        val y1 = y - bx * side
        if (onCurve || pen.join == LineJoin.Round) return fan(x, y, x0, y0, x1, y1, cross > 0f)
        val points = ArrayList<Float>(8)
        points += listOf(x, y, x0, y0)
        // The sine of half the angle between the two lines is one over the miter's length.
        val sine = sqrt(maxOf(0f, (1f + dot) / 2f))
        if (pen.join == LineJoin.Miter && sine > 0f && 1f / sine <= pen.miterLimit) {
            points += x + (ay + by) / (1f + dot) * side
            points += y - (ax + bx) / (1f + dot) * side
        }
        points += listOf(x1, y1)
        polygon(points, reversed = cross <= 0f)
    }

    private fun fan(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float, clockwise: Boolean) {
        val from = atan2(y0 - y, x0 - x)
        var turn = atan2(y1 - y, x1 - x) - from
        if (clockwise && turn < 0f) turn += 2 * PI.toFloat()
        if (!clockwise && turn > 0f) turn -= 2 * PI.toFloat()
        val points = arrayListOf(x, y, x0, y0)
        val n = arcParts(turn)
        for (k in 1 until n) {
            val at = from + turn * k / n
            points += x + half * cos(at)
            points += y + half * sin(at)
        }
        points += x1
        points += y1
        polygon(points, reversed = !clockwise)
    }

    private fun arcParts(turn: Float): Int =
        ceil(abs(turn) / (2f * sqrt(2f * minOf(tolerance, half) / half))).coerceIn(1f, 128f).toInt()

    private fun cap(x: Float, y: Float, dx: Float, dy: Float) {
        when (pen.cap) {
            LineCap.Butt -> Unit
            LineCap.Round -> fan(x, y, x + dy * half, y - dx * half, x - dy * half, y + dx * half, clockwise = true)
            LineCap.Square -> polygon(
                arrayListOf(
                    x + dy * half, y - dx * half, x + (dy + dx) * half, y + (dy - dx) * half,
                    x + (dx - dy) * half, y + (dx + dy) * half, x - dy * half, y + dx * half,
                ),
                reversed = false,
            )
        }
    }

    // A line without a length is seen by its ends alone.
    private fun dot(x: Float, y: Float) {
        cap(x, y, 1f, 0f)
        cap(x, y, -1f, 0f)
    }

    // All shapes go the same way round: two that overlap then never leave a hole.
    private fun polygon(points: List<Float>, reversed: Boolean) {
        val n = points.size / 2
        for (k in 0 until n) {
            val at = if (reversed) n - 1 - k else k
            if (k == 0) out.moveTo(points[2 * at], points[2 * at + 1]) else out.lineTo(points[2 * at], points[2 * at + 1])
        }
        out.close()
    }

    private companion object {
        /** The cosine of the bend up to which two lines count as one that goes on. */
        const val GENTLE = 0.94f
        const val MOST_DASHES = 10_000
    }
}
