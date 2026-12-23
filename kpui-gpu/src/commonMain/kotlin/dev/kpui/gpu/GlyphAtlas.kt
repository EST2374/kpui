package dev.kpui.gpu

import dev.kpui.FontId
import dev.kpui.Path
import dev.kpui.PathPaint
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Packs rectangles into a page of [width] by [height] pixels, bottom-left first along a skyline:
 * the top edge of what is placed so far, as horizontal segments. Fast and good enough for
 * glyphs, which are small and of similar height. A page is not freed piece by piece; [clear]
 * empties it.
 */
class AtlasPacker(val width: Int, val height: Int) {
    // The skyline, left to right: segment i starts at xs[i], is widths[i] wide, its top at ys[i].
    private var xs = IntArray(16)
    private var ys = IntArray(16)
    private var widths = IntArray(16)
    private var segments = 0

    init { clear() }

    /** Empties the page. */
    fun clear() {
        xs[0] = 0
        ys[0] = 0
        widths[0] = width
        segments = 1
    }

    /**
     * Places a rectangle of [w] by [h] pixels and returns its position as `x shl 16 or y`, or
     * -1 if it does not fit any more.
     */
    fun allocate(w: Int, h: Int): Int {
        if (w <= 0 || h <= 0 || w > width || h > height) return -1
        var best = -1
        var bestTop = Int.MAX_VALUE
        var bestWidth = Int.MAX_VALUE
        for (i in 0 until segments) {
            val top = fit(i, w)
            if (top < 0 || top + h > height) continue
            // Lowest first, then the narrowest segment, which leaves the wide ones for later.
            if (top < bestTop || (top == bestTop && widths[i] < bestWidth)) {
                best = i
                bestTop = top
                bestWidth = widths[i]
            }
        }
        if (best < 0) return -1
        val x = xs[best]
        place(best, x, bestTop + h, w)
        return (x shl 16) or bestTop
    }

    /** The top a rectangle [w] wide would rest on when it starts at segment [index], or -1. */
    private fun fit(index: Int, w: Int): Int {
        val x = xs[index]
        if (x + w > width) return -1
        var top = 0
        var remaining = w
        var i = index
        while (remaining > 0) {
            if (i >= segments) return -1
            top = max(top, ys[i])
            remaining -= widths[i]
            i++
        }
        return top
    }

    /** Raises the skyline to [top] from [x] for [w] pixels, starting at segment [index]. */
    private fun place(index: Int, x: Int, top: Int, w: Int) {
        // The segments the new one covers, wholly or in part.
        var end = index
        var covered = 0
        while (end < segments && covered + widths[end] <= w) {
            covered += widths[end]
            end++
        }
        val removed = end - index
        if (covered < w) {
            // The last segment is covered in part: what is left of it moves right.
            val cut = w - covered
            xs[end] += cut
            widths[end] -= cut
        }
        // Replace the covered segments by the new one.
        val shift = 1 - removed
        if (shift > 0) ensure(segments + shift)
        if (shift != 0) {
            xs.copyInto(xs, index + 1, end, segments)
            ys.copyInto(ys, index + 1, end, segments)
            widths.copyInto(widths, index + 1, end, segments)
        }
        segments += shift
        xs[index] = x
        ys[index] = top
        widths[index] = w
        merge()
    }

    /** Joins neighbouring segments of the same height into one. */
    private fun merge() {
        var write = 0
        for (read in 1 until segments) {
            if (ys[read] == ys[write]) {
                widths[write] += widths[read]
            } else {
                write++
                xs[write] = xs[read]
                ys[write] = ys[read]
                widths[write] = widths[read]
            }
        }
        segments = write + 1
    }

    private fun ensure(size: Int) {
        if (size <= xs.size) return
        val grown = max(size, xs.size * 2)
        xs = xs.copyOf(grown)
        ys = ys.copyOf(grown)
        widths = widths.copyOf(grown)
    }
}

/**
 * The pixels of one glyph, as a [GlyphRasterizer] draws them. Reused from glyph to glyph.
 */
class GlyphBitmap {
    var width = 0
    var height = 0

    /**
     * Where the bitmap's top-left pixel is, in whole pixels, from the point the glyph was drawn
     * for: the left edge of the pixel its origin is in, on the baseline. The origin itself is
     * the `subpixelX` of [GlyphRasterizer.rasterize] right of that point.
     */
    var left = 0
    var top = 0

    /** A colour glyph (an emoji): [pixels] are RGBA, premultiplied. Otherwise one alpha byte each. */
    var color = false

    /** Row after row, [width] pixels each. */
    var pixels = ByteArray(0)

    /** Sizes [pixels] for a bitmap of [width] by [height] in the given format and clears it. */
    fun reset(width: Int, height: Int, color: Boolean) {
        this.width = width
        this.height = height
        this.color = color
        val size = width * height * (if (color) 4 else 1)
        if (pixels.size < size) pixels = ByteArray(max(size, pixels.size * 2)) else pixels.fill(0, 0, size)
    }
}

/**
 * Draws single glyphs into bitmaps for the [GlyphAtlas]: the third layer of the text pipeline,
 * below the font system and the shaper. Each platform has one; on the desktop it is Skia.
 */
interface GlyphRasterizer {
    /**
     * Draws [glyph] of [font] at [size] device pixels into [into], with its origin [subpixelX]
     * (0, 0.25, 0.5 or 0.75) right of a pixel edge. Returns false if the glyph has no pixels,
     * a space for instance.
     *
     * [luminance] (0 to 255) is how bright the text it is for will be. Light text on a dark
     * ground looks thinner than dark text on a light one with the same coverage; Skia and the
     * platforms' text engines correct for it in the mask, and so the mask depends on it.
     */
    fun rasterize(font: FontId, glyph: Int, size: Float, subpixelX: Float, luminance: Int, into: GlyphBitmap): Boolean
}

/**
 * Draws paths into bitmaps for the [GlyphAtlas]: how much of each pixel a path covers, filled or
 * stroked. Each platform has one; on the desktop it is Skia, so that a path has the pixels the
 * Skia renderer gives it.
 */
interface PathRasterizer {
    /**
     * Draws [path], scaled by ([scaleX], [scaleY]) and moved by ([subpixelX], [subpixelY]) (each
     * 0, 0.25, 0.5 or 0.75), into [into] as one byte of coverage per pixel. With [stroke] the
     * outline is drawn, [strokeWidth] wide in the path's units, with round caps and joins, as
     * the Skia renderer strokes; otherwise the path is filled. [GlyphBitmap.left] and
     * [GlyphBitmap.top] place the bitmap relative to the path's origin, as for a glyph.
     * Returns false if nothing is covered.
     */
    fun rasterize(
        path: Path,
        scaleX: Float,
        scaleY: Float,
        subpixelX: Float,
        subpixelY: Float,
        stroke: Boolean,
        strokeWidth: Float,
        into: GlyphBitmap,
    ): Boolean
}

/**
 * The glyphs a GPU renderer draws from, in pages of [pageSize] square pixels: one byte per pixel
 * for ordinary glyphs, four for colour ones. A glyph is drawn into a page the first time it is
 * asked for, at one of four positions between two pixels ([SUBPIXELS]), and taken from there
 * afterwards. A renderer uploads what changed in a page ([Page.dirty]) before it draws.
 *
 * When the pages are full, the one used longest ago is emptied, if no glyph of it was drawn for
 * [keepFrames] frames; otherwise another page is added.
 */
class GlyphAtlas(
    private val rasterizer: GlyphRasterizer,
    val pageSize: Int = 1024,
    private val keepFrames: Int = 60,
    private val paths: PathRasterizer? = null,
) {
    /**
     * One page of the atlas. Pages hold glyphs, colour glyphs or the masks of paths ([masks]),
     * never a mix: paths drawn by a canvas can change in every frame, and their pages are
     * emptied a few frames after their last use, which would drop glyphs that are still drawn.
     */
    class Page internal constructor(val id: Int, val color: Boolean, size: Int, val masks: Boolean = false) {
        /** The pixels, row after row: one byte each, or four (RGBA, premultiplied) for colour. */
        val pixels = ByteArray(size * size * (if (color) 4 else 1))
        internal val packer = AtlasPacker(size, size)
        internal var lastUsed = 0L

        /**
         * The part that changed since [GlyphAtlas.markUploaded]: left, top, right, bottom. Nothing
         * changed when right is not greater than left.
         */
        val dirty = intArrayOf(0, 0, 0, 0)

        internal fun touch(x0: Int, y0: Int, x1: Int, y1: Int) {
            if (dirty[2] <= dirty[0]) {
                dirty[0] = x0; dirty[1] = y0; dirty[2] = x1; dirty[3] = y1
            } else {
                dirty[0] = minOf(dirty[0], x0); dirty[1] = minOf(dirty[1], y0)
                dirty[2] = maxOf(dirty[2], x1); dirty[3] = maxOf(dirty[3], y1)
            }
        }
    }

    private val pageList = ArrayList<Page>()

    /** The pages, by [Page.id]. */
    val pages: List<Page> get() = pageList

    /** Whether paths can be drawn into the atlas: a [PathRasterizer] was given. */
    val drawsPaths: Boolean get() = paths != null

    private var frame = 0L
    private val bitmap = GlyphBitmap()
    private val painter = MaskPainter()
    private val keys = LongIntMap()
    private val shadowKeys = LongIntMap()

    // The tiles, by index: where in which page, and where the glyph's origin is relative to it.
    private var tileXs = IntArray(256)
    private var tileYs = IntArray(256)
    private var tileWidths = IntArray(256)
    private var tileHeights = IntArray(256)
    private var tileLefts = IntArray(256)
    private var tileTops = IntArray(256)
    private var tilePages = IntArray(256)
    private var tileCount = 0
    private var freeTiles = IntArray(16)
    private var freeCount = 0

    /** Call at the start of each frame; tiles asked for in it count as used. */
    fun beginFrame() {
        frame++
        painter.beginFrame()
        if (emptyMasks.isNotEmpty() && frame % EMPTY_SWEEP_FRAMES == 0L) dropEmptyMasks()
    }

    /** Forget what changed in the pages: the renderer has uploaded it. */
    fun markUploaded() {
        for (page in pageList) page.dirty.fill(0)
    }

    /**
     * The tiles of [path] scaled by ([scaleX], [scaleY]) device pixels per unit, its origin at
     * subpixel position ([subpixelX], [subpixelY]) (0 to 3, quarters of a pixel), filled or, with
     * [stroke], stroked [strokeWidth] wide; drawn first if need be. A mask larger than a page is
     * cut into tiles; each is placed by its own [tileLeft] and [tileTop]. Returns `null` if the
     * path covers nothing or no [PathRasterizer] was given.
     *
     * With a [paint] its clips are cut from the mask, and where it has a gradient the tiles hold
     * the gradient's colours rather than a mask ([Page.color]).
     *
     * A path is known by its identity and its [Path.revision]: a path that changes is drawn anew.
     * A paint is known by its identity.
     */
    fun mask(
        path: Path,
        scaleX: Float,
        scaleY: Float,
        subpixelX: Int,
        subpixelY: Int,
        stroke: Boolean,
        strokeWidth: Float,
        paint: PathPaint? = null,
    ): IntArray? {
        val rasterizer = paths ?: return null
        val key = maskKey.set(path, scaleX, scaleY, subpixelX, subpixelY, stroke, strokeWidth, paint)
        val known = masks[key]
        if (known != null) {
            for (tile in known) pageList[tilePages[tile]].lastUsed = frame
            return known
        }
        val empty = emptyMasks[key]
        if (empty != null) {
            empty.lastUsed = frame
            return null
        }
        var drawn = rasterizer.rasterize(
            path, scaleX, scaleY, subpixelX / SUBPIXELS.toFloat(), subpixelY / SUBPIXELS.toFloat(),
            stroke, strokeWidth, bitmap,
        )
        if (drawn && paint != null) {
            drawn = painter.paint(rasterizer, bitmap, paint, scaleX, scaleY, subpixelX / SUBPIXELS.toFloat(), subpixelY / SUBPIXELS.toFloat())
        }
        val stored = key.copy()
        if (!drawn || bitmap.width <= 0 || bitmap.height <= 0) {
            emptyMasks[stored] = EmptyMask(frame)
            return null
        }
        // Cut into pieces that fit a page with their margin of one pixel.
        val piece = pageSize - 1
        val tiles = IntArray(((bitmap.width + piece - 1) / piece) * ((bitmap.height + piece - 1) / piece))
        var n = 0
        var y = 0
        while (y < bitmap.height) {
            val h = min(piece, bitmap.height - y)
            var x = 0
            while (x < bitmap.width) {
                val w = min(piece, bitmap.width - x)
                val (page, position) = place(w, h, bitmap.color, masks = true)!!
                val px = position ushr 16
                val py = position and 0xFFFF
                copy(bitmap, x, y, w, h, page, px, py)
                val index = newTile()
                tileXs[index] = px
                tileYs[index] = py
                tileWidths[index] = w
                tileHeights[index] = h
                tileLefts[index] = bitmap.left + x
                tileTops[index] = bitmap.top + y
                tilePages[index] = page.id
                page.lastUsed = frame
                tiles[n++] = index
                x += w
            }
            y += h
        }
        masks[stored] = tiles
        return tiles
    }

    /** What a path's mask is known by: the path itself, its revision and how it is drawn. */
    private data class MaskKey(
        var path: Path? = null,
        var revision: Int = 0,
        var scaleX: Float = 0f,
        var scaleY: Float = 0f,
        var subpixels: Int = 0,
        var stroke: Boolean = false,
        var strokeWidth: Float = 0f,
        var paint: PathPaint? = null,
    ) {
        fun set(
            path: Path, scaleX: Float, scaleY: Float, subpixelX: Int, subpixelY: Int, stroke: Boolean, width: Float, paint: PathPaint?,
        ) =
            apply {
                this.paint = paint
                this.path = path
                revision = path.revision
                this.scaleX = scaleX
                this.scaleY = scaleY
                subpixels = subpixelX * SUBPIXELS + subpixelY
                this.stroke = stroke
                strokeWidth = if (stroke) width else 0f
            }

        // Paths compare by identity: two paths with the same points are drawn the same, but
        // finding that out costs more than drawing the second.
        override fun equals(other: Any?): Boolean = other is MaskKey && other.path === path &&
            other.revision == revision && other.scaleX == scaleX && other.scaleY == scaleY &&
            other.subpixels == subpixels && other.stroke == stroke && other.strokeWidth == strokeWidth &&
            other.paint === paint

        override fun hashCode(): Int {
            var h = path.hashCode()
            h = 31 * h + revision
            h = 31 * h + scaleX.toRawBits()
            h = 31 * h + scaleY.toRawBits()
            h = 31 * h + subpixels
            h = 31 * h + (if (stroke) 1 else 0)
            h = 31 * h + strokeWidth.toRawBits()
            return 31 * h + (paint?.hashCode() ?: 0)
        }
    }

    // Looked up with one key that is filled in each time; a copy goes into the map.
    private val maskKey = MaskKey()
    private val masks = HashMap<MaskKey, IntArray>()

    // Paths that cover no pixel as they are drawn, so that they are not drawn again in every
    // frame. Apart from [masks], whose entries go when their page is emptied: these have no page,
    // and a canvas that draws a new empty path in every frame would keep each of them for ever.
    private val emptyMasks = HashMap<MaskKey, EmptyMask>()

    private class EmptyMask(var lastUsed: Long)

    /** Forgets the empty paths that were not asked for in the last [MASK_FRAMES] frames. */
    private fun dropEmptyMasks() {
        val iterator = emptyMasks.values.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().lastUsed <= frame - MASK_FRAMES) iterator.remove()
        }
    }

    /**
     * The tile of [glyph] of [font] at [size] device pixels with its origin at subpixel
     * position [subpixel] (0 to 3, quarters of a pixel), for text of the colour [argb], drawing
     * it first if need be. Returns the tile's index for the accessors below, or -1 if the glyph
     * has no pixels.
     *
     * The colour matters only by its brightness, in [LUMINANCE_STEPS] steps, see
     * [GlyphRasterizer.rasterize]: a tile serves all text colours of one step.
     */
    fun tile(font: FontId, glyph: Int, size: Float, subpixel: Int, argb: Int): Int {
        val step = luminance(argb) * LUMINANCE_STEPS / 256
        val key = key(font, glyph, size, subpixel, step)
        val known = keys.get(key)
        if (known != LongIntMap.ABSENT) {
            if (known >= 0) pageList[tilePages[known]].lastUsed = frame
            return known
        }
        val luminance = step * 256 / LUMINANCE_STEPS
        if (!rasterizer.rasterize(font, glyph, size, subpixel / SUBPIXELS.toFloat(), luminance, bitmap) ||
            bitmap.width <= 0 || bitmap.height <= 0
        ) {
            keys.put(key, NO_PIXELS)
            return -1
        }
        val (page, position) = place(bitmap.width, bitmap.height, bitmap.color, masks = false) ?: run {
            // Larger than a page: such a glyph is not drawn, rather than drawn wrong.
            keys.put(key, NO_PIXELS)
            return -1
        }
        val x = position ushr 16
        val y = position and 0xFFFF
        copy(bitmap, 0, 0, bitmap.width, bitmap.height, page, x, y)
        val index = newTile()
        tileXs[index] = x
        tileYs[index] = y
        tileWidths[index] = bitmap.width
        tileHeights[index] = bitmap.height
        tileLefts[index] = bitmap.left
        tileTops[index] = bitmap.top
        tilePages[index] = page.id
        page.lastUsed = frame
        keys.put(key, index)
        return index
    }

    /**
     * Whether [shadowTile] makes the blurred shadow of glyphs of [size] device pixels for a
     * blur of [blur] device pixels. A tile holds the glyph and the blur's reach around it, so
     * it grows with both; past [MAX_SHADOW_SIDE] pixels a side a renderer is better off with
     * copies of the sharp glyph, which are not told apart under text that large.
     */
    fun blursShadow(size: Float, blur: Float): Boolean = size * 1.5f + 3f * blur + 4f <= MAX_SHADOW_SIDE

    /**
     * The tile of the shadow of [glyph] of [font] at [size] device pixels: the glyph's shape,
     * blurred as a shadow with a blur of [blur] device pixels is (a Gaussian of half the blur,
     * as Skia and CSS have it), drawing it first if need be. One tile serves every colour and,
     * since a blur leaves nothing of a quarter pixel, every position between two pixels; the
     * blur is taken to half a pixel. A colour glyph casts the shadow of its shape. Returns the
     * tile's index, or -1 if the glyph has no pixels or its shadow does not fit a page.
     */
    fun shadowTile(font: FontId, glyph: Int, size: Float, blur: Float): Int {
        val halves = (blur * 2f + 0.5f).toInt().coerceIn(1, 0x3FF)
        val eighths = (size * 8f + 0.5f).toInt().coerceIn(0, 0xFFFF)
        val key = (font.value.toLong() shl 42) or ((glyph.toLong() and 0xFFFF) shl 26) or (eighths.toLong() shl 10) or halves.toLong()
        val known = shadowKeys.get(key)
        if (known != LongIntMap.ABSENT) {
            if (known >= 0) pageList[tilePages[known]].lastUsed = frame
            return known
        }
        if (!rasterizer.rasterize(font, glyph, size, 0f, 0, bitmap) || bitmap.width <= 0 || bitmap.height <= 0) {
            shadowKeys.put(key, NO_PIXELS)
            return -1
        }
        val reach = blurred(bitmap, halves / 4f)
        val width = bitmap.width + 2 * reach
        val height = bitmap.height + 2 * reach
        val (page, position) = place(width, height, color = false, masks = false) ?: run {
            shadowKeys.put(key, NO_PIXELS)
            return -1
        }
        val x = position ushr 16
        val y = position and 0xFFFF
        for (row in 0 until height) {
            val to = (y + row) * pageSize + x
            for (column in 0 until width) page.pixels[to + column] = (blurA[row * width + column] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
        }
        page.touch(x, y, x + width, y + height)
        val index = newTile()
        tileXs[index] = x
        tileYs[index] = y
        tileWidths[index] = width
        tileHeights[index] = height
        tileLefts[index] = bitmap.left - reach
        tileTops[index] = bitmap.top - reach
        tilePages[index] = page.id
        page.lastUsed = frame
        shadowKeys.put(key, index)
        return index
    }

    // Two pictures of one shadow while it is blurred, row after row, values from 0 to 1.
    private var blurA = FloatArray(0)
    private var blurB = FloatArray(0)
    private val boxes = IntArray(3)

    /**
     * Blurs the shape in [source] with a Gaussian of [sigma] pixels into [blurA], with room of
     * the returned number of pixels on every side, which is as far as the blur reaches.
     */
    private fun blurred(source: GlyphBitmap, sigma: Float): Int {
        // A narrow blur is weighed out pixel by pixel. A wide one is three runs of a plain
        // average, which come as close to a Gaussian as makes no difference to the eye and
        // cost the same however wide they are.
        val exact = sigma < EXACT_SIGMA
        val reach = if (exact) {
            ceil(sigma * 3f).toInt()
        } else {
            // Three boxes whose widths give the variance asked for ("Fast Almost-Gaussian
            // Filtering", Kovesi): `lower` wide, or two wider, as many of each as it takes.
            var lower = floor(sqrt(4f * sigma * sigma + 1f)).toInt()
            if (lower % 2 == 0) lower--
            val narrow = ((12f * sigma * sigma - 3f * lower * lower - 12f * lower - 9f) / (-4f * lower - 4f) + 0.5f).toInt().coerceIn(0, 3)
            for (i in 0 until 3) boxes[i] = (if (i < narrow) lower else lower + 2) / 2
            boxes[0] + boxes[1] + boxes[2]
        }
        val width = source.width + 2 * reach
        val height = source.height + 2 * reach
        if (blurA.size < width * height) {
            blurA = FloatArray(width * height)
            blurB = FloatArray(width * height)
        } else {
            blurA.fill(0f, 0, width * height)
        }
        // The shape alone: how much of each pixel the glyph covers, whatever its colours.
        val bytes = if (source.color) 4 else 1
        for (row in 0 until source.height) {
            for (column in 0 until source.width) {
                val value = source.pixels[(row * source.width + column) * bytes + bytes - 1].toInt() and 0xFF
                blurA[(row + reach) * width + column + reach] = value / 255f
            }
        }
        if (exact) {
            val weights = FloatArray(reach + 1)
            var sum = 0f
            for (i in 0..reach) {
                weights[i] = exp(-(i * i) / (2f * sigma * sigma))
                sum += if (i == 0) weights[i] else 2f * weights[i]
            }
            for (i in 0..reach) weights[i] /= sum
            weigh(blurA, blurB, width, height, 1, width, weights)
            weigh(blurB, blurA, height, width, width, 1, weights)
        } else {
            for (box in boxes) {
                average(blurA, blurB, width, height, 1, width, box)
                average(blurB, blurA, height, width, width, 1, box)
            }
        }
        return reach
    }

    /**
     * Along each of [lines] lines of [length] values ([step] from one value to the next,
     * [stride] from one line to the next): the average of the values up to [radius] away.
     */
    private fun average(from: FloatArray, to: FloatArray, length: Int, lines: Int, step: Int, stride: Int, radius: Int) {
        val share = 1f / (2 * radius + 1)
        for (line in 0 until lines) {
            val start = line * stride
            var sum = 0f
            for (i in 0..min(radius, length - 1)) sum += from[start + i * step]
            for (i in 0 until length) {
                to[start + i * step] = sum * share
                val enters = i + radius + 1
                val leaves = i - radius
                if (enters < length) sum += from[start + enters * step]
                if (leaves >= 0) sum -= from[start + leaves * step]
            }
        }
    }

    /** As [average], with the values [weights]`[d]` at a distance of d instead of equal shares. */
    private fun weigh(from: FloatArray, to: FloatArray, length: Int, lines: Int, step: Int, stride: Int, weights: FloatArray) {
        val radius = weights.size - 1
        for (line in 0 until lines) {
            val start = line * stride
            for (i in 0 until length) {
                var sum = from[start + i * step] * weights[0]
                for (d in 1..radius) {
                    if (i - d >= 0) sum += from[start + (i - d) * step] * weights[d]
                    if (i + d < length) sum += from[start + (i + d) * step] * weights[d]
                }
                to[start + i * step] = sum
            }
        }
    }

    fun tileX(tile: Int): Int = tileXs[tile]
    fun tileY(tile: Int): Int = tileYs[tile]
    fun tileWidth(tile: Int): Int = tileWidths[tile]
    fun tileHeight(tile: Int): Int = tileHeights[tile]

    /** Where the tile's left edge is, in pixels from the pixel the glyph's origin is in. */
    fun tileLeft(tile: Int): Int = tileLefts[tile]

    /** Where the tile's top edge is, in pixels from the pixel row of the baseline. */
    fun tileTop(tile: Int): Int = tileTops[tile]

    /** The id of the page the tile is in, see [pages]. */
    fun tilePage(tile: Int): Int = tilePages[tile]

    private fun place(width: Int, height: Int, color: Boolean, masks: Boolean): Pair<Page, Int>? {
        // One pixel of space around each glyph, so that sampling one never reaches the next.
        val w = width + 1
        val h = height + 1
        for (page in pageList) {
            if (page.color != color || page.masks != masks) continue
            val at = page.packer.allocate(w, h)
            if (at >= 0) return page to at
        }
        var oldest: Page? = null
        for (page in pageList) {
            if (page.color != color || page.masks != masks) continue
            if (oldest == null || page.lastUsed < oldest.lastUsed) oldest = page
        }
        // Masks of paths that were not drawn for a few frames go: a canvas that animates makes
        // new ones in every frame. Glyphs are kept longer, they come back.
        val keep = if (masks) MASK_FRAMES else keepFrames
        if (oldest != null && oldest.lastUsed <= frame - keep) {
            evict(oldest)
            val at = oldest.packer.allocate(w, h)
            if (at >= 0) return oldest to at
        }
        val page = Page(pageList.size, color, pageSize, masks)
        pageList.add(page)
        val at = page.packer.allocate(w, h)
        return if (at >= 0) page to at else null
    }

    /** Empties [page]: its glyphs are drawn again when they are next asked for. */
    private fun evict(page: Page) {
        page.packer.clear()
        page.pixels.fill(0)
        page.touch(0, 0, pageSize, pageSize)
        keys.removeIf { tile -> tile >= 0 && tilePages[tile] == page.id }
        shadowKeys.removeIf { tile -> tile >= 0 && tilePages[tile] == page.id }
        // The keys, not the entries: on Kotlin/Native an entry is gone once the map loses one.
        val stale = masks.entries.mapNotNull { (key, tiles) -> key.takeIf { tiles.any { tilePages[it] == page.id } } }
        for (key in stale) {
            val tiles = masks.remove(key) ?: continue
            // The pieces of a large mask on other pages go with it.
            for (tile in tiles) {
                if (tilePages[tile] != page.id && tilePages[tile] >= 0) {
                    tilePages[tile] = -1
                    if (freeCount == freeTiles.size) freeTiles = freeTiles.copyOf(freeCount * 2)
                    freeTiles[freeCount++] = tile
                }
            }
        }
        for (i in 0 until tileCount) {
            if (tilePages[i] == page.id) {
                tilePages[i] = -1
                if (freeCount == freeTiles.size) freeTiles = freeTiles.copyOf(freeCount * 2)
                freeTiles[freeCount++] = i
            }
        }
    }

    private fun newTile(): Int {
        if (freeCount > 0) return freeTiles[--freeCount]
        if (tileCount == tileXs.size) {
            val size = tileCount * 2
            tileXs = tileXs.copyOf(size); tileYs = tileYs.copyOf(size)
            tileWidths = tileWidths.copyOf(size); tileHeights = tileHeights.copyOf(size)
            tileLefts = tileLefts.copyOf(size); tileTops = tileTops.copyOf(size)
            tilePages = tilePages.copyOf(size)
        }
        return tileCount++
    }

    /** Copies the part of [bitmap] from ([fromX], [fromY]), [w] by [h], to ([x], [y]) in [page]. */
    private fun copy(bitmap: GlyphBitmap, fromX: Int, fromY: Int, w: Int, h: Int, page: Page, x: Int, y: Int) {
        val bytes = if (bitmap.color) 4 else 1
        val stride = bitmap.width * bytes
        val row = w * bytes
        for (r in 0 until h) {
            val from = (fromY + r) * stride + fromX * bytes
            bitmap.pixels.copyInto(page.pixels, ((y + r) * pageSize + x) * bytes, from, from + row)
        }
        page.touch(x, y, x + w, y + h)
    }

    private companion object {
        const val NO_PIXELS = -1

        /** The largest side of a shadow's tile, in pixels: a seventh of a page's area at most. */
        const val MAX_SHADOW_SIDE = 384f

        /** The blur, as a Gaussian's sigma in pixels, below which it is weighed out exactly. */
        const val EXACT_SIGMA = 2f

        /** Frames after which a page of path masks that was not drawn from can be emptied. */
        const val MASK_FRAMES = 3

        /** How often the empty paths are looked through, in frames. */
        const val EMPTY_SWEEP_FRAMES = 16L

        /**
         * How many brightness steps glyphs are drawn in. Skia's own glyph cache has as many for
         * masks of one channel (three bits of luminance), so that each step here is one there.
         */
        const val LUMINANCE_STEPS = 8

        /** Font, glyph, size in eighths of a pixel, brightness step and subpixel position in one number. */
        fun key(font: FontId, glyph: Int, size: Float, subpixel: Int, step: Int): Long {
            val eighths = (size * 8f + 0.5f).toInt().coerceIn(0, 0xFFFF)
            return (font.value.toLong() shl 37) or ((glyph.toLong() and 0xFFFF) shl 21) or
                (eighths.toLong() shl 5) or ((step.toLong() and 7) shl 2) or (subpixel.toLong() and 3)
        }

        /** The brightness of a colour from 0 to 255, weighted as Skia weighs it for glyph masks. */
        fun luminance(argb: Int): Int =
            (((argb ushr 16) and 0xFF) * 54 + ((argb ushr 8) and 0xFF) * 183 + (argb and 0xFF) * 19) shr 8
    }
}

/** How many positions between two pixels a glyph is drawn at, horizontally. */
const val SUBPIXELS = 4

/**
 * A map from `Long` to `Int` that boxes nothing, for lookups made thousands of times a frame.
 * Open addressing with linear probing; [ABSENT] is what is not there.
 */
internal class LongIntMap {
    private var keys = LongArray(1024)
    private var values = IntArray(1024)
    private var used = BooleanArray(1024)
    private var size = 0

    fun get(key: Long): Int {
        var i = slot(key, keys.size)
        while (used[i]) {
            if (keys[i] == key) return values[i]
            i = (i + 1) and (keys.size - 1)
        }
        return ABSENT
    }

    fun put(key: Long, value: Int) {
        if ((size + 1) * 2 > keys.size) rehash(keys.size * 2)
        var i = slot(key, keys.size)
        while (used[i]) {
            if (keys[i] == key) {
                values[i] = value
                return
            }
            i = (i + 1) and (keys.size - 1)
        }
        used[i] = true
        keys[i] = key
        values[i] = value
        size++
    }

    /** Removes every entry whose value [predicate] accepts. Rare: it builds the table anew. */
    fun removeIf(predicate: (Int) -> Boolean) {
        val oldKeys = keys
        val oldValues = values
        val oldUsed = used
        reset(oldKeys.size)
        for (i in oldKeys.indices) {
            if (oldUsed[i] && !predicate(oldValues[i])) put(oldKeys[i], oldValues[i])
        }
    }

    private fun reset(capacity: Int) {
        keys = LongArray(capacity)
        values = IntArray(capacity)
        used = BooleanArray(capacity)
        size = 0
    }

    private fun rehash(capacity: Int) {
        val oldKeys = keys
        val oldValues = values
        val oldUsed = used
        reset(capacity)
        for (i in oldKeys.indices) if (oldUsed[i]) put(oldKeys[i], oldValues[i])
    }

    private fun slot(key: Long, capacity: Int): Int {
        var h = key * -0x61c8864680b583ebL
        h = h xor (h ushr 29)
        return h.toInt() and (capacity - 1)
    }

    companion object {
        const val ABSENT = Int.MIN_VALUE
    }
}
