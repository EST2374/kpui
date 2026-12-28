package dev.kpui.gpu

import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathClip
import dev.kpui.PathGradient
import dev.kpui.PathPaint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Finishes the mask of a path that a [PathPaint] fills, on the CPU and in place: its clips are
 * drawn as masks too and cut from it, and a gradient turns it into a picture in colour. So the
 * shaders and the draw calls know nothing of either.
 */
internal class MaskPainter(private val blur: MaskBlur) {
    private val ramp = IntArray(RAMP)

    // The colours [ramp] was made of: a shape that moves has the same ones frame after frame, also where
    // its gradient is a new object each time.
    private var ramped: List<LinearGradient.Stop>? = null

    // The colours along a row of a gradient that runs straight across.
    private var across = IntArray(0)

    // What a path covers, kept while its bitmap becomes a picture in colour.
    private var coverage = ByteArray(0)

    // How much of each pixel of the mask a clip does not let through, 255 for nothing.
    private var kept = ByteArray(0)

    // The clips drawn last: what cuts one shape of a layer cuts all of them, one after the other.
    private class ClipMask(val path: Path, val revision: Int, val scaleX: Float, val scaleY: Float, val x: Float, val y: Float) {
        val bitmap = GlyphBitmap()
        var covers = false
        var lastUsed = 0L
    }

    private val clipMasks = ArrayList<ClipMask>()
    private var frame = 0L

    fun beginFrame() {
        frame++
        if (clipMasks.isNotEmpty()) clipMasks.removeAll { it.lastUsed < frame - 1 }
    }

    /**
     * Applies [paint] to the mask in [bitmap], drawn at ([scaleX], [scaleY]) with its origin at
     * ([subpixelX], [subpixelY]). Returns false if nothing is left of it.
     */
    fun paint(
        rasterizer: PathRasterizer, bitmap: GlyphBitmap, paint: PathPaint,
        scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float,
    ): Boolean {
        for (clip in paint.clips) {
            if (!cut(rasterizer, bitmap, clip, scaleX, scaleY, subpixelX, subpixelY)) return false
        }
        paint.gradient?.let { fill(bitmap, it, scaleX, scaleY, subpixelX, subpixelY) }
        return true
    }

    private fun cut(
        rasterizer: PathRasterizer, bitmap: GlyphBitmap, clip: PathClip,
        scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float,
    ): Boolean {
        // Shapes let nothing through outside themselves: what lies beyond them is not worked on, and
        // takes no room in the atlas. A layer wider than its stage is the usual case (Lottie).
        if (clip.holes.isEmpty() && !crop(rasterizer, bitmap, clip, scaleX, scaleY, subpixelX, subpixelY)) return false
        val size = bitmap.width * bitmap.height
        if (kept.size < size) kept = ByteArray(max(size, kept.size * 2))
        kept.fill(-1, 0, size)
        for (shape in clip.shapes) keep(bitmap, mask(rasterizer, shape, scaleX, scaleY, subpixelX, subpixelY), hole = false)
        for (hole in clip.holes) keep(bitmap, mask(rasterizer, hole, scaleX, scaleY, subpixelX, subpixelY), hole = true)
        val pixels = bitmap.pixels
        var any = false
        for (i in 0 until size) {
            val coverage = pixels[i].toInt() and 0xFF
            if (coverage == 0) continue
            val left = times(coverage, 255 - (kept[i].toInt() and 0xFF))
            pixels[i] = left.toByte()
            if (left != 0) any = true
        }
        return any
    }

    /** Cuts [bitmap] down to the box around the shapes of [clip]. Returns false if nothing of it is in there. */
    private fun crop(
        rasterizer: PathRasterizer, bitmap: GlyphBitmap, clip: PathClip,
        scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float,
    ): Boolean {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        for (shape in clip.shapes) {
            val mask = mask(rasterizer, shape, scaleX, scaleY, subpixelX, subpixelY) ?: continue
            left = min(left, mask.left)
            top = min(top, mask.top)
            right = max(right, mask.left + mask.width)
            bottom = max(bottom, mask.top + mask.height)
        }
        left = max(left, bitmap.left)
        top = max(top, bitmap.top)
        right = min(right, bitmap.left + bitmap.width)
        bottom = min(bottom, bitmap.top + bitmap.height)
        if (right <= left || bottom <= top) return false
        val width = right - left
        val height = bottom - top
        if (width == bitmap.width && height == bitmap.height) return true
        // Towards the start of the array, so no row is written over before it is read.
        val pixels = bitmap.pixels
        val from = (top - bitmap.top) * bitmap.width + left - bitmap.left
        for (y in 0 until height) pixels.copyInto(pixels, y * width, from + y * bitmap.width, from + y * bitmap.width + width)
        bitmap.left = left
        bitmap.top = top
        bitmap.width = width
        bitmap.height = height
        return true
    }

    /**
     * Multiplies what is kept from sight with what [mask] keeps: of a shape all but its inside,
     * of a hole its inside. `null` is a path that covers nothing.
     */
    private fun keep(bitmap: GlyphBitmap, mask: GlyphBitmap?, hole: Boolean) {
        if (mask == null) {
            if (hole) kept.fill(0, 0, bitmap.width * bitmap.height)
            return
        }
        val x0 = max(0, mask.left - bitmap.left)
        val x1 = min(bitmap.width, mask.left - bitmap.left + mask.width)
        for (y in 0 until bitmap.height) {
            val row = y * bitmap.width
            val my = y + bitmap.top - mask.top
            if (my < 0 || my >= mask.height || x1 <= x0) {
                if (hole) kept.fill(0, row, row + bitmap.width)
                continue
            }
            if (hole) {
                kept.fill(0, row, row + x0)
                kept.fill(0, row + x1, row + bitmap.width)
            }
            var from = my * mask.width + x0 + bitmap.left - mask.left
            for (i in row + x0 until row + x1) {
                val coverage = mask.pixels[from++].toInt() and 0xFF
                kept[i] = times(kept[i].toInt() and 0xFF, if (hole) coverage else 255 - coverage).toByte()
            }
        }
    }

    private fun mask(
        rasterizer: PathRasterizer, path: Path, scaleX: Float, scaleY: Float, x: Float, y: Float,
    ): GlyphBitmap? {
        var found = clipMasks.firstOrNull {
            it.path === path && it.revision == path.revision && it.scaleX == scaleX && it.scaleY == scaleY && it.x == x && it.y == y
        }
        if (found == null) {
            found = ClipMask(path, path.revision, scaleX, scaleY, x, y)
            found.covers = rasterizer.rasterize(path, scaleX, scaleY, x, y, false, 0f, found.bitmap)
            if (found.covers) blur.soften(found.bitmap, path, scaleX, scaleY)
            if (clipMasks.size == CLIP_MASKS) clipMasks.removeAt(0)
            clipMasks.add(found)
        }
        found.lastUsed = frame
        return if (found.covers) found.bitmap else null
    }

    /** Makes the mask in [bitmap] a picture of [gradient]'s colours, premultiplied. */
    private fun fill(bitmap: GlyphBitmap, gradient: PathGradient, scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float) {
        val ramp = ramp
        if (gradient.stops != ramped) {
            for (i in 0 until RAMP) ramp[i] = premultiplied(gradient.colorAt(i / (RAMP - 1f)).argb)
            // Its own list, as the gradient's may change.
            ramped = gradient.stops.toList()
        }
        val width = bitmap.width
        val height = bitmap.height
        val size = width * height
        if (coverage.size < size) coverage = ByteArray(max(size, coverage.size * 2))
        val coverage = coverage
        bitmap.pixels.copyInto(coverage, 0, 0, size)
        bitmap.reset(width, height, color = true)
        val out = bitmap.pixels
        val extent = gradient.hasExtent
        val radial = gradient.isRadial
        val last = premultiplied(gradient.stops.last().color.argb)
        // From a pixel's middle back to the path's coordinates, and from there to the gradient's.
        val det = if (extent) 1f / (gradient.a * gradient.d - gradient.b * gradient.c) else 0f
        val stepX = 1f / scaleX
        // Colours that run straight down a shape, as most skies and waters do, are one colour along a row.
        val rows = !extent || !radial && gradient.d == 0f
        // And those that run straight across are the same in every row.
        val columns = !rows && !radial && gradient.c == 0f
        if (columns) {
            if (across.size < width) across = IntArray(max(width, across.size * 2))
            for (x in 0 until width) across[x] = ramp[step(gradient.d * ((bitmap.left + x + 0.5f - subpixelX) * stepX - gradient.tx) * det)]
        }
        val across = across
        var i = 0
        for (y in 0 until height) {
            val py = (bitmap.top + y + 0.5f - subpixelY) / scaleY - gradient.ty
            var color = if (!extent) last else if (rows) ramp[step((0f - gradient.c * py) * det)] else 0
            for (x in 0 until width) {
                val alpha = coverage[i].toInt() and 0xFF
                if (alpha != 0) {
                    if (columns) {
                        color = across[x]
                    } else if (!rows) {
                        val px = (bitmap.left + x + 0.5f - subpixelX) * stepX - gradient.tx
                        val u = (gradient.d * px - gradient.c * py) * det
                        val t = if (radial) {
                            val v = (gradient.a * py - gradient.b * px) * det
                            sqrt(u * u + v * v)
                        } else {
                            u
                        }
                        color = ramp[step(t)]
                    }
                    val at = 4 * i
                    if (alpha == 255) {
                        out[at] = (color ushr 16).toByte()
                        out[at + 1] = (color ushr 8).toByte()
                        out[at + 2] = color.toByte()
                        out[at + 3] = (color ushr 24).toByte()
                    } else {
                        out[at] = times((color ushr 16) and 0xFF, alpha).toByte()
                        out[at + 1] = times((color ushr 8) and 0xFF, alpha).toByte()
                        out[at + 2] = times(color and 0xFF, alpha).toByte()
                        out[at + 3] = times(color ushr 24, alpha).toByte()
                    }
                }
                i++
            }
        }
    }

    // Which of the ramp's colours is at [t] of the gradient's way.
    private fun step(t: Float): Int {
        val step = (t * (RAMP - 1) + 0.5f).toInt()
        return if (step < 0) 0 else if (step > RAMP - 1) RAMP - 1 else step
    }

    private fun premultiplied(argb: Int): Int {
        val a = argb ushr 24
        return (a shl 24) or (times((argb ushr 16) and 0xFF, a) shl 16) or (times((argb ushr 8) and 0xFF, a) shl 8) or times(argb and 0xFF, a)
    }

    private fun times(a: Int, b: Int): Int = (a * b + 127) / 255

    private companion object {
        /** How many colours a gradient is worked out in, as fine as a step between two that shows nowhere. */
        const val RAMP = 1024
        const val CLIP_MASKS = 16
    }
}
