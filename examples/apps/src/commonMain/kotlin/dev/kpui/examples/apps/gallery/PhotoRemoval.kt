package dev.kpui.examples.apps.gallery

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.yield

/**
 * Something taken out of a photo: for each cell of the hole, from where in the same photo its
 * pixels come, and how much brighter each colour is there. Kept as places and not as pixels, so
 * that the preview and a saved picture several times as large get the same filling, each in its
 * own sharpness. Counted in the photo as it lies in its file, whatever turns it afterwards.
 */
class Removal internal constructor(
    /** How many cells the whole photo is across and down. */
    private val across: Int,
    private val down: Int,
    private val left: Int,
    private val top: Int,
    private val columns: Int,
    private val rows: Int,
    private val fromX: ShortArray,
    private val fromY: ShortArray,
    /** Red, green and blue in turn. */
    private val shade: ShortArray,
) {
    /** Fills the hole in [p], the photo in any size, in its own pixels. */
    internal fun applyTo(p: Pixels) {
        val wide = p.width.toFloat() / across
        val high = p.height.toFloat() / down
        val y0 = max(0, floor((top - 1) * high).toInt())
        val y1 = min(p.height, ((top + rows + 1) * high).toInt() + 1)
        val x0 = max(0, floor((left - 1) * wide).toInt())
        val x1 = min(p.width, ((left + columns + 1) * wide).toInt() + 1)
        for (y in y0 until y1) {
            val cy = (y + 0.5f) / high - 0.5f - top
            val row = floor(cy).toInt()
            val fy = cy - row
            for (x in x0 until x1) {
                val cx = (x + 0.5f) / wide - 0.5f - left
                val column = floor(cx).toInt()
                val fx = cx - column
                var filled = 0f
                var r = 0f
                var g = 0f
                var b = 0f
                // Between the four cells around it: where they come from the same place this is
                // that place's own pixel, elsewhere one goes over into the other.
                for (dy in 0..1) for (dx in 0..1) {
                    val cell = cell(column + dx, row + dy)
                    if (cell < 0) continue
                    val share = (if (dx == 0) 1f - fx else fx) * (if (dy == 0) 1f - fy else fy)
                    if (share == 0f) continue
                    val sx = (x + (fromX[cell] * wide).roundToInt()).coerceIn(0, p.width - 1)
                    val sy = (y + (fromY[cell] * high).roundToInt()).coerceIn(0, p.height - 1)
                    val c = p.argb[sy * p.width + sx]
                    filled += share
                    r += share * ((c shr 16 and 0xFF) + shade[cell * 3])
                    g += share * ((c shr 8 and 0xFF) + shade[cell * 3 + 1])
                    b += share * ((c and 0xFF) + shade[cell * 3 + 2])
                }
                if (filled == 0f) continue
                val at = y * p.width + x
                val own = p.argb[at]
                val rest = 1f - filled
                p.argb[at] = (own and 0xFF000000.toInt()) or
                    (LightPass.clamp(r + rest * (own shr 16 and 0xFF)) shl 16) or
                    (LightPass.clamp(g + rest * (own shr 8 and 0xFF)) shl 8) or
                    LightPass.clamp(b + rest * (own and 0xFF))
            }
        }
    }

    // The cell of the hole there, or −1.
    private fun cell(column: Int, row: Int): Int {
        if (column < 0 || row < 0 || column >= columns || row >= rows) return -1
        val at = row * columns + column
        return if (fromX[at] == NOTHING) -1 else at
    }

    internal companion object {
        /** In [fromX], a cell that is not part of the hole. */
        const val NOTHING = Short.MIN_VALUE
    }
}

/** How much of the work is done when it is known where everything comes from. */
private const val FOUND = 0.85f

/**
 * Finds what belongs where [hole] is in [photo], from the rest of the photo and nothing else: no
 * model, no service. Every small patch of the hole gets the patch of the photo that fits it and
 * its neighbours best ("Space-Time Completion of Video", Wexler and others, with the search of
 * "PatchMatch", Barnes and others), first in a small picture, for the large shapes, then in
 * finer ones. Then neighbouring pixels are made to come from the same place wherever that shows
 * no seam, and their brightness is fitted to what is around the hole.
 *
 * `null` where nothing is to fill, or where the hole leaves nothing to fill it with. [progress]
 * goes to 1. It gives way ([yield]) often enough to be cancelled, and not to hold up a page in a
 * browser, which has one thread for everything.
 */
internal suspend fun removal(photo: Pixels, hole: BooleanArray, progress: (Float) -> Unit = {}): Removal? {
    var holes = 0
    for (it in hole) if (it) holes++
    if (holes == 0) return null
    // As fine as the time allows: it grows with the hole, not with the photo.
    val scale = min(1f, sqrt(MOST_CELLS / holes))
    val across = max(1, (photo.width * scale).roundToInt())
    val down = max(1, (photo.height * scale).roundToInt())
    val small = if (scale == 1f) photo else shrunk(photo, max(across, down))
    val w = small.width
    val h = small.height
    val marked = BooleanArray(w * h)
    for (y in 0 until photo.height) for (x in 0 until photo.width) {
        if (!hole[y * photo.width + x]) continue
        val cx = min(w - 1, (x.toLong() * w / photo.width).toInt())
        val cy = min(h - 1, (y.toLong() * h / photo.height).toInt())
        marked[cy * w + cx] = true
    }
    val gone = withRim(small, marked)
    yield()
    var x0 = w
    var y0 = h
    var x1 = -1
    var y1 = -1
    for (y in 0 until h) for (x in 0 until w) {
        if (!gone[y * w + x]) continue
        x0 = min(x0, x)
        y0 = min(y0, y)
        x1 = max(x1, x)
        y1 = max(y1, y)
    }
    // What fits a hole is mostly close to it, and a whole photo has more places than can be tried.
    val reach = max(64, (max(x1 - x0, y1 - y0) * 1.2f).toInt())
    val left = max(0, x0 - reach)
    val top = max(0, y0 - reach)
    val right = min(w, x1 + reach + 1)
    val bottom = min(h, y1 + reach + 1)
    val field = Field.of(small, gone, left, top, right - left, bottom - top)

    val levels = ArrayList<Field>()
    levels += field
    while (levels.last().depth > COARSEST_DEPTH) {
        val next = levels.last().halved()
        if (next.sources.size < FEWEST_SOURCES) break
        levels += next
    }
    if (levels.last().sources.size < 8) return null
    field.look()
    for (i in 1 until levels.size) levels[i].lookFrom(field, i)
    val total = levels.sumOf { it.targets.size * it.rounds(levels) }.toFloat()
    var done = 0f
    val random = Dice()
    for (i in levels.indices.reversed()) {
        val level = levels[i]
        val filler = Filler(level, random)
        if (i == levels.lastIndex) filler.peel() else filler.startFrom(levels[i + 1])
        val rounds = level.rounds(levels)
        for (round in 0 until rounds) {
            filler.search()
            filler.vote(last = round == rounds - 1)
            done += level.targets.size
            progress(done / total * FOUND)
            yield()
        }
    }
    Seams(field).run {
        settle()
        yield()
        fit { progress(FOUND + (1f - FOUND) * it) }
    }
    progress(1f)

    val columns = x1 - x0 + 1
    val rows = y1 - y0 + 1
    val fromX = ShortArray(columns * rows) { Removal.NOTHING }
    val fromY = ShortArray(columns * rows)
    val shade = ShortArray(columns * rows * 3)
    for (row in 0 until rows) for (column in 0 until columns) {
        val at = field.at(x0 + column - left, y0 + row - top)
        if (field.kind[at] != Field.HOLE) continue
        val to = row * columns + column
        val from = field.from[at]
        fromX[to] = (from % field.stride - at % field.stride).toShort()
        fromY[to] = (from / field.stride - at / field.stride).toShort()
        for (part in 0..2) shade[to * 3 + part] = field.shade[at * 3 + part].roundToInt().toShort()
    }
    return Removal(w, h, x0, y0, columns, rows, fromX, fromY, shade)
}

/**
 * What [marks] cover of a [w] × [h] picture: the lines themselves, and what is inside of one
 * that comes back to where it began, so that a thing can be painted over or circled.
 */
internal fun holeOf(marks: List<Stroke>, w: Int, h: Int): BooleanArray {
    val hole = BooleanArray(w * h)
    for (mark in marks) {
        val radius = max(1f, mark.width * max(w, h) / 2f)
        val count = mark.points.size / 2
        for (i in 0 until max(1, count - 1)) {
            val j = min(i + 1, count - 1)
            val ax = mark.points[i * 2] * w
            val ay = mark.points[i * 2 + 1] * h
            val bx = mark.points[j * 2] * w
            val by = mark.points[j * 2 + 1] * h
            for (y in max(0, floor(min(ay, by) - radius).toInt())..min(h - 1, floor(max(ay, by) + radius).toInt())) {
                for (x in max(0, floor(min(ax, bx) - radius).toInt())..min(w - 1, floor(max(ax, bx) + radius).toInt())) {
                    if (!hole[y * w + x] && distance(x + 0.5f, y + 0.5f, ax, ay, bx, by) <= radius) hole[y * w + x] = true
                }
            }
        }
        if (mark.isClosed) for (y in 0 until h) for (x in 0 until w) {
            if (!hole[y * w + x] && mark.surrounds((x + 0.5f) / w, (y + 0.5f) / h)) hole[y * w + x] = true
        }
    }
    return hole
}

/** How far a finger misses the edge of a thing, as a part of the photo's longer side. */
private const val MISSED = 0.015f

/** How much a colour differs, over its three parts, before it is another one. */
private const val ANOTHER_COLOUR = 48

/**
 * [marked] and what a finger left out at the edge of the thing it painted over: a rim of it that
 * stays would shine into the whole filling. A pixel close to the marks belongs to them when its
 * colour is there, and not in the surroundings a little farther out. One more pixel all around
 * takes the blurred edge of the thing along.
 */
internal fun withRim(photo: Pixels, marked: BooleanArray): BooleanArray {
    val w = photo.width
    val h = photo.height
    val near = max(2, (max(w, h) * MISSED).roundToInt())
    val far = near + 4
    // How many steps each pixel is away from the marks, as far as that matters.
    val steps = IntArray(w * h) { if (marked[it]) 0 else Int.MAX_VALUE }
    val order = IntArray(w * h)
    var n = 0
    for (i in marked.indices) if (marked[i]) order[n++] = i
    var next = 0
    while (next < n) {
        val i = order[next++]
        if (steps[i] == far) break
        forEachBeside(i, w, h) {
            if (steps[it] == Int.MAX_VALUE) {
                steps[it] = steps[i] + 1
                order[n++] = it
            }
        }
    }
    val gone = marked.copyOf()
    for (k in 0 until n) {
        val i = order[k]
        if (steps[i] == 0) continue
        if (steps[i] > near) break
        var reached = false
        forEachBeside(i, w, h) { if (gone[it] && steps[it] < steps[i]) reached = true }
        if (!reached) continue
        val x = i % w
        val y = i / w
        var toMarks = Int.MAX_VALUE
        var toRest = Int.MAX_VALUE
        for (sy in max(0, y - far)..min(h - 1, y + far)) for (sx in max(0, x - far)..min(w - 1, x + far)) {
            val at = sy * w + sx
            if (steps[at] == 0) {
                toMarks = min(toMarks, unlike(photo.argb[i], photo.argb[at]))
            } else if (steps[at] in near + 1..far) {
                toRest = min(toRest, unlike(photo.argb[i], photo.argb[at]))
            }
        }
        if (toRest != Int.MAX_VALUE && toRest > ANOTHER_COLOUR && toMarks < toRest / 2) gone[i] = true
    }
    val grown = gone.copyOf()
    for (i in gone.indices) if (gone[i]) forEachBeside(i, w, h) { grown[it] = true }
    return grown
}

private inline fun forEachBeside(i: Int, w: Int, h: Int, block: (Int) -> Unit) {
    if (i % w > 0) block(i - 1)
    if (i % w < w - 1) block(i + 1)
    if (i >= w) block(i - w)
    if (i < w * (h - 1)) block(i + w)
}

private fun unlike(a: Int, b: Int): Int =
    abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) + abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) +
        abs((a and 0xFF) - (b and 0xFF))

/** How many cells a hole has at most, which is what sets the time a removal takes. */
private const val MOST_CELLS = 40_000f

/** The half of a patch: 3 is 7 × 7 pixels. */
private const val R = 3

/** The smallest picture is the one in which no pixel of the hole is farther than this from its edge. */
private const val COARSEST_DEPTH = 5
private const val FEWEST_SOURCES = 200

/** Always the same row of numbers: the same hole is filled the same way again. */
private class Dice {
    private var state = 0x2545F491

    /** From 0 until [until]. */
    fun roll(until: Int): Int {
        state = state xor (state shl 13)
        state = state xor (state ushr 17)
        state = state xor (state shl 5)
        return ((state.toLong() and 0xFFFFFFFFL) * until ushr 32).toInt()
    }
}

/** A part of the photo in one size with its hole, and a margin of [R] around it that is nothing. */
private class Field(val w: Int, val h: Int) {
    val stride = w + 2 * R
    val kind = ByteArray(stride * (h + 2 * R)) { OUTSIDE }
    val argb = IntArray(kind.size)

    /** For each pixel whose patch touches the hole, the middle of the patch that fits it best. */
    val from = IntArray(kind.size) { -1 }

    /** The one colour of the whole patch around each of the [sources]. */
    val mean = IntArray(kind.size)

    /**
     * For each pixel of the hole, the colours where the hole ends to its left and right, above
     * and below; 0 for an end much farther away than the nearest.
     */
    val ends = IntArray(kind.size * 4)

    /** What is added to each colour of a pixel of the hole that comes [from] elsewhere. */
    val shade by lazy { FloatArray(kind.size * 3) }

    /** How far a pixel of the hole is from its edge, in steps; 0 outside of it. */
    val inside = ShortArray(kind.size)
    var depth = 0
        private set

    /** The middles of the patches that can be copied, and of those to be filled. */
    var sources = IntArray(0)
        private set
    var targets = IntArray(0)
        private set
    val isSource = BooleanArray(kind.size)

    fun at(x: Int, y: Int): Int = (y + R) * stride + x + R

    fun rounds(levels: List<Field>): Int = if (this === levels.last()) 8 else if (this === levels.first()) 3 else 5

    /** Once [kind] is set: finds what can be copied, and how deep the hole is. */
    fun ready(): Field {
        measure()
        val sums = IntArray(kind.size)
        var n = 0
        var m = 0
        val yes = IntArray(w * h)
        val to = IntArray(w * h)
        // The pixels that are not known in each patch, by summed areas.
        for (y in 0 until h + 2 * R) for (x in 0 until stride) {
            val i = y * stride + x
            var sum = if (kind[i] == KNOWN) 0 else 1
            if (x > 0) sum += sums[i - 1]
            if (y > 0) sum += sums[i - stride]
            if (x > 0 && y > 0) sum -= sums[i - stride - 1]
            sums[i] = sum
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = at(x, y)
            val a = i - R * stride - R
            val b = i + R * stride + R
            val top = a - stride - 1
            var unknown = sums[b]
            if (y > 0) unknown -= sums[a - stride + 2 * R]
            if (x > 0) unknown -= sums[b - 2 * R - 1]
            if (x > 0 && y > 0) unknown += sums[top]
            if (unknown == 0) {
                isSource[i] = true
                yes[n++] = i
            } else if (touchesHole(i)) {
                to[m++] = i
            }
        }
        sources = yes.copyOf(n)
        for (i in sources) mean[i] = around(i)
        targets = to.copyOf(m)
        return this
    }

    // The one colour of what is known around [i].
    private fun around(i: Int): Int {
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (dy in -R..R) for (dx in -R..R) {
            val at = i + dy * stride + dx
            if (at !in kind.indices || kind[at] != KNOWN) continue
            val c = argb[at]
            r += c shr 16 and 0xFF
            g += c shr 8 and 0xFF
            b += c and 0xFF
            n++
        }
        return 0xFF000000.toInt() or (r / n shl 16) or (g / n shl 8) or b / n
    }

    /** Finds the [ends]. */
    fun look() {
        val steps = intArrayOf(-1, 1, -stride, stride)
        val far = IntArray(4)
        for (i in targets) {
            if (kind[i] != HOLE) continue
            for (d in 0..3) {
                var j = i
                var n = 0
                while (kind[j] == HOLE) {
                    j += steps[d]
                    n++
                }
                far[d] = if (kind[j] == OUTSIDE) Int.MAX_VALUE else n
                if (kind[j] == OUTSIDE) continue
                // Not the very edge, over which the object may have a shadow or a glow.
                for (away in 1..R) if (kind[j + steps[d]] == KNOWN) j += steps[d]
                ends[i * 4 + d] = around(j)
            }
            val nearest = far.min()
            for (d in 0..3) if (far[d] == Int.MAX_VALUE || far[d] > nearest * 3) ends[i * 4 + d] = 0
        }
    }

    /**
     * The [ends] from [finest], [halvings] finer than this one. Seen from a small picture the
     * edge would be as wide as what stands beside the hole.
     */
    fun lookFrom(finest: Field, halvings: Int) {
        val block = 1 shl halvings
        for (i in targets) {
            if (kind[i] != HOLE) continue
            val x = (i % stride - R) * block
            val y = (i / stride - R) * block
            var there = -1
            var nearest = Int.MAX_VALUE
            for (dy in 0 until min(block, finest.h - y)) for (dx in 0 until min(block, finest.w - x)) {
                val away = abs(dx * 2 - block) + abs(dy * 2 - block)
                if (away >= nearest || finest.kind[finest.at(x + dx, y + dy)] != HOLE) continue
                nearest = away
                there = finest.at(x + dx, y + dy)
            }
            if (there >= 0) for (d in 0..3) ends[i * 4 + d] = finest.ends[there * 4 + d]
        }
    }

    /** How far the colour around [s] is from what is at the ends of the hole as seen from [i]. */
    fun foreign(i: Int, s: Int): Int {
        var least = Int.MAX_VALUE
        for (d in i * 4 until i * 4 + 4) if (ends[d] != 0) least = min(least, apart(mean[s], ends[d]))
        return if (least == Int.MAX_VALUE) 0 else least
    }

    private fun touchesHole(i: Int): Boolean {
        for (dy in -R..R) for (dx in -R..R) if (kind[i + dy * stride + dx] == HOLE) return true
        return false
    }

    // Steps to the edge, down and right, then up and left.
    private fun measure() {
        for (i in kind.indices) if (kind[i] == HOLE) inside[i] = minOf(near(i - 1), near(i - stride), near(i - stride - 1), near(i - stride + 1)).toShort()
        for (i in kind.indices.reversed()) if (kind[i] == HOLE) {
            val d = min(inside[i].toInt(), minOf(near(i + 1), near(i + stride), near(i + stride + 1), near(i + stride - 1)))
            inside[i] = d.toShort()
            depth = max(depth, d)
        }
    }

    // Beyond the photo there is no edge to come closer to.
    private fun near(i: Int): Int = if (kind[i] == OUTSIDE) FAR else min(FAR, inside[i] + 1)

    fun halved(): Field {
        val out = Field((w + 1) / 2, (h + 1) / 2)
        for (y in 0 until out.h) for (x in 0 until out.w) {
            var r = 0
            var g = 0
            var b = 0
            var n = 0
            var holes = 0
            for (dy in 0..1) for (dx in 0..1) {
                if (x * 2 + dx >= w || y * 2 + dy >= h) continue
                val i = at(x * 2 + dx, y * 2 + dy)
                if (kind[i] == HOLE) {
                    holes++
                    continue
                }
                val c = argb[i]
                r += c shr 16 and 0xFF
                g += c shr 8 and 0xFF
                b += c and 0xFF
                n++
            }
            val to = out.at(x, y)
            out.kind[to] = if (holes > 0) HOLE else KNOWN
            if (n > 0) out.argb[to] = colour(r.toFloat() / n, g.toFloat() / n, b.toFloat() / n)
        }
        return out.ready()
    }

    companion object {
        const val KNOWN: Byte = 0
        const val HOLE: Byte = 1
        const val OUTSIDE: Byte = 2
        private const val FAR = 30_000

        fun of(p: Pixels, gone: BooleanArray, left: Int, top: Int, w: Int, h: Int): Field {
            val out = Field(w, h)
            for (y in 0 until h) for (x in 0 until w) {
                val i = (top + y) * p.width + left + x
                val to = out.at(x, y)
                out.kind[to] = if (gone[i]) HOLE else KNOWN
                out.argb[to] = p.argb[i]
            }
            return out.ready()
        }
    }
}

/** How different two colours are. */
private fun apart(a: Int, b: Int): Int {
    val r = (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
    val g = (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
    val bl = (a and 0xFF) - (b and 0xFF)
    return r * r + g * g + bl * bl
}

private fun colour(r: Float, g: Float, b: Float): Int =
    0xFF000000.toInt() or (LightPass.clamp(r) shl 16) or (LightPass.clamp(g) shl 8) or LightPass.clamp(b)

/** Fills the hole of one [Field] in rounds of [search] and [vote]. */
private class Filler(private val f: Field, private val random: Dice) {
    private val stride = f.stride
    private val argb = f.argb
    private val from = f.from

    // How well [Field.from] fits, for the targets.
    private val misfit = FloatArray(f.kind.size)

    // How much a pixel says: what is known the most, the middle of the hole the least.
    private val trust = FloatArray(f.kind.size) { i ->
        if (f.kind[i] == Field.OUTSIDE) 0f else TRUST[min(f.inside[i].toInt(), TRUST.size - 1)]
    }

    /** How far apart the patches around [a] and [b] are, or something larger than [limit]. */
    private fun apart(a: Int, b: Int, limit: Float): Float {
        // Half a face continues the wall beside it without a fault, too: of what fits, that is
        // meant whose colour is at the hole's edge there already.
        var sum = if (f.kind[a] == Field.HOLE) FOREIGN * f.foreign(a, b) else 0f
        for (dy in -R..R) {
            val rowA = a + dy * stride
            val rowB = b + dy * stride
            for (dx in -R..R) {
                val much = trust[rowA + dx]
                if (much == 0f) continue
                val c = argb[rowA + dx]
                val d = argb[rowB + dx]
                val r = (c shr 16 and 0xFF) - (d shr 16 and 0xFF)
                val g = (c shr 8 and 0xFF) - (d shr 8 and 0xFF)
                val bl = (c and 0xFF) - (d and 0xFF)
                sum += much * (r * r + g * g + bl * bl)
            }
            if (sum >= limit) return sum
        }
        return sum
    }

    /** The first filling, in the smallest picture: from the edge inwards, each pixel by what is known around it. */
    fun peel() {
        spread()
        val own = trust.copyOf()
        // What is only guessed so far counts a little: without it a patch of which two columns
        // are known fits half a face as well as more of the wall.
        for (i in f.kind.indices) if (f.kind[i] == Field.HOLE) trust[i] = GUESSED
        val order = f.targets.filter { f.kind[it] == Field.HOLE }.sortedBy { f.inside[it].toInt() }
        var next = 0
        while (next < order.size) {
            val ring = f.inside[order[next]]
            val start = next
            while (next < order.size && f.inside[order[next]] == ring) {
                val i = order[next++]
                var best = Float.MAX_VALUE
                for (s in f.sources) {
                    val d = apart(i, s, best)
                    if (d < best) {
                        best = d
                        from[i] = s
                    }
                }
                argb[i] = argb[from[i]]
            }
            for (k in start until next) trust[order[k]] = own[order[k]]
        }
        own.copyInto(trust)
        for (i in f.targets) if (from[i] < 0) from[i] = f.sources[random.roll(f.sources.size)]
    }

    // The colours around the hole going over into each other: a guess at what is in it.
    private fun spread() {
        var r = 0f
        var g = 0f
        var b = 0f
        var n = 0
        val hole = f.targets.filter { f.kind[it] == Field.HOLE }
        val steps = intArrayOf(-1, 1, -stride, stride)
        for (i in hole) for (step in steps) if (f.kind[i + step] == Field.KNOWN) {
            val c = argb[i + step]
            r += c shr 16 and 0xFF
            g += c shr 8 and 0xFF
            b += c and 0xFF
            n++
        }
        if (n == 0) return
        val now = FloatArray(argb.size * 3)
        for (i in argb.indices) {
            val hollow = f.kind[i] == Field.HOLE
            now[i * 3] = if (hollow) r / n else (argb[i] shr 16 and 0xFF).toFloat()
            now[i * 3 + 1] = if (hollow) g / n else (argb[i] shr 8 and 0xFF).toFloat()
            now[i * 3 + 2] = if (hollow) b / n else (argb[i] and 0xFF).toFloat()
        }
        repeat(30 + f.depth * 6) {
            for (i in hole) for (part in 0..2) {
                var sum = 0f
                var beside = 0
                for (step in steps) if (f.kind[i + step] != Field.OUTSIDE) {
                    sum += now[(i + step) * 3 + part]
                    beside++
                }
                if (beside > 0) now[i * 3 + part] = sum / beside
            }
        }
        for (i in hole) argb[i] = colour(now[i * 3], now[i * 3 + 1], now[i * 3 + 2])
    }

    /** The first filling from the picture half as large: the same places, twice as far away. */
    fun startFrom(coarse: Field) {
        for (i in f.targets) {
            val x = i % stride - R
            val y = i / stride - R
            val there = coarse.at(x / 2, y / 2)
            val to = coarse.from[there]
            var s = -1
            if (to >= 0) {
                val sx = x + (to % coarse.stride - there % coarse.stride) * 2
                val sy = y + (to / coarse.stride - there / coarse.stride) * 2
                if (sx in 0 until f.w && sy in 0 until f.h && f.isSource[f.at(sx, sy)]) s = f.at(sx, sy)
            }
            from[i] = if (s >= 0) s else f.sources[random.roll(f.sources.size)]
        }
        for (i in f.targets) if (f.kind[i] == Field.HOLE) argb[i] = argb[from[i]]
        // Its edge and its middle have to agree before anything is measured against them.
        for (i in f.targets) misfit[i] = 0f
        vote(last = false)
    }

    /** Looks for a better place for every patch: its neighbours' ones, and others ever closer to its own. */
    fun search() {
        for (i in f.targets) misfit[i] = apart(i, from[i], Float.MAX_VALUE)
        repeat(SWEEPS) { sweep ->
            val back = sweep % 2 == 1
            val step = if (back) 1 else -1
            for (k in f.targets.indices) {
                val i = f.targets[if (back) f.targets.size - 1 - k else k]
                follow(i, i + step, -step)
                follow(i, i + step * stride, -step * stride)
                var reach = max(f.w, f.h)
                while (reach >= 1) {
                    val best = from[i]
                    val x = best % stride - R + random.roll(2 * reach + 1) - reach
                    val y = best / stride - R + random.roll(2 * reach + 1) - reach
                    if (x in 0 until f.w && y in 0 until f.h) attempt(i, f.at(x, y))
                    reach /= 2
                }
            }
        }
    }

    // The place beside the one that its neighbour has.
    private fun follow(i: Int, neighbour: Int, back: Int) {
        val there = from[neighbour]
        if (there >= 0) attempt(i, there + back)
    }

    private fun attempt(i: Int, s: Int) {
        if (!f.isSource[s] || s == from[i]) return
        val d = apart(i, s, misfit[i])
        if (d < misfit[i]) {
            misfit[i] = d
            from[i] = s
        }
    }

    /** Gives each pixel of the hole the colour that the patches over it agree on. */
    fun vote(last: Boolean) {
        // What counts as a good fit is what most of them reach.
        val some = FloatArray(min(1000, f.targets.size)) { misfit[f.targets[it * f.targets.size / min(1000, f.targets.size)]] }
        some.sort()
        val usual = max(1f, some[some.size * 3 / 4])
        val say = FloatArray(f.kind.size)
        for (i in f.targets) say[i] = exp(-misfit[i] / (2f * usual)) * (0.02f + trust[i])
        val next = IntArray(f.targets.size)
        for (k in f.targets.indices) {
            val i = f.targets[k]
            if (f.kind[i] != Field.HOLE) continue
            var r = 0f
            var g = 0f
            var b = 0f
            var sum = 0f
            for (dy in -R..R) for (dx in -R..R) {
                val patch = i + dy * stride + dx
                val much = say[patch]
                if (much == 0f) continue
                val c = argb[from[patch] - dy * stride - dx]
                r += much * (c shr 16 and 0xFF)
                g += much * (c shr 8 and 0xFF)
                b += much * (c and 0xFF)
                sum += much
            }
            next[k] = if (sum > 0f) colour(r / sum, g / sum, b / sum) else argb[from[i]]
        }
        for (k in f.targets.indices) if (f.kind[f.targets[k]] == Field.HOLE) argb[f.targets[k]] = next[k]
    }

    private companion object {
        const val SWEEPS = 4
        const val GUESSED = 0.1f

        /** For how many pixels of a patch a foreign colour counts. */
        const val FOREIGN = 10f
        val TRUST = FloatArray(24).also { it[0] = 1f; for (i in 1 until it.size) it[i] = it[i - 1] / 1.15f }
    }
}

/** Turns the places a [Filler] found into ones that can be copied from pixel by pixel. */
private class Seams(private val f: Field) {
    private val stride = f.stride
    private val argb = f.argb
    private val from = f.from
    private val cells = f.targets.filter { f.kind[it] == Field.HOLE }.toIntArray()

    // What it costs that [i] comes from [i] + [offset]: off the picture that was agreed on, and
    // what shows where its neighbours come from elsewhere.
    private fun cost(i: Int, offset: Int, limit: Float): Float {
        var sum = 0f
        for (dy in -1..1) for (dx in -1..1) {
            val d = dy * stride + dx
            if (f.kind[i + d] != Field.OUTSIDE) sum += apart(argb[i + d], argb[i + offset + d]).toFloat()
        }
        sum /= 9f
        if (sum >= limit) return sum
        sum += seam(i, i - 1, offset) + seam(i, i + 1, offset) + seam(i, i - stride, offset) + seam(i, i + stride, offset)
        return sum
    }

    private fun seam(i: Int, j: Int, offset: Int): Float {
        if (f.kind[j] == Field.OUTSIDE) return 0f
        // A pixel beside the hole stays where it is.
        val other = if (f.kind[j] == Field.HOLE) from[j] - j else 0
        if (other == offset) return 0f
        return SEAM * (if (other != 0) apart(argb[i + other], argb[i + offset]) else 0) +
            SEAM * apart(argb[j + other], argb[j + offset]) + SEAM * EACH_SEAM
    }

    /** Lets neighbours come from the same place wherever that costs less. */
    fun settle() {
        repeat(12) { round ->
            var moved = 0
            for (k in cells.indices) {
                val i = cells[if (round % 2 == 0) k else cells.size - 1 - k]
                var best = cost(i, from[i] - i, Float.MAX_VALUE)
                for (d in NEIGHBOURS) {
                    val j = i + (if (d == 0) -1 else if (d == 1) 1 else if (d == 2) -stride else stride)
                    if (f.kind[j] != Field.HOLE) continue
                    val offset = from[j] - j
                    if (offset == from[i] - i || i + offset !in f.kind.indices || !f.isSource[i + offset]) continue
                    val c = cost(i, offset, best)
                    if (c < best) {
                        best = c
                        from[i] = i + offset
                        moved++
                    }
                }
            }
            if (moved == 0) return
        }
    }

    /**
     * Fits the brightness of what is copied to what is around the hole, as "Poisson Image
     * Editing" (Pérez and others) does: where two places meet, half of what they differ by goes
     * to each side and fades from there. What differs by more than light does is an edge that
     * was not met, and stays one: spread out, it would glow.
     */
    suspend fun fit(progress: (Float) -> Unit) {
        val steps = intArrayOf(-1, 1, -stride, stride)
        // For each pixel and each of its neighbours: how much more it has to get than that one,
        // and how much that is to be believed.
        val more = FloatArray(cells.size * 12)
        val belief = FloatArray(cells.size * 4)
        for (k in cells.indices) {
            val i = cells[k]
            val mine = from[i] - i
            for (d in 0..3) {
                val j = i + steps[d]
                if (f.kind[j] == Field.OUTSIDE) continue
                val other = if (f.kind[j] == Field.HOLE) from[j] - j else 0
                belief[k * 4 + d] = 1f
                if (other == mine) continue
                var much = 0f
                for (part in 0..2) {
                    val shift = 16 - 8 * part
                    var off = part(argb[j + other], shift) - part(argb[j + mine], shift)
                    if (other != 0) off = (off + part(argb[i + other], shift) - part(argb[i + mine], shift)) / 2f
                    more[k * 12 + d * 3 + part] = off
                    much += off * off
                }
                belief[k * 4 + d] = 1f / (1f + much / (LIGHT * LIGHT))
            }
        }
        val shade = f.shade
        val rounds = 60 + f.depth * 4
        for (round in 0 until rounds) {
            var most = 0f
            for (n in cells.indices) most = max(most, fitOne(if (round % 2 == 0) n else cells.size - 1 - n, steps, more, belief, shade))
            // Smaller changes nobody sees. In front of a sky or a wall that is soon.
            if (most < SETTLED) break
            if (round % 8 == 7) {
                yield()
                progress(round.toFloat() / rounds)
            }
        }
        for (i in cells) for (part in 0..2) shade[i * 3 + part] = shade[i * 3 + part].coerceIn(-MOST_SHADE, MOST_SHADE)
    }

    // One pixel's brightness by its neighbours', a little more than asked so that it gets there sooner; how much that changed it.
    private fun fitOne(k: Int, steps: IntArray, more: FloatArray, belief: FloatArray, shade: FloatArray): Float {
        val i = cells[k]
        var most = 0f
        for (part in 0..2) {
            var sum = 0f
            var all = HOLD
            for (d in 0..3) {
                val b = belief[k * 4 + d]
                if (b == 0f) continue
                sum += b * (shade[(i + steps[d]) * 3 + part] + more[k * 12 + d * 3 + part])
                all += b
            }
            val change = OVER * (sum / all - shade[i * 3 + part])
            shade[i * 3 + part] += change
            most = max(most, abs(change))
        }
        return most
    }

    private fun part(c: Int, shift: Int): Float = (c shr shift and 0xFF).toFloat()

    private companion object {
        val NEIGHBOURS = 0..3
        const val SEAM = 1f
        const val EACH_SEAM = 40f
        const val OVER = 1.7f

        /** A change of the brightness, in 255ths, that ends the fitting: many more of it would still round to nothing. */
        const val SETTLED = 0.01f

        /** How far two places can be apart, roughly, and be the same thing in another light. */
        const val LIGHT = 24f

        /** Holds the brightness where it was, a little, where nothing else does. */
        const val HOLD = 0.0005f

        /** More would be another colour and no other light. */
        const val MOST_SHADE = 60f
    }
}
