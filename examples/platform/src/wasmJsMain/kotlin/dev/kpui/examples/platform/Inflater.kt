// A zlib stream is unpacked here in Kotlin: the browser's own DecompressionStream answers later,
// and what the apps unpack this way is small (a weather service's grid of numbers).
package dev.kpui.examples.platform

/** What [Inflater] throws for bytes that are no packed stream. */
class DataFormatException(message: String? = null) : Exception(message)

/**
 * Unpacks a zlib stream (RFC 1950 around RFC 1951), as Java's does for the calls the apps make:
 * without the zlib part around it for [nowrap], as a file in an archive has it:
 * the whole stream with one [setInput], then [inflate] until it returns nothing more.
 *
 * The decoder is in the manner of zlib's `puff`: canonical Huffman codes decoded by counting the
 * codes of each length. Small rather than fast.
 */
class Inflater(private val nowrap: Boolean = false) {
    private var input = ByteArray(0)
    private var position = 0
    private var end = 0
    private var bitBuffer = 0
    private var bitCount = 0
    private var output = ByteArray(0)
    private var written = 0
    private var given = 0
    private var done = false
    private var whole = false

    /** The packed bytes: [length] of [input] from [offset] on. */
    fun setInput(input: ByteArray, offset: Int, length: Int) {
        this.input = input
        position = offset
        end = offset + length
        output = ByteArray(maxOf(64, length * 4))
        written = 0
        given = 0
        done = false
        whole = false
    }

    /** Whether the stream was unpacked to its end; not so for one that was cut short. */
    fun finished(): Boolean = whole && given == written

    /**
     * Puts up to [length] unpacked bytes into [output] from [offset] on and returns how many: 0 at
     * the stream's end, and where the input ends before its stream does. Throws
     * [DataFormatException] for a stream that is damaged.
     */
    fun inflate(output: ByteArray, offset: Int, length: Int): Int {
        if (!done) {
            done = true
            try {
                unpack()
                whole = true
            } catch (e: IndexOutOfBoundsException) {
                // The input ran out: what was unpacked up to there is handed on, as Java does.
            }
        }
        val count = minOf(length, written - given)
        this.output.copyInto(output, offset, given, given + count)
        given += count
        return count
    }

    /** Lets go of what it holds. */
    fun end() {
        input = ByteArray(0)
        output = ByteArray(0)
        position = 0
        end = 0
        written = 0
        given = 0
    }

    private fun unpack() {
        if (!nowrap) {
            val method = byte()
            val flags = byte()
            if (method and 0x0F != 8 || (method * 256 + flags) % 31 != 0) throw DataFormatException("incorrect header check")
            if (flags and 0x20 != 0) throw DataFormatException("a preset dictionary")
        }
        do {
            val last = bits(1)
            when (bits(2)) {
                0 -> stored()
                1 -> codes(FIXED_LENGTHS, FIXED_DISTANCES)
                2 -> dynamic()
                else -> throw DataFormatException("invalid block type")
            }
        } while (last == 0)
        if (nowrap) return
        // Behind the last block, from the next whole byte on: Adler-32 of what was unpacked.
        bitBuffer = 0
        bitCount = 0
        var a = 1
        var b = 0
        for (i in 0 until written) {
            a = (a + (output[i].toInt() and 0xFF)) % 65521
            b = (b + a) % 65521
        }
        val sum = (byte() shl 24) or (byte() shl 16) or (byte() shl 8) or byte()
        if (sum != ((b shl 16) or a)) throw DataFormatException("incorrect data check")
    }

    private fun byte(): Int {
        if (position >= end) throw IndexOutOfBoundsException()
        return input[position++].toInt() and 0xFF
    }

    private fun put(value: Byte) {
        if (written == output.size) output = output.copyOf(output.size * 2)
        output[written++] = value
    }

    private fun bits(need: Int): Int {
        var value = bitBuffer
        while (bitCount < need) {
            value = value or (byte() shl bitCount)
            bitCount += 8
        }
        bitBuffer = value ushr need
        bitCount -= need
        return value and ((1 shl need) - 1)
    }

    private fun stored() {
        bitBuffer = 0
        bitCount = 0
        val length = byte() or (byte() shl 8)
        val inverse = byte() or (byte() shl 8)
        if (length != inverse.inv() and 0xFFFF) throw DataFormatException("invalid stored block lengths")
        repeat(length) { put(byte().toByte()) }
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
        throw DataFormatException("invalid code")
    }

    private fun codes(lengths: Huffman, distances: Huffman) {
        while (true) {
            var symbol = decode(lengths)
            if (symbol < 256) {
                put(symbol.toByte())
            } else if (symbol == 256) {
                return
            } else {
                symbol -= 257
                if (symbol >= 29) throw DataFormatException("invalid literal/length code")
                val length = LENGTH_BASE[symbol] + bits(LENGTH_EXTRA[symbol])
                val d = decode(distances)
                if (d >= 30) throw DataFormatException("invalid distance code")
                val distance = DISTANCE_BASE[d] + bits(DISTANCE_EXTRA[d])
                if (distance > written) throw DataFormatException("invalid distance too far back")
                repeat(length) { put(output[written - distance]) }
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
            val symbol = decode(lengthCode)
            if (symbol < 16) {
                lengths[index++] = symbol
            } else {
                var repeat: Int
                var value = 0
                when (symbol) {
                    16 -> {
                        if (index == 0) throw DataFormatException("invalid bit length repeat")
                        value = lengths[index - 1]
                        repeat = 3 + bits(2)
                    }
                    17 -> repeat = 3 + bits(3)
                    else -> repeat = 11 + bits(7)
                }
                if (index + repeat > lengthCount + distanceCount) throw DataFormatException("invalid bit length repeat")
                while (repeat-- > 0) lengths[index++] = value
            }
        }
        codes(build(lengths, 0, lengthCount), build(lengths, lengthCount, distanceCount))
    }

    private class Huffman(val counts: IntArray, val symbols: IntArray)

    private companion object {
        val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
        val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
        val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
        val DISTANCE_BASE = intArrayOf(
            1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769,
            1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
        )
        val DISTANCE_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)

        fun build(lengths: IntArray, from: Int, count: Int): Huffman {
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

actual fun unpacked(bytes: ByteArray, most: Int): ByteArray {
    // The browser unpacks what a server packs with gzip before the page sees it.
    if (isGzip(bytes)) throw IOException("A page cannot unpack gzip")
    val inflater = Inflater()
    inflater.setInput(bytes, 0, bytes.size)
    var out = ByteArray(maxOf(64, bytes.size * 4))
    var size = 0
    try {
        while (true) {
            if (size == out.size) out = out.copyOf(out.size * 2)
            val count = inflater.inflate(out, size, out.size - size)
            if (count == 0) break
            size += count
            if (size > most) throw IOException("More than $most bytes")
        }
    } catch (e: DataFormatException) {
        throw IOException(e.message, e)
    }
    if (!inflater.finished()) throw IOException("A packed stream that ends early")
    return out.copyOf(size)
}
