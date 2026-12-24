package dev.kpui

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What [mergeContours] makes of several shapes. */
internal enum class ShapeMerge {
    /** What any of them covers. */
    Unite,

    /** What the first covers and none of the others does. */
    Subtract,

    /** What all of them cover. */
    Intersect,

    /** What an odd number of them covers. */
    Exclude,
}

/**
 * The outline of [shapes] put together as [merge] says: closed contours that do not cross each
 * other, holes running the other way round than what they are in. Each shape is what its
 * contours cover by the non-zero rule, open ones closed with a line.
 *
 * It is worked out on the outlines themselves and not on pixels, so that the result can be
 * stroked, trimmed and cut with like any other shape, and scales. The outlines are cut into
 * straight pieces on a fine grid, the pieces are cut where they meet, and those stay that have
 * the inside of the result on one side only. Curves come back out as curves: pieces in a row
 * that came from one curve become that part of it again.
 */
internal fun mergeContours(shapes: List<List<Contour>>, merge: ShapeMerge): List<Contour> {
    val merger = ShapeMerger(shapes.size, merge)
    for ((index, contours) in shapes.withIndex()) for (contour in contours) merger.add(contour, index)
    return merger.merged()
}

private class ShapeMerger(private val shapes: Int, private val merge: ShapeMerge) {
    /**
     * Directed straight pieces from (ax, ay) to (bx, by) on the grid: which shape they belong to,
     * and which part of which curve they stand for. Whole numbers, so that on which side of a
     * piece a point lies is exact.
     */
    private class Pieces(size: Int) {
        var count = 0
        var ax = IntArray(size)
        var ay = IntArray(size)
        var bx = IntArray(size)
        var by = IntArray(size)
        var shape = IntArray(size)
        var curve = IntArray(size)
        var from = FloatArray(size)
        var to = FloatArray(size)

        fun add(x0: Int, y0: Int, x1: Int, y1: Int, shape: Int, curve: Int, from: Float, to: Float) {
            if (x0 == x1 && y0 == y1) return
            if (count == ax.size) {
                val size = count * 2
                ax = ax.copyOf(size); ay = ay.copyOf(size); bx = bx.copyOf(size); by = by.copyOf(size)
                this.shape = this.shape.copyOf(size); this.curve = this.curve.copyOf(size)
                this.from = this.from.copyOf(size); this.to = this.to.copyOf(size)
            }
            ax[count] = x0; ay[count] = y0; bx[count] = x1; by[count] = y1
            this.shape[count] = shape; this.curve[count] = curve
            this.from[count] = from; this.to[count] = to
            count++
        }
    }

    /** Pieces by the bands across one axis that they reach into, to find those near a place. */
    private class Bands(private val low: IntArray, private val high: IntArray, count: Int) {
        private val start: Int
        private val width: Int
        val size: Int
        private val firsts: IntArray
        private val items: IntArray

        init {
            var least = Int.MAX_VALUE
            var most = Int.MIN_VALUE
            for (i in 0 until count) {
                least = min(least, min(low[i], high[i]))
                most = max(most, max(low[i], high[i]))
            }
            start = least
            size = (count / 2).coerceIn(1, 2048)
            width = (most - least) / size + 1
            firsts = IntArray(size + 1)
            for (i in 0 until count) for (band in first(i)..last(i)) firsts[band + 1]++
            for (band in 0 until size) firsts[band + 1] += firsts[band]
            items = IntArray(firsts[size])
            val next = firsts.copyOf()
            for (i in 0 until count) for (band in first(i)..last(i)) items[next[band]++] = i
        }

        fun of(place: Int): Int = ((place - start) / width).coerceIn(0, size - 1)
        fun first(piece: Int): Int = of(min(low[piece], high[piece]))
        fun last(piece: Int): Int = of(max(low[piece], high[piece]))

        /** Where the pieces of [band] begin and end in [item]. */
        fun begin(band: Int): Int = firsts[band]
        fun end(band: Int): Int = firsts[band + 1]
        fun item(at: Int): Int = items[at]
    }

    private var pieces = Pieces(256)

    // The curves the pieces came from: the start of each in its contour's points. A straight one
    // is marked, since its handles need not be spread evenly along it.
    private val curvePoints = ArrayList<FloatArray>()
    private var curveAt = IntArray(64)

    fun add(contour: Contour, shape: Int) {
        val p = contour.points
        for (value in p) if (!(abs(value) < REACH)) return
        if (contour.curves == 0) return
        val startX = grid(p[0])
        val startY = grid(p[1])
        var x = startX
        var y = startY
        for (k in 0 until contour.curves) {
            val i = 6 * k
            val x0 = p[i]; val y0 = p[i + 1]; val x1 = p[i + 2]; val y1 = p[i + 3]
            val x2 = p[i + 4]; val y2 = p[i + 5]; val x3 = p[i + 6]; val y3 = p[i + 7]
            val straight = nearLine(x0, y0, x3, y3, x1, y1) && nearLine(x0, y0, x3, y3, x2, y2)
            val curve = curve(p, if (straight) STRAIGHT else i)
            val bend = max(length(x0 - 2f * x1 + x2, y0 - 2f * y1 + y2), length(x1 - 2f * x2 + x3, y1 - 2f * y2 + y3))
            val steps = if (straight) 1 else sqrt(0.75f * bend / TOLERANCE).toInt().coerceIn(1, MAX_STEPS) + 1
            for (s in 1..steps) {
                val t = s.toFloat() / steps
                val u = 1f - t
                val w0 = u * u * u; val w1 = 3f * u * u * t; val w2 = 3f * u * t * t; val w3 = t * t * t
                val nextX = if (s == steps) grid(x3) else grid(w0 * x0 + w1 * x1 + w2 * x2 + w3 * x3)
                val nextY = if (s == steps) grid(y3) else grid(w0 * y0 + w1 * y1 + w2 * y2 + w3 * y3)
                // A step too short for the grid is the next one's.
                if (nextX == x && nextY == y) continue
                pieces.add(x, y, nextX, nextY, shape, curve, (s - 1f) / steps, t)
                x = nextX
                y = nextY
            }
        }
        if (x != startX || y != startY) pieces.add(x, y, startX, startY, shape, curve(p, STRAIGHT), 0f, 1f)
    }

    private fun curve(points: FloatArray, at: Int): Int {
        val index = curvePoints.size
        if (index == curveAt.size) curveAt = curveAt.copyOf(index * 2)
        curveAt[index] = at
        curvePoints.add(points)
        return index
    }

    fun merged(): List<Contour> {
        if (pieces.count == 0) return emptyList()
        // A meeting point is moved onto the grid, and the pieces with it by less than its width;
        // rarely, one then meets another that it passed by before.
        var round = 0
        while (round < MAX_ROUNDS && cut()) round++
        return outline()
    }

    // ------------------------------------------------------------------ where pieces meet

    private var cuts = 0
    private var cutPiece = IntArray(64)
    private var cutX = IntArray(64)
    private var cutY = IntArray(64)

    /** Cuts the pieces where they meet; returns whether any was cut. */
    private fun cut(): Boolean {
        val p = pieces
        cuts = 0
        val bands = Bands(p.ay, p.by, p.count)
        for (band in 0 until bands.size) {
            val end = bands.end(band)
            for (m in bands.begin(band) until end) {
                val i = bands.item(m)
                val left = min(p.ax[i], p.bx[i])
                val right = max(p.ax[i], p.bx[i])
                val top = min(p.ay[i], p.by[i])
                val bottom = max(p.ay[i], p.by[i])
                for (n in m + 1 until end) {
                    val j = bands.item(n)
                    if (max(p.ax[j], p.bx[j]) < left || min(p.ax[j], p.bx[j]) > right) continue
                    if (max(p.ay[j], p.by[j]) < top || min(p.ay[j], p.by[j]) > bottom) continue
                    // Two that share several bands are looked at in the first of them.
                    if (max(bands.first(i), bands.first(j)) == band) meet(i, j)
                }
            }
        }
        if (cuts == 0) return false
        val order = (0 until cuts).sortedWith { a, b ->
            if (cutPiece[a] != cutPiece[b]) cutPiece[a].compareTo(cutPiece[b]) else share(a).compareTo(share(b))
        }
        val result = Pieces(p.count + cuts + 16)
        var next = 0
        for (i in 0 until p.count) {
            var x = p.ax[i]
            var y = p.ay[i]
            var t = p.from[i]
            while (next < cuts && cutPiece[order[next]] == i) {
                val cut = order[next++]
                if (cutX[cut] == x && cutY[cut] == y) continue
                val at = p.from[i] + (p.to[i] - p.from[i]) * share(cut)
                result.add(x, y, cutX[cut], cutY[cut], p.shape[i], p.curve[i], t, at)
                x = cutX[cut]
                y = cutY[cut]
                t = at
            }
            result.add(x, y, p.bx[i], p.by[i], p.shape[i], p.curve[i], t, p.to[i])
        }
        pieces = result
        return true
    }

    /** How far along its piece the cut [index] is, from 0 to 1. */
    private fun share(index: Int): Float {
        val p = pieces
        val i = cutPiece[index]
        val dx = (p.bx[i] - p.ax[i]).toDouble()
        val dy = (p.by[i] - p.ay[i]).toDouble()
        val along = (cutX[index] - p.ax[i]) * dx + (cutY[index] - p.ay[i]) * dy
        return (along / (dx * dx + dy * dy)).toFloat().coerceIn(0f, 1f)
    }

    private fun meet(i: Int, j: Int) {
        val p = pieces
        val ax = p.ax[i]; val ay = p.ay[i]; val bx = p.bx[i]; val by = p.by[i]
        val cx = p.ax[j]; val cy = p.ay[j]; val dx = p.bx[j]; val dy = p.by[j]
        val c = side(ax, ay, bx, by, cx, cy)
        val d = side(ax, ay, bx, by, dx, dy)
        if (c > 0 && d > 0 || c < 0 && d < 0) return
        val a = side(cx, cy, dx, dy, ax, ay)
        val b = side(cx, cy, dx, dy, bx, by)
        if (a > 0 && b > 0 || a < 0 && b < 0) return
        if (c != 0L && d != 0L && a != 0L && b != 0L) {
            val t = a.toDouble() / (a.toDouble() - b.toDouble())
            val x = (ax + (bx - ax) * t).roundToInt()
            val y = (ay + (by - ay) * t).roundToInt()
            cut(i, x, y)
            cut(j, x, y)
            return
        }
        // An end of one lies on the other, or they lie on one line.
        if (c == 0L && within(i, cx, cy)) cut(i, cx, cy)
        if (d == 0L && within(i, dx, dy)) cut(i, dx, dy)
        if (a == 0L && within(j, ax, ay)) cut(j, ax, ay)
        if (b == 0L && within(j, bx, by)) cut(j, bx, by)
    }

    private fun within(i: Int, x: Int, y: Int): Boolean {
        val p = pieces
        return x >= min(p.ax[i], p.bx[i]) && x <= max(p.ax[i], p.bx[i]) && y >= min(p.ay[i], p.by[i]) && y <= max(p.ay[i], p.by[i])
    }

    private fun cut(i: Int, x: Int, y: Int) {
        val p = pieces
        if (x == p.ax[i] && y == p.ay[i] || x == p.bx[i] && y == p.by[i]) return
        if (cuts == cutPiece.size) {
            cutPiece = cutPiece.copyOf(cuts * 2)
            cutX = cutX.copyOf(cuts * 2)
            cutY = cutY.copyOf(cuts * 2)
        }
        cutPiece[cuts] = i
        cutX[cuts] = x
        cutY[cuts] = y
        cuts++
    }

    // ------------------------------------------------------------------ what stays of them

    /** The pieces with the result's inside on one side of them, in contours. */
    private fun outline(): List<Contour> {
        val p = pieces
        // Points by number, and pieces between the same two points as one: outlines that run
        // along each other are one line, which several shapes may begin or end at.
        val points = HashMap<Long, Int>()
        val lines = HashMap<Long, Int>()
        val one = IntArray(p.count)
        val fromPoint = IntArray(p.count)
        val toPoint = IntArray(p.count)
        var count = 0
        // How often each shape's outline runs along each line, against its direction negative.
        val runs = IntArray(p.count * shapes)
        for (i in 0 until p.count) {
            val a = points.getOrPut(key(p.ax[i], p.ay[i])) { points.size }
            val b = points.getOrPut(key(p.bx[i], p.by[i])) { points.size }
            val line = lines.getOrPut(key(min(a, b), max(a, b))) {
                one[count] = i
                fromPoint[count] = a
                toPoint[count] = b
                count++
            }
            runs[line * shapes + p.shape[i]] += if (fromPoint[line] == a) 1 else -1
        }
        val ax = IntArray(count) { p.ax[one[it]] }
        val ay = IntArray(count) { p.ay[one[it]] }
        val bx = IntArray(count) { p.bx[one[it]] }
        val by = IntArray(count) { p.by[one[it]] }
        val rows = Bands(ay, by, count)
        val columns = Bands(ax, bx, count)

        // The kept lines, by the point they leave from, turned so that the inside is on their
        // right (y runs downwards: a shape without holes runs clockwise).
        val turned = BooleanArray(count)
        val leaving = IntArray(points.size) { -1 }
        val another = IntArray(count) { -1 }
        val around = IntArray(shapes)
        for (i in 0 until count) {
            around.fill(0)
            val dx = bx[i] - ax[i]
            val dy = by[i] - ay[i]
            // From the middle of the line to the left or, if it is a flat one, upwards: every
            // line on the way counts, by the way it runs. Doubled, the middle is a whole number.
            val mx = ax[i] + bx[i]
            val my = ay[i] + by[i]
            val steep = abs(dy) >= abs(dx)
            val bands = if (steep) rows else columns
            val band = bands.of(if (steep) my shr 1 else mx shr 1)
            for (at in bands.begin(band) until bands.end(band)) {
                val j = bands.item(at)
                if (j == i) continue
                val back: Boolean
                if (steep) {
                    if (2 * ay[j] <= my == 2 * by[j] <= my) continue
                    back = by[j] < ay[j]
                } else {
                    if (2 * ax[j] <= mx == 2 * bx[j] <= mx) continue
                    back = bx[j] > ax[j]
                }
                // The middle is beyond the line if it is on its left where it runs down, or right.
                val side = side(2 * ax[j], 2 * ay[j], 2 * bx[j], 2 * by[j], mx, my)
                if (if (back) side <= 0 else side >= 0) continue
                for (s in 0 until shapes) around[s] += if (back) -runs[j * shapes + s] else runs[j * shapes + s]
            }
            val before = inside(around)
            val back = if (steep) dy < 0 else dx > 0
            for (s in 0 until shapes) around[s] += if (back) -runs[i * shapes + s] else runs[i * shapes + s]
            val after = inside(around)
            if (before == after) continue
            // With the inside before it, on its left, a steep line has to run down; a flat one to the left.
            turned[i] = back == before
            val from = if (turned[i]) toPoint[i] else fromPoint[i]
            another[i] = leaving[from]
            leaving[from] = i
        }

        val contours = ArrayList<Contour>()
        val loop = ArrayList<Int>()
        for (first in leaving.indices) while (leaving[first] >= 0) {
            loop.clear()
            var at = first
            var last = -1
            do {
                val i = leave(at, last, leaving, another, turned, ax, ay, bx, by)
                if (i < 0) break
                loop.add(i)
                at = if (turned[i]) fromPoint[i] else toPoint[i]
                last = i
            } while (at != first)
            contour(loop, one, turned)?.let { contours.add(it) }
        }
        return contours
    }

    /**
     * Takes the line to go on with from point [at], reached by [last]: where outlines touch in a
     * point, the one furthest to the inside, so that each comes back to itself.
     */
    private fun leave(
        at: Int, last: Int, leaving: IntArray, another: IntArray, turned: BooleanArray,
        ax: IntArray, ay: IntArray, bx: IntArray, by: IntArray,
    ): Int {
        var best = leaving[at]
        if (best < 0) return -1
        if (last < 0 || another[best] < 0) {
            leaving[at] = another[best]
            return best
        }
        fun x(i: Int) = (if (turned[i]) ax[i] - bx[i] else bx[i] - ax[i]).toDouble()
        fun y(i: Int) = (if (turned[i]) ay[i] - by[i] else by[i] - ay[i]).toDouble()
        var bestTurn = Double.NEGATIVE_INFINITY
        var i = best
        while (i >= 0) {
            val turn = atan2(x(last) * y(i) - y(last) * x(i), x(last) * x(i) + y(last) * y(i))
            if (turn > bestTurn) {
                bestTurn = turn
                best = i
            }
            i = another[i]
        }
        if (leaving[at] == best) {
            leaving[at] = another[best]
        } else {
            var before = leaving[at]
            while (another[before] != best) before = another[before]
            another[before] = another[best]
        }
        return best
    }

    private fun inside(around: IntArray): Boolean = when (merge) {
        ShapeMerge.Unite -> around.any { it != 0 }
        ShapeMerge.Subtract -> around[0] != 0 && (1 until shapes).all { around[it] == 0 }
        ShapeMerge.Intersect -> around.all { it != 0 }
        ShapeMerge.Exclude -> around.count { it != 0 } % 2 == 1
    }

    /** The [loop] of lines as a contour, of the curves they are parts of. */
    private fun contour(loop: List<Int>, one: IntArray, turned: BooleanArray): Contour? {
        val p = pieces
        val n = loop.size
        fun piece(k: Int) = one[loop[k % n]]
        fun back(k: Int) = turned[loop[k % n]]
        fun startX(k: Int) = if (back(k)) p.bx[piece(k)] else p.ax[piece(k)]
        fun startY(k: Int) = if (back(k)) p.by[piece(k)] else p.ay[piece(k)]
        fun from(k: Int) = if (back(k)) p.to[piece(k)] else p.from[piece(k)]
        fun to(k: Int) = if (back(k)) p.from[piece(k)] else p.to[piece(k)]
        fun goesOn(k: Int) = p.curve[piece(k)] == p.curve[piece(k + 1)] && to(k) == from(k + 1)

        // Two outlines that are nearly the same leave slivers between them, too thin to be meant.
        var area = 0.0
        var round = 0.0
        for (k in 0 until n) {
            val x0 = startX(k).toDouble(); val y0 = startY(k).toDouble()
            val x1 = startX(k + 1).toDouble(); val y1 = startY(k + 1).toDouble()
            area += x0 * y1 - x1 * y0
            round += sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
        }
        if (n < 2 || abs(area) <= round * SLIVER * GRID) return null

        // Begins where a curve does, so that none is cut in two.
        var first = 0
        while (first < n && goesOn(first)) first++
        first = if (first == n) 0 else first + 1
        val out = FloatArray(2 + 6 * n)
        out[0] = startX(first) / GRID
        out[1] = startY(first) / GRID
        var at = 2
        var k = first
        while (k < first + n) {
            val begin = k
            while (k < first + n - 1 && goesOn(k)) k++
            val x0 = startX(begin) / GRID; val y0 = startY(begin) / GRID
            val x3 = startX(k + 1) / GRID; val y3 = startY(k + 1) / GRID
            val curve = p.curve[piece(begin)]
            val i = curveAt[curve]
            if (i == STRAIGHT) {
                out[at] = x0 + (x3 - x0) / 3f; out[at + 1] = y0 + (y3 - y0) / 3f
                out[at + 2] = x0 + (x3 - x0) * 2f / 3f; out[at + 3] = y0 + (y3 - y0) * 2f / 3f
            } else {
                val c = curvePoints[curve]
                val u = from(begin)
                val v = to(k)
                out[at] = blossom(c, i, u, u, v); out[at + 1] = blossom(c, i + 1, u, u, v)
                out[at + 2] = blossom(c, i, u, v, v); out[at + 3] = blossom(c, i + 1, u, v, v)
            }
            out[at + 4] = x3; out[at + 5] = y3
            at += 6
            k++
        }
        return Contour(out.copyOf(at), true)
    }

    /** De Casteljau's steps with a parameter each: the handles of a part of the curve at [i]. */
    private fun blossom(p: FloatArray, i: Int, a: Float, b: Float, c: Float): Float {
        val p01 = p[i] + (p[i + 2] - p[i]) * a
        val p12 = p[i + 2] + (p[i + 4] - p[i + 2]) * a
        val p23 = p[i + 4] + (p[i + 6] - p[i + 4]) * a
        val p012 = p01 + (p12 - p01) * b
        val p123 = p12 + (p23 - p12) * b
        return p012 + (p123 - p012) * c
    }

    /** Whether ([x], [y]) is on the line from ([x0], [y0]) to ([x1], [y1]) and not beyond its ends. */
    private fun nearLine(x0: Float, y0: Float, x1: Float, y1: Float, x: Float, y: Float): Boolean {
        val dx = x1 - x0
        val dy = y1 - y0
        val length = length(dx, dy)
        if (length < STRAY) return length(x - x0, y - y0) < STRAY
        val along = ((x - x0) * dx + (y - y0) * dy) / length
        return abs((x - x0) * dy - (y - y0) * dx) / length < STRAY && along > -STRAY && along < length + STRAY
    }

    private fun length(x: Float, y: Float): Float = sqrt(x * x + y * y)

    private fun grid(value: Float): Int = (value * GRID).roundToInt()

    /** Above 0 where (x, y) is on the right of the way from a to b (y runs downwards), 0 on the line. */
    private fun side(ax: Int, ay: Int, bx: Int, by: Int, x: Int, y: Int): Long =
        (bx - ax).toLong() * (y - ay) - (by - ay).toLong() * (x - ax)

    private fun key(a: Int, b: Int): Long = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)

    private companion object {
        /** Steps of the grid per unit: far finer than a pixel. */
        const val GRID = 1024f

        /** How far out a shape may be, so that a [side] of doubled places still fits in a `Long`. */
        const val REACH = 100_000f

        /** How far the straight pieces may stray from a curve, and so where two curves are cut from where they cross. */
        const val TOLERANCE = 0.05f
        const val MAX_STEPS = 128
        const val MAX_ROUNDS = 6

        /** Contours thinner than this are left out. */
        const val SLIVER = 0.05f

        /** How far a straight line's handles may be off it. */
        const val STRAY = 0.001f
        const val STRAIGHT = -1
    }
}
