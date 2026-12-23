package dev.kpui

/**
 * The pixels of a still image as a platform's decoder gives them: [width] × [height], row after
 * row, ARGB premultiplied by alpha.
 */
internal class StillPixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * Decodes a still image file (a WebP or PNG of one frame, with or without alpha): Skia and
 * Android do it themselves, elsewhere a WebP is read by [webpPixels] and a PNG by the decoder
 * installed there. Throws [IllegalArgumentException] if it cannot.
 */
internal expect fun decodeStillPixels(bytes: ByteArray): StillPixels

/** The pixels of an [image] that a platform keeps as RGBA bytes, premultiplied, row after row. */
internal fun stillPixelsOf(image: Image): StillPixels {
    val rgba = image.platformImage as? ByteArray ?: throw IllegalArgumentException("The image decoder gave no pixels")
    val argb = IntArray(image.width * image.height) { i ->
        ((rgba[i * 4].toInt() and 0xFF) shl 16) or ((rgba[i * 4 + 1].toInt() and 0xFF) shl 8) or
            (rgba[i * 4 + 2].toInt() and 0xFF) or ((rgba[i * 4 + 3].toInt() and 0xFF) shl 24)
    }
    return StillPixels(image.width, image.height, argb)
}

/**
 * Frames that are pictures of their own, laid one over the other, as animated WebPs and PNGs
 * have them: a file's reader calls [addFrame] for each and gives its pixels in [pixelsOf], and
 * here the canvas is moved on from frame to frame.
 */
internal abstract class LaidFrames : AnimationFrames {
    final override var width = 0
        private set
    final override var height = 0
        private set
    final override var loops = 0
        protected set
    final override var count = 0
        private set
    final override var delays = IntArray(8)
        private set
    final override var canvas = IntArray(0)
        private set

    // Per frame: its rectangle, whether it is blended over what is there (or replaces it), and
    // what becomes of its rectangle once it was shown.
    private var lefts = IntArray(8)
    private var tops = IntArray(8)
    private var widths = IntArray(8)
    private var heights = IntArray(8)
    private var blends = BooleanArray(8)
    private var afters = ByteArray(8)
    private var composed = -1

    // The whole canvas as it was before a frame that is taken back again.
    private var kept: IntArray? = null

    /** The pixels of frame [index]; an [IllegalArgumentException] says that they cannot be decoded. */
    protected abstract fun pixelsOf(index: Int): StillPixels

    /** Refuses the file, [why] in words. */
    protected abstract fun fail(why: String): Nothing

    /** Sets the size of the picture, once it is known, and makes the canvas. */
    protected fun makeCanvas(w: Int, h: Int) {
        if (w <= 0 || h <= 0) fail("it has no size")
        if (w > MAX_SIDE || h > MAX_SIDE) fail("it is $w × $h pixels, more than $MAX_SIDE a side")
        width = w
        height = h
        canvas = IntArray(w * h)
    }

    /** Adds a frame shown for [millis], with [after] one of [KEEP], [CLEAR] and [TAKE_BACK]. */
    protected fun addFrame(left: Int, top: Int, w: Int, h: Int, millis: Int, blend: Boolean, after: Int) {
        if (count == MAX_FRAMES) fail("it has more than $MAX_FRAMES frames")
        if (count == lefts.size) {
            val n = count * 2
            lefts = lefts.copyOf(n); tops = tops.copyOf(n); widths = widths.copyOf(n); heights = heights.copyOf(n)
            blends = blends.copyOf(n); afters = afters.copyOf(n); delays = delays.copyOf(n)
        }
        lefts[count] = left
        tops[count] = top
        widths[count] = w
        heights[count] = h
        // Browsers show a frame that asks for ten milliseconds or less for a tenth, as for GIF.
        delays[count] = if (millis <= 10) 100 else millis
        blends[count] = blend
        afters[count] = after.toByte()
        count++
    }

    /** Leaves out the frame added last. */
    protected fun dropLastFrame() {
        count--
    }

    protected fun frameWidth(index: Int): Int = widths[index]

    protected fun frameHeight(index: Int): Int = heights[index]

    final override fun composeUpTo(index: Int) {
        if (index < composed) {
            canvas.fill(0)
            composed = -1
        }
        while (composed < index) {
            val next = composed + 1
            if (composed >= 0) when (afters[composed].toInt()) {
                CLEAR -> clear(composed)
                TAKE_BACK -> kept?.copyInto(canvas)
            }
            if (afters[next].toInt() == TAKE_BACK) {
                val copy = kept ?: IntArray(canvas.size).also { kept = it }
                canvas.copyInto(copy)
            }
            draw(next)
            composed = next
        }
    }

    private fun clear(frame: Int) {
        val right = minOf(width, lefts[frame] + widths[frame])
        val bottom = minOf(height, tops[frame] + heights[frame])
        if (lefts[frame] >= right) return
        for (y in tops[frame] until bottom) canvas.fill(0, y * width + lefts[frame], y * width + right)
    }

    private fun draw(frame: Int) {
        val pixels = try {
            pixelsOf(frame)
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

    companion object {
        const val MAX_SIDE = 4096
        const val MAX_FRAMES = 10_000

        /** The frame's rectangle stays as it is. */
        const val KEEP = 0

        /** It is cleared to nothing. */
        const val CLEAR = 1

        /** It becomes again what it was before the frame. */
        const val TAKE_BACK = 2

        /** [src] laid over [dst], both premultiplied, where [keep] is 255 minus [src]'s alpha. */
        fun over(src: Int, dst: Int, keep: Int): Int {
            fun channel(shift: Int): Int {
                val s = (src ushr shift) and 0xFF
                val d = (dst ushr shift) and 0xFF
                return minOf(255, s + (d * keep + 127) / 255)
            }
            return (channel(24) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }
}
