package dev.kpui

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Mends the order of triangles sorted by their middles, for renderers that draw them one over the
 * other and know no depths. Where a large triangle and a small one overlap, the middles say
 * nothing about which is in front: a bottle shows through the ring around it.
 *
 * It looks at the picture that the order gives in points some units apart. At each it knows the
 * nearest triangle and the one drawn last; where they are not the same, the nearest is drawn
 * after the other instead. That can put it over what is nearer still elsewhere, which then moves
 * in turn, for a few rounds. Triangles that cut through each other have no right order: there the
 * one that is nearer in more points wins.
 */
internal class OverlapOrder {
    // For each point: one over the distance of the nearest triangle there, that triangle, and the
    // one drawn last, as places in the order.
    private var nearW = FloatArray(0)
    private var near = IntArray(0)
    private var last = IntArray(0)
    private var columns = 0
    private var rows = 0
    private var scale = 1f

    // The rows and columns the triangles lie in: outside, nothing can be wrong.
    private var boxTop = 0
    private var boxBottom = 0
    private var boxLeft = 0f
    private var boxRight = 0f

    // When each is drawn: its place in the order, or between two others once it was moved.
    private var rank = FloatArray(0)
    private var moved = IntArray(0)
    private var movedCount = 0
    private var isMoved = BooleanArray(0)
    private var again = IntArray(0)
    private var inAgain = BooleanArray(0)
    private var sorted = IntArray(0)

    // The points found wrong in this round, and what the pairs that met there were: the one that
    // is to go after the other, that other, and in how many points. A pair stays for the later
    // rounds, for when the other asks for the opposite. They are kept in a hash table.
    private var wrongAt = IntArray(256)
    private var wrongCount = 0
    private var pairAfter = IntArray(512)
    private var pairBefore = IntArray(512)
    private var pairPoints = IntArray(512)
    private var pairRound = IntArray(512)
    private var pairs = 0
    private var asked = IntArray(256)
    private var askedCount = 0

    /**
     * Mends [order] from place [from] to [to], triangles whose three [corners] are at ([px], [py])
     * on a canvas of [width] × [height] and at one over the distance [pw]. All are of one layer.
     * One whose third corner is clear in [colors] stays where it is.
     * Says how many it moved.
     */
    fun mend(
        order: IntArray, from: Int, to: Int, corners: IntArray, px: FloatArray, py: FloatArray, pw: FloatArray, colors: IntArray,
        width: Float, height: Float,
    ): Int {
        val n = to - from
        if (n < 2) return 0
        room(n, width, height)
        for (i in 0 until n) { rank[i] = i.toFloat(); isMoved[i] = false; inAgain[i] = false }
        movedCount = 0
        wrongCount = 0
        if (pairs > 0) pairPoints.fill(0)
        pairs = 0
        for (i in 0 until n) {
            val t = order[from + i]
            // The bands of smooth edges end without colour, and hide nothing.
            if (colors[corners[t * 3 + 2]] ushr 24 != 0) fill(i, t, corners, px, py, pw, true)
        }
        if (boxTop <= boxBottom) {
            val left = max(0f, boxLeft - 1f).toInt()
            val right = min(columns - 1f, boxRight + 1f).toInt()
            for (y in boxTop..boxBottom) for (at in y * columns + left..y * columns + right) if (near[at] != last[at]) addWrong(at)
        }
        var share = 0.5f
        var round = 1
        while (wrongCount > 0 && round < ROUNDS) {
            val count = move(share, round)
            wrongCount = 0
            // Only the points under what was moved can have changed.
            for (k in 0 until count) {
                val i = again[k]
                inAgain[i] = false
                fill(i, order[from + i], corners, px, py, pw, false)
            }
            share /= 2f
            round++
        }
        if (movedCount > 0) reorder(order, from, n)
        return movedCount
    }

    private fun room(n: Int, width: Float, height: Float) {
        val step = max(LEAST_STEP, sqrt(width * height / MOST_POINTS))
        scale = 1f / step
        columns = max(1, ceil(width / step).toInt())
        rows = max(1, ceil(height / step).toInt())
        boxTop = rows
        boxBottom = -1
        boxLeft = columns.toFloat()
        boxRight = 0f
        val points = columns * rows
        if (near.size < points) { near = IntArray(points); last = IntArray(points); nearW = FloatArray(points) }
        nearW.fill(0f, 0, points)
        near.fill(-1, 0, points)
        last.fill(-1, 0, points)
        if (rank.size < n) {
            val size = max(n, rank.size * 2)
            rank = FloatArray(size); moved = IntArray(size); isMoved = BooleanArray(size)
            again = IntArray(size); inAgain = BooleanArray(size); sorted = IntArray(size)
        }
    }

    /**
     * Goes through the points under triangle [t], which is at place [i]: with [first] for how near
     * it is there, and always for whether it is drawn last.
     */
    private fun fill(i: Int, t: Int, corners: IntArray, px: FloatArray, py: FloatArray, pw: FloatArray, first: Boolean) {
        // Its corners from the top down, whichever way round that leaves it.
        var a = corners[t * 3]; var b = corners[t * 3 + 1]; var c = corners[t * 3 + 2]
        if (py[a] > py[b]) { val swap = a; a = b; b = swap }
        if (py[b] > py[c]) { val swap = b; b = c; c = swap }
        if (py[a] > py[b]) { val swap = a; a = b; b = swap }
        val scale = scale
        // In points: the first lies half a step inside the canvas.
        val ay = py[a] * scale - 0.5f
        val cy = py[c] * scale - 0.5f
        if (cy <= 0f || ay > rows - 1f) return
        // The first row at or below its top; many a small triangle lies between two.
        var top = 0
        if (ay > 0f) { top = ay.toInt(); if (top < ay) top++ }
        if (top >= cy) return
        val by = py[b] * scale - 0.5f
        val ax = px[a] * scale - 0.5f; val bx = px[b] * scale - 0.5f; val cx = px[c] * scale - 0.5f
        val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
        if (area > -1e-6f && area < 1e-6f) return
        // Down to the row above its lowest corner, which the next triangle has.
        var bottom = rows - 1
        if (cy <= bottom) { bottom = cy.toInt(); if (bottom >= cy) bottom-- }
        val wa = pw[a]
        val over = 1f / area
        val dx = ((pw[b] - wa) * (cy - ay) - (pw[c] - wa) * (by - ay)) * over
        val dy = ((pw[c] - wa) * (bx - ax) - (pw[b] - wa) * (cx - ax)) * over
        val mine = rank[i]
        // How far each side goes across from one row to the next: the one from the top corner to
        // the lowest, and the two over the corner between, which are to the right of it or left.
        val long = (cx - ax) / (cy - ay)
        val upper = if (by > ay) (bx - ax) / (by - ay) else 0f
        val lower = if (cy > by) (cx - bx) / (cy - by) else 0f
        val bends = area > 0f
        if (first) {
            if (top < boxTop) boxTop = top
            if (bottom > boxBottom) boxBottom = bottom
            val least = if (ax < bx) (if (ax < cx) ax else cx) else (if (bx < cx) bx else cx)
            val most = if (ax > bx) (if (ax > cx) ax else cx) else (if (bx > cx) bx else cx)
            if (least < boxLeft) boxLeft = least
            if (most > boxRight) boxRight = most
        }
        for (y in top..bottom) {
            // Where the row meets two of the sides.
            val fy = y.toFloat()
            val one = ax + (fy - ay) * long
            val other = if (fy < by) ax + (fy - ay) * upper else bx + (fy - by) * lower
            var left = if (bends) one else other
            var right = if (bends) other else one
            // Each row's points lie elsewhere across, so that a thin upright gap meets some.
            val shift = fy * SHIFT
            val aside = shift - shift.toInt() - 0.5f
            left -= aside
            right -= aside
            if (right <= 0f || left > columns - 1f) continue
            var start = 0
            if (left > 0f) { start = left.toInt(); if (start < left) start++ }
            // Up to the point before the right side, which the next triangle has.
            var end = right.toInt()
            if (end >= right) end--
            if (end > columns - 1) end = columns - 1
            var at = y * columns + start
            if (first) {
                var w = wa + (start + aside - ax) * dx + (fy - ay) * dy
                for (x in start..end) {
                    // As good as equally near is no reason to move anything: the later one stays.
                    val nearest = nearW[at]
                    if (w * NEARER >= nearest) {
                        near[at] = i
                        if (w > nearest) nearW[at] = w
                    }
                    last[at] = i
                    w += dx
                    at++
                }
            } else {
                for (x in start..end) {
                    val other = last[at]
                    if (other != i && (mine > rank[other] || (mine == rank[other] && i > other))) {
                        last[at] = i
                        if (near[at] != i) addWrong(at)
                    }
                    at++
                }
            }
        }
    }

    private fun addWrong(at: Int) {
        if (wrongCount == wrongAt.size) wrongAt = wrongAt.copyOf(wrongCount * 2)
        wrongAt[wrongCount++] = at
    }

    /**
     * Has what is nearest at the points found wrong drawn [share] after what lies over it there,
     * and says how many it moved, which are in [again]. Where two ask for the opposite of each
     * other, the one that did so in more points has it.
     */
    private fun move(share: Float, round: Int): Int {
        askedCount = 0
        roomForPairs()
        for (k in 0 until wrongCount) {
            val at = wrongAt[k]
            val i = near[at]
            val over = last[at]
            // A point can be in the list twice, and right by now.
            if (i == over) continue
            val slot = slotOf(i, over)
            if (pairRound[slot] != round) {
                pairRound[slot] = round
                pairPoints[slot] = 0
                if (askedCount == asked.size) asked = asked.copyOf(askedCount * 2)
                asked[askedCount++] = slot
            }
            pairPoints[slot]++
        }
        var count = 0
        for (k in 0 until askedCount) {
            val slot = asked[k]
            val i = pairAfter[slot]
            val over = pairBefore[slot]
            val other = find(over, i)
            if (pairPoints[other] >= pairPoints[slot]) continue
            val after = rank[over] + share
            if (after <= rank[i]) continue
            rank[i] = after
            if (!inAgain[i]) { inAgain[i] = true; again[count++] = i }
            if (!isMoved[i]) { isMoved[i] = true; moved[movedCount++] = i }
        }
        return count
    }

    /** Makes the table of pairs at least twice as large as all that this round can add to it. */
    private fun roomForPairs() {
        var size = pairPoints.size
        while (size < 2 * (pairs + wrongCount)) size *= 2
        if (size == pairPoints.size) return
        val afters = pairAfter; val befores = pairBefore; val points = pairPoints
        pairAfter = IntArray(size); pairBefore = IntArray(size); pairPoints = IntArray(size); pairRound = IntArray(size)
        for (k in points.indices) {
            if (points[k] == 0) continue
            val slot = find(afters[k], befores[k])
            pairAfter[slot] = afters[k]; pairBefore[slot] = befores[k]; pairPoints[slot] = points[k]
        }
    }

    /** Where the pair is in the table, or the free place where it would be. */
    private fun find(after: Int, before: Int): Int {
        val mask = pairPoints.size - 1
        var slot = ((after * 0x9E3779B1.toInt()) xor (before * 0x85EBCA6B.toInt())).let { it xor (it ushr 15) } and mask
        while (pairPoints[slot] != 0 && (pairAfter[slot] != after || pairBefore[slot] != before)) slot = (slot + 1) and mask
        return slot
    }

    private fun slotOf(after: Int, before: Int): Int {
        val slot = find(after, before)
        if (pairPoints[slot] != 0) return slot
        pairAfter[slot] = after; pairBefore[slot] = before; pairRound[slot] = 0
        pairs++
        return slot
    }

    /** Writes the new order: what was moved, by its rank, between what was not. */
    private fun reorder(order: IntArray, from: Int, n: Int) {
        sortMoved()
        var k = 0
        var out = 0
        for (i in 0 until n) {
            if (isMoved[i]) continue
            while (k < movedCount && rank[moved[k]] < i) sorted[out++] = order[from + moved[k++]]
            sorted[out++] = order[from + i]
        }
        while (k < movedCount) sorted[out++] = order[from + moved[k++]]
        sorted.copyInto(order, from, 0, n)
    }

    /** [moved] by rank, and by the old place where that is the same: a heap sort, which allocates nothing. */
    private fun sortMoved() {
        val n = movedCount
        for (i in n / 2 - 1 downTo 0) sink(i, n)
        for (end in n - 1 downTo 1) {
            val top = moved[0]; moved[0] = moved[end]; moved[end] = top
            sink(0, end)
        }
    }

    private fun sink(start: Int, n: Int) {
        var i = start
        val value = moved[i]
        while (true) {
            var child = 2 * i + 1
            if (child >= n) break
            if (child + 1 < n && later(moved[child + 1], moved[child])) child++
            if (!later(moved[child], value)) break
            moved[i] = moved[child]
            i = child
        }
        moved[i] = value
    }

    private fun later(a: Int, b: Int): Boolean = rank[a] > rank[b] || (rank[a] == rank[b] && a > b)

    private companion object {
        // How far apart the points are at least, and how many there are at most.
        const val LEAST_STEP = 1.5f
        const val MOST_POINTS = 80_000f

        // How far across the points of a row lie from those of the row above: the golden section,
        // with which those of any few rows are spread evenly.
        const val SHIFT = 0.618034f

        const val ROUNDS = 8

        // How much nearer one must be to count as in front.
        const val NEARER = 1.0005f
    }
}
