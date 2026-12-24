package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Reads the pictures of lossy WebP files (their VP8 chunk), which are single frames of the VP8
 * video format (RFC 6386). Where Skia or Android decode images they read WebP themselves; see
 * [webpImage].
 *
 * A picture is made of blocks of 16 × 16 pixels, their colours at half that size. Each block is
 * guessed from the pixels left of and above it, corrected by what a cosine transform of the
 * difference left in the file, and at the end the edges between the blocks are smoothed.
 */
internal class WebpLossy(private val data: ByteArray, private val from: Int, private val end: Int) {
    /** Reads yes and no, each with how likely a no was: an arithmetic decoder. */
    private class Bits(private val data: ByteArray, private var at: Int, private val end: Int) {
        private var value = 0
        private var range = 254

        /** How many bits of [value] are waiting below the eight that are looked at; below zero there are too few. */
        private var waiting = -8

        /** Whether more was asked for than there is. */
        var ended = false
            private set

        private fun load() {
            if (end - at >= 2) {
                value = (value shl 16) or ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
                at += 2
                waiting += 16
            } else {
                value = value shl 8
                if (at < end) value = value or (data[at++].toInt() and 0xFF) else ended = true
                waiting += 8
            }
        }

        fun bit(chance: Int): Boolean {
            if (waiting < 0) load()
            val split = (range * chance) shr 8
            val yes = value ushr waiting > split
            var left = if (yes) {
                value -= (split + 1) shl waiting
                range - split
            } else {
                split + 1
            }
            if (left < 128) {
                val shift = left.countLeadingZeroBits() - 24
                left = left shl shift
                waiting -= shift
            }
            range = left - 1
            return yes
        }

        fun one(chance: Int): Int = if (bit(chance)) 1 else 0

        fun flag(): Boolean = bit(128)

        fun number(bits: Int): Int {
            var n = 0
            repeat(bits) { n = n * 2 + one(128) }
            return n
        }

        /** A number and its sign, or 0 where the file says there is none. */
        fun change(bits: Int): Int = if (!flag()) 0 else signed(bits)

        fun signed(bits: Int): Int {
            val n = number(bits)
            return if (flag()) -n else n
        }
    }

    private val head: Bits
    val width: Int
    val height: Int

    // Blocks of 16 × 16 across and down.
    private val across: Int
    private val down: Int

    // The picture with a row above it and a column left of it, which the first blocks are guessed from.
    private val strideY: Int
    private val strideC: Int
    private val planeY: ByteArray
    private val planeU: ByteArray
    private val planeV: ByteArray

    // Four kinds of block ("segments") may each have their own coarseness and smoothing.
    private var segments = false
    private var segmentPerBlock = false
    private var segmentsAbsolute = true
    private val segmentCoarseness = IntArray(4)
    private val segmentSmoothing = IntArray(4)
    private val segmentChances = intArrayOf(255, 255, 255)

    private var simpleSmoothing = false
    private var smoothing = 0
    private var sharpness = 0
    private var smoothingAll = 0
    private var smoothingFine = 0

    /** Per segment: what a number stands for, first and others, of brightness, of its averages, and of colour. */
    private val steps = IntArray(4 * 6)

    private val chances = ByteArray(COEFFICIENT_CHANCES.length / 2)
    private val skipChance: Int
    private val parts: Array<Bits>

    /** The 24 small blocks of a large one, 16 numbers each: 16 of brightness, 4 and 4 of colour. */
    private val numbers = IntArray(24 * 16)

    /** Whether a small block holds nothing (0), its average alone (1) or more (2). */
    private val filled = IntArray(24)
    private val averages = IntArray(16)
    private val work = IntArray(16)

    /** The 13 pixels around a small block: up its left side (0 to 3), the corner (4), along its top and on (5 to 12). */
    private val edge = IntArray(13)

    init {
        if (end - from < 10) damaged()
        val start = byte(from) or (byte(from + 1) shl 8) or (byte(from + 2) shl 16)
        // It must be a whole picture, one that is to be shown, of a known kind.
        if (start and 1 != 0 || (start shr 1) and 7 > 3 || start and 16 == 0) damaged()
        if (byte(from + 3) != 0x9D || byte(from + 4) != 0x01 || byte(from + 5) != 0x2A) damaged()
        width = (byte(from + 6) or (byte(from + 7) shl 8)) and 0x3FFF
        height = (byte(from + 8) or (byte(from + 9) shl 8)) and 0x3FFF
        if (width == 0 || height == 0) damaged()
        checkWebpSize(width, height, data.size)
        val body = from + 10
        val headEnd = body + (start ushr 5)
        if (headEnd > end) damaged()

        head = Bits(data, body, headEnd)
        head.flag() // the colour space, of which there is one
        head.flag() // whether colours may leave their range; they are always kept in it
        readSegments()
        readSmoothing()
        parts = readParts(headEnd)
        readSteps()
        head.flag() // whether the chances hold for later pictures
        for (i in chances.indices) {
            chances[i] = (if (head.bit(hex(CHANCES_CHANGE, i))) head.number(8) else hex(COEFFICIENT_CHANCES, i)).toByte()
        }
        skipChance = if (head.flag()) head.number(8) else -1
        if (head.ended) damaged()

        across = (width + 15) shr 4
        down = (height + 15) shr 4
        strideY = 16 * across + 1
        strideC = 8 * across + 1
        planeY = plane(strideY, 16 * down + 1)
        planeU = plane(strideC, 8 * down + 1)
        planeV = plane(strideC, 8 * down + 1)
    }

    private fun byte(at: Int): Int = data[at].toInt() and 0xFF

    private fun plane(stride: Int, rows: Int): ByteArray {
        val plane = ByteArray(stride * rows)
        plane.fill(127, 0, stride)
        for (y in 1 until rows) plane[y * stride] = 129.toByte()
        return plane
    }

    private fun readSegments() {
        segments = head.flag()
        if (!segments) return
        segmentPerBlock = head.flag()
        if (head.flag()) {
            segmentsAbsolute = head.flag()
            for (i in 0 until 4) segmentCoarseness[i] = head.change(7)
            for (i in 0 until 4) segmentSmoothing[i] = head.change(6)
        }
        if (segmentPerBlock) for (i in 0 until 3) if (head.flag()) segmentChances[i] = head.number(8)
    }

    private fun readSmoothing() {
        simpleSmoothing = head.flag()
        smoothing = head.number(6)
        sharpness = head.number(3)
        if (head.flag() && head.flag()) {
            // How much more or less for each source a block can come from and each way it is
            // guessed; a picture on its own knows one source, and one way that counts.
            for (i in 0 until 8) {
                if (!head.flag()) continue
                val change = head.signed(6)
                if (i == 0) smoothingAll = change else if (i == 4) smoothingFine = change
            }
        }
    }

    /** The blocks' numbers are in one to eight parts, a row of blocks in each by turns. */
    private fun readParts(sizes: Int): Array<Bits> {
        val count = 1 shl head.number(2)
        var at = sizes + 3 * (count - 1)
        if (at >= end) damaged()
        return Array(count) { i ->
            val size = if (i == count - 1) {
                end - at
            } else {
                byte(sizes + 3 * i) or (byte(sizes + 3 * i + 1) shl 8) or (byte(sizes + 3 * i + 2) shl 16)
            }
            val start = at
            at = min(end, at + size)
            Bits(data, start, at)
        }
    }

    private fun readSteps() {
        val base = head.number(7)
        val firstY = head.change(4)
        val firstAverage = head.change(4)
        val restAverage = head.change(4)
        val firstC = head.change(4)
        val restC = head.change(4)
        for (i in 0 until 4) {
            val q = if (!segments) base else segmentCoarseness[i] + if (segmentsAbsolute) 0 else base
            val at = i * 6
            steps[at] = FIRST_STEPS[(q + firstY).coerceIn(0, 127)]
            steps[at + 1] = REST_STEPS[q.coerceIn(0, 127)]
            steps[at + 2] = FIRST_STEPS[(q + firstAverage).coerceIn(0, 127)] * 2
            steps[at + 3] = max(8, REST_STEPS[(q + restAverage).coerceIn(0, 127)] * 155 / 100)
            steps[at + 4] = FIRST_STEPS[(q + firstC).coerceIn(0, 117)]
            steps[at + 5] = REST_STEPS[(q + restC).coerceIn(0, 127)]
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Blocks
    // ---------------------------------------------------------------------------------------------

    // What the blocks above and to the left had, which the chances depend on: the way each small
    // block was guessed, and whether it held any numbers (4 of brightness, 2 and 2 of colour, and
    // the averages).
    private val waysAbove = IntArray(4 * across)
    private val waysLeft = IntArray(4)
    private val heldAbove = IntArray(9 * across)
    private val heldLeft = IntArray(9)

    /** How the 16 small blocks of the current one are guessed, one by one. */
    private val ways = IntArray(16)

    /** The picture, opaque. */
    fun picture(): StillPixels {
        // Per block: its segment, and whether it is guessed in small blocks and holds any numbers.
        val kinds = ByteArray(across * down)
        for (by in 0 until down) {
            val part = parts[by and (parts.size - 1)]
            waysLeft.fill(0)
            heldLeft.fill(0)
            for (bx in 0 until across) kinds[by * across + bx] = block(bx, by, part).toByte()
            if (head.ended) damaged()
        }
        if (smoothing > 0) smooth(kinds)
        return StillPixels(width, height, colours())
    }

    private fun block(bx: Int, by: Int, part: Bits): Int {
        var segment = 0
        if (segmentPerBlock) {
            segment = if (head.bit(segmentChances[0])) 2 + head.one(segmentChances[2]) else head.one(segmentChances[1])
        }
        val skipped = skipChance >= 0 && head.bit(skipChance)
        val fine = !head.bit(145)
        var way = 0
        if (fine) {
            for (y in 0 until 4) {
                var left = waysLeft[y]
                for (x in 0 until 4) {
                    left = fineWay(90 * waysAbove[4 * bx + x] + 9 * left)
                    waysAbove[4 * bx + x] = left
                    ways[4 * y + x] = left
                }
                waysLeft[y] = left
            }
        } else {
            way = if (head.bit(156)) (if (head.bit(128)) SLOPE else LEFT) else (if (head.bit(163)) ABOVE else AVERAGE)
            waysAbove.fill(way, 4 * bx, 4 * bx + 4)
            waysLeft.fill(way)
        }
        val wayC = if (!head.bit(142)) AVERAGE else if (!head.bit(114)) ABOVE else if (head.bit(183)) SLOPE else LEFT

        val holds = if (skipped) {
            val averagesAbove = heldAbove[9 * bx + 8]
            val averagesLeft = heldLeft[8]
            heldAbove.fill(0, 9 * bx, 9 * bx + 9)
            heldLeft.fill(0)
            // A block in small ones has no averages and says nothing about them.
            if (fine) { heldAbove[9 * bx + 8] = averagesAbove; heldLeft[8] = averagesLeft }
            false
        } else {
            readNumbers(part, 9 * bx, fine, 6 * segment)
        }
        if (part.ended) damaged()

        val at = (16 * by + 1) * strideY + 16 * bx + 1
        if (fine) {
            // Right of the top edge stands the next block above. The small blocks at the right
            // take their pixels from there too, whichever row they are in: the block to the
            // right is not there yet.
            val beyond = at - strideY + 16
            for (n in 0 until 16) {
                val x = n and 3
                val small = at + 4 * (n shr 2) * strideY + 4 * x
                for (i in 0 until 4) edge[i] = planeY[small + (3 - i) * strideY - 1].toInt() and 0xFF
                for (i in 0 until 9) {
                    edge[4 + i] = when {
                        x < 3 || i < 5 -> planeY[small - strideY - 1 + i]
                        by == 0 -> 127.toByte()
                        bx == across - 1 -> planeY[beyond - 1]
                        else -> planeY[beyond + i - 5]
                    }.toInt() and 0xFF
                }
                guessFine(small, ways[n])
                if (holds) add(n, planeY, small, strideY)
            }
        } else {
            guess(planeY, at, strideY, 16, way, bx > 0, by > 0)
            if (holds) for (n in 0 until 16) add(n, planeY, at + 4 * (n shr 2) * strideY + 4 * (n and 3), strideY)
        }
        val atC = (8 * by + 1) * strideC + 8 * bx + 1
        guess(planeU, atC, strideC, 8, wayC, bx > 0, by > 0)
        guess(planeV, atC, strideC, 8, wayC, bx > 0, by > 0)
        if (holds) {
            for (n in 0 until 4) {
                val small = atC + 4 * (n shr 1) * strideC + 4 * (n and 1)
                add(16 + n, planeU, small, strideC)
                add(20 + n, planeV, small, strideC)
            }
        }
        return segment or (if (fine) FINE else 0) or (if (holds) HOLDS else 0)
    }

    private fun fineWay(chances: Int): Int {
        fun bit(i: Int) = head.bit(hex(WAY_CHANCES, chances + i))
        return when {
            !bit(0) -> AVERAGE
            !bit(1) -> SLOPE
            !bit(2) -> ABOVE
            !bit(3) -> if (!bit(4)) LEFT else if (!bit(5)) RIGHT_DOWN else VERTICAL_RIGHT
            !bit(6) -> LEFT_DOWN
            !bit(7) -> VERTICAL_LEFT
            !bit(8) -> HORIZONTAL_DOWN
            else -> HORIZONTAL_UP
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Numbers
    // ---------------------------------------------------------------------------------------------

    /** Reads what the guess is off by, and says whether there was anything. */
    private fun readNumbers(part: Bits, above: Int, fine: Boolean, steps: Int): Boolean {
        numbers.fill(0)
        var first = 0
        var kind = 3
        if (!fine) {
            // The averages of the 16 small blocks are transformed once more, on their own.
            averages.fill(0)
            val n = readSmall(part, 1, heldAbove[above + 8] + heldLeft[8], steps + 2, 0, averages, 0)
            val held = if (n > 0) 1 else 0
            heldAbove[above + 8] = held
            heldLeft[8] = held
            spreadAverages()
            first = 1
            kind = 0
        }
        var any = false
        for (n in 0 until 24) {
            // Of the nine places for what a side held: 0 to 3 brightness, 4 and 5, 6 and 7 the colours.
            val x: Int
            val y: Int
            if (n < 16) {
                x = n and 3
                y = n shr 2
            } else {
                val colour = 4 + 2 * ((n - 16) shr 2)
                x = colour + (n and 1)
                y = colour + ((n shr 1) and 1)
                first = 0
                kind = 2
            }
            val read = readSmall(part, kind, heldAbove[above + x] + heldLeft[y], if (n < 16) steps else steps + 4, first, numbers, 16 * n)
            val held = if (read > first) 1 else 0
            heldAbove[above + x] = held
            heldLeft[y] = held
            filled[n] = if (read > 1) 2 else if (numbers[16 * n] != 0) 1 else 0
            if (filled[n] != 0) any = true
        }
        return any
    }

    /** Reads up to 16 numbers from the [n]th on, and returns the place after the last that is not zero. */
    private fun readSmall(part: Bits, kind: Int, around: Int, steps: Int, first: Int, into: IntArray, at: Int): Int {
        var n = first
        val chances = chances
        val ofKind = 264 * kind
        var p = ofKind + 33 * BANDS[n] + 11 * around
        while (n < 16) {
            if (!part.bit(chances[p].toInt() and 0xFF)) return n
            while (!part.bit(chances[p + 1].toInt() and 0xFF)) {
                if (++n == 16) return 16
                p = ofKind + 33 * BANDS[n]
            }
            val next = ofKind + 33 * BANDS[n + 1]
            var value = 1
            if (!part.bit(chances[p + 2].toInt() and 0xFF)) {
                p = next + 11
            } else {
                value = large(part, p)
                p = next + 22
            }
            if (part.flag()) value = -value
            into[at + ZIGZAG[n]] = (value * this.steps[if (n > 0) steps + 1 else steps]).toShort().toInt()
            n++
        }
        return 16
    }

    private fun large(part: Bits, p: Int): Int {
        fun chance(i: Int) = chances[p + i].toInt() and 0xFF
        if (!part.bit(chance(3))) return if (!part.bit(chance(4))) 2 else 3 + part.one(chance(5))
        if (!part.bit(chance(6))) {
            return if (!part.bit(chance(7))) 5 + part.one(159) else 7 + 2 * part.one(165) + part.one(145)
        }
        val high = part.one(chance(8))
        val size = 2 * high + part.one(chance(9 + high))
        var extra = 0
        for (likely in LARGE_CHANCES[size]) extra = 2 * extra + part.one(likely)
        return 3 + (8 shl size) + extra
    }

    private fun spreadAverages() {
        val a = averages
        val t = work
        for (i in 0 until 4) {
            val a0 = a[i] + a[12 + i]
            val a1 = a[4 + i] + a[8 + i]
            val a2 = a[4 + i] - a[8 + i]
            val a3 = a[i] - a[12 + i]
            t[i] = a0 + a1
            t[8 + i] = a0 - a1
            t[4 + i] = a3 + a2
            t[12 + i] = a3 - a2
        }
        for (i in 0 until 4) {
            val first = t[4 * i] + 3
            val a0 = first + t[4 * i + 3]
            val a1 = t[4 * i + 1] + t[4 * i + 2]
            val a2 = t[4 * i + 1] - t[4 * i + 2]
            val a3 = first - t[4 * i + 3]
            numbers[64 * i] = ((a0 + a1) shr 3).toShort().toInt()
            numbers[64 * i + 16] = ((a3 + a2) shr 3).toShort().toInt()
            numbers[64 * i + 32] = ((a0 - a1) shr 3).toShort().toInt()
            numbers[64 * i + 48] = ((a3 - a2) shr 3).toShort().toInt()
        }
    }

    /** Adds the [n]th small block's numbers, transformed back, to the guess at [at]. */
    private fun add(n: Int, plane: ByteArray, at: Int, stride: Int) {
        if (filled[n] == 0) return
        val c = numbers
        val o = 16 * n
        if (filled[n] == 1) {
            val more = (c[o] + 4) shr 3
            for (y in 0 until 4) for (x in 0 until 4) more(plane, at + y * stride + x, more)
            return
        }
        val t = work
        for (i in 0 until 4) {
            val a = c[o + i] + c[o + 8 + i]
            val b = c[o + i] - c[o + 8 + i]
            val e = sine(c[o + 4 + i]) - cosine(c[o + 12 + i])
            val d = cosine(c[o + 4 + i]) + sine(c[o + 12 + i])
            t[4 * i] = a + d
            t[4 * i + 1] = b + e
            t[4 * i + 2] = b - e
            t[4 * i + 3] = a - d
        }
        for (y in 0 until 4) {
            val first = t[y] + 4
            val a = first + t[8 + y]
            val b = first - t[8 + y]
            val e = sine(t[4 + y]) - cosine(t[12 + y])
            val d = cosine(t[4 + y]) + sine(t[12 + y])
            val row = at + y * stride
            more(plane, row, (a + d) shr 3)
            more(plane, row + 1, (b + e) shr 3)
            more(plane, row + 2, (b - e) shr 3)
            more(plane, row + 3, (a - d) shr 3)
        }
    }

    private fun more(plane: ByteArray, at: Int, by: Int) {
        plane[at] = clip((plane[at].toInt() and 0xFF) + by).toByte()
    }

    // ---------------------------------------------------------------------------------------------
    // Guesses
    // ---------------------------------------------------------------------------------------------

    /** Guesses a whole block of [size] pixels a side. */
    private fun guess(plane: ByteArray, at: Int, stride: Int, size: Int, way: Int, hasLeft: Boolean, hasAbove: Boolean) {
        val above = at - stride
        when (way) {
            ABOVE -> for (y in 0 until size) plane.copyInto(plane, at + y * stride, above, above + size)
            LEFT -> for (y in 0 until size) {
                val row = at + y * stride
                plane.fill(plane[row - 1], row, row + size)
            }
            SLOPE -> {
                val corner = plane[above - 1].toInt() and 0xFF
                for (y in 0 until size) {
                    val row = at + y * stride
                    val more = (plane[row - 1].toInt() and 0xFF) - corner
                    for (x in 0 until size) plane[row + x] = clip((plane[above + x].toInt() and 0xFF) + more).toByte()
                }
            }
            else -> {
                var sum = 0
                if (hasAbove) for (x in 0 until size) sum += plane[above + x].toInt() and 0xFF
                if (hasLeft) for (y in 0 until size) sum += plane[at + y * stride - 1].toInt() and 0xFF
                val of = size * ((if (hasAbove) 1 else 0) + (if (hasLeft) 1 else 0))
                val average = if (of == 0) 128 else (sum + of / 2) / of
                for (y in 0 until size) plane.fill(average.toByte(), at + y * stride, at + y * stride + size)
            }
        }
    }

    /** Guesses a small block, 4 × 4, from its [edge]. */
    private fun guessFine(at: Int, way: Int) {
        val e = edge
        fun put(x: Int, y: Int, value: Int) { planeY[at + y * strideY + x] = value.toByte() }
        fun two(i: Int) = (e[i] + e[i + 1] + 1) shr 1
        fun three(i: Int) = (e[i - 1] + 2 * e[i] + e[i + 1] + 2) shr 2
        when (way) {
            AVERAGE -> {
                val average = (e[0] + e[1] + e[2] + e[3] + e[5] + e[6] + e[7] + e[8] + 4) shr 3
                for (y in 0 until 4) for (x in 0 until 4) put(x, y, average)
            }
            SLOPE -> for (y in 0 until 4) for (x in 0 until 4) put(x, y, clip(e[5 + x] + e[3 - y] - e[4]))
            ABOVE -> for (x in 0 until 4) { val v = three(5 + x); for (y in 0 until 4) put(x, y, v) }
            LEFT -> for (y in 0 until 4) {
                val v = if (y == 3) (e[1] + 3 * e[0] + 2) shr 2 else three(3 - y)
                for (x in 0 until 4) put(x, y, v)
            }
            RIGHT_DOWN -> for (y in 0 until 4) for (x in 0 until 4) put(x, y, three(4 + x - y))
            LEFT_DOWN -> for (y in 0 until 4) for (x in 0 until 4) {
                put(x, y, if (x + y == 6) (e[11] + 3 * e[12] + 2) shr 2 else three(6 + x + y))
            }
            VERTICAL_RIGHT -> for (y in 0 until 4) for (x in 0 until 4) {
                val i = 2 * x - y
                put(x, y, if (i < -1) three(5 - y) else if (i and 1 != 0) three(4 + (i + 1) / 2) else two(4 + i / 2))
            }
            VERTICAL_LEFT -> for (y in 0 until 4) for (x in 0 until 4) {
                // The last column's lower half does not follow the pattern of the others.
                put(x, y, if (x == 3 && y >= 2) three(8 + y) else if (y and 1 == 0) two(5 + x + y / 2) else three(6 + x + y / 2))
            }
            HORIZONTAL_DOWN -> for (y in 0 until 4) for (x in 0 until 4) {
                val i = 2 * y - x
                put(x, y, if (i < -1) three(3 + x) else if (i and 1 != 0) three(4 - (i + 1) / 2) else two(3 - i / 2))
            }
            else -> for (y in 0 until 4) for (x in 0 until 4) {
                val i = x + 2 * y
                put(x, y, if (i > 5) e[0] else if (i == 5) (e[1] + 3 * e[0] + 2) shr 2 else if (i and 1 == 0) two(2 - i / 2) else three(2 - i / 2))
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Smoothing the edges
    // ---------------------------------------------------------------------------------------------

    private fun smooth(kinds: ByteArray) {
        // Per segment and whether a block is in small ones: how different two pixels may be at an
        // edge and beside it to be smoothed, and from where on it is done with care.
        val limits = IntArray(8)
        val inner = IntArray(8)
        val careful = IntArray(8)
        for (i in 0 until 8) {
            val segment = i and 3
            var level = if (!segments) smoothing else segmentSmoothing[segment] + if (segmentsAbsolute) 0 else smoothing
            level += smoothingAll + if (i >= 4) smoothingFine else 0
            level = level.coerceIn(0, 63)
            if (level == 0) continue
            var within = level
            if (sharpness > 0) within = min(within shr (if (sharpness > 4) 2 else 1), 9 - sharpness)
            within = max(1, within)
            inner[i] = within
            limits[i] = 2 * level + within
            careful[i] = if (level >= 40) 2 else if (level >= 15) 1 else 0
        }
        for (by in 0 until down) {
            for (bx in 0 until across) {
                val kind = kinds[by * across + bx].toInt()
                val i = (kind and 3) + if (kind and FINE != 0) 4 else 0
                val limit = limits[i]
                if (limit == 0) continue
                val within = kind and (FINE or HOLDS) != 0
                val at = (16 * by + 1) * strideY + 16 * bx + 1
                if (simpleSmoothing) {
                    if (bx > 0) simple(at, 1, strideY, limit + 4)
                    if (within) for (k in 4..12 step 4) simple(at + k, 1, strideY, limit)
                    if (by > 0) simple(at, strideY, 1, limit + 4)
                    if (within) for (k in 4..12 step 4) simple(at + k * strideY, strideY, 1, limit)
                    continue
                }
                val atC = (8 * by + 1) * strideC + 8 * bx + 1
                val near = inner[i]
                val care = careful[i]
                if (bx > 0) {
                    smoothEdge(planeY, at, 1, strideY, 16, limit + 4, near, care, wide = true)
                    smoothEdge(planeU, atC, 1, strideC, 8, limit + 4, near, care, wide = true)
                    smoothEdge(planeV, atC, 1, strideC, 8, limit + 4, near, care, wide = true)
                }
                if (within) {
                    for (k in 4..12 step 4) smoothEdge(planeY, at + k, 1, strideY, 16, limit, near, care, wide = false)
                    smoothEdge(planeU, atC + 4, 1, strideC, 8, limit, near, care, wide = false)
                    smoothEdge(planeV, atC + 4, 1, strideC, 8, limit, near, care, wide = false)
                }
                if (by > 0) {
                    smoothEdge(planeY, at, strideY, 1, 16, limit + 4, near, care, wide = true)
                    smoothEdge(planeU, atC, strideC, 1, 8, limit + 4, near, care, wide = true)
                    smoothEdge(planeV, atC, strideC, 1, 8, limit + 4, near, care, wide = true)
                }
                if (within) {
                    for (k in 4..12 step 4) smoothEdge(planeY, at + k * strideY, strideY, 1, 16, limit, near, care, wide = false)
                    smoothEdge(planeU, atC + 4 * strideC, strideC, 1, 8, limit, near, care, wide = false)
                    smoothEdge(planeV, atC + 4 * strideC, strideC, 1, 8, limit, near, care, wide = false)
                }
            }
        }
    }

    /** Smooths brightness alone across an edge of 16 pixels; [step] leads over it, [along] follows it. */
    private fun simple(at: Int, step: Int, along: Int, limit: Int) {
        val p = planeY
        for (i in 0 until 16) {
            val q = at + i * along
            val p1 = p[q - 2 * step].toInt() and 0xFF
            val p0 = p[q - step].toInt() and 0xFF
            val q0 = p[q].toInt() and 0xFF
            val q1 = p[q + step].toInt() and 0xFF
            if (4 * abs(p0 - q0) + abs(p1 - q1) <= 2 * limit + 1) smoothTwo(p, q, step, p1, p0, q0, q1)
        }
    }

    private fun smoothTwo(p: ByteArray, q: Int, step: Int, p1: Int, p0: Int, q0: Int, q1: Int) {
        val a = 3 * (q0 - p0) + (p1 - q1).coerceIn(-128, 127)
        p[q - step] = clip(p0 + ((a + 3) shr 3).coerceIn(-16, 15)).toByte()
        p[q] = clip(q0 - ((a + 4) shr 3).coerceIn(-16, 15)).toByte()
    }

    private fun smoothEdge(
        p: ByteArray, at: Int, step: Int, along: Int, size: Int, limit: Int, within: Int, careful: Int, wide: Boolean,
    ) {
        for (i in 0 until size) {
            val q = at + i * along
            val p1 = p[q - 2 * step].toInt() and 0xFF
            val p0 = p[q - step].toInt() and 0xFF
            val q0 = p[q].toInt() and 0xFF
            val q1 = p[q + step].toInt() and 0xFF
            if (4 * abs(p0 - q0) + abs(p1 - q1) > 2 * limit + 1) continue
            if (abs(p1 - p0) > within || abs(q1 - q0) > within) continue
            val p2 = p[q - 3 * step].toInt() and 0xFF
            val q2 = p[q + 2 * step].toInt() and 0xFF
            if (abs(p2 - p1) > within || abs(q2 - q1) > within) continue
            if (abs((p[q - 4 * step].toInt() and 0xFF) - p2) > within) continue
            if (abs((p[q + 3 * step].toInt() and 0xFF) - q2) > within) continue
            if (abs(p1 - p0) > careful || abs(q1 - q0) > careful) {
                smoothTwo(p, q, step, p1, p0, q0, q1)
            } else if (wide) {
                val a = (3 * (q0 - p0) + (p1 - q1).coerceIn(-128, 127)).coerceIn(-128, 127)
                val a1 = (27 * a + 63) shr 7
                val a2 = (18 * a + 63) shr 7
                val a3 = (9 * a + 63) shr 7
                p[q - 3 * step] = clip(p2 + a3).toByte()
                p[q - 2 * step] = clip(p1 + a2).toByte()
                p[q - step] = clip(p0 + a1).toByte()
                p[q] = clip(q0 - a1).toByte()
                p[q + step] = clip(q1 - a2).toByte()
                p[q + 2 * step] = clip(q2 - a3).toByte()
            } else {
                val a = 3 * (q0 - p0)
                val a1 = ((a + 4) shr 3).coerceIn(-16, 15)
                val a3 = (a1 + 1) shr 1
                p[q - 2 * step] = clip(p1 + a3).toByte()
                p[q - step] = clip(p0 + ((a + 3) shr 3).coerceIn(-16, 15)).toByte()
                p[q] = clip(q0 - a1).toByte()
                p[q + step] = clip(q1 - a3).toByte()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Colours
    // ---------------------------------------------------------------------------------------------

    private fun colours(): IntArray {
        val out = IntArray(width * height)
        val lineU = IntArray(width + 2)
        val lineV = IntArray(width + 2)
        val last = (height - 1) shr 1
        var to = 0
        for (y in 0 until height) {
            val near = y shr 1
            val far = (if (y and 1 == 0) near - 1 else near + 1).coerceIn(0, last)
            enlarge(planeU, near, far, lineU)
            enlarge(planeV, near, far, lineV)
            val row = (y + 1) * strideY + 1
            for (x in 0 until width) {
                val light = ((planeY[row + x].toInt() and 0xFF) * 19077) shr 8
                val u = lineU[x]
                val v = lineV[x]
                val r = clip((light + ((v * 26149) shr 8) - 14234) shr 6)
                val g = clip((light - ((u * 6419) shr 8) - ((v * 13320) shr 8) + 8708) shr 6)
                val b = clip((light + ((u * 33050) shr 8) - 17685) shr 6)
                out[to++] = OPAQUE or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /**
     * A row of a colour at the size of the picture. Each pixel lies between four of the small
     * plane's and takes 9, 3, 3 and 1 sixteenths of them; [near] and [far] are the rows of those.
     * The rounding in two steps is libwebp's.
     */
    private fun enlarge(plane: ByteArray, near: Int, far: Int, into: IntArray) {
        val n = (near + 1) * strideC + 1
        val f = (far + 1) * strideC + 1
        var n0 = plane[n].toInt() and 0xFF
        var f0 = plane[f].toInt() and 0xFF
        into[0] = (3 * n0 + f0 + 2) shr 2
        for (x in 1..((width - 1) shr 1)) {
            val n1 = plane[n + x].toInt() and 0xFF
            val f1 = plane[f + x].toInt() and 0xFF
            val sum = n0 + n1 + f0 + f1 + 8
            into[2 * x - 1] = (((sum + 2 * (n1 + f0)) shr 3) + n0) shr 1
            into[2 * x] = (((sum + 2 * (n0 + f1)) shr 3) + n1) shr 1
            n0 = n1
            f0 = f1
        }
        if (width and 1 == 0) into[width - 1] = (3 * n0 + f0 + 2) shr 2
    }

    private companion object {
        // The ways to guess a block, in the order the chances are listed in: the first four for
        // whole blocks too, the others along a slanted line.
        const val AVERAGE = 0
        const val SLOPE = 1
        const val ABOVE = 2
        const val LEFT = 3
        const val RIGHT_DOWN = 4
        const val VERTICAL_RIGHT = 5
        const val LEFT_DOWN = 6
        const val VERTICAL_LEFT = 7
        const val HORIZONTAL_DOWN = 8
        const val HORIZONTAL_UP = 9

        // What is remembered of a block besides its segment.
        const val FINE = 4
        const val HOLDS = 8

        const val OPAQUE = 0xFF000000.toInt()

        /** Which small block's number comes when, from the average outwards. */
        val ZIGZAG = intArrayOf(0, 1, 4, 8, 5, 2, 3, 6, 9, 12, 13, 10, 7, 11, 14, 15)

        /** Which chances hold for the number at each place; the last stands past the end. */
        val BANDS = intArrayOf(0, 1, 2, 3, 6, 4, 5, 6, 6, 6, 6, 6, 6, 6, 6, 7, 0)

        val LARGE_CHANCES = arrayOf(
            intArrayOf(173, 148, 140),
            intArrayOf(176, 155, 140, 135),
            intArrayOf(180, 157, 141, 134, 130),
            intArrayOf(254, 254, 243, 230, 196, 177, 153, 140, 133, 130, 129),
        )

        /** What a small block's first number is multiplied by, for each coarseness. */
        val FIRST_STEPS = intArrayOf(
            4, 5, 6, 7, 8, 9, 10, 10, 11, 12, 13, 14, 15, 16, 17, 17,
            18, 19, 20, 20, 21, 21, 22, 22, 23, 23, 24, 25, 25, 26, 27, 28,
            29, 30, 31, 32, 33, 34, 35, 36, 37, 37, 38, 39, 40, 41, 42, 43,
            44, 45, 46, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58,
            59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 72, 73, 74,
            75, 76, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89,
            91, 93, 95, 96, 98, 100, 101, 102, 104, 106, 108, 110, 112, 114, 116, 118,
            122, 124, 126, 128, 130, 132, 134, 136, 138, 140, 143, 145, 148, 151, 154, 157,
        )

        /** The same for its other numbers. */
        val REST_STEPS = intArrayOf(
            4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19,
            20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35,
            36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51,
            52, 53, 54, 55, 56, 57, 58, 60, 62, 64, 66, 68, 70, 72, 74, 76,
            78, 80, 82, 84, 86, 88, 90, 92, 94, 96, 98, 100, 102, 104, 106, 108,
            110, 112, 114, 116, 119, 122, 125, 128, 131, 134, 137, 140, 143, 146, 149, 152,
            155, 158, 161, 164, 167, 170, 173, 177, 181, 185, 189, 193, 197, 201, 205, 209,
            213, 217, 221, 225, 229, 234, 239, 245, 249, 254, 259, 264, 269, 274, 279, 284,
        )

        // Tables of chances, two hexadecimal digits each.

        /** For the numbers, unless the file has others: by kind, band, what stands around, and question. */
        const val COEFFICIENT_CHANCES =
            "808080808080808080808080808080808080808080808080808080808080808080fd88feffe4db8080808080" +
            "bd81f2ffe3d5ffdb8080806a7ee3fcd6d1ffff8080800162f8ffece2ffff808080b585eefeddeaff9a808080" +
            "4e86caf7c6b4ffdb80808001b9f9fff3ff8080808080b896f7ffece080808080804d6ed8ffece68080808080" +
            "0165fbfff1ff8080808080aa8bf1fcecd1ffff8080802574c4f3e4ffffff80808001ccfefff5ff8080808080" +
            "cfa0faffee8080808080806667e7ffd3ab80808080800198fcfff0ff8080808080b187f3ffeae18080808080" +
            "5081d3ffc2e080808080800101ff8080808080808080f601ff8080808080808080ff80808080808080808080" +
            "c623eddfc1bba2a0919b3e832dc6ddacb0dc9dfcdd01442f92d095a7dda2ffdf800195f1ffdde0ffff808080" +
            "b88deafddedcffc78080805163b5f2b0bef9caffff800181e8fdd6c5f2c4ffff806379d2fac9c6ffca808080" +
            "175ba3f2aabbf7d2ffff8001c8f6ffeaff80808080806db2f1ffe7f5ffff8080802c82c9fdcdc0ffff808080" +
            "0184effbdbd1ffa58080805e88e1fbdabeffff8080801664aef5baa1ffc780808001b6f9ffe8eb8080808080" +
            "7c8ff1ffe3ea8080808080234db5fbc1d3ffcd808080019df7ffece7ffff808080798debffe1e3ffff808080" +
            "2d63bcfbc3d9ffe08080800101fbffd5ff8080808080cb01f8ffff8080808080808901b1ffe0ff8080808080" +
            "fd09f8fbcfd0ffc0808080af0de0f3c1b9f9c6ffff804911abdda1b3eca7ffea80015ff7fdd4b7ffff808080" +
            "ef5af4fad3d1ffff8080809b4dc3f8bcc3ffff8080800118effbdadbffcd808080c933dbffc4ba8080808080" +
            "452ebeefc9daffe480808001bffbffff808080808080dfa5f9ffd5ff80808080808d7cf8ffff808080808080" +
            "0110f8ffff808080808080be24e6ffecff80808080809501ff808080808080808001e2ff8080808080808080" +
            "f7c0ff8080808080808080f080ff80808080808080800186fcffff808080808080d53efaffff808080808080" +
            "375dff8080808080808080808080808080808080808080808080808080808080808080808080808080808080" +
            "ca18d5ebbabfdca0f0afff7e26b6e8a9b8e4aeffbb803d2e8adb97b2f0aaffd8800170e6fac7bff79fffff80" +
            "a66de4fcd3d7ffae808080274da2e8acb4f5b2ffff800134dcf6c6c7f9dcffff807c4abff3b7c1faddffff80" +
            "184782db9aaaf3b6ffff8001b6e1f9dbf0ffe08080809596e2fcd8cdffab8080801c6caaf2b7c2fedfffff80" +
            "0151e6fccccbffc08080807b66d1f7bcc4ffe9808080145f99f3a4adffcb80808001def8ffd8d58080808080" +
            "a8aff6fcebcdffff8080802f74d7ffd3d4ffff8080800179ecfdd4d6ffff8080808d54d5fcc9caffdb808080" +
            "2a50a0f0a2b9ffcd8080800101ff8080808080808080f401ff8080808080808080ee01ff8080808080808080"

        /** That the file has others. */
        const val CHANCES_CHANGE =
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffb0f6ffffffffffffffffff" +
            "dff1fcfffffffffffffffff9fdfdfffffffffffffffffff4fcffffffffffffffffeafefeffffffffffffffff" +
            "fdfffffffffffffffffffffff6feffffffffffffffffeffdfefffffffffffffffffefffeffffffffffffffff" +
            "fff8fefffffffffffffffffbfffefffffffffffffffffffffffffffffffffffffffffdfeffffffffffffffff" +
            "fbfefefffffffffffffffffefffefffffffffffffffffffefdfffefffffffffffffafffefffeffffffffffff" +
            "feffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff" +
            "d9ffffffffffffffffffffe1fcf1fdfffffeffffffffeafaf1fafdfffdfefffffffffeffffffffffffffffff" +
            "dffefeffffffffffffffffeefdfefefffffffffffffffff8fefffffffffffffffff9feffffffffffffffffff" +
            "fffffffffffffffffffffffffdfffffffffffffffffff7feffffffffffffffffffffffffffffffffffffffff" +
            "fffdfefffffffffffffffffcfffffffffffffffffffffffffffffffffffffffffffffefeffffffffffffffff" +
            "fdfffffffffffffffffffffffffffffffffffffffffffffefdfffffffffffffffffaffffffffffffffffffff" +
            "feffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff" +
            "bafbfaffffffffffffffffeafbf4fefffffffffffffffbfbf3fdfefffefffffffffffdfeffffffffffffffff" +
            "ecfdfefffffffffffffffffbfdfdfefefffffffffffffffefefffffffffffffffffefefeffffffffffffffff" +
            "fffffffffffffffffffffffffefffffffffffffffffffefefffffffffffffffffffeffffffffffffffffffff" +
            "fffffffffffffffffffffffeffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff" +
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff" +
            "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff" +
            "f8fffffffffffffffffffffafefcfefffffffffffffff8fef9fdfffffffffffffffffdfdffffffffffffffff" +
            "f6fdfdfffffffffffffffffcfefbfefefffffffffffffffefcfffffffffffffffff8fefdffffffffffffffff" +
            "fdfffefefffffffffffffffffbfefffffffffffffffff5fbfefffffffffffffffffdfdfeffffffffffffffff" +
            "fffbfdfffffffffffffffffcfdfefffffffffffffffffffefffffffffffffffffffffcffffffffffffffffff" +
            "f9fffefffffffffffffffffffffefffffffffffffffffffffdfffffffffffffffffaffffffffffffffffffff" +
            "fffffffffffffffffffffffffffffffffffffffffffffeffffffffffffffffffffffffffffffffffffffffff"

        /** For the way a small block is guessed: by the way of the one above, of the one to the left, and question. */
        const val WAY_CHANCES =
            "e7783059737178987098b3407eaa762e465faf458f505552489b67383a0aabdabd110d98721a11a32cc3150aad" +
            "791850c31a3e2c405590470a26abd590221aaa2e371388a021ce473f14087272d00c09e251280b60b6541d1024" +
            "86b7598962656aa59448bb64829d6f204b504266a7634a3e28ea80293509b2f18d1a086b4a2b1a9249a631179d" +
            "412669a033341f7380684f0c1bd9ff5711075744472c72330fba172f290e6eb6b71511c2422d1966c5bd171216" +
            "585893962a2e2dc4cd2b61b775552623b33d2735c8571a152be8ab3822336872661d5d4d271c55ab3aa55a6240" +
            "221674ce17222ba6496b36201a3301512b1f44196a1640ab24e1722213156684bc104c7c3e124e5f5539323033" +
            "c165239fd76f592e6f3c941facdbe415126f70714d55b3ff267872282a01c4f5d10a196d582b1d8ca6d5252b9a" +
            "3d3f1e9b432d4401d16450082b9a01331a478e4e4e10ff8022c5ab29280566d3b70401dd333211a8d1c0171952" +
            "8a1f24ab1ba6262ce543573aa952731a3bb33f3b5ab43ba65d499a282815748fd12227af2f0f10b722df312db7" +
            "2e1121b706620f20b7392e16188001361125412049731c801780cd2803097333c01206df572509733b4d40152f" +
            "68372cda09363582e2405a46cd2829171a39363970b8052926a6d51e221a8598740a2086271335dd1a722049ff" +
            "1f0941ea020f0176494b200c33c0ffa02b33581f2343665537ba553815176f3bcd2d25c03726467c4966012262" +
            "7d622a58685575af525f543559806471652d4b4f7b2f338051ab0139110547663935293126210d7939491a0155" +
            "290a438a4d6e5a2f727315020a66ffa61706651d100a558065c41a39120a6666d522142b75140f24a38044011a" +
            "663d472522351ff3c0453c472649771cde25442d8022012f0bf5ab3e1113469255373e46252b259a64a355a001" +
            "3f095c881c4020c9554b0f090940ffb8771056061c0540ff19f8013808118489ff3774803a0f145287391a7928" +
            "a4321f899a851923da33672c83837b1f069e5628408794e02db780161a1183f09a0e01d12d10155b40de0701c5" +
            "3815279b3c8a1766d5530c0d36c0ff442f1c551a555580802092ab120b073f90ab0404f6231b0a92aeab0c1a80" +
            "be502363b4507e362d557e2f57b033291420654b808b769274805538290fb0ec5525093e471e117776ff11128a" +
            "65263c8a37462b1a8e9224131eabff611b148a2d3d3edb0151bc4020291475978e1415a370130c3dc380300418"

        fun hex(table: String, i: Int): Int = digit(table[2 * i]) * 16 + digit(table[2 * i + 1])

        private fun digit(c: Char): Int = if (c <= '9') c - '0' else c - 'a' + 10

        fun clip(value: Int): Int = if (value and 255.inv() == 0) value else if (value < 0) 0 else 255

        fun cosine(a: Int): Int = ((a * 20091) shr 16) + a

        fun sine(a: Int): Int = (a * 35468) shr 16

        fun damaged(): Nothing = throw IllegalArgumentException("The WebP image is damaged")
    }
}
