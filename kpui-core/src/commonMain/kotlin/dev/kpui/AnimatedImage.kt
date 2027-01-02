package dev.kpui

import kotlin.math.max

/**
 * A picture that moves: the frames of an animated GIF, WebP or PNG, each with the time it is
 * shown (roadmap K17). [gif], [webp] and [png] read one, [read] any of them by its first bytes,
 * `img(animation)` plays it, and [frame] with [frameAt] gives a canvas the frame of a moment to
 * draw itself.
 *
 * It is meant for small loops, a sticker or a spinner an artist made: every frame is kept as an
 * [Image] of its own once it was shown, which costs `width * height * 4` bytes each. A file
 * whose frames together would be more than [MAX_BYTES] is played with fewer of them, each shown
 * for as long as those it stands for.
 */
class AnimatedImage internal constructor(
    /** The width of every frame, in pixels. */
    val width: Int,
    /** The height of every frame, in pixels. */
    val height: Int,
    /** How often it plays before it stops on its last frame; 0 is for ever. */
    val loops: Int,
    private var source: AnimationFrames?,
    // The source frame that each frame shows, and the end of each frame in the loop's time.
    private val shown: IntArray,
    private val ends: IntArray,
) {
    private val images = arrayOfNulls<Image>(shown.size)
    private var made = 0

    /** How many frames it has. */
    val frameCount: Int get() = shown.size

    /** How long one run through its frames takes, in milliseconds. */
    val durationMillis: Int get() = ends[ends.size - 1]

    /** How long frame [index] is shown, in milliseconds. */
    fun frameMillis(index: Int): Int = ends[index] - if (index == 0) 0 else ends[index - 1]

    /** Whether it has come to its end [millis] after it began; one that plays for ever has none. */
    fun isOver(millis: Long): Boolean = loops > 0 && millis >= durationMillis.toLong() * loops

    /**
     * The frame that shows [millis] after it began: it starts over at the end as often as
     * [loops] says and then stays on the last frame.
     */
    fun frameAt(millis: Long): Int {
        if (millis <= 0L) return 0
        if (isOver(millis)) return frameCount - 1
        val at = (millis % durationMillis).toInt()
        // Few frames, looked at once a frame: a search from the start is enough.
        for (i in ends.indices) if (at < ends[i]) return i
        return frameCount - 1
    }

    /**
     * How long after [millis] the frame of that moment gives way to the next;
     * [Long.MAX_VALUE] once it [isOver].
     */
    fun millisLeft(millis: Long): Long {
        if (millis < 0L) return -millis
        if (isOver(millis)) return Long.MAX_VALUE
        return ends[frameAt(millis)] - millis % durationMillis
    }

    /**
     * Frame [index] as a picture. A frame is worked out when it is first asked for, with those
     * before it, since a frame is drawn over the one before; after that it is kept.
     */
    fun frame(index: Int): Image {
        images[index]?.let { return it }
        val frames = source ?: error("frame $index of $frameCount was not kept")
        while (made <= index) {
            frames.composeUpTo(shown[made])
            images[made] = imageOfPixels(width, height, frames.canvas)
            made++
        }
        // Every frame has its picture: the file and the tables to read it can go.
        if (made == images.size) source = null
        return images[index]!!
    }

    /** The colours of frame [index] as ARGB, row after row, for tests of the reader. */
    internal fun pixels(index: Int): IntArray {
        val frames = source ?: error("the frames were dropped")
        frames.composeUpTo(shown[index])
        return frames.canvas.copyOf()
    }

    override fun toString(): String = "AnimatedImage($width×$height, $frameCount frames, $durationMillis ms)"

    companion object {
        /** The most that the frames of one animation may take as pixels, in bytes. */
        const val MAX_BYTES = 64 * 1024 * 1024

        /**
         * Reads an animated GIF (a still one gives a single frame). Only its structure is read
         * here; the frames are decoded as they are shown. Bytes that are not a GIF, or one that
         * is cut off or larger than 4096 pixels a side, throw an [IllegalArgumentException] that
         * says why.
         */
        fun gif(bytes: ByteArray): AnimatedImage = gif(bytes, MAX_BYTES)

        internal fun gif(bytes: ByteArray, maxBytes: Int): AnimatedImage = of(GifFrames(bytes), maxBytes)

        /**
         * Reads an animated WebP, as Android, browsers and tools such as `img2webp` or
         * ImageMagick write them (a still one gives a single frame). The file's frames, their
         * places, times and how they are laid over each other are read here; each frame's
         * pixels are decoded as it is first shown, the first one's here, by Skia on the
         * desktop's JVM, by Android's own decoder, and by kpui itself on the native desktop and
         * in the browser, all to the same pixels. Bytes that are not a WebP, or one that is cut
         * off, damaged in its first frame or larger than 4096 pixels a side, throw an
         * [IllegalArgumentException] that says why.
         */
        fun webp(bytes: ByteArray): AnimatedImage = webp(bytes, ::decodeStillPixels)

        internal fun webp(bytes: ByteArray, decode: (ByteArray) -> StillPixels): AnimatedImage {
            val frames = WebpFrames(bytes, decode)
            // The first frame now: a file the platform cannot decode is refused here, not while
            // it is being painted.
            frames.composeUpTo(0)
            return of(frames, MAX_BYTES)
        }

        /**
         * Reads an animated PNG (APNG), as Android, browsers and tools such as `ffmpeg` or
         * Pillow write them (a still one gives a single frame): full colours and soft edges
         * without loss, on every platform. The file's frames, their places, times and how they
         * are laid over each other are read here; each frame's pixels are decoded by the
         * platform's image decoder, the first one here, the others as they are shown. The
         * browser's decoder reads PNGs of 8 bits a channel that are not interlaced. Bytes that
         * are not a PNG, or one that is damaged in its first frame or larger than 4096 pixels a
         * side, throw an [IllegalArgumentException] that says why.
         */
        fun png(bytes: ByteArray): AnimatedImage = png(bytes, ::decodeStillPixels)

        internal fun png(bytes: ByteArray, decode: (ByteArray) -> StillPixels): AnimatedImage {
            val frames = PngFrames(bytes, decode)
            // The first frame now, as for a WebP.
            frames.composeUpTo(0)
            return of(frames, MAX_BYTES)
        }

        /**
         * Reads a GIF, a WebP or a PNG, whichever [bytes] are by their first bytes (see [gif],
         * [webp] and [png]); anything else throws an [IllegalArgumentException].
         */
        fun read(bytes: ByteArray): AnimatedImage = when {
            isGif(bytes) -> gif(bytes)
            WebpFrames.isWebp(bytes) -> webp(bytes)
            PngFrames.isPng(bytes) -> png(bytes)
            else -> throw IllegalArgumentException("This is neither a GIF, a WebP nor a PNG")
        }

        internal fun isGif(bytes: ByteArray): Boolean =
            bytes.size >= 3 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()

        /**
         * How many bytes of a file's start [mayMove] looks at: enough for what programs write
         * into a PNG before its picture, a colour profile above all.
         */
        internal const val HEAD_BYTES = 4096

        /** The largest file a platform's request reads whole to play it; a larger one stays still. */
        internal const val MAX_FILE_BYTES = 32 * 1024 * 1024

        /**
         * Whether a file that starts with [head] can hold more than one frame: any GIF, a WebP
         * that says so in its header, and a PNG that says so before its picture. Most pictures
         * are photos of several megabytes, and a request need not read those a second time to
         * find that they stand still.
         */
        internal fun mayMove(head: ByteArray): Boolean = isGif(head) ||
            WebpFrames.isWebp(head) && head.size > 20 && head.decodeToString(12, 16) == "VP8X" && head[20].toInt() and 0x02 != 0 ||
            PngFrames.isPng(head) && PngFrames.mayMove(head)

        internal fun of(frames: AnimationFrames, maxBytes: Int): AnimatedImage {
            val count = frames.count
            // Too many pixels for all frames: every second one, or third, ..., for the time of all.
            val each = frames.width.toLong() * frames.height * 4
            val step = max(1L, (each * count + maxBytes - 1) / maxBytes).toInt()
            val kept = (count + step - 1) / step
            val shown = IntArray(kept) { it * step }
            val ends = IntArray(kept)
            // Ten thousand frames of ten minutes each are more milliseconds than an Int holds.
            var time = 0L
            for (i in 0 until count) {
                time = minOf(time + frames.delays[i], Int.MAX_VALUE.toLong())
                ends[i / step] = time.toInt()
            }
            return AnimatedImage(frames.width, frames.height, frames.loops, frames, shown, ends)
        }
    }
}

/** An [Image] of [width] × [height] pixels from [argb], row after row, premultiplied. */
internal expect fun imageOfPixels(width: Int, height: Int, argb: IntArray): Image

/**
 * The frames of an animation file as [AnimatedImage] plays them: how many, how long each is
 * shown, and the picture so far, which [composeUpTo] moves on frame by frame.
 */
internal interface AnimationFrames {
    val width: Int
    val height: Int

    /** How often it plays; 0 is for ever. */
    val loops: Int

    /** How many frames it has. */
    val count: Int

    /** How long each frame is shown, in milliseconds. */
    val delays: IntArray

    /** The picture after the frame last composed, as premultiplied ARGB; clear where nothing was drawn. */
    val canvas: IntArray

    /** Moves [canvas] on to the picture after frame [index], starting over if it is behind it. */
    fun composeUpTo(index: Int)
}

/** [argb] as the bytes the GPU renderers keep an image in: RGBA, row after row. */
internal fun rgbaBytes(argb: IntArray): ByteArray {
    val bytes = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        val c = argb[i]
        // The canvas is premultiplied already, as the GPU renderers keep images.
        bytes[i * 4] = (c shr 16).toByte()
        bytes[i * 4 + 1] = (c shr 8).toByte()
        bytes[i * 4 + 2] = c.toByte()
        bytes[i * 4 + 3] = (c ushr 24).toByte()
    }
    return bytes
}

/**
 * The frames of a GIF file: where each lies in the file, and the picture so far, which
 * [composeUpTo] moves on frame by frame as the format has it (each frame is a rectangle drawn
 * over the last, after that one was left, cleared or taken back).
 */
internal class GifFrames(private val bytes: ByteArray) : AnimationFrames {
    override val width: Int
    override val height: Int
    override var loops = 1
        private set
    override var count = 0
        private set

    override var delays = IntArray(8)
        private set

    // Per frame: where its image descriptor starts, how it is disposed of, and its clear colour
    // index or -1.
    private var starts = IntArray(8)
    private var disposals = ByteArray(8)
    private var clears = IntArray(8)
    private val globalTable: Int
    private val globalColors: Int

    // A GIF's colours are opaque or clear, so its ARGB is premultiplied as it is.
    override val canvas: IntArray
    private var composed = -1
    private var kept: IntArray? = null

    // The decoder's tables: a code's first colour, its last, and the code it follows.
    private val prefix = ShortArray(4096)
    private val suffix = ByteArray(4096)
    private val stack = ByteArray(4097)
    private val palette = IntArray(256)

    init {
        if (bytes.size < 13 || bytes[0] != 'G'.code.toByte() || bytes[1] != 'I'.code.toByte() || bytes[2] != 'F'.code.toByte()) {
            fail("it does not start as a GIF does")
        }
        width = u16(6)
        height = u16(8)
        if (width == 0 || height == 0) fail("it has no size")
        if (width > MAX_SIDE || height > MAX_SIDE) fail("it is $width × $height pixels, more than $MAX_SIDE a side")
        val packed = u8(10)
        var at = 13
        if (packed and 0x80 != 0) {
            globalTable = at
            globalColors = 2 shl (packed and 7)
            at += globalColors * 3
            if (at > bytes.size) fail("it ends in its colours")
        } else {
            globalTable = -1
            globalColors = 0
        }
        var delay = 0
        var disposal = 0
        var clear = -1
        var whole = false
        // A file that is cut off after whole frames plays what is there, as in a browser: the
        // end of the bytes ends the reading, and only a file without one whole picture fails.
        try {
            at = readBlocks(at, delay, disposal, clear)
            whole = true
        } catch (cut: Cut) {
            if (count == 0) fail("it ends before its first picture is whole")
        }
        if (whole && count == 0) fail("it has no picture")
        canvas = IntArray(width * height)
    }

    private fun readBlocks(from: Int, delay0: Int, disposal0: Int, clear0: Int): Int {
        var at = from
        var delay = delay0
        var disposal = disposal0
        var clear = clear0
        while (true) {
            when (u8(at++)) {
                0x3B -> return at
                0x21 -> {
                    val label = u8(at++)
                    if (label == 0xF9 && u8(at) == 4) {
                        val flags = u8(at + 1)
                        disposal = (flags shr 2) and 7
                        delay = u16(at + 2) * 10
                        clear = if (flags and 1 != 0) u8(at + 4) else -1
                    } else if (label == 0xFF && u8(at) == 11 && u8(at + 12) == 3 && u8(at + 13) == 1 && isLoopBlock(at + 1)) {
                        // Without this block an animation plays once. The number counts the
                        // repeats after the first time, as browsers take it; 0 is for ever.
                        val repeats = u16(at + 14)
                        loops = if (repeats == 0) 0 else repeats + 1
                    }
                    at = skipBlocks(at)
                }
                0x2C -> {
                    if (count == MAX_FRAMES) fail("it has more than $MAX_FRAMES frames")
                    if (count == starts.size) {
                        starts = starts.copyOf(count * 2)
                        delays = delays.copyOf(count * 2)
                        disposals = disposals.copyOf(count * 2)
                        clears = clears.copyOf(count * 2)
                    }
                    starts[count] = at
                    // Browsers show a frame that asks for less than two hundredths for a tenth.
                    delays[count] = if (delay < 20) 100 else delay
                    disposals[count] = disposal.toByte()
                    clears[count] = clear
                    val flags = u8(at + 8)
                    at += 9
                    if (flags and 0x80 != 0) at += (2 shl (flags and 7)) * 3
                    at = skipBlocks(at + 1)
                    count++
                    delay = 0
                    disposal = 0
                    clear = -1
                }
                else -> {
                    // Bytes after the last picture that are no block: the file is taken as ended.
                    if (count == 0) fail("it has a block that GIF does not know")
                    return at
                }
            }
        }
    }

    /** The bytes ended where more were due. */
    private class Cut : RuntimeException()

    private fun isLoopBlock(at: Int): Boolean {
        for (i in 0 until 8) if (u8(at + i) != "NETSCAPE"[i].code) return false
        return true
    }

    private fun fail(why: String): Nothing = throw IllegalArgumentException("This GIF cannot be read: $why")

    private fun u8(at: Int): Int = if (at < bytes.size) bytes[at].toInt() and 0xFF else throw Cut()

    private fun u16(at: Int): Int = u8(at) or (u8(at + 1) shl 8)

    /** The place after the data blocks that start at [at], each led by its length, ended by a 0. */
    private fun skipBlocks(at: Int): Int {
        var next = at
        while (true) {
            val size = u8(next)
            next += size + 1
            if (size == 0) return next
        }
    }

    override fun composeUpTo(index: Int) {
        if (index < composed) {
            canvas.fill(0)
            composed = -1
        }
        while (composed < index) {
            val next = composed + 1
            if (composed >= 0) dispose(composed)
            // A frame that is to be taken back later: what was there is put aside first.
            if (disposals[next].toInt() == 3) {
                val copy = kept ?: IntArray(canvas.size).also { kept = it }
                canvas.copyInto(copy)
            }
            try {
                draw(next)
            } catch (cut: Cut) {
                // Cannot happen to a frame that was read whole; a picture half drawn is no reason to fail.
            }
            composed = next
        }
    }

    private fun dispose(frame: Int) {
        when (disposals[frame].toInt()) {
            2 -> {
                // Its rectangle is cleared, to nothing: browsers ignore the background colour.
                val at = starts[frame]
                val left = u16(at)
                val top = u16(at + 2)
                val right = minOf(width, left + u16(at + 4))
                val bottom = minOf(height, top + u16(at + 6))
                for (y in top until bottom) for (x in left until right) canvas[y * width + x] = 0
            }
            3 -> kept?.copyInto(canvas)
        }
    }

    private fun draw(frame: Int) {
        var at = starts[frame]
        val left = u16(at)
        val top = u16(at + 2)
        val w = u16(at + 4)
        val h = u16(at + 6)
        val flags = u8(at + 8)
        at += 9
        var table = globalTable
        var colors = globalColors
        if (flags and 0x80 != 0) {
            table = at
            colors = 2 shl (flags and 7)
            at += colors * 3
        }
        for (i in 0 until 256) {
            palette[i] = if (i < colors) {
                0xFF000000.toInt() or (u8(table + i * 3) shl 16) or (u8(table + i * 3 + 1) shl 8) or u8(table + i * 3 + 2)
            } else {
                0xFF000000.toInt()
            }
        }
        val clear = clears[frame]
        val interlaced = flags and 0x40 != 0
        val minBits = u8(at++)
        if (minBits !in 1..8 || w == 0 || h == 0) return

        // The pixels come as codes of a growing number of bits, least significant bit first,
        // in blocks of up to 255 bytes. A code is a colour or a run of colours seen before.
        val clearCode = 1 shl minBits
        val endCode = clearCode + 1
        var bits = minBits + 1
        var free = endCode + 1
        var last = -1
        var first = 0
        var hold = 0
        var held = 0
        var blockLeft = 0
        // Where the next pixel goes: its column, its row, and for an interlaced picture the
        // pass that the row belongs to.
        var x = 0
        var y = 0
        var pass = 0
        val total = w.toLong() * h
        var done = 0L
        var depth = 0
        while (done < total) {
            while (held < bits) {
                if (blockLeft == 0) {
                    if (at >= bytes.size) return
                    blockLeft = u8(at++)
                    if (blockLeft == 0) return
                }
                if (at >= bytes.size) return
                hold = hold or (u8(at++) shl held)
                held += 8
                blockLeft--
            }
            val code = hold and ((1 shl bits) - 1)
            hold = hold ushr bits
            held -= bits
            if (code == clearCode) {
                bits = minBits + 1
                free = endCode + 1
                last = -1
                continue
            }
            if (code == endCode) return
            var walk = code
            if (last == -1) {
                // The first code after a clear is a colour by itself.
                if (code >= clearCode) return
                first = code
            } else {
                if (code > free || (code == free && free >= 4096)) return
                if (code == free) {
                    // The run that is being defined: the last one and its own first colour.
                    stack[depth++] = first.toByte()
                    walk = last
                }
            }
            while (walk >= clearCode) {
                if (walk >= 4096 || depth >= 4096) return
                stack[depth++] = suffix[walk]
                walk = prefix[walk].toInt() and 0xFFFF
            }
            first = walk
            stack[depth++] = walk.toByte()
            if (last != -1 && free < 4096) {
                prefix[free] = last.toShort()
                suffix[free] = first.toByte()
                free++
                if (free == (1 shl bits) && bits < 12) bits++
            }
            last = code
            while (depth > 0) {
                val index = stack[--depth].toInt() and 0xFF
                if (done < total) {
                    val px = left + x
                    val py = top + y
                    if (index != clear && px < width && py < height) canvas[py * width + px] = palette[index]
                    done++
                    if (++x == w) {
                        x = 0
                        if (!interlaced) {
                            y++
                        } else {
                            // Every eighth row from the top, then those between, twice more.
                            y += INTERLACE_STEP[pass]
                            while (y >= h && pass < 3) y = INTERLACE_START[++pass]
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val MAX_SIDE = 4096
        const val MAX_FRAMES = 10_000
        val INTERLACE_STEP = intArrayOf(8, 8, 4, 2)
        val INTERLACE_START = intArrayOf(0, 4, 2, 1)
    }
}

/**
 * Plays an [AnimatedImage]: it shows the frame of the moment and asks for the next frame of the
 * window when that one's time is up. Between two frames nothing is drawn, and one that is
 * stopped, scrolled out of sight or has played to its end asks for no frames at all.
 *
 * It is a box like any other (`rounded(...)`, `onClick { }`, `id(...)`) with the picture's
 * proportions: given a width or a height it takes the other from them, given neither it is as
 * large as the picture's pixels, and no wider than there is room.
 */
@KpuiDsl
class AnimatedImg(val animation: AnimatedImage, private val playing: Boolean = true) : Div() {
    private var fit = ObjectFit.Cover
    private var filter: ColorMatrix? = null

    init {
        style.aspectRatio = animation.width.toFloat() / animation.height
    }

    /** How the picture fills a box of another shape: [ObjectFit.Cover] unless told otherwise. */
    fun fit(value: ObjectFit): AnimatedImg = apply { fit = value }

    /** Draws every frame with its colours changed by [matrix], or as it is with `null`: [Img.colorFilter]. */
    fun colorFilter(matrix: ColorMatrix?): AnimatedImg = apply { filter = matrix }

    override val kind: String get() = "img"

    override fun describe(into: MutableList<String>) {
        super.describe(into)
        into.add("animation=${animation.width}x${animation.height}@${animation.hashCode()}")
        into.add("playing=$playing")
        into.add("fit=$fit")
        filter?.let { into.add("colorFilter=$it") }
    }

    override fun buildLayout(cx: Window): LayoutNode {
        // Here, not when it is made: a chain may still give it a size after that.
        if (style.width is Auto && style.height is Auto) {
            style.width = animation.width.px
            if (style.maxWidth is Auto) style.maxWidth = 100.percent
        }
        return super.buildLayout(cx)
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        if (bounds.isEmpty) return
        paintAnimation(animation, playing, bounds, fit, cx.state(elementId), cx, filter = filter)
    }
}

private val ANIMATION_CLOCK = Any()

/** Has the element whose state is [state] play from the start again: it shows another animation. */
internal fun restartAnimation(state: ElementState) {
    state.slots.remove(ANIMATION_CLOCK)
}

/**
 * Paints the frame of [animation] that the moment asks for into [bounds] and asks for the
 * window's next frame when that one's time is up: what [AnimatedImg] and a playing [LoadedImg] do.
 */
internal fun Element.paintAnimation(
    animation: AnimatedImage,
    playing: Boolean,
    bounds: Rect,
    fit: ObjectFit,
    state: ElementState,
    cx: Window,
    tint: Color? = null,
    filter: ColorMatrix? = null,
) {
    // When it began, and where it stood when it was stopped: both outlive the element.
    val clock = state.slots[ANIMATION_CLOCK] as LongArray? ?: longArrayOf(cx.frameTimeNanos, -1L).also { state.slots[ANIMATION_CLOCK] = it }
    val millis: Long
    if (playing) {
        if (clock[1] >= 0L) {
            // Going on from where it stood.
            clock[0] = cx.frameTimeNanos - clock[1] * 1_000_000L
            clock[1] = -1L
        }
        millis = max(0L, (cx.frameTimeNanos - clock[0]) / 1_000_000L)
    } else {
        if (clock[1] < 0L) clock[1] = max(0L, (cx.frameTimeNanos - clock[0]) / 1_000_000L)
        millis = clock[1]
    }
    paintImage(animation.frame(animation.frameAt(millis)), bounds, fit, null, cx, tint, filter)
    if (playing && animation.frameCount > 1 && !animation.isOver(millis)) {
        // Scrolled away it goes on counting its time but asks for no frame: the scroll that
        // brings it back brings frames, and in the first of them it is asked again.
        if (cx.outOfSight(bounds)) {
            cx.paintAgainWithTheNextFrame()
        } else {
            cx.requestFrameAfter(max(1L, animation.millisLeft(millis)))
        }
    }
}

/** Shows [animation] and plays it while [playing] (see [AnimatedImg]). */
fun img(animation: AnimatedImage, playing: Boolean = true, block: AnimatedImg.() -> Unit = {}): AnimatedImg =
    AnimatedImg(animation, playing).apply(block)

/** Adds an element that shows [animation] and plays it while [playing] (see [AnimatedImg]). */
fun ParentElement.img(animation: AnimatedImage, playing: Boolean = true, block: AnimatedImg.() -> Unit = {}): AnimatedImg =
    add(AnimatedImg(animation, playing).apply(block))
