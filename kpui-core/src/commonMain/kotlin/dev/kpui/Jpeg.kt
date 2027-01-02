package dev.kpui

import kotlin.math.max
import kotlin.math.min

/**
 * The most pixels a picture may have that kpui reads itself (JPEG and WebP on the native desktop
 * and in the browser): 8192 by 8192, more than a camera of 64 megapixels takes and 256 MB once it
 * is read. A file can say any size, and how large it is itself is no answer to that alone: one of
 * half a megabyte may stand for gigabytes. The readers of PNG in kpui-native and kpui-web have the
 * same limit.
 */
internal const val MAX_PICTURE_PIXELS = 1L shl 26

/** Whether [bytes] begin as a JPEG file does. */
internal fun isJpeg(bytes: ByteArray): Boolean =
    bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()

/**
 * The picture of a JPEG file as the native desktop and the browser keep one: its
 * [Image.platformImage] holds RGBA bytes. Throws [IllegalArgumentException] if [bytes] are none.
 */
internal fun jpegImage(bytes: ByteArray): Image = JpegReader(bytes).read()

/**
 * Reads JPEG files where the platform has no decoder that answers at once: the native desktop,
 * which links libpng alone, and the browser, whose own decoders are asynchronous. Skia and
 * Android read them themselves.
 *
 * Read are baseline and progressive files of eight bits a channel, grey, YCbCr, RGB, CMYK and
 * YCCK, with the colours at any fraction of the size, restart marks, and a camera's note of
 * which way is up (EXIF), which is followed. The arithmetic is libjpeg's to the bit (its exact
 * inverse transform, its smooth enlarging of the colours), so that a picture is the same with
 * every renderer. A file that ends early shows what was there and grey below, as with
 * libjpeg. Not read are arithmetic coding, lossless files and twelve bits, which hardly anything
 * writes; colour profiles are not looked at.
 *
 * A picture that is to cover only [coverWidth] × [coverHeight] pixels comes at an eighth of its
 * size where that is enough: each block of eight by eight begins with the mean of its pixels, and
 * that is all that is made of it. Most of the time goes into the rest, and nearly all of the memory.
 */
internal class JpegReader(private val data: ByteArray, private val coverWidth: Int = Int.MAX_VALUE, private val coverHeight: Int = Int.MAX_VALUE) {
    /** One of the picture's channels, at its own size. */
    private class Component(val id: Int, val h: Int, val v: Int, val table: Int) {
        /** Its size in [plane], and in blocks of eight by eight. */
        var width = 0
        var height = 0
        var blocksX = 0
        var blocksY = 0

        /** Blocks in a row of [plane] and [coefficients]: filled up to whole groups of the interleaved blocks. */
        var stride = 0

        /** The channel's pixels, `side * stride` to a row. */
        var plane = ByteArray(0)

        /** With a progressive file, the 64 numbers of each block (the first alone at an eighth), which the scans fill in bit by bit. */
        var coefficients: ShortArray? = null
        var quantization: IntArray? = null

        var dc: Codes? = null
        var ac: Codes? = null
        var predicted = 0
    }

    /** A Huffman table: which code stands for which byte. */
    private class Codes(counts: IntArray, private val symbols: ByteArray) {
        /** By the next [FAST] bits: the length of the code they begin with and its symbol, or 0 for a longer one. */
        val fast = ShortArray(1 shl FAST)

        // The first code past those of each length, moved up to 16 bits; and what to add to a code
        // of that length for its place in `symbols`.
        private val ends = IntArray(18)
        private val offsets = IntArray(17)

        init {
            var code = 0
            var k = 0
            for (length in 1..16) {
                offsets[length] = k - code
                for (i in 0 until counts[length]) {
                    if (length <= FAST) {
                        val entry = ((length shl 8) or (symbols[k].toInt() and 0xFF)).toShort()
                        val from = code shl (FAST - length)
                        for (at in from until min(fast.size, from + (1 shl (FAST - length)))) fast[at] = entry
                    }
                    code++
                    k++
                }
                ends[length] = code shl (16 - length)
                code = code shl 1
            }
            ends[17] = Int.MAX_VALUE
        }

        /** The length of the code that [bits], the next 16, begin with, times 256, and its symbol. */
        fun slow(bits: Int): Int {
            var length = FAST + 1
            while (bits >= ends[length]) length++
            // No code of the table: what libjpeg makes of it is a zero.
            if (length > 16) return 16 shl 8
            val at = (bits ushr (16 - length)) + offsets[length]
            return (length shl 8) or (if (at in symbols.indices) symbols[at].toInt() and 0xFF else 0)
        }
    }

    private var at = 0
    private var width = 0
    private var height = 0

    /** How many pixels a block is wide and high in the picture that is made: eight, or one. */
    private var side = 8
    private var progressive = false
    private var components = emptyList<Component>()
    private var maxH = 1
    private var maxV = 1
    private val quantizations = arrayOfNulls<IntArray>(4)
    private val dcCodes = arrayOfNulls<Codes>(4)
    private val acCodes = arrayOfNulls<Codes>(4)
    private var restartInterval = 0
    private var jfif = false

    /** What Adobe's mark says of the colours, or -1 without one. */
    private var adobe = -1
    private var orientation = 1

    // Bits taken from the file and not used yet: the lowest `bitCount` of `bits`.
    private var bits = 0
    private var bitCount = 0

    /** How many of them were made up, because the scan's data ended. */
    private var madeUp = 0

    /** Whether the reader stands before a mark, where a scan's data ends. */
    private var atMark = false

    /** Blocks yet to come that hold nothing more, in a progressive scan. */
    private var emptyRun = 0

    private val block = IntArray(64)
    private val work = IntArray(64)

    fun read(): Image {
        require(isJpeg(data)) { "Not a JPEG image" }
        at = 2
        var scans = 0
        while (true) {
            val mark = nextMark()
            if (mark < 0 || mark == 0xD9) break
            if (mark == 0x01 || mark in 0xD0..0xD8) continue
            // Cut off within a table or a mark: what the scans so far have shown is all there is.
            val size = if (at + 2 <= data.size) short(at) else 0
            if (size < 2 || at + size > data.size) break
            val from = at + 2
            val end = at + size
            at = end
            when (mark) {
                0xC0, 0xC1, 0xC2 -> frame(from, end, mark == 0xC2)
                0xC3, in 0xC5..0xC7, in 0xC9..0xCB, in 0xCD..0xCF ->
                    throw IllegalArgumentException("A kind of JPEG that kpui does not read (lossless or arithmetic coding)")
                0xC4 -> codes(from, end)
                0xDB -> quantization(from, end)
                0xDD -> if (size >= 4) restartInterval = short(from)
                0xDA -> { scan(from, end); scans++ }
                0xE0 -> if (startsWith(from, end, "JFIF")) jfif = true
                0xE1 -> if (startsWith(from, end, "Exif")) orientation = exifOrientation(data, from + 6, end)
                0xEE -> if (startsWith(from, end, "Adobe") && end - from >= 12) adobe = byte(from + 11)
            }
        }
        require(scans > 0) { "The JPEG image is damaged" }
        if (progressive) for (component in components) transform(component)
        return turned(colours())
    }

    // ---------------------------------------------------------------------------------------------
    // The file's parts
    // ---------------------------------------------------------------------------------------------

    private fun byte(at: Int): Int = data[at].toInt() and 0xFF

    private fun short(at: Int): Int = (byte(at) shl 8) or byte(at + 1)

    private fun startsWith(from: Int, end: Int, text: String): Boolean =
        end - from >= text.length && text.indices.all { byte(from + it) == text[it].code }

    /** Goes past the next mark and returns it, or -1 at the end of the file. */
    private fun nextMark(): Int {
        while (at + 1 < data.size) {
            if (byte(at) == 0xFF) {
                val mark = byte(at + 1)
                if (mark == 0xFF) { at++; continue }
                if (mark != 0) { at += 2; return mark }
            }
            at++
        }
        return -1
    }

    private fun quantization(from: Int, end: Int) {
        var p = from
        while (p < end) {
            val head = byte(p++)
            val wide = head shr 4 != 0
            if (head and 15 > 3 || p + (if (wide) 128 else 64) > end) return
            val table = IntArray(64)
            for (k in 0 until 64) {
                table[ORDER[k]] = if (wide) short(p) else byte(p)
                p += if (wide) 2 else 1
            }
            quantizations[head and 15] = table
        }
    }

    private fun codes(from: Int, end: Int) {
        var p = from
        while (p + 17 <= end) {
            val head = byte(p++)
            val counts = IntArray(17)
            var total = 0
            for (length in 1..16) {
                counts[length] = byte(p++)
                total += counts[length]
            }
            if (head and 15 > 3 || total > 256 || p + total > end) return
            val made = Codes(counts, data.copyOfRange(p, p + total))
            (if (head shr 4 == 0) dcCodes else acCodes)[head and 15] = made
            p += total
        }
    }

    private fun frame(from: Int, end: Int, progressive: Boolean) {
        require(components.isEmpty() && end - from >= 6) { "The JPEG image is damaged" }
        require(byte(from) == 8) { "A JPEG image of ${byte(from)} bits a channel; kpui reads those of 8" }
        height = short(from + 1)
        width = short(from + 3)
        val count = byte(from + 5)
        require(width > 0 && height > 0 && (count == 1 || count == 3 || count == 4) && from + 6 + 3 * count <= end) {
            "The JPEG image is damaged"
        }
        // A few bytes can claim any size. Nothing real says less than a bit for 64 pixels.
        val pixels = width.toLong() * height
        require(pixels <= (1L shl 20) + 1024L * data.size) { "A JPEG image that claims $width by $height pixels in ${data.size} bytes" }
        require(pixels <= MAX_PICTURE_PIXELS) { "A JPEG image of $width × $height pixels is too large" }
        this.progressive = progressive
        components = List(count) { i ->
            val p = from + 6 + 3 * i
            // How a channel alone is divided says nothing.
            val h = if (count == 1) 1 else byte(p + 1) shr 4
            val v = if (count == 1) 1 else byte(p + 1) and 15
            require(h in 1..4 && v in 1..4 && byte(p + 2) < 4) { "The JPEG image is damaged" }
            Component(byte(p), h, v, byte(p + 2))
        }
        // The camera's note stands before the picture, so which way it is turned is known here.
        val turned = liesOnItsSide(orientation)
        if (ceilDiv(width, 8) >= (if (turned) coverHeight else coverWidth) && ceilDiv(height, 8) >= (if (turned) coverWidth else coverHeight)) side = 1
        maxH = components.maxOf { it.h }
        maxV = components.maxOf { it.v }
        for (component in components) {
            component.width = ceilDiv(width * component.h, maxH)
            component.height = ceilDiv(height * component.v, maxV)
            component.blocksX = ceilDiv(component.width, 8)
            component.blocksY = ceilDiv(component.height, 8)
            component.stride = ceilDiv(width, 8 * maxH) * component.h
            val blocks = component.stride * ceilDiv(height, 8 * maxV) * component.v
            if (side == 1) {
                component.width = component.blocksX
                component.height = component.blocksY
            }
            if (progressive) component.coefficients = ShortArray(side * side * blocks)
            // What the file does not say is grey.
            component.plane = ByteArray(side * side * blocks).also { it.fill(128.toByte()) }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Scans
    // ---------------------------------------------------------------------------------------------

    private fun scan(from: Int, end: Int) {
        val count = if (from < end) byte(from) else 0
        require(count in 1..4 && from + 4 + 2 * count <= end && components.isNotEmpty()) { "The JPEG image is damaged" }
        val shown = List(count) { i ->
            val component = components.firstOrNull { it.id == byte(from + 1 + 2 * i) }
            requireNotNull(component) { "The JPEG image is damaged" }
            val tables = byte(from + 2 + 2 * i)
            component.dc = dcCodes[(tables shr 4) and 3]
            component.ac = acCodes[tables and 3]
            // A table may be replaced after the scan that used it.
            if (component.quantization == null) component.quantization = quantizations[component.table]
            component
        }
        val p = from + 1 + 2 * count
        val first = if (progressive) byte(p) else 0
        val last = if (progressive) byte(p + 1) else 63
        val high = if (progressive) byte(p + 2) shr 4 else 0
        val low = if (progressive) byte(p + 2) and 15 else 0
        require(first <= last && last < 64 && low < 14 && (first == 0 || count == 1)) { "The JPEG image is damaged" }
        for (component in shown) {
            require(first > 0 || high > 0 || component.dc != null) { "The JPEG image is damaged" }
            require(last == 0 || component.ac != null) { "The JPEG image is damaged" }
            require(progressive || component.quantization != null) { "The JPEG image is damaged" }
        }

        // All but the means is of no use at an eighth; the next mark is looked for from here.
        if (side == 1 && first > 0) return

        // A channel alone comes block by block, several in groups that cover the same pixels.
        val alone = shown.singleOrNull()
        val across = alone?.blocksX ?: ceilDiv(width, 8 * maxH)
        val down = alone?.blocksY ?: ceilDiv(height, 8 * maxV)
        startSegment(shown)
        var left = if (restartInterval > 0) restartInterval else Int.MAX_VALUE
        for (y in 0 until down) {
            for (x in 0 until across) {
                if (left == 0) {
                    if (!restart()) return
                    startSegment(shown)
                    left = restartInterval
                }
                left--
                // The data ended early: the rest stays as it is, up to the next restart.
                if (madeUp > bitCount) {
                    if (restartInterval == 0) return
                    continue
                }
                if (alone != null) {
                    block(alone, x, y, first, last, high, low)
                } else {
                    for (component in shown) {
                        for (v in 0 until component.v) {
                            for (h in 0 until component.h) {
                                block(component, x * component.h + h, y * component.v + v, first, last, high, low)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startSegment(shown: List<Component>) {
        bits = 0
        bitCount = 0
        madeUp = 0
        atMark = false
        emptyRun = 0
        for (component in shown) component.predicted = 0
    }

    /** Goes past the restart mark that must come now; false if there is none any more in this scan. */
    private fun restart(): Boolean {
        while (true) {
            val before = at
            val mark = nextMark()
            if (mark in 0xD0..0xD7) return true
            if (mark < 0) return false
            at = max(before, at - 2)
            return false
        }
    }

    private fun block(component: Component, x: Int, y: Int, first: Int, last: Int, high: Int, low: Int) {
        val coefficients = component.coefficients
        if (coefficients == null) {
            sequential(component, x, y)
        } else {
            val from = side * side * (y * component.stride + x)
            if (first == 0) {
                if (high == 0) {
                    component.predicted += signed(symbol(component.dc!!))
                    coefficients[from] = (component.predicted shl low).toShort()
                } else if (take(1) != 0) {
                    coefficients[from] = (coefficients[from].toInt() or (1 shl low)).toShort()
                }
            } else if (high == 0) {
                firstBits(component.ac!!, coefficients, from, first, last, low)
            } else {
                moreBits(component.ac!!, coefficients, from, first, last, 1 shl low)
            }
        }
    }

    /** A block of a baseline file, straight to its pixels. */
    private fun sequential(component: Component, x: Int, y: Int) {
        val block = block
        block.fill(0)
        val quantization = component.quantization!!
        component.predicted += signed(symbol(component.dc!!))
        block[0] = component.predicted * quantization[0]
        val ac = component.ac!!
        if (side == 1) {
            skip(ac)
            pixels(component, x, y, true)
            return
        }
        var flat = true
        var k = 1
        while (k < 64) {
            val symbol = symbol(ac)
            val size = symbol and 15
            if (size == 0) {
                if (symbol != 0xF0) break
                k += 16
                continue
            }
            k += symbol shr 4
            val value = signed(size)
            if (k > 63) break
            val place = ORDER[k]
            block[place] = value * quantization[place]
            flat = false
            k++
        }
        pixels(component, x, y, flat)
    }

    /** Goes past all numbers of a block but the first, which tells where the next block begins. */
    private fun skip(ac: Codes) {
        var k = 1
        while (k < 64) {
            val symbol = symbol(ac)
            val size = symbol and 15
            if (size == 0) {
                if (symbol != 0xF0) break
                k += 16
            } else {
                k += (symbol shr 4) + 1
                take(size)
            }
        }
    }

    /** What a progressive file says first of the numbers [first] to [last] of a block. */
    private fun firstBits(ac: Codes, coefficients: ShortArray, from: Int, first: Int, last: Int, low: Int) {
        if (emptyRun > 0) {
            emptyRun--
            return
        }
        var k = first
        while (k <= last) {
            val symbol = symbol(ac)
            val run = symbol shr 4
            val size = symbol and 15
            if (size == 0) {
                if (run < 15) {
                    emptyRun = (1 shl run) - 1 + take(run)
                    return
                }
                k += 16
                continue
            }
            k += run
            val value = signed(size)
            if (k > 63) return
            coefficients[from + ORDER[k]] = (value shl low).toShort()
            k++
        }
    }

    /** One more bit, [bit], for the numbers of a block that are not zero, and those that now stop being it. */
    private fun moreBits(ac: Codes, coefficients: ShortArray, from: Int, first: Int, last: Int, bit: Int) {
        var k = first
        if (emptyRun == 0) {
            while (k <= last) {
                val symbol = symbol(ac)
                var run = symbol shr 4
                var value = 0
                if (symbol and 15 == 0) {
                    if (run < 15) {
                        emptyRun = (1 shl run) + take(run)
                        break
                    }
                } else {
                    value = if (take(1) != 0) bit else -bit
                }
                while (k <= last) {
                    val place = from + ORDER[k++]
                    if (coefficients[place].toInt() != 0) {
                        refine(coefficients, place, bit)
                    } else if (run-- == 0) {
                        if (value != 0) coefficients[place] = value.toShort()
                        break
                    }
                }
            }
        }
        if (emptyRun > 0) {
            while (k <= last) {
                val place = from + ORDER[k++]
                if (coefficients[place].toInt() != 0) refine(coefficients, place, bit)
            }
            emptyRun--
        }
    }

    private fun refine(coefficients: ShortArray, place: Int, bit: Int) {
        val value = coefficients[place].toInt()
        if (take(1) != 0 && value and bit == 0) {
            coefficients[place] = (if (value >= 0) value + bit else value - bit).toShort()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Bits
    // ---------------------------------------------------------------------------------------------

    /** Takes bytes from the file until there are more than 24 bits; zeros once a mark ends the data. */
    private fun fill() {
        while (bitCount <= 24) {
            var next = 0
            if (!atMark && at < data.size) {
                next = byte(at)
                if (next == 0xFF) {
                    // A zero after it says that it is no mark.
                    if (at + 1 < data.size && data[at + 1].toInt() == 0) {
                        at += 2
                    } else {
                        atMark = true
                        next = 0
                    }
                } else {
                    at++
                }
            } else {
                atMark = true
            }
            if (atMark) madeUp += 8
            bits = (bits shl 8) or next
            bitCount += 8
        }
    }

    /** The next [count] bits, up to 16. */
    private fun take(count: Int): Int {
        if (count == 0) return 0
        if (bitCount < count) fill()
        bitCount -= count
        return (bits ushr bitCount) and ((1 shl count) - 1)
    }

    /** A number of [size] bits, whose upper half stands for itself and whose lower half for negative ones. */
    private fun signed(size: Int): Int {
        val count = min(size, 16)
        val value = take(count)
        return if (count > 0 && value < (1 shl (count - 1))) value - (1 shl count) + 1 else value
    }

    private fun symbol(codes: Codes): Int {
        if (bitCount < 16) fill()
        val next = (bits ushr (bitCount - 16)) and 0xFFFF
        var entry = codes.fast[next ushr (16 - FAST)].toInt()
        if (entry == 0) entry = codes.slow(next)
        bitCount -= entry shr 8
        return entry and 0xFF
    }

    // ---------------------------------------------------------------------------------------------
    // From numbers to pixels
    // ---------------------------------------------------------------------------------------------

    /** The pixels of a progressive file's channel, once all its scans are in. */
    private fun transform(component: Component) {
        val coefficients = component.coefficients!!
        val quantization = component.quantization ?: return
        for (y in 0 until component.blocksY) {
            for (x in 0 until component.blocksX) {
                val from = side * side * (y * component.stride + x)
                var others = 0
                block[0] = coefficients[from] * quantization[0]
                if (side == 1) {
                    pixels(component, x, y, true)
                    continue
                }
                for (i in 1 until 64) {
                    val value = coefficients[from + i].toInt()
                    others = others or value
                    block[i] = value * quantization[i]
                }
                pixels(component, x, y, others == 0)
            }
        }
        component.coefficients = null
    }

    /**
     * Writes the pixels of [block] into the channel's plane: libjpeg's exact inverse cosine
     * transform (`jidctint.c`, after Loeffler, Ligtenberg and Moschytz), first down the columns,
     * then along the rows, with 13 bits after the point and two kept between the passes.
     */
    private fun pixels(component: Component, x: Int, y: Int, flat: Boolean) {
        val plane = component.plane
        val row = side * component.stride
        var to = side * (y * row + x)
        val b = block
        if (flat) {
            val value = level(((b[0] shl 2) + 16) shr 5)
            if (side == 1) {
                plane[to] = value
                return
            }
            for (i in 0 until 8) {
                plane.fill(value, to, to + 8)
                to += row
            }
            return
        }
        val w = work
        for (i in 0 until 8) {
            if (b[i + 8] or b[i + 16] or b[i + 24] or b[i + 32] or b[i + 40] or b[i + 48] or b[i + 56] == 0) {
                val value = b[i] shl 2
                for (k in 0 until 8) w[i + 8 * k] = value
                continue
            }
            val z1 = (b[i + 16] + b[i + 48]) * F0541
            val even2 = z1 - b[i + 48] * F1847
            val even3 = z1 + b[i + 16] * F0765
            val even0 = (b[i] + b[i + 32]) shl 13
            val even1 = (b[i] - b[i + 32]) shl 13
            val e0 = even0 + even3 + 1024
            val e3 = even0 - even3 + 1024
            val e1 = even1 + even2 + 1024
            val e2 = even1 - even2 + 1024
            val a0 = b[i + 56]
            val a1 = b[i + 40]
            val a2 = b[i + 24]
            val a3 = b[i + 8]
            val s5 = (a0 + a2 + a1 + a3) * F1175
            val s1 = (a0 + a3) * -F0899
            val s2 = (a1 + a2) * -F2562
            val s3 = (a0 + a2) * -F1961 + s5
            val s4 = (a1 + a3) * -F0390 + s5
            val o0 = a0 * F0298 + s1 + s3
            val o1 = a1 * F2053 + s2 + s4
            val o2 = a2 * F3072 + s2 + s3
            val o3 = a3 * F1501 + s1 + s4
            w[i] = (e0 + o3) shr 11
            w[i + 56] = (e0 - o3) shr 11
            w[i + 8] = (e1 + o2) shr 11
            w[i + 48] = (e1 - o2) shr 11
            w[i + 16] = (e2 + o1) shr 11
            w[i + 40] = (e2 - o1) shr 11
            w[i + 24] = (e3 + o0) shr 11
            w[i + 32] = (e3 - o0) shr 11
        }
        var i = 0
        while (i < 64) {
            val z1 = (w[i + 2] + w[i + 6]) * F0541
            val even2 = z1 - w[i + 6] * F1847
            val even3 = z1 + w[i + 2] * F0765
            val even0 = (w[i] + w[i + 4]) shl 13
            val even1 = (w[i] - w[i + 4]) shl 13
            val e0 = even0 + even3 + 131072
            val e3 = even0 - even3 + 131072
            val e1 = even1 + even2 + 131072
            val e2 = even1 - even2 + 131072
            val a0 = w[i + 7]
            val a1 = w[i + 5]
            val a2 = w[i + 3]
            val a3 = w[i + 1]
            val s5 = (a0 + a2 + a1 + a3) * F1175
            val s1 = (a0 + a3) * -F0899
            val s2 = (a1 + a2) * -F2562
            val s3 = (a0 + a2) * -F1961 + s5
            val s4 = (a1 + a3) * -F0390 + s5
            val o0 = a0 * F0298 + s1 + s3
            val o1 = a1 * F2053 + s2 + s4
            val o2 = a2 * F3072 + s2 + s3
            val o3 = a3 * F1501 + s1 + s4
            plane[to] = level((e0 + o3) shr 18)
            plane[to + 7] = level((e0 - o3) shr 18)
            plane[to + 1] = level((e1 + o2) shr 18)
            plane[to + 6] = level((e1 - o2) shr 18)
            plane[to + 2] = level((e2 + o1) shr 18)
            plane[to + 5] = level((e2 - o1) shr 18)
            plane[to + 3] = level((e3 + o0) shr 18)
            plane[to + 4] = level((e3 - o0) shr 18)
            to += row
            i += 8
        }
    }

    private fun level(value: Int): Byte = limit(value + 128).toByte()

    private fun limit(value: Int): Int = if (value < 0) 0 else if (value > 255) 255 else value

    /** The picture as RGBA, row after row, from its channels. */
    private fun colours(): ByteArray {
        val width = ceilDiv(width, 8 / side)
        val height = ceilDiv(height, 8 / side)
        val out = ByteArray(4 * width * height)
        val rows = Array(components.size) { IntArray(width + 2 * maxH) }
        // YCbCr as JFIF has it, unless Adobe's mark or the channels' names say otherwise.
        val names = components.map { it.id }
        val turned = when (components.size) {
            3 -> jfif || (if (adobe >= 0) adobe != 0 else names != listOf('R'.code, 'G'.code, 'B'.code))
            else -> adobe == 2
        }
        for (y in 0 until height) {
            for ((i, component) in components.withIndex()) enlarge(component, y, rows[i], width)
            var to = 4 * width * y
            val first = rows[0]
            for (x in 0 until width) {
                var r = first[x]
                var g = r
                var b = r
                if (components.size > 1) {
                    g = rows[1][x]
                    b = rows[2][x]
                    if (turned) {
                        val level = r
                        val blue = g - 128
                        val red = b - 128
                        r = limit(level + ((91881 * red + 32768) shr 16))
                        g = limit(level + ((-22554 * blue - 46802 * red + 32768) shr 16))
                        b = limit(level + ((116130 * blue + 32768) shr 16))
                    }
                    if (components.size == 4) {
                        // Print colours, kept as how much light is left, as Adobe's programs do and
                        // Skia and the browsers take for granted. YCCK gives the ink, not the light.
                        val k = rows[3][x]
                        if (turned) { r = 255 - r; g = 255 - g; b = 255 - b }
                        r = (r * k + 127) / 255
                        g = (g * k + 127) / 255
                        b = (b * k + 127) / 255
                    }
                }
                out[to] = r.toByte()
                out[to + 1] = g.toByte()
                out[to + 2] = b.toByte()
                out[to + 3] = -1
                to += 4
            }
        }
        for (component in components) component.plane = ByteArray(0)
        return out
    }

    /**
     * Row [y] of the picture from [component], which may be kept at a fraction of its size. Twice
     * as wide or as high is mixed from the nearer pixel, three parts, and the one beyond, one part,
     * as libjpeg does (`jdsample.c`, "fancy upsampling"), roundings included; anything else repeats pixels.
     */
    private fun enlarge(component: Component, y: Int, into: IntArray, width: Int) {
        val plane = component.plane
        val stride = side * component.stride
        val twiceWide = maxH == 2 * component.h
        val twiceHigh = maxV == 2 * component.v
        val sameHigh = maxV == component.v
        val n = component.width
        if (maxH == component.h && sameHigh) {
            val from = y * stride
            for (x in 0 until width) into[x] = plane[from + x].toInt() and 0xFF
        } else if (twiceHigh && (maxH == component.h || twiceWide && n > 2)) {
            val near = (y shr 1) * stride
            val far = min(component.height - 1, max(0, (y shr 1) + if (y and 1 == 0) -1 else 1)) * stride
            fun sum(x: Int) = 3 * (plane[near + x].toInt() and 0xFF) + (plane[far + x].toInt() and 0xFF)
            if (!twiceWide) {
                val round = if (y and 1 == 0) 1 else 2
                for (x in 0 until width) into[x] = (sum(x) + round) shr 2
                return
            }
            var before = sum(0)
            var here = before
            for (x in 0 until n) {
                val after = if (x < n - 1) sum(x + 1) else here
                into[2 * x] = (3 * here + before + 8) shr 4
                into[2 * x + 1] = (3 * here + after + 7) shr 4
                before = here
                here = after
            }
        } else if (sameHigh && twiceWide && n > 2) {
            val from = y * stride
            var before = plane[from].toInt() and 0xFF
            var here = before
            for (x in 0 until n) {
                val after = if (x < n - 1) plane[from + x + 1].toInt() and 0xFF else here
                into[2 * x] = (3 * here + before + 1) shr 2
                into[2 * x + 1] = (3 * here + after + 2) shr 2
                before = here
                here = after
            }
        } else {
            val from = y * component.v / maxV * stride
            for (x in 0 until width) into[x] = plane[from + x * component.h / maxH].toInt() and 0xFF
        }
    }

    /** The picture the way up that [orientation] says. */
    private fun turned(rgba: ByteArray): Image {
        val width = ceilDiv(width, 8 / side)
        val height = ceilDiv(height, 8 / side)
        if (orientation == 1) return Image(width, height, rgba)
        val out = ByteArray(rgba.size)
        turnUpright(width, height, orientation) { from, to -> for (i in 0 until 4) out[4 * to + i] = rgba[4 * from + i] }
        return if (liesOnItsSide(orientation)) Image(height, width, out) else Image(width, height, out)
    }

    private companion object {
        /** How many bits a Huffman code is looked up by at once. */
        const val FAST = 9

        // The transform's constants, times 2 to the 13th: 0.298631336, 0.390180644, and so on.
        const val F0298 = 2446
        const val F0390 = 3196
        const val F0541 = 4433
        const val F0765 = 6270
        const val F0899 = 7373
        const val F1175 = 9633
        const val F1501 = 12299
        const val F1847 = 15137
        const val F1961 = 16069
        const val F2053 = 16819
        const val F2562 = 20995
        const val F3072 = 25172

        /** Where in a block each number of the file belongs: from the corner outwards, back and forth. */
        val ORDER = intArrayOf(
            0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5,
            12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21, 28,
            35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51,
            58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63,
        )

        fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b
    }
}
