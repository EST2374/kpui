package dev.kpui

/**
 * The frames of an animated PNG (roadmap K17), as the PNG specification's third edition has
 * them. The chunks are read here: how often it plays and per frame its rectangle, its time and
 * how it is laid over the picture before. A frame's pixels are a PNG image without its header;
 * each is wrapped as a still file and handed to [decode] when the frame is first composed, so
 * the codec stays the platform's.
 *
 * The picture that viewers without animation show (`IDAT`) is a frame only if the file says so;
 * in a file without animation it is the one frame.
 */
internal class PngFrames(private val bytes: ByteArray, private val decode: (ByteArray) -> StillPixels) : LaidFrames() {
    // Where the header's body lies, and the chunks that say how the pixels are to be read.
    private val header = SIGNATURE.size + 8
    private val shared = ArrayList<Int>()

    // Per frame: where its first data chunk starts and its last one ends.
    private var dataStarts = IntArray(8)
    private var dataEnds = IntArray(8)

    init {
        if (!isPng(bytes)) fail("it does not start as a PNG does")
        if (bytes.size < header + 17 || !isChunk(header - 8, "IHDR") || u32(header - 8) != 13) fail("it has no header")
        makeCanvas(u32(header), u32(header + 4))
        loops = 1
        readChunks(header + 17)
    }

    private fun readChunks(from: Int) {
        var at = from
        // How many frames the file says it has; 0 is a still file.
        var frames = 0
        var still = -1
        var stillEnd = -1
        // The number the next frame or piece of a frame must have.
        var sequence = 0
        // Whether the frame added last has all its data: only what follows it says so.
        var whole = true
        while (true) {
            if (at + 12 > bytes.size) {
                whole = false
                break
            }
            val size = u32(at)
            val body = at + 8
            if (size < 0 || size > bytes.size - body - 4) {
                if (stillEnd < 0 && dataEnds[0] == 0) fail("it ends before its first picture is whole")
                whole = false
                break
            }
            val end = body + size + 4
            when {
                isChunk(at, "acTL") -> if (still < 0 && size >= 8) {
                    frames = u32(body)
                    // A number that is none, as other readers take it: a still file.
                    if (frames <= 0) frames = 0 else loops = maxOf(0, u32(body + 4))
                }
                isChunk(at, "fcTL") -> if (frames > 0) {
                    if (count == frames) break
                    // Frames out of order, or outside the picture: the file ends before them.
                    if (size < 26 || u32(body) != sequence++ || !readFrame(body)) {
                        if (count == 0) fail("its first frame is damaged")
                        break
                    }
                }
                isChunk(at, "IDAT") -> {
                    if (still < 0) still = at
                    stillEnd = end
                    if (count == 1) data(at, end)
                }
                isChunk(at, "fdAT") -> if (count > 0) {
                    if (size < 4 || u32(body) != sequence++) {
                        whole = false
                        break
                    }
                    data(at, end)
                }
                isChunk(at, "IEND") -> break
                still < 0 && SHARED.any { isChunk(at, it) } -> shared.add(at)
            }
            at = end
        }
        // A frame that was cut off is left out, unless it is all there is: then the decoder says.
        if (count > 1 && (!whole || dataEnds[count - 1] == 0)) dropLastFrame()
        if (count == 0) {
            if (still < 0) fail("it has no picture in it")
            loops = 1
            addFrame(0, 0, width, height, 0, blend = false, after = KEEP)
            data(still, stillEnd)
        }
        if (dataEnds[0] == 0) fail("its first frame has no picture in it")
    }

    /** Adds the frame that the `fcTL` chunk with its body at [body] tells of; false if it cannot be. */
    private fun readFrame(body: Int): Boolean {
        val w = u32(body + 4)
        val h = u32(body + 8)
        val left = u32(body + 12)
        val top = u32(body + 16)
        if (w <= 0 || h <= 0 || left < 0 || top < 0 || w > width - left || h > height - top) return false
        // A time is a fraction of a second, of a hundredth if it does not say of what.
        val parts = u16(body + 22)
        val millis = u16(body + 20) * 1000 / if (parts == 0) 100 else parts
        val after = u8(body + 24)
        addFrame(left, top, w, h, millis, blend = u8(body + 25) == 1, after = if (after in CLEAR..TAKE_BACK) after else KEEP)
        if (count > dataStarts.size) {
            dataStarts = dataStarts.copyOf(count * 2)
            dataEnds = dataEnds.copyOf(count * 2)
        }
        return true
    }

    /** The chunk from [from] to [to] holds data of the frame added last. */
    private fun data(from: Int, to: Int) {
        val index = count - 1
        if (dataEnds[index] == 0) dataStarts[index] = from
        dataEnds[index] = to
    }

    override fun pixelsOf(index: Int): StillPixels = decode(still(index))

    /** Frame [index] as a still PNG of its own: the file's header with the frame's size, and its data as `IDAT`. */
    private fun still(index: Int): ByteArray {
        var total = SIGNATURE.size + 25 + 12
        for (at in shared) total += u32(at) + 12
        eachData(index) { _, size -> total += size + 12 }
        val out = ByteArray(total)
        SIGNATURE.copyInto(out)
        var put = SIGNATURE.size
        put = putChunk(out, put, "IHDR", header, 13)
        putU32(out, header, frameWidth(index))
        putU32(out, header + 4, frameHeight(index))
        putU32(out, header + 13, crc32(out, header - 4, header + 13))
        for (at in shared) {
            val whole = u32(at) + 12
            bytes.copyInto(out, put, at, at + whole)
            put += whole
        }
        eachData(index) { from, size -> put = putChunk(out, put, "IDAT", from, size) }
        putChunk(out, put, "IEND", 0, 0)
        return out
    }

    /** Calls [use] with where the compressed bytes of each data chunk of frame [index] start and how many they are. */
    private inline fun eachData(index: Int, use: (Int, Int) -> Unit) {
        var at = dataStarts[index]
        while (at < dataEnds[index]) {
            val size = u32(at)
            if (isChunk(at, "IDAT")) use(at + 8, size)
            // Its number comes first.
            if (isChunk(at, "fdAT")) use(at + 12, size - 4)
            at += size + 12
        }
    }

    /** Writes a chunk with [size] of the file's bytes from [from] on into [out] at [at]; gives the place after it. */
    private fun putChunk(out: ByteArray, at: Int, type: String, from: Int, size: Int): Int {
        putU32(out, at, size)
        for (i in 0 until 4) out[at + 4 + i] = type[i].code.toByte()
        bytes.copyInto(out, at + 8, from, from + size)
        putU32(out, at + 8 + size, crc32(out, at + 4, at + 8 + size))
        return at + 12 + size
    }

    private fun isChunk(at: Int, type: String): Boolean {
        for (i in 0 until 4) if (u8(at + 4 + i) != type[i].code) return false
        return true
    }

    override fun fail(why: String): Nothing = throw IllegalArgumentException("This PNG cannot be read: $why")

    private fun u8(at: Int): Int = bytes[at].toInt() and 0xFF

    private fun u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)

    // A number above 2^31 comes out negative; the format allows none.
    private fun u32(at: Int): Int = (u16(at) shl 16) or u16(at + 2)

    companion object {
        private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        // The palette, what is clear, and the colour space hold for every frame.
        private val SHARED = arrayOf("PLTE", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "sBIT", "cICP")

        /** Whether [bytes] begin as every PNG does. */
        fun isPng(bytes: ByteArray): Boolean = bytes.size >= SIGNATURE.size && SIGNATURE.indices.all { bytes[it] == SIGNATURE[it] }

        /**
         * Whether the PNG that starts with [head] says that it has more than one frame, which
         * it does before its picture (`acTL` before `IDAT`). If [head] ends before either, it may.
         */
        fun mayMove(head: ByteArray): Boolean {
            fun u32(at: Int): Int = (0 until 4).fold(0) { sum, i -> (sum shl 8) or (head[at + i].toInt() and 0xFF) }
            var at = SIGNATURE.size
            while (at + 12 <= head.size) {
                when (head.decodeToString(at + 4, at + 8)) {
                    "acTL" -> return u32(at + 8) > 1
                    "IDAT" -> return false
                }
                val size = u32(at)
                if (size < 0 || size > head.size - at - 12) return true
                at += size + 12
            }
            return true
        }

        private fun putU32(out: ByteArray, at: Int, value: Int) {
            for (i in 0 until 4) out[at + i] = (value shr (24 - 8 * i)).toByte()
        }

        private val CRC = IntArray(256) { n ->
            var c = n
            repeat(8) { c = if (c and 1 != 0) 0xEDB88320.toInt() xor (c ushr 1) else c ushr 1 }
            c
        }

        /** The sum that ends a PNG chunk, over [from] until [to] of [data]. */
        internal fun crc32(data: ByteArray, from: Int, to: Int): Int {
            var c = -1
            for (i in from until to) c = CRC[(c xor data[i].toInt()) and 0xFF] xor (c ushr 8)
            return c.inv()
        }
    }
}
