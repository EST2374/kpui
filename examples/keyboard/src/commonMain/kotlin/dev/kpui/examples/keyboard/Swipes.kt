package dev.kpui.examples.keyboard

import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The way a finger went over the letters without lifting, from where it came down: a word in
 * one stroke. Kept in one place and filled anew for each stroke, so that a move allocates
 * nothing. In logical pixels, beside the middle of the key the finger came down on.
 */
class Stroke {
    internal var xs = FloatArray(256)
        private set
    internal var ys = FloatArray(256)
        private set

    /** How many places the finger was seen at. */
    var count: Int = 0
        private set

    /** How long the way is, in logical pixels. */
    var length: Float = 0f
        private set

    /** The finger came down at [x], [y]. */
    fun begin(x: Float, y: Float) {
        count = 0
        length = 0f
        add(x, y)
    }

    /** The finger is at [x], [y] now. */
    fun add(x: Float, y: Float) {
        if (count > 0) {
            val dx = x - xs[count - 1]
            val dy = y - ys[count - 1]
            // A finger that rests, or a screen that tells of every tenth of a pixel, adds nothing.
            if (dx * dx + dy * dy < STEP * STEP) return
            length += sqrt(dx * dx + dy * dy)
        }
        if (count == xs.size) {
            xs = xs.copyOf(count * 2)
            ys = ys.copyOf(count * 2)
        }
        xs[count] = x
        ys[count] = y
        count++
    }

    private companion object {
        const val STEP = 1.5f
    }
}

/** A word a stroke may have been meant as; the lower its [score], the likelier. */
data class Swiped(val word: String, val score: Float)

/**
 * What it costs to have drawn [stroke] for a word, letter by letter ([put]), so that words with
 * the same beginning share its cost (as [Slips] does it for typed ones).
 *
 * The stroke becomes a row of places the same step apart. Each belongs to the way between two
 * letters of the word that follow each other, and costs by how far beside that way it is and by
 * how much the finger went another direction there; where one way ends and the next begins,
 * the finger must have come by the letter between them. Which places belong to which way is
 * chosen for each word so that it costs the least. So it does not matter how fast the finger
 * was where, and a corner cut short costs a little and no more.
 *
 * The finger came down on [first], [width] wide and [height] tall.
 */
internal class SwipeCosts(stroke: Stroke, private val keys: KeyNeighbours, first: Char, width: Float, height: Float) {
    private val points: Int

    /** The most a word may cost: a stroke further from every word than this was meant as none. */
    val most: Float

    // What a word costs with a hand that is neither careful nor hasty.
    private val loose: Float

    private val xs: FloatArray
    private val ys: FloatArray

    // How far apart the places are, in keys of the first row, and how tall a row is in them.
    private val step: Float
    private val tall: Float

    // The keys' numbers by their letters, their middles, and what was worked out for them.
    private val numbers = ByteArray(LETTERS) { UNKNOWN }
    private val keyX = FloatArray(KEYS)
    private val keyY = FloatArray(KEYS)
    private var known = 0
    private val near = arrayOfNulls<FloatArray>(KEYS)
    private val ways = arrayOfNulls<FloatArray>(KEYS * KEYS)

    private val word = CharArray(LONGEST)

    // For each count of letters: the last one's key (or none yet), how many keys the finger went
    // over, and what it cost to be, with each place, on the way to that last key.
    private val at = ByteArray(LONGEST + 1) { UNKNOWN }
    private val passed = IntArray(LONGEST + 1)
    private val rows = arrayOfNulls<FloatArray>(LONGEST + 1)
    private val own = Array(LONGEST + 1) { EMPTY }

    init {
        val column = width / keys.widthOf(first)
        tall = height / column
        val left = keys.columnOf(first)
        val top = keys.rowOf(first) * tall
        val long = stroke.length / column
        step = maxOf(STEP, long / (MOST - 1))
        val count = (ceil(long / step).toInt() + 1).coerceIn(2, MOST)
        xs = FloatArray(count)
        ys = FloatArray(count)
        // Along the stroke in even steps, the last where the finger lifted.
        var i = 1
        var behind = 0f
        for (p in 0 until count) {
            val along = if (p == count - 1) stroke.length else min(p * step * column, stroke.length)
            var span = 0f
            while (i < stroke.count) {
                val dx = stroke.xs[i] - stroke.xs[i - 1]
                val dy = stroke.ys[i] - stroke.ys[i - 1]
                span = sqrt(dx * dx + dy * dy)
                if (behind + span >= along || i == stroke.count - 1) break
                behind += span
                i++
            }
            val part = if (span > 0f) ((along - behind) / span).coerceIn(0f, 1f) else 0f
            val from = min(i, stroke.count - 1)
            val before = maxOf(from - 1, 0)
            xs[p] = left + (stroke.xs[before] + (stroke.xs[from] - stroke.xs[before]) * part) / column
            ys[p] = top + (stroke.ys[before] + (stroke.ys[from] - stroke.ys[before]) * part) / column
        }
        points = count
        loose = (long + 2f) * LOOSE
        most = min((long + 2f) * MOST_PER_KEY, MOST_EVER)
    }

    /** The word's letter at [index], as it was [put]. */
    fun letter(index: Int): Char = word[index]

    /**
     * The word's letter at [index] is [char], after those before it. Answers the least that a
     * word which begins so costs, [NEVER] where none can be drawn.
     */
    fun put(index: Int, char: Char): Float {
        if (index >= LONGEST) return NEVER
        word[index] = char
        val last = at[index]
        // An apostrophe has no key among the letters: the finger goes on to the next.
        val key = if (char == '\'' || char == '-') last else keyOf(char)
        if (key == NONE) return NEVER
        at[index + 1] = key
        if (key == last) {
            // A letter twice is one place.
            rows[index + 1] = rows[index]
            passed[index + 1] = passed[index]
            return rows[index]?.let(::least) ?: 0f
        }
        passed[index + 1] = passed[index] + 1
        val begin = distance(key.toInt(), 0) * START
        if (passed[index] == 0) {
            rows[index + 1] = null
            return begin
        }
        val way = way(last.toInt(), key.toInt())
        if (own[index + 1].isEmpty()) own[index + 1] = FloatArray(MOST)
        val row = own[index + 1]
        rows[index + 1] = row
        val above = rows[index]
        var best: Float
        if (above == null) {
            var cost = distance(last.toInt(), 0) * START
            best = NEVER
            for (p in 0 until points) {
                cost += way[p]
                row[p] = cost
                if (cost < best) best = cost
            }
        } else {
            val near = near(last.toInt())
            row[0] = NEVER
            best = NEVER
            for (p in 1 until points) {
                val turned = above[p - 1] + near[p]
                val cost = min(turned, row[p - 1]) + way[p]
                row[p] = cost
                if (cost < best) best = cost
            }
        }
        return best
    }

    /** What the word costs, [length] letters long. */
    fun cost(length: Int): Float {
        val row = rows[length] ?: return NEVER
        return row[points - 1] + distance(at[length].toInt(), points - 1) * END
    }

    /**
     * How much a word that costs [cost] is to be doubted, beside how usual it is. Hands differ: where
     * a word fits the stroke all but exactly the hand was a careful one, and another word that costs
     * a little was hardly meant, however usual; from a hasty hand the same little says nothing. So
     * it is the ratio of two costs that counts, more than their difference.
     */
    fun doubt(cost: Float): Float = loose * DOUBT * ln(1f + cost / loose)

    /** The cost at which a word is to be doubted by [doubt]. */
    fun costOf(doubt: Float): Float = if (doubt <= 0f) 0f else loose * (exp(doubt / (loose * DOUBT)) - 1f)

    private fun least(row: FloatArray): Float {
        var best = NEVER
        for (p in 0 until points) if (row[p] < best) best = row[p]
        return best
    }

    private fun keyOf(char: Char): Byte {
        if (char.code >= LETTERS) return NONE
        val number = numbers[char.code]
        if (number != UNKNOWN) return number
        val letter = if (keys.has(char)) char else PLAIN[char]
        val key = when {
            letter == null || !keys.has(letter) -> NONE
            letter != char -> keyOf(letter)
            known == KEYS -> NONE
            else -> {
                keyX[known] = keys.columnOf(letter)
                keyY[known] = keys.rowOf(letter) * tall
                (known++).toByte()
            }
        }
        numbers[char.code] = key
        return key
    }

    // The square of how far [key] is from the place [p].
    private fun distance(key: Int, p: Int): Float {
        val dx = xs[p] - keyX[key]
        val dy = ys[p] - keyY[key]
        return dx * dx + dy * dy
    }

    /** What it costs that [key] is passed between each place and the one before it. */
    private fun near(key: Int): FloatArray {
        near[key]?.let { return it }
        val costs = FloatArray(points)
        for (p in 1 until points) {
            costs[p] = beside(keyX[key], keyY[key], xs[p - 1], ys[p - 1], xs[p], ys[p]) * PASS
        }
        near[key] = costs
        return costs
    }

    /** What it costs that each place is on the way from the key [from] to the key [to]. */
    private fun way(from: Int, to: Int): FloatArray {
        ways[from * KEYS + to]?.let { return it }
        val costs = FloatArray(points)
        val ax = keyX[from]
        val ay = keyY[from]
        val bx = keyX[to]
        val by = keyY[to]
        val length = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
        for (p in 0 until points) {
            var cost = beside(xs[p], ys[p], ax, ay, bx, by) * BESIDE
            if (p > 0) {
                val dx = xs[p] - xs[p - 1]
                val dy = ys[p] - ys[p - 1]
                val went = sqrt(dx * dx + dy * dy)
                if (went > 0f) cost += (1f - (dx * (bx - ax) + dy * (by - ay)) / (went * length)) * ASTRAY
            }
            costs[p] = cost * step
        }
        ways[from * KEYS + to] = costs
        return costs
    }

    // The square of how far x, y is from the line between a and b.
    private fun beside(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val square = dx * dx + dy * dy
        val part = if (square > 0f) (((x - ax) * dx + (y - ay) * dy) / square).coerceIn(0f, 1f) else 0f
        val ox = ax + dx * part - x
        val oy = ay + dy * part - y
        return ox * ox + oy * oy
    }

    companion object {
        /** More than any word costs: it cannot be drawn. */
        const val NEVER = 1e9f

        // What a word may cost for each key's width of the stroke, and at all.
        private const val MOST_PER_KEY = 3f
        private const val MOST_EVER = 40f

        // The places are this far apart, or further where that would be more than so many.
        private const val STEP = 0.5f
        private const val MOST = 64
        private const val KEYS = 40
        private const val LONGEST = 40
        private const val LETTERS = 256
        private const val UNKNOWN: Byte = -1
        private const val NONE: Byte = -2
        private val EMPTY = FloatArray(0)

        // Letters without a key are drawn over the one they are a long press on.
        private val PLAIN: Map<Char, Char> = buildMap {
            for ((letter, marked) in listOf('a' to "àáâãåæä", 'e' to "éèêë", 'i' to "íìîï", 'o' to "óòôõøö", 'u' to "úùûü", 's' to "ß", 'c' to "ç", 'n' to "ñ", 'y' to "ýÿ")) {
                for (char in marked) put(char, letter)
            }
        }

        // What the square of a distance costs, in keys: where the finger came down and lifted, at
        // the letters between, and beside the way for each key's width along it; and what
        // going another direction costs for the same.
        private const val START = 1.8f
        private const val END = 1.7f
        private const val PASS = 0.17f
        private const val BESIDE = 0.7f
        private const val ASTRAY = 2.2f

        // The cost for each key's width of the stroke, and how fast doubt grows from none.
        private const val LOOSE = 0.3f
        private const val DOUBT = 4f

        /** How much less a word is to be doubted for each step it is more usual. */
        internal const val USED = 0.075f
    }
}
