package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A blur along a line, as After Effects' Gaussian Blur does it level or upright: ([x], [y]) is
 * the line's direction, as long as the sigma. The edge of a [soft path][Path.blurred] fades out
 * the same to all sides, so what is smeared is drawn as a picture made here, in common code.
 */
internal data class Smear(val x: Float, val y: Float) {
    /** The sigma along ([ux], [uy]), a direction of length 1, together with [sigma] to all sides. */
    fun along(ux: Float, uy: Float, sigma: Float): Float {
        val own = x * ux + y * uy
        return sqrt(own * own + sigma * sigma)
    }
}

/**
 * How a picture is blurred: by [sigma] to all sides, and by [smear] along its line as well. One
 * Gaussian after another is a Gaussian again, whose variances add up, so any number of them is one.
 * Before that it is grown by [grows] to all sides, as the styles of a layer ask for.
 */
internal data class Softness(val sigma: Float, val smear: Smear?, val grows: Float = 0f) {
    fun and(sigma: Float) = if (sigma == 0f) this else copy(sigma = sqrt(this.sigma * this.sigma + sigma * sigma))

    fun and(other: Smear): Softness {
        if (smear == null) return if (other.x == 0f && other.y == 0f) this else copy(smear = other)
        // Two lines make an ellipse: what is the same in it to all sides, and its longer axis.
        val xx = smear.x * smear.x + other.x * other.x
        val xy = smear.x * smear.y + other.x * other.y
        val yy = smear.y * smear.y + other.y * other.y
        val apart = sqrt((xx - yy) * (xx - yy) / 4f + xy * xy)
        val less = max(0f, (xx + yy) / 2f - apart)
        val angle = atan2(2f * xy, xx - yy) / 2f
        val more = sqrt(2f * apart)
        return copy(sigma = sqrt(sigma * sigma + less), smear = if (more < 0.05f) null else Smear(more * cos(angle), more * sin(angle)))
    }

    companion object {
        val None = Softness(0f, null)
    }
}

/** A [picture] of something smeared; its place is that before it is turned by [degrees] around (0, 0). */
internal class SmearedPicture(val picture: LottiePicture, val degrees: Float)

/**
 * What [path] covers, or everything without one, where [clips] let it through, blurred as [by]
 * says, in [color]. Only what is seen in [stage] is worked out. `null` if that is nothing, or if
 * [pay] refuses what it costs.
 */
internal fun smeared(path: Path?, clips: List<PathClip>, by: Softness, color: Color, stage: Rect, pay: (Int) -> Boolean): SmearedPicture? {
    val smear = by.smear ?: return null
    // The picture lies along the smear, as little turned as that takes. Its rows run along the
    // smear, level or upright, so that there are few numbers in them: along it nothing is fine.
    var angle = atan2(smear.y, smear.x)
    val upright = abs(cos(angle)) < abs(sin(angle))
    if (upright) angle -= PI.toFloat() / 2f
    if (cos(angle) < 0f) angle += PI.toFloat()
    val sin = sin(angle).let { if (abs(it) < 1e-4f) 0f else it }
    val cos = if (sin == 0f) 1f else cos(angle)

    val along = smear.along(if (upright) -sin else cos, if (upright) cos else sin, by.sigma)
    var length = cells(along)
    var height = cells(by.sigma)
    // Where a point of the page is, in cells: how far along the smear, and across it.
    fun place() = if (upright) {
        Matrix2D(-sin / length, cos / height, cos / length, sin / height, 0f, 0f)
    } else {
        Matrix2D(cos / length, -sin / height, sin / length, cos / height, 0f, 0f)
    }
    var place = place()
    var rows = Smoothing.of(along, length, 1f)
    var columns = Smoothing.of(by.sigma, height, 1f)
    var part: CellBox
    while (true) {
        part = CellBox()
        for (corner in 0..3) {
            val x = if (corner % 2 == 0) stage.x else stage.right
            val y = if (corner < 2) stage.y else stage.bottom
            part.add(place.x(x, y), place.y(x, y))
        }
        // From beyond the stage as much as the blur brings into it.
        part.grow(rows.reach, columns.reach)
        if (path != null) part.cut(CellBox().also { it.add(path, place) }.also { it.grow(1, 1) })
        if (part.isEmpty) return null
        if (part.width.toFloat() * part.height <= MOST_CELLS) break
        if (along / length > by.sigma / height) length *= 2f else height *= 2f
        place = place()
        rows = Smoothing.of(along, length, 1f)
        columns = Smoothing.of(by.sigma, height, 1f)
    }
    if (!pay(8 * part.width * part.height / 1000)) return null

    val covered = if (path != null) coverage(path, place, part) else FloatArray(part.width * part.height).also { it.fill(1f) }
    for (clip in clips) cut(covered, clip, place, part)
    val across = part.width + 2 * rows.reach
    val down = part.height + 2 * columns.reach
    val out = IntArray(across * down)
    val share = color.alpha.toFloat()
    smoothed(part.width, part.height, 1, rows, columns, { into, start, row ->
        for (y in 0 until part.height) covered.copyInto(into, start + y * row, y * part.width, (y + 1) * part.width)
    }) { from, start, row ->
        for (y in 0 until down) for (x in 0 until across) {
            val alpha = (from[start + (y - columns.reach) * row + x - rows.reach].coerceAtMost(1f) * share + 0.5f).toInt()
            out[if (upright) x * down + y else y * across + x] = premultiplied((alpha shl 24) or (color.argb and 0xFFFFFF))
        }
    }
    val left = (part.left - rows.reach) * length
    val top = (part.top - columns.reach) * height
    val picture = if (upright) {
        LottiePicture(imageOfPixels(down, across, out), top, left, down * height, across * length)
    } else {
        LottiePicture(imageOfPixels(across, down, out), left, top, across * length, down * height)
    }
    return SmearedPicture(picture, if (sin == 0f) 0f else atan2(sin, cos) * 180f / PI.toFloat())
}

/** How many pixels make one number along a line that is blurred by [sigma]. */
private fun cells(sigma: Float): Float {
    var size = 1f
    while (sigma / (2f * size) >= CELLS_A_SIGMA) size *= 2f
    return size
}

/** Keeps of [covered] what [clip] lets through: the inside of any of its shapes, the outside of any of its holes. */
private fun cut(covered: FloatArray, clip: PathClip, place: Matrix2D, part: CellBox) {
    val back = FloatArray(covered.size)
    back.fill(1f)
    for (shape in clip.shapes) {
        val inside = coverage(shape, place, part)
        for (i in back.indices) back[i] *= 1f - inside[i]
    }
    for (hole in clip.holes) {
        val inside = coverage(hole, place, part)
        for (i in back.indices) back[i] *= inside[i]
    }
    for (i in covered.indices) covered[i] *= 1f - back[i]
}

/** How much of each cell of [part] is inside [path], from 0 to 1, with [place] saying where its points are. */
private fun coverage(path: Path, place: Matrix2D, part: CellBox): FloatArray {
    if (path.blur == 0f) return FloatArray(part.width * part.height).also { fill(path, place, part, it, 0, part.width) }
    val across = Smoothing.of(path.blur / 2f * sqrt(place.a * place.a + place.c * place.c), 1f, 1f)
    val down = Smoothing.of(path.blur / 2f * sqrt(place.b * place.b + place.d * place.d), 1f, 1f)
    // As much around it as its soft edge brings into it.
    val wide = part.grown(across.reach, down.reach)
    return smoothed(wide.width, wide.height, 1, across, down, { into, start, row -> fill(path, place, wide, into, start, row) }) { from, start, row ->
        FloatArray(part.width * part.height) { from[start + (it / part.width + down.reach) * row + it % part.width + across.reach] }
    }
}

/** Whole cells: [left] up to [right] and [top] up to [bottom]. */
private class CellBox(var left: Int = Int.MAX_VALUE, var top: Int = Int.MAX_VALUE, var right: Int = Int.MIN_VALUE, var bottom: Int = Int.MIN_VALUE) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = right <= left || bottom <= top

    fun add(x: Float, y: Float) {
        if (x.isNaN() || y.isNaN()) return
        left = min(left, floor(x.coerceIn(-FAR, FAR)).toInt())
        top = min(top, floor(y.coerceIn(-FAR, FAR)).toInt())
        right = max(right, ceil(x.coerceIn(-FAR, FAR)).toInt())
        bottom = max(bottom, ceil(y.coerceIn(-FAR, FAR)).toInt())
    }

    fun add(path: Path, place: Matrix2D) {
        val at = path.coordinates
        for (i in 0 until path.coordinateCount - 1 step 2) add(place.x(at[i], at[i + 1]), place.y(at[i], at[i + 1]))
    }

    fun grow(across: Int, down: Int) {
        if (isEmpty && right < left) return
        left -= across
        right += across
        top -= down
        bottom += down
    }

    fun grown(across: Int, down: Int) = CellBox(left - across, top - down, right + across, bottom + down)

    fun cut(other: CellBox) {
        left = max(left, other.left)
        top = max(top, other.top)
        right = min(right, other.right)
        bottom = min(bottom, other.bottom)
    }

    private companion object {
        // Far beyond every stage, and still a number to count with.
        const val FAR = 1e7f
    }
}

/** Fills [path] into [into], whose rows of [row] numbers begin at [start] with the first cell of [part]. */
private fun fill(path: Path, place: Matrix2D, part: CellBox, into: FloatArray, start: Int, row: Int) {
    val sides = Sides(part)
    val at = path.coordinates
    var i = 0
    var x = 0f
    var y = 0f
    var firstX = 0f
    var firstY = 0f
    fun x(k: Int) = place.x(at[i + k], at[i + k + 1]) - part.left
    fun y(k: Int) = place.y(at[i + k], at[i + k + 1]) - part.top
    fun to(toX: Float, toY: Float) {
        sides.add(x, y, toX, toY)
        x = toX
        y = toY
    }
    for (v in 0 until path.verbCount) {
        when (path.verb(v)) {
            Path.Verb.Move -> {
                // What is filled is closed, also where the path does not say so.
                to(firstX, firstY)
                x = x(0)
                y = y(0)
                firstX = x
                firstY = y
                i += 2
            }
            Path.Verb.Line -> {
                to(x(0), y(0))
                i += 2
            }
            Path.Verb.Quad -> {
                val x0 = x; val y0 = y; val x1 = x(0); val y1 = y(0); val x2 = x(2); val y2 = y(2)
                val steps = steps(2f * bend(x0, y0, x1, y1, x2, y2))
                for (s in 1..steps) {
                    val t = s.toFloat() / steps
                    val u = 1f - t
                    to(u * u * x0 + 2f * u * t * x1 + t * t * x2, u * u * y0 + 2f * u * t * y1 + t * t * y2)
                }
                i += 4
            }
            Path.Verb.Cubic -> {
                val x0 = x; val y0 = y; val x1 = x(0); val y1 = y(0); val x2 = x(2); val y2 = y(2); val x3 = x(4); val y3 = y(4)
                val steps = steps(6f * max(bend(x0, y0, x1, y1, x2, y2), bend(x1, y1, x2, y2, x3, y3)))
                for (s in 1..steps) {
                    val t = s.toFloat() / steps
                    val u = 1f - t
                    val a = u * u * u; val b = 3f * u * u * t; val c = 3f * u * t * t; val d = t * t * t
                    to(a * x0 + b * x1 + c * x2 + d * x3, a * y0 + b * y1 + c * y2 + d * y3)
                }
                i += 6
            }
            Path.Verb.Close -> to(firstX, firstY)
        }
    }
    to(firstX, firstY)
    sides.fill(path.isEvenOdd, into, start, row)
}

/** How far the point in the middle is off the line between the others, twice. */
private fun bend(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
    val x = x0 - 2f * x1 + x2
    val y = y0 - 2f * y1 + y2
    return sqrt(x * x + y * y)
}

/** How many straight pieces a curve is whose second derivative is up to [most]: none is then off by more than a twentieth of a cell. */
private fun steps(most: Float): Int = if (most > 0f) ceil(sqrt(most / (8f * 0.05f)).coerceAtMost(200f)).toInt().coerceAtLeast(1) else 1

/**
 * The outline of a shape in straight pieces, filled line by line: [LINES] to a row of cells, in
 * each of which it is exact how much of a cell lies between two sides.
 */
private class Sides(private val part: CellBox) {
    private val lines = part.height * LINES
    private var count = 0
    private var first = IntArray(64)
    private var last = IntArray(64)
    private var at = FloatArray(64)
    private var step = FloatArray(64)
    private var turn = IntArray(64)

    fun add(x0: Float, y0: Float, x1: Float, y1: Float) {
        // From the first line whose middle is below its upper end to the last one above its lower.
        val upper = min(y0, y1) * LINES - 0.5f
        val lower = max(y0, y1) * LINES - 0.5f
        if (!(lower >= 0f && upper < lines)) return
        val from = max(0, ceil(upper).toInt())
        val to = min(lines, ceil(lower.coerceAtMost(lines.toFloat())).toInt())
        if (from >= to) return
        val slope = (x1 - x0) / (y1 - y0)
        val x = x0 + ((from + 0.5f) / LINES - y0) * slope
        if (x.isNaN() || slope.isNaN()) return
        if (count == first.size) {
            first = first.copyOf(2 * count)
            last = last.copyOf(2 * count)
            at = at.copyOf(2 * count)
            step = step.copyOf(2 * count)
            turn = turn.copyOf(2 * count)
        }
        first[count] = from
        last[count] = to
        at[count] = x
        step[count] = slope / LINES
        turn[count] = if (y1 > y0) 1 else -1
        count++
    }

    fun fill(evenOdd: Boolean, into: FloatArray, start: Int, row: Int) {
        if (count == 0) return
        val order = LongArray(count) { (first[it].toLong() shl 32) or it.toLong() }
        order.sort()
        // Those that the line crosses now, from left to right.
        val now = IntArray(count)
        var crossed = 0
        var next = 0
        // The cells that a line only begins or ends in, and where it begins and ends to fill whole ones.
        val part = FloatArray(this.part.width + 1)
        val whole = FloatArray(this.part.width + 2)
        val width = this.part.width.toFloat()
        for (y in 0 until this.part.height) {
            var any = false
            for (line in y * LINES until (y + 1) * LINES) {
                var kept = 0
                for (k in 0 until crossed) if (last[now[k]] > line) now[kept++] = now[k]
                crossed = kept
                while (next < count && (order[next] ushr 32).toInt() <= line) now[crossed++] = order[next++].toInt()
                // They hardly ever change places from one line to the next.
                for (k in 1 until crossed) {
                    val side = now[k]
                    var to = k
                    while (to > 0 && at[now[to - 1]] > at[side]) {
                        now[to] = now[to - 1]
                        to--
                    }
                    now[to] = side
                }
                var around = 0
                for (k in 0 until crossed) {
                    val side = now[k]
                    val was = around
                    around = if (evenOdd) around xor 1 else around + turn[side]
                    if (was == 0 && around != 0) {
                        cover(at[side].coerceIn(0f, width), 1f, part, whole)
                    } else if (was != 0 && around == 0) {
                        cover(at[side].coerceIn(0f, width), -1f, part, whole)
                    }
                    at[side] += step[side]
                }
                any = any || crossed > 0
            }
            if (!any) continue
            var inside = 0f
            for (x in 0 until this.part.width) {
                inside += whole[x]
                into[start + y * row + x] = ((inside + part[x]) / LINES).coerceIn(0f, 1f)
            }
            part.fill(0f)
            whole.fill(0f)
        }
    }

    /** All from [x] on is covered [much] more. */
    private fun cover(x: Float, much: Float, part: FloatArray, whole: FloatArray) {
        val cell = x.toInt()
        part[cell] += much * (cell + 1 - x)
        whole[cell + 1] += much
    }

    private companion object {
        const val LINES = 16
    }
}
