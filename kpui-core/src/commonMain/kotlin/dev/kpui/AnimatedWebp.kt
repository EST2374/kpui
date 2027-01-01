package dev.kpui

/**
 * The frames of a WebP file (roadmap K17). The container is read here: the canvas, the loop
 * count and per frame its rectangle, its time and how it is laid over the picture before. A
 * frame's pixels are a WebP image of their own (VP8 with an ALPH chunk, or VP8L); each is
 * wrapped as a still file and handed to [decode] when the frame is first composed, so that
 * Skia and Android decode it where there is one of them.
 */
internal class WebpFrames(private val bytes: ByteArray, private val decode: (ByteArray) -> StillPixels) : LaidFrames() {
    // Per frame: where its image chunks lie.
    private var dataStarts = IntArray(8)
    private var dataEnds = IntArray(8)

    // A still file's pixels, decoded once to learn its size and kept for its one frame.
    private var stillPixels: StillPixels? = null

    init {
        if (!isWebp(bytes)) fail("it does not start as a WebP does")
        // The RIFF size counts from the 8th byte; a file that is longer has bytes after it,
        // one that is shorter was cut off and is read as far as it goes.
        val end = minOf(bytes.size, 8 + u32(4))
        var at = 12
        var canvasW = 0
        var canvasH = 0
        var animated = false
        var stillFrom = -1
        while (at + 8 <= end) {
            val tag = fourCc(at)
            val size = u32(at + 4)
            val body = at + 8
            // Told by what is left: a sum with a size near 2^31 would be below zero, and fit.
            if (size < 0 || size > end - body) {
                if (count > 0) break
                fail("it ends inside its $tag chunk")
            }
            when (tag) {
                "VP8X" -> {
                    if (size < 10) fail("its VP8X chunk is too short")
                    animated = u8(body) and 0x02 != 0
                    canvasW = u24(body + 4) + 1
                    canvasH = u24(body + 7) + 1
                }
                "ANIM" -> if (size >= 6) loops = u16(body + 4)
                "ANMF" -> {
                    if (size < 16) fail("a frame's ANMF chunk is too short")
                    addFrame(
                        left = u24(body) * 2,
                        top = u24(body + 3) * 2,
                        w = u24(body + 6) + 1,
                        h = u24(body + 9) + 1,
                        duration = u24(body + 12),
                        flags = u8(body + 15),
                        from = body + 16,
                        to = body + size,
                    )
                }
                // A still file: its image chunks are the one frame, ALPH before VP8 if there is one.
                "ALPH", "VP8 ", "VP8L" -> if (!animated && stillFrom < 0) stillFrom = at
            }
            at = body + size + (size and 1)
        }
        if (!animated) {
            if (stillFrom < 0) fail("it has no image in it")
            // The size of a still file comes from its bitstream, which the decoder reads; the
            // canvas is that of the first decoding, so it is decoded once here.
            val pixels = decode(still(stillFrom, end, 0, 0))
            canvasW = pixels.width
            canvasH = pixels.height
            addFrame(0, 0, canvasW, canvasH, 0, 0x02, stillFrom, end)
            stillPixels = pixels
            loops = 1
        }
        makeCanvas(canvasW, canvasH)
        if (count == 0) fail("it has no frame")
    }

    private fun addFrame(left: Int, top: Int, w: Int, h: Int, duration: Int, flags: Int, from: Int, to: Int) {
        val index = count
        addFrame(left, top, w, h, duration, blend = flags and 0x02 == 0, after = if (flags and 0x01 != 0) CLEAR else KEEP)
        if (index == dataStarts.size) {
            dataStarts = dataStarts.copyOf(index * 2)
            dataEnds = dataEnds.copyOf(index * 2)
        }
        dataStarts[index] = from
        dataEnds[index] = to
    }

    override fun pixelsOf(index: Int): StillPixels = stillPixels?.also { stillPixels = null }
        ?: decode(still(dataStarts[index], dataEnds[index], frameWidth(index), frameHeight(index)))

    /**
     * The image chunks between [from] and [to] as a still WebP file of their own: an ALPH chunk
     * needs a VP8X chunk before it that says so, with the frame's size ([w] × [h]).
     */
    private fun still(from: Int, to: Int, w: Int, h: Int): ByteArray {
        var alph = -1
        var image = -1
        var at = from
        while (at + 8 <= to) {
            val size = u32(at + 4)
            if (size < 0 || size > to - at - 8) break
            when (fourCc(at)) {
                "ALPH" -> if (alph < 0) alph = at
                "VP8 ", "VP8L" -> if (image < 0) image = at
            }
            at += 8 + size + (size and 1)
        }
        if (image < 0) fail("a frame has no image in it")
        val imageLength = chunkLength(image)
        val alphLength = if (alph >= 0 && fourCc(image) == "VP8 ") chunkLength(alph) else 0
        val extended = alphLength > 0
        val total = 12 + (if (extended) 18 else 0) + alphLength + imageLength
        val out = ByteArray(total)
        "RIFF".encodeInto(out, 0)
        putU32(out, 4, total - 8)
        "WEBP".encodeInto(out, 8)
        var put = 12
        if (extended) {
            "VP8X".encodeInto(out, put)
            putU32(out, put + 4, 10)
            out[put + 8] = 0x10
            // The frame's size, which a lossy frame's own bitstream says again.
            val ww = if (w > 0) w else u16(image + 14) and 0x3FFF
            val hh = if (h > 0) h else u16(image + 16) and 0x3FFF
            putU24(out, put + 12, ww - 1)
            putU24(out, put + 15, hh - 1)
            put += 18
            bytes.copyInto(out, put, alph, alph + alphLength)
            put += alphLength
        }
        bytes.copyInto(out, put, image, image + imageLength)
        return out
    }

    // A chunk's header, body and pad byte, cut at the end of the file.
    private fun chunkLength(at: Int): Int {
        val size = u32(at + 4)
        return minOf(8 + size + (size and 1), bytes.size - at)
    }

    override fun fail(why: String): Nothing = throw IllegalArgumentException("This WebP cannot be read: $why")

    private fun u8(at: Int): Int = if (at < bytes.size) bytes[at].toInt() and 0xFF else fail("it ends too early")

    private fun u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

    private fun u24(at: Int): Int = u16(at) or (u8(at + 2) shl 16)

    private fun u32(at: Int): Int = u24(at) or (u8(at + 3) shl 24)

    private fun fourCc(at: Int): String = buildString(4) { for (i in 0 until 4) append(u8(at + i).toChar()) }

    companion object {
        /** Whether [bytes] begin as a WebP file does: `RIFF`, a size, `WEBP`. */
        fun isWebp(bytes: ByteArray): Boolean =
            bytes.size >= 12 && bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP"

        private fun String.encodeInto(out: ByteArray, at: Int) {
            for (i in indices) out[at + i] = this[i].code.toByte()
        }

        private fun putU24(out: ByteArray, at: Int, value: Int) {
            out[at] = value.toByte()
            out[at + 1] = (value shr 8).toByte()
            out[at + 2] = (value shr 16).toByte()
        }

        private fun putU32(out: ByteArray, at: Int, value: Int) {
            putU24(out, at, value)
            out[at + 3] = (value shr 24).toByte()
        }
    }
}
