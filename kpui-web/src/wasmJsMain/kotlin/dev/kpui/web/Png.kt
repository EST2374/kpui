package dev.kpui.web

/** Pixels as one `Int` each, `0xAARRGGBB` premultiplied, row after row. */
internal class Pixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * Decodes a PNG of 8 bits per channel (grey, grey and alpha, RGB, RGBA or a palette of up to 8
 * bits), not interlaced, at once: a page's own decoders answer later, and a glyph is wanted
 * while a frame is drawn. What is see-through (`tRNS`) is so, in a palette and as the one colour
 * that a grey or an RGB picture names. Null if [bytes] are not such a PNG, or one of more pixels
 * than a page should hold.
 */
internal fun decodePng(bytes: ByteArray): Pixels? {
    if (bytes.size < 8 || bytes[1] != 'P'.code.toByte() || bytes[2] != 'N'.code.toByte() || bytes[3] != 'G'.code.toByte()) return null
    var width = 0
    var height = 0
    var depth = 0
    var type = 0
    var interlaced = false
    var palette = ByteArray(0)
    var transparency = ByteArray(0)
    val data = ArrayList<ByteArray>()
    var at = 8
    while (at + 8 <= bytes.size) {
        val length = u32(bytes, at)
        val name = CharArray(4) { (bytes[at + 4 + it].toInt() and 0xFF).toChar() }.concatToString()
        val body = at + 8
        // A length from two thousand million on is a negative number here, and one of minus
        // twelve had the next chunk begin where this one does: a page that read such a file
        // never came back.
        if (length < 0 || length > bytes.size - body) return null
        when (name) {
            "IHDR" -> {
                if (length < 13) return null
                width = u32(bytes, body)
                height = u32(bytes, body + 4)
                depth = bytes[body + 8].toInt() and 0xFF
                type = bytes[body + 9].toInt() and 0xFF
                interlaced = bytes[body + 12].toInt() != 0
            }
            "PLTE" -> palette = bytes.copyOfRange(body, body + length)
            "tRNS" -> transparency = bytes.copyOfRange(body, body + length)
            "IDAT" -> data.add(bytes.copyOfRange(body, body + length))
            "IEND" -> break
        }
        at = body + length + 4
    }
    val channels = when (type) {
        0 -> 1
        2 -> 3
        3 -> 1
        4 -> 2
        6 -> 4
        else -> return null
    }
    if (interlaced || width <= 0 || height <= 0) return null
    if (depth != 8 && !(type == 3 && depth in intArrayOf(1, 2, 4))) return null
    val compressed = ByteArray(data.sumOf { it.size })
    var offset = 0
    for (part in data) { part.copyInto(compressed, offset); offset += part.size }
    // As many as kpui-core takes in a JPEG or a WebP. Below it, what is worked out from the size
    // here fits its numbers.
    if (width.toLong() * height > MOST_PIXELS) return null
    val bitsPerPixel = channels * depth
    val rowSize = (width.toLong() * bitsPerPixel + 7) / 8
    val rawSize = (rowSize + 1) * height
    // The header can claim any size, and the page ends for good when it asks for more memory
    // than there is. What the data can become says how much the picture really has: deflate
    // makes at most 1032 bytes of one.
    if (rawSize > MOST_OF_A_BYTE * compressed.size + 1024) return null
    val stride = rowSize.toInt()
    val raw = ByteArray(rawSize.toInt())
    // The zlib stream: two header bytes, then deflate.
    if (compressed.size < 2 || Inflater(compressed, 2, raw).inflate() < raw.size) return null

    // Undo the filters, a row at a time, in place.
    val step = maxOf(1, bitsPerPixel / 8)
    for (y in 0 until height) {
        val row = y * (stride + 1) + 1
        val above = row - (stride + 1)
        val filter = raw[row - 1].toInt()
        for (x in 0 until stride) {
            val a = if (x >= step) raw[row + x - step].toInt() and 0xFF else 0
            val b = if (y > 0) raw[above + x].toInt() and 0xFF else 0
            val c = if (x >= step && y > 0) raw[above + x - step].toInt() and 0xFF else 0
            val value = raw[row + x].toInt() and 0xFF
            raw[row + x] = (value + when (filter) {
                1 -> a
                2 -> b
                3 -> (a + b) ushr 1
                4 -> {
                    val p = a + b - c
                    val pa = kotlin.math.abs(p - a)
                    val pb = kotlin.math.abs(p - b)
                    val pc = kotlin.math.abs(p - c)
                    if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                }
                else -> 0
            }).toByte()
        }
    }

    // The one colour that is clear in a picture without alpha: two bytes a channel, of which one of
    // 8 bits has the lower. A chunk of another length says nothing, as libpng takes it.
    val clear = when {
        type == 0 && transparency.size == 2 -> (transparency[1].toInt() and 0xFF) * 0x010101
        type == 2 && transparency.size == 6 ->
            ((transparency[1].toInt() and 0xFF) shl 16) or ((transparency[3].toInt() and 0xFF) shl 8) or (transparency[5].toInt() and 0xFF)
        else -> -1
    }
    val argb = IntArray(width * height)
    for (y in 0 until height) {
        val row = y * (stride + 1) + 1
        for (x in 0 until width) {
            var r: Int
            var g: Int
            var b: Int
            var alpha = 255
            fun byte(i: Int) = raw[row + i].toInt() and 0xFF
            when (type) {
                0 -> { r = byte(x); g = r; b = r }
                4 -> { r = byte(2 * x); g = r; b = r; alpha = byte(2 * x + 1) }
                2 -> { r = byte(3 * x); g = byte(3 * x + 1); b = byte(3 * x + 2) }
                6 -> { r = byte(4 * x); g = byte(4 * x + 1); b = byte(4 * x + 2); alpha = byte(4 * x + 3) }
                else -> {
                    val bit = x * depth
                    val index = (byte(bit / 8) shr (8 - depth - bit % 8)) and ((1 shl depth) - 1)
                    if (3 * index + 2 >= palette.size) return null
                    r = palette[3 * index].toInt() and 0xFF
                    g = palette[3 * index + 1].toInt() and 0xFF
                    b = palette[3 * index + 2].toInt() and 0xFF
                    if (index < transparency.size) alpha = transparency[index].toInt() and 0xFF
                }
            }
            if ((r shl 16) or (g shl 8) or b == clear) alpha = 0
            if (alpha < 255) {
                r = (r * alpha + 127) / 255
                g = (g * alpha + 127) / 255
                b = (b * alpha + 127) / 255
            }
            argb[y * width + x] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    return Pixels(width, height, argb)
}

// How many bytes deflate can make of one at most (zlib's technical details: 1032 to 1).
private const val MOST_OF_A_BYTE = 1032L

// The most pixels of a picture that is read, 8192 by 8192.
private const val MOST_PIXELS = 1L shl 26

private fun u32(bytes: ByteArray, at: Int): Int =
    ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
        ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

/**
 * A deflate decoder (RFC 1951) in the manner of zlib's `puff`: canonical Huffman codes decoded
 * by counting codes of each length. Small rather than fast; PNGs of glyphs are small.
 */
private class Inflater(private val input: ByteArray, private var position: Int, private val output: ByteArray) {
    private var bitBuffer = 0
    private var bitCount = 0
    private var written = 0

    class Huffman(val counts: IntArray, val symbols: IntArray)

    /** Decodes into the output; returns how many bytes were written, or -1 if the stream is broken. */
    fun inflate(): Int {
        try {
            do {
                val last = bits(1)
                when (bits(2)) {
                    0 -> stored()
                    1 -> codes(FIXED_LENGTHS, FIXED_DISTANCES)
                    2 -> dynamic()
                    else -> return -1
                }
            } while (last == 0 && written < output.size)
        } catch (_: IndexOutOfBoundsException) {
            return -1
        }
        return written
    }

    private fun bits(need: Int): Int {
        var value = bitBuffer
        while (bitCount < need) {
            value = value or ((input[position++].toInt() and 0xFF) shl bitCount)
            bitCount += 8
        }
        bitBuffer = value ushr need
        bitCount -= need
        return value and ((1 shl need) - 1)
    }

    private fun stored() {
        bitBuffer = 0
        bitCount = 0
        val length = (input[position].toInt() and 0xFF) or ((input[position + 1].toInt() and 0xFF) shl 8)
        position += 4
        input.copyInto(output, written, position, position + length)
        position += length
        written += length
    }

    private fun decode(code: Huffman): Int {
        var value = 0
        var first = 0
        var index = 0
        for (length in 1 until 16) {
            value = value or bits(1)
            val count = code.counts[length]
            if (value - count < first) return code.symbols[index + (value - first)]
            index += count
            first += count
            first = first shl 1
            value = value shl 1
        }
        throw IndexOutOfBoundsException()
    }

    private fun codes(lengths: Huffman, distances: Huffman) {
        while (true) {
            var symbol = decode(lengths)
            if (symbol < 256) {
                output[written++] = symbol.toByte()
            } else if (symbol == 256) {
                return
            } else {
                symbol -= 257
                if (symbol >= 29) throw IndexOutOfBoundsException()
                val length = LENGTH_BASE[symbol] + bits(LENGTH_EXTRA[symbol])
                val d = decode(distances)
                if (d >= 30) throw IndexOutOfBoundsException()
                val distance = DISTANCE_BASE[d] + bits(DISTANCE_EXTRA[d])
                if (distance > written) throw IndexOutOfBoundsException()
                repeat(length) {
                    output[written] = output[written - distance]
                    written++
                }
            }
        }
    }

    private fun dynamic() {
        val lengthCount = bits(5) + 257
        val distanceCount = bits(5) + 1
        val codeCount = bits(4) + 4
        val lengths = IntArray(320)
        for (i in 0 until codeCount) lengths[ORDER[i]] = bits(3)
        val lengthCode = build(lengths, 0, 19)
        var index = 0
        while (index < lengthCount + distanceCount) {
            var symbol = decode(lengthCode)
            if (symbol < 16) {
                lengths[index++] = symbol
            } else {
                var repeat: Int
                var value = 0
                when (symbol) {
                    16 -> { value = lengths[index - 1]; repeat = 3 + bits(2) }
                    17 -> repeat = 3 + bits(3)
                    else -> repeat = 11 + bits(7)
                }
                while (repeat-- > 0) lengths[index++] = value
            }
        }
        codes(build(lengths, 0, lengthCount), build(lengths, lengthCount, distanceCount))
    }

    companion object {
        val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
        val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
        val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
        val DISTANCE_BASE = intArrayOf(
            1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769,
            1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
        )
        val DISTANCE_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)

        private fun build(lengths: IntArray, from: Int, count: Int): Huffman {
            val counts = IntArray(16)
            for (i in 0 until count) counts[lengths[from + i]]++
            val offsets = IntArray(16)
            for (length in 1 until 15) offsets[length + 1] = offsets[length] + counts[length]
            val symbols = IntArray(count)
            for (i in 0 until count) if (lengths[from + i] != 0) symbols[offsets[lengths[from + i]]++] = i
            return Huffman(counts.also { it[0] = 0 }, symbols)
        }

        val FIXED_LENGTHS: Huffman = build(IntArray(288) { if (it < 144) 8 else if (it < 256) 9 else if (it < 280) 7 else 8 }, 0, 288)
        val FIXED_DISTANCES: Huffman = build(IntArray(30) { 5 }, 0, 30)
    }
}
