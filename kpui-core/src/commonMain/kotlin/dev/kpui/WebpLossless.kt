package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Reads the pictures of lossless WebP files (their VP8L chunk), and the transparency of lossy
 * ones, which is packed the same way. Where Skia or Android decode images they read WebP
 * themselves; see [webpImage].
 *
 * A picture is a list of pixels, each written out in up to four codes, copied from further up or
 * taken from a small cache of the last colours; and a few steps to be undone afterwards that made
 * the list shorter: a colour told from its neighbours, red and blue told from green, a palette.
 * The names of these are the format's (RFC 9649).
 */
internal class WebpLossless(private val data: ByteArray, private var at: Int, private val end: Int) {
    // Bits taken from the file and not used yet, the next one lowest.
    private var bits = 0
    private var bitCount = 0

    /** How many of them were made up, because the data ended. */
    private var madeUp = 0

    /** One way of writing symbols down: which bits stand for which. */
    private class Codes(lengths: IntArray, size: Int) {
        // By the next `root` bits: the code's length times 65536 and its symbol, or -1 for a longer one.
        val table: IntArray
        val root: Int

        // For the longer ones: how many there are of each length, and the symbols in their order.
        private val counts = IntArray(MAX_LENGTH + 1)
        private val sorted: IntArray

        /** The symbol that is meant without a single bit, or -1. */
        val only: Int

        init {
            for (i in 0 until size) counts[lengths[i]]++
            counts[0] = 0
            val total = counts.sum()
            if (total == 0) damaged()
            val offsets = IntArray(MAX_LENGTH + 2)
            var longest = 0
            // How many codes of a length are still free: none may be left at the end, or be missing.
            var open = 1
            for (length in 1..MAX_LENGTH) {
                offsets[length + 1] = offsets[length] + counts[length]
                open = open * 2 - counts[length]
                if (open < 0 && total > 1) damaged()
                if (counts[length] > 0) longest = length
            }
            if (total > 1 && open != 0) damaged()
            sorted = IntArray(total)
            for (i in 0 until size) if (lengths[i] > 0) sorted[offsets[lengths[i]]++] = i
            only = if (total == 1) sorted[0] else -1
            root = if (total == 1) 0 else min(longest, ROOT)
            table = IntArray(1 shl root)
            if (total == 1) {
                table[0] = sorted[0]
            } else {
                if (longest > root) table.fill(-1)
                var code = 0
                var k = 0
                for (length in 1..root) {
                    for (i in 0 until counts[length]) {
                        val entry = (length shl 16) or sorted[k++]
                        // A code comes with its first bit first, which is the lowest here.
                        var slot = reversed(code++, length)
                        while (slot < table.size) { table[slot] = entry; slot += 1 shl length }
                    }
                    code = code shl 1
                }
            }
        }

        /** As an entry of [table], for a code that is longer than those: [bits] begin with it. */
        fun long(bits: Int): Int {
            var code = 0
            var first = 0
            var k = 0
            for (length in 1..MAX_LENGTH) {
                code = (code shl 1) or ((bits ushr (length - 1)) and 1)
                val count = counts[length]
                if (code - first < count) return (length shl 16) or sorted[k + code - first]
                k += count
                first = (first + count) shl 1
            }
            damaged()
        }

        private fun reversed(code: Int, length: Int): Int {
            var from = code
            var to = 0
            repeat(length) { to = (to shl 1) or (from and 1); from = from ushr 1 }
            return to
        }
    }

    private class Transform(val kind: Int, val width: Int, val shift: Int, val pixels: IntArray)

    /** The picture of a VP8L chunk, not premultiplied. */
    fun picture(): StillPixels {
        if (read(8) != 0x2F) damaged()
        val width = read(14) + 1
        val height = read(14) + 1
        read(1) // whether any pixel is not opaque; a hint, the pixels say it themselves
        if (read(3) != 0) damaged()
        checkWebpSize(width, height, data.size)
        return StillPixels(width, height, pixels(width, height))
    }

    /** The pixels of a stream that does not say its own size. */
    fun pixels(width: Int, height: Int): IntArray {
        val transforms = ArrayList<Transform>(4)
        var packed = width
        while (read(1) == 1) {
            val kind = read(2)
            if (transforms.any { it.kind == kind }) damaged()
            transforms.add(when (kind) {
                PREDICTED, CROSS_COLOR -> {
                    val shift = read(3) + 2
                    Transform(kind, packed, shift, image(tiles(packed, shift), tiles(height, shift), main = false))
                }
                PALETTE -> {
                    val colors = read(8) + 1
                    val shift = if (colors > 16) 0 else if (colors > 4) 1 else if (colors > 2) 2 else 3
                    // An index past the last colour is clear black.
                    val palette = image(colors, 1, main = false).copyOf(1 shl (8 shr shift))
                    for (i in 1 until colors) palette[i] = plus(palette[i], palette[i - 1])
                    Transform(kind, packed, shift, palette).also { packed = tiles(packed, shift) }
                }
                else -> Transform(kind, packed, 0, NONE)
            })
        }
        var pixels = image(packed, height, main = true)
        for (transform in transforms.asReversed()) {
            when (transform.kind) {
                PREDICTED -> undoPrediction(pixels, height, transform)
                CROSS_COLOR -> undoCrossColor(pixels, height, transform)
                PALETTE -> pixels = undoPalette(pixels, height, transform)
                else -> undoGreen(pixels)
            }
        }
        return pixels
    }

    // ---------------------------------------------------------------------------------------------
    // Bits and codes
    // ---------------------------------------------------------------------------------------------

    /** Sees to at least 25 bits, zeros past the end. */
    private fun fill() {
        while (bitCount <= 24) {
            if (at < end) bits = bits or ((data[at++].toInt() and 0xFF) shl bitCount) else madeUp += 8
            bitCount += 8
        }
    }

    private fun drop(n: Int) {
        bits = bits ushr n
        bitCount -= n
    }

    private fun read(n: Int): Int {
        fill()
        val value = bits and ((1 shl n) - 1)
        drop(n)
        return value
    }

    private val ended: Boolean get() = madeUp > bitCount

    private fun symbol(codes: Codes): Int {
        if (bitCount < MAX_LENGTH) fill()
        var entry = codes.table[bits and (codes.table.size - 1)]
        if (entry < 0) entry = codes.long(bits)
        drop(entry ushr 16)
        return entry and 0xFFFF
    }

    /** A length or a distance: small ones are a symbol of their own, larger ones have a few bits more. */
    private fun amount(symbol: Int): Int {
        if (symbol < 4) return symbol + 1
        val extra = (symbol - 2) shr 1
        return ((2 + (symbol and 1)) shl extra) + read(extra) + 1
    }

    private fun codes(size: Int, lengths: IntArray): Codes {
        lengths.fill(0, 0, size)
        if (read(1) == 1) {
            val two = read(1) == 1
            lengths[read(if (read(1) == 0) 1 else 8)] = 1
            if (two) lengths[read(8)] = 1
        } else {
            // The lengths of the codes are written in a code whose own lengths come first.
            val short = IntArray(LENGTH_ORDER.size)
            for (i in 0 until read(4) + 4) short[LENGTH_ORDER[i]] = read(3)
            val written = Codes(short, short.size)
            var left = if (read(1) == 1) 2 + read(2 + 2 * read(3)) else size
            if (left > size) damaged()
            var last = 8
            var i = 0
            while (i < size && left-- > 0) {
                if (ended) damaged()
                val length = symbol(written)
                if (length < 16) {
                    lengths[i++] = length
                    if (length != 0) last = length
                } else {
                    val times = when (length) { 16 -> 3 + read(2); 17 -> 3 + read(3); else -> 11 + read(7) }
                    if (i + times > size) damaged()
                    if (length == 16) lengths.fill(last, i, i + times)
                    i += times
                }
            }
        }
        if (ended) damaged()
        return Codes(lengths, size)
    }

    // ---------------------------------------------------------------------------------------------
    // Pixels
    // ---------------------------------------------------------------------------------------------

    /** [width] × [height] pixels as they are written: the picture itself ([main]) or one that tells how to undo a step. */
    private fun image(width: Int, height: Int, main: Boolean): IntArray {
        val cacheBits = if (read(1) == 1) read(4).also { if (it !in 1..11) damaged() } else 0
        val cache = IntArray(if (cacheBits > 0) 1 shl cacheBits else 0)

        // Parts of the picture may have codes of their own; a small picture says which where.
        var groupShift = 0
        var groupOf = NONE
        var groupCount = 1
        if (main && read(1) == 1) {
            groupShift = read(3) + 2
            groupOf = image(tiles(width, groupShift), tiles(height, groupShift), main = false)
            for (i in groupOf.indices) {
                groupOf[i] = (groupOf[i] ushr 8) and 0xFFFF
                groupCount = max(groupCount, groupOf[i] + 1)
            }
        }
        val used = BooleanArray(groupCount)
        if (groupOf === NONE) used[0] = true else for (group in groupOf) used[group] = true
        val greens = LITERALS + LENGTHS + cache.size
        val lengths = IntArray(greens)
        val groups = arrayOfNulls<Codes>(groupCount * 5)
        for (group in 0 until groupCount) {
            for (k in 0 until 5) {
                val made = codes(if (k == 0) greens else if (k == 4) DISTANCES else LITERALS, lengths)
                if (used[group]) groups[group * 5 + k] = made
            }
        }

        val out = IntArray(width * height)
        val tilesAcross = tiles(width, groupShift)
        val mask = if (groupOf === NONE) -1 else (1 shl groupShift) - 1
        var green = groups[0]
        var red = groups[1]
        var blue = groups[2]
        var alpha = groups[3]
        var distances = groups[4]
        var cached = 0
        var x = 0
        var y = 0
        var to = 0
        var look = true
        while (to < out.size) {
            if (look || x and mask == 0) {
                val group = if (groupOf === NONE) 0 else 5 * groupOf[(y shr groupShift) * tilesAcross + (x shr groupShift)]
                green = groups[group]; red = groups[group + 1]; blue = groups[group + 2]
                alpha = groups[group + 3]; distances = groups[group + 4]
                look = false
            }
            val code = symbol(green!!)
            if (code >= LITERALS && code < LITERALS + LENGTHS) {
                val count = amount(code - LITERALS)
                val back = distance(amount(symbol(distances!!)), width)
                if (back > to || count > out.size - to || ended) damaged()
                // The two may overlap, which repeats a pattern.
                for (i in to until to + count) out[i] = out[i - back]
                to += count
                x += count
                while (x >= width) { x -= width; y++ }
                look = true
            } else {
                if (code < LITERALS) {
                    val r = symbol(red!!)
                    val b = symbol(blue!!)
                    out[to] = (symbol(alpha!!) shl 24) or (r shl 16) or (code shl 8) or b
                } else {
                    while (cached < to) { val pixel = out[cached++]; cache[(pixel * CACHE_HASH) ushr (32 - cacheBits)] = pixel }
                    out[to] = cache[code - LITERALS - LENGTHS]
                }
                to++
                if (++x == width) {
                    if (ended) damaged()
                    x = 0
                    y++
                }
            }
        }
        if (ended) damaged()
        return out
    }

    /** How far back in the list the pixel is that [code] means: the nearest 120 around it have a code each. */
    private fun distance(code: Int, width: Int): Int {
        if (code > NEAR.length / 2) return code - NEAR.length / 2
        val place = NEAR.substring(2 * code - 2, 2 * code).toInt(16)
        return max(1, (place shr 4) * width + 8 - (place and 15))
    }

    // ---------------------------------------------------------------------------------------------
    // Undoing the steps
    // ---------------------------------------------------------------------------------------------

    private fun undoGreen(pixels: IntArray) {
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val green = (pixel ushr 8) and 0xFF
            pixels[i] = (pixel and GREENS) or (((pixel and REDS) + (green * 0x10001)) and REDS)
        }
    }

    private fun undoCrossColor(pixels: IntArray, height: Int, step: Transform) {
        val across = tiles(step.width, step.shift)
        var i = 0
        for (y in 0 until height) {
            val row = (y shr step.shift) * across
            for (x in 0 until step.width) {
                val shares = step.pixels[row + (x shr step.shift)]
                val pixel = pixels[i]
                val green = (pixel shr 8).toByte().toInt()
                val red = ((pixel ushr 16) + ((shares.toByte() * green) shr 5)) and 0xFF
                val blue = pixel + (((shares shr 8).toByte() * green) shr 5) + (((shares shr 16).toByte() * red.toByte()) shr 5)
                pixels[i++] = (pixel and GREENS) or (red shl 16) or (blue and 0xFF)
            }
        }
    }

    private fun undoPalette(pixels: IntArray, height: Int, step: Transform): IntArray {
        val palette = step.pixels
        val wide = 8 shr step.shift
        val each = (1 shl step.shift) - 1
        val across = tiles(step.width, step.shift)
        val out = IntArray(step.width * height)
        var i = 0
        for (y in 0 until height) {
            for (x in 0 until step.width) {
                val several = (pixels[y * across + (x shr step.shift)] ushr 8) and 0xFF
                out[i++] = palette[(several ushr ((x and each) * wide)) and (palette.size - 1)]
            }
        }
        return out
    }

    private fun undoPrediction(pixels: IntArray, height: Int, step: Transform) {
        val width = step.width
        // The first pixel is told from black, the first row from the left, the first column from above.
        pixels[0] = plus(pixels[0], BLACK)
        for (x in 1 until width) pixels[x] = plus(pixels[x], pixels[x - 1])
        val across = tiles(width, step.shift)
        for (y in 1 until height) {
            val row = y * width
            pixels[row] = plus(pixels[row], pixels[row - width])
            var x = 1
            while (x < width) {
                val way = (step.pixels[(y shr step.shift) * across + (x shr step.shift)] ushr 8) and 15
                val until = min(width, ((x shr step.shift) + 1) shl step.shift)
                predicted(pixels, row + x, row + until, width, way)
                x = until
            }
        }
    }

    /** Undoes it from [from] until [until], where each pixel is told from its neighbours in the same [way]. */
    private fun predicted(p: IntArray, from: Int, until: Int, width: Int, way: Int) {
        for (i in from until until) {
            val up = i - width
            p[i] = plus(p[i], when (way) {
                1 -> p[i - 1]
                2 -> p[up]
                3 -> p[up + 1]
                4 -> p[up - 1]
                5 -> between(between(p[i - 1], p[up + 1]), p[up])
                6 -> between(p[i - 1], p[up - 1])
                7 -> between(p[i - 1], p[up])
                8 -> between(p[up - 1], p[up])
                9 -> between(p[up], p[up + 1])
                10 -> between(between(p[i - 1], p[up - 1]), between(p[up], p[up + 1]))
                11 -> nearer(p[up], p[i - 1], p[up - 1])
                12 -> slope(p[i - 1], p[up], p[up - 1])
                13 -> halfSlope(between(p[i - 1], p[up]), p[up - 1])
                else -> BLACK
            })
        }
    }

    /** Whichever of [a] and [b] lies nearer to where [a] + [b] - [c] would be, all four channels together. */
    private fun nearer(a: Int, b: Int, c: Int): Int {
        var difference = 0
        for (shift in 0..24 step 8) {
            val k = (c ushr shift) and 0xFF
            difference += abs(((b ushr shift) and 0xFF) - k) - abs(((a ushr shift) and 0xFF) - k)
        }
        return if (difference <= 0) a else b
    }

    private fun slope(a: Int, b: Int, c: Int): Int {
        var out = 0
        for (shift in 0..24 step 8) {
            out = out or (((((a ushr shift) and 0xFF) + ((b ushr shift) and 0xFF) - ((c ushr shift) and 0xFF)).coerceIn(0, 255)) shl shift)
        }
        return out
    }

    private fun halfSlope(a: Int, b: Int): Int {
        var out = 0
        for (shift in 0..24 step 8) {
            val v = (a ushr shift) and 0xFF
            out = out or ((v + (v - ((b ushr shift) and 0xFF)) / 2).coerceIn(0, 255) shl shift)
        }
        return out
    }

    private companion object {
        const val MAX_LENGTH = 15

        /** By how many bits a code is looked up at once. */
        const val ROOT = 8

        const val LITERALS = 256
        const val LENGTHS = 24
        const val DISTANCES = 40

        // The steps' numbers in the file; 2 is "red and blue told from green".
        const val PREDICTED = 0
        const val CROSS_COLOR = 1
        const val PALETTE = 3

        const val CACHE_HASH = 0x1E35A7BD
        const val BLACK = 0xFF000000.toInt()
        const val REDS = 0x00FF00FF
        const val GREENS = REDS.inv()

        val NONE = IntArray(0)

        val LENGTH_ORDER = intArrayOf(17, 18, 0, 1, 2, 3, 4, 5, 16, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)

        /** The nearest pixels before one, nearest first: how many rows up, and 8 minus how many to the left. */
        const val NEAR =
            "1807171928062729161a262a38053739151b363a252b48044749141c353b464a242c58454b343c03" +
            "5759131d565a232d444c555b333d68026769121e666a222e545c434d656b323e78017779535d111f" +
            "646c424e767a212f757b313f636d525e00747c414f1020626e30737d515f40727e616f50717f6070"

        fun tiles(size: Int, shift: Int): Int = (size + (1 shl shift) - 1) shr shift

        /** Each channel of the two added on its own, past 255 from 0 again. */
        fun plus(a: Int, b: Int): Int =
            (((a and GREENS) ushr 8) + ((b and GREENS) ushr 8) and REDS shl 8) or ((a and REDS) + (b and REDS) and REDS)

        /** Each channel's average, rounded down. */
        fun between(a: Int, b: Int): Int = (((a xor b) and 0xFEFEFEFE.toInt()) ushr 1) + (a and b)

        fun damaged(): Nothing = throw IllegalArgumentException("The WebP image is damaged")
    }
}
