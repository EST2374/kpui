package dev.kpui

/**
 * The pixels of a still image as a platform's decoder gives them: [width] × [height], row after
 * row, ARGB premultiplied by alpha.
 */
internal class StillPixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * Decodes a still image file (here: a WebP of one frame, lossy or lossless, with or without
 * alpha): Skia and Android do it themselves, elsewhere it is [webpPixels]. Throws
 * [IllegalArgumentException] if it cannot.
 */
internal expect fun decodeStillPixels(bytes: ByteArray): StillPixels

/**
 * The frames of a WebP file (roadmap K17). The container is read here: the canvas, the loop
 * count and per frame its rectangle, its time and how it is laid over the picture before. A
 * frame's pixels are a WebP image of their own (VP8 with an ALPH chunk, or VP8L); each is
 * wrapped as a still file and handed to [decode] when the frame is first composed, so that
 * Skia and Android decode it where there is one of them.
 */
internal class WebpFrames(private val bytes: ByteArray, private val decode: (ByteArray) -> StillPixels) : AnimationFrames {
    override val width: Int
    override val height: Int
    override var loops = 0
        private set
    override var count = 0
        private set
    override var delays = IntArray(8)
        private set
    override val canvas: IntArray

    // Per frame: its rectangle, whether it is blended over what is there (or replaces it),
    // whether its rectangle is cleared once it was shown, and where its image chunks lie.
    private var lefts = IntArray(8)
    private var tops = IntArray(8)
    private var widths = IntArray(8)
    private var heights = IntArray(8)
    private var blends = BooleanArray(8)
    private var clears = BooleanArray(8)
    private var dataStarts = IntArray(8)
    private var dataEnds = IntArray(8)
    private var composed = -1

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
            if (size < 0 || body + size > end) {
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
        if (canvasW <= 0 || canvasH <= 0) fail("it has no size")
        if (canvasW > MAX_SIDE || canvasH > MAX_SIDE) fail("it is $canvasW × $canvasH pixels, more than $MAX_SIDE a side")
        if (count == 0) fail("it has no frame")
        width = canvasW
        height = canvasH
        canvas = IntArray(width * height)
    }

    private fun addFrame(left: Int, top: Int, w: Int, h: Int, duration: Int, flags: Int, from: Int, to: Int) {
        if (count == MAX_FRAMES) fail("it has more than $MAX_FRAMES frames")
        if (count == lefts.size) {
            val n = count * 2
            lefts = lefts.copyOf(n); tops = tops.copyOf(n); widths = widths.copyOf(n); heights = heights.copyOf(n)
            blends = blends.copyOf(n); clears = clears.copyOf(n); dataStarts = dataStarts.copyOf(n); dataEnds = dataEnds.copyOf(n)
            delays = delays.copyOf(n)
        }
        lefts[count] = left
        tops[count] = top
        widths[count] = w
        heights[count] = h
        // Browsers show a frame that asks for ten milliseconds or less for a tenth, as for GIF.
        delays[count] = if (duration <= 10) 100 else duration
        blends[count] = flags and 0x02 == 0
        clears[count] = flags and 0x01 != 0
        dataStarts[count] = from
        dataEnds[count] = to
        count++
    }

    override fun composeUpTo(index: Int) {
        if (index < composed) {
            canvas.fill(0)
            composed = -1
        }
        while (composed < index) {
            val next = composed + 1
            if (composed >= 0 && clears[composed]) fill(composed, 0)
            draw(next)
            composed = next
        }
    }

    private fun fill(frame: Int, argb: Int) {
        val right = minOf(width, lefts[frame] + widths[frame])
        val bottom = minOf(height, tops[frame] + heights[frame])
        for (y in tops[frame] until bottom) canvas.fill(argb, y * width + lefts[frame], y * width + right)
    }

    private fun draw(frame: Int) {
        val pixels = stillPixels?.also { stillPixels = null } ?: try {
            decode(still(dataStarts[frame], dataEnds[frame], widths[frame], heights[frame]))
        } catch (damaged: IllegalArgumentException) {
            // The first frame is decoded while the file is read and refuses it; a later one
            // that cannot be decoded leaves the picture as it was, as a damaged GIF does.
            if (frame == 0) throw damaged
            return
        }
        val left = lefts[frame]
        val top = tops[frame]
        val w = minOf(pixels.width, widths[frame], width - left)
        val h = minOf(pixels.height, heights[frame], height - top)
        val blend = blends[frame]
        for (y in 0 until h) {
            var from = y * pixels.width
            var to = (top + y) * width + left
            for (x in 0 until w) {
                val src = pixels.argb[from++]
                val a = src ushr 24
                canvas[to] = when {
                    !blend || a == 255 -> src
                    a == 0 -> canvas[to]
                    else -> over(src, canvas[to], 255 - a)
                }
                to++
            }
        }
    }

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
            if (size < 0 || at + 8 + size > to) break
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

    private fun fail(why: String): Nothing = throw IllegalArgumentException("This WebP cannot be read: $why")

    private fun u8(at: Int): Int = if (at < bytes.size) bytes[at].toInt() and 0xFF else fail("it ends too early")

    private fun u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

    private fun u24(at: Int): Int = u16(at) or (u8(at + 2) shl 16)

    private fun u32(at: Int): Int = u24(at) or (u8(at + 3) shl 24)

    private fun fourCc(at: Int): String = buildString(4) { for (i in 0 until 4) append(u8(at + i).toChar()) }

    companion object {
        const val MAX_SIDE = 4096
        const val MAX_FRAMES = 10_000

        /** Whether [bytes] begin as a WebP file does: `RIFF`, a size, `WEBP`. */
        fun isWebp(bytes: ByteArray): Boolean =
            bytes.size >= 12 && bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP"

        /** [src] laid over [dst], both premultiplied, where [keep] is 255 minus [src]'s alpha. */
        fun over(src: Int, dst: Int, keep: Int): Int {
            fun channel(shift: Int): Int {
                val s = (src ushr shift) and 0xFF
                val d = (dst ushr shift) and 0xFF
                return minOf(255, s + (d * keep + 127) / 255)
            }
            return (channel(24) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }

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
