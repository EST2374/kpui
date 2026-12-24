package dev.kpui.native

import dev.kpui.FontId
import dev.kpui.Path
import dev.kpui.gpu.GlyphBitmap
import dev.kpui.gpu.GlyphRasterizer
import dev.kpui.gpu.PathRasterizer
import dev.kpui.native.c.*
import kotlinx.cinterop.*
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Draws glyphs for the [dev.kpui.gpu.GlyphAtlas] with FreeType, in the fonts of [FreeTypeFonts],
 * as Skia does on Linux: outlines hinted lightly (vertically only), moved by the fraction of a
 * pixel the glyph starts at, and filled with FreeType's anti-aliasing rasteriser. Colour glyphs
 * (emoji in bitmap fonts) are scaled from the font's nearest size.
 */
class FreeTypeGlyphRasterizer : GlyphRasterizer {
    override fun rasterize(
        font: FontId,
        glyph: Int,
        size: Float,
        subpixelX: Float,
        luminance: Int,
        into: GlyphBitmap,
    ): Boolean {
        val entry = FreeTypeFonts.face(font)
        val face = entry.face
        if (entry.color && face.pointed.num_fixed_sizes > 0) return colorGlyph(face, glyph, size, subpixelX, into)
        if (FT_Set_Char_Size(face, 0, (size * 64f).roundToLong().convert(), 72u, 72u) != 0) return false
        if (FT_Load_Glyph(face, glyph.toUInt(), LOAD_FLAGS) != 0) return false
        val slot = face.pointed.glyph!!.pointed
        if (slot.format != FT_GLYPH_FORMAT_OUTLINE) return false
        val outline = slot.outline.ptr
        if (entry.embolden) {
            // Skia's strength for a bold made from a regular face: a 24th of the em.
            val strength = FT_MulFix(face.pointed.units_per_EM.convert(), face.pointed.size!!.pointed.metrics.y_scale) / 24
            FT_Outline_Embolden(outline, strength)
        }
        if (entry.slant) memScoped {
            // Skia's synthetic italic leans a quarter of the height to the right.
            val matrix = alloc<FT_Matrix>().apply { xx = 0x10000; xy = 0x4000; yx = 0; yy = 0x10000 }
            FT_Outline_Transform(outline, matrix.ptr)
        }
        FT_Outline_Translate(outline, (subpixelX * 64f).roundToLong().convert(), 0)
        return render(outline, into)
    }

    /** A bitmap glyph from the font's size closest above, scaled down with a box filter. */
    private fun colorGlyph(face: FT_Face, glyph: Int, size: Float, subpixelX: Float, into: GlyphBitmap): Boolean {
        val sizes = face.pointed.available_sizes!!
        var best = 0
        for (i in 0 until face.pointed.num_fixed_sizes) {
            if (sizes[i].y_ppem > sizes[best].y_ppem && sizes[best].y_ppem / 64f < size) best = i
        }
        if (FT_Select_Size(face, best) != 0) return false
        if (FT_Load_Glyph(face, glyph.toUInt(), FT_LOAD_COLOR.toInt()) != 0) return false
        val slot = face.pointed.glyph!!.pointed
        val bitmap = slot.bitmap
        if (bitmap.pixel_mode.toUInt() != FT_PIXEL_MODE_BGRA || bitmap.width == 0u) return false
        val scale = size / (sizes[best].y_ppem / 64f)
        val sourceWidth = bitmap.width.toInt()
        val sourceHeight = bitmap.rows.toInt()
        val x0 = slot.bitmap_left * scale + subpixelX
        val y0 = -slot.bitmap_top * scale
        val left = floor(x0).toInt()
        val top = floor(y0).toInt()
        val width = ceil(x0 + sourceWidth * scale).toInt() - left
        val height = ceil(y0 + sourceHeight * scale).toInt() - top
        into.reset(width, height, color = true)
        into.left = left
        into.top = top
        val source = bitmap.buffer!!
        val pitch = bitmap.pitch
        // Each target pixel averages the source pixels it covers, weighted by how much.
        val sum = FloatArray(4)
        for (ty in 0 until height) for (tx in 0 until width) {
            val sx0 = (left + tx - x0) / scale
            val sx1 = (left + tx + 1 - x0) / scale
            val sy0 = (top + ty - y0) / scale
            val sy1 = (top + ty + 1 - y0) / scale
            sum.fill(0f)
            var area = 0f
            var sy = max(0, floor(sy0).toInt())
            while (sy < min(sourceHeight, ceil(sy1).toInt())) {
                val wy = min(sy1, sy + 1f) - max(sy0, sy.toFloat())
                var sx = max(0, floor(sx0).toInt())
                while (sx < min(sourceWidth, ceil(sx1).toInt())) {
                    val w = (min(sx1, sx + 1f) - max(sx0, sx.toFloat())) * wy
                    val at = sy * pitch + sx * 4
                    sum[0] += (source[at + 2].toInt() and 0xFF) * w
                    sum[1] += (source[at + 1].toInt() and 0xFF) * w
                    sum[2] += (source[at].toInt() and 0xFF) * w
                    sum[3] += (source[at + 3].toInt() and 0xFF) * w
                    area += w
                    sx++
                }
                sy++
            }
            val full = (sx1 - sx0) * (sy1 - sy0)
            if (area <= 0f || full <= 0f) continue
            val out = 4 * (ty * width + tx)
            for (c in 0 until 4) into.pixels[out + c] = (sum[c] / full).roundToInt().coerceIn(0, 255).toByte()
        }
        return true
    }

    private companion object {
        val LOAD_FLAGS = FT_LOAD_TARGET_LIGHT.toInt() or FT_LOAD_NO_BITMAP.toInt()
    }
}

/**
 * Draws path masks for the [dev.kpui.gpu.GlyphAtlas] with FreeType: a [Path] becomes a FreeType
 * outline, filled with the non-zero rule as Skia fills, or first stroked with FreeType's stroker,
 * with round caps and joins as the Skia renderer strokes.
 */
class FreeTypePathRasterizer : PathRasterizer {
    override fun rasterize(
        path: Path,
        scaleX: Float,
        scaleY: Float,
        subpixelX: Float,
        subpixelY: Float,
        stroke: Boolean,
        strokeWidth: Float,
        into: GlyphBitmap,
    ): Boolean {
        fun p(i: Int) = path.coordinate(i)
        if (path.coordinateCount == 0) return false
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (i in 0 until path.coordinateCount / 2) {
            val x = p(2 * i) * scaleX
            val y = p(2 * i + 1) * scaleY
            minX = min(minX, x); maxX = max(maxX, x)
            minY = min(minY, y); maxY = max(maxY, y)
        }
        if (!stroke && (maxX <= minX || maxY <= minY)) return false
        // An outline reaches half its width beyond the path; a hairline (width 0) a pixel.
        val reach = (if (stroke) strokeWidth / 2f * max(abs(scaleX), abs(scaleY)) else 0f) + 2f
        val left = floor(minX + subpixelX - reach).toInt()
        val top = floor(minY + subpixelY - reach).toInt()
        val width = ceil(maxX + subpixelX + reach).toInt() - left
        val height = ceil(maxY + subpixelY + reach).toInt() - top
        if (width <= 0 || height <= 0) return false
        into.reset(width, height, color = false)
        into.left = left
        into.top = top

        val library = FreeTypeFonts.library
        return memScoped {
            val outline = alloc<FT_Outline>()
            val made = if (stroke) {
                // A hairline is a pixel wide whatever the scale.
                val wide = if (strokeWidth > 0f) strokeWidth else 1f / max(abs(scaleX), abs(scaleY))
                strokeOutline(library, path, wide, outline)
            } else {
                fillOutline(library, path, outline)
            }
            if (!made) return@memScoped false
            try {
                // From path units (times FINE) to 26.6 pixels in the bitmap, whose y runs upwards.
                val points = outline.points!!
                for (i in 0 until outline.n_points.toInt()) {
                    val point = points[i]
                    val x = point.x / FINE * scaleX + subpixelX - left
                    val y = point.y / FINE * scaleY + subpixelY - top
                    point.x = (x * 64f).roundToLong().convert()
                    point.y = ((height - y) * 64f).roundToLong().convert()
                }
                render(outline.ptr, into, translate = false)
            } finally {
                FT_Outline_Done(library, outline.ptr)
            }
        }
    }

    /** The path as a FreeType outline as it is, in path units times [FINE]. */
    private fun fillOutline(library: FT_Library, path: Path, outline: FT_Outline): Boolean {
        var points = 0
        var contours = 0
        for (k in 0 until path.verbCount) when (path.verb(k)) {
            Path.Verb.Move -> { points++; contours++ }
            Path.Verb.Line -> points++
            Path.Verb.Quad -> points += 2
            Path.Verb.Cubic -> points += 3
            Path.Verb.Close -> {}
        }
        if (points == 0 || contours == 0) return false
        if (FT_Outline_New(library, points.toUInt(), contours, outline.ptr) != 0) return false
        fun p(i: Int) = path.coordinate(i)
        var n = 0
        var c = 0
        var i = 0
        fun point(x: Float, y: Float, tag: Int) {
            outline.points!![n].x = (x * FINE).toLong().convert()
            outline.points!![n].y = (y * FINE).toLong().convert()
            outline.tags!![n] = tag.convert()
            n++
        }
        for (k in 0 until path.verbCount) when (path.verb(k)) {
            Path.Verb.Move -> {
                if (n > 0) outline.contours!![c++] = (n - 1).convert()
                point(p(i), p(i + 1), ON); i += 2
            }
            Path.Verb.Line -> { point(p(i), p(i + 1), ON); i += 2 }
            Path.Verb.Quad -> { point(p(i), p(i + 1), CONIC); point(p(i + 2), p(i + 3), ON); i += 4 }
            Path.Verb.Cubic -> {
                point(p(i), p(i + 1), CUBIC); point(p(i + 2), p(i + 3), CUBIC); point(p(i + 4), p(i + 5), ON); i += 6
            }
            Path.Verb.Close -> {}
        }
        outline.contours!![c++] = (n - 1).convert()
        outline.n_points = n.convert()
        outline.n_contours = c.convert()
        // FreeType fills by the non-zero rule unless told otherwise.
        if (path.isEvenOdd) outline.flags = outline.flags or FT_OUTLINE_EVEN_ODD_FILL.convert()
        return true
    }

    /** The outline of the path's stroke, [width] path units wide, in path units times [FINE]. */
    private fun strokeOutline(library: FT_Library, path: Path, width: Float, outline: FT_Outline): Boolean = memScoped {
        val strokerVar = alloc<FT_StrokerVar>()
        if (FT_Stroker_New(library, strokerVar.ptr) != 0) return@memScoped false
        val stroker = strokerVar.value
        try {
            FT_Stroker_Set(
                stroker, (width / 2f * FINE).roundToLong().convert(),
                FT_STROKER_LINECAP_ROUND, FT_STROKER_LINEJOIN_ROUND, 0,
            )
            val to = alloc<FT_Vector>()
            val c1 = alloc<FT_Vector>()
            val c2 = alloc<FT_Vector>()
            fun set(v: FT_Vector, x: Float, y: Float) { v.x = (x * FINE).toLong().convert(); v.y = (y * FINE).toLong().convert() }
            fun p(i: Int) = path.coordinate(i)
            var i = 0
            var open = false
            var verbIndex = 0
            while (verbIndex < path.verbCount) {
                when (path.verb(verbIndex)) {
                    Path.Verb.Move -> {
                        if (open) FT_Stroker_EndSubPath(stroker)
                        // Whether this subpath is closed decides its caps.
                        var k = verbIndex + 1
                        while (k < path.verbCount && path.verb(k) != Path.Verb.Move && path.verb(k) != Path.Verb.Close) k++
                        val closed = k < path.verbCount && path.verb(k) == Path.Verb.Close
                        set(to, p(i), p(i + 1)); i += 2
                        FT_Stroker_BeginSubPath(stroker, to.ptr, if (closed) 0u else 1u)
                        open = true
                    }
                    Path.Verb.Line -> { set(to, p(i), p(i + 1)); i += 2; FT_Stroker_LineTo(stroker, to.ptr) }
                    Path.Verb.Quad -> {
                        set(c1, p(i), p(i + 1)); set(to, p(i + 2), p(i + 3)); i += 4
                        FT_Stroker_ConicTo(stroker, c1.ptr, to.ptr)
                    }
                    Path.Verb.Cubic -> {
                        set(c1, p(i), p(i + 1)); set(c2, p(i + 2), p(i + 3)); set(to, p(i + 4), p(i + 5)); i += 6
                        FT_Stroker_CubicTo(stroker, c1.ptr, c2.ptr, to.ptr)
                    }
                    Path.Verb.Close -> if (open) { FT_Stroker_EndSubPath(stroker); open = false }
                }
                verbIndex++
            }
            if (open) FT_Stroker_EndSubPath(stroker)
            val points = alloc<UIntVar>()
            val contours = alloc<UIntVar>()
            if (FT_Stroker_GetCounts(stroker, points.ptr, contours.ptr) != 0 || points.value == 0u) return@memScoped false
            if (FT_Outline_New(library, points.value, contours.value.toInt(), outline.ptr) != 0) return@memScoped false
            outline.n_points = 0.convert()
            outline.n_contours = 0.convert()
            FT_Stroker_Export(stroker, outline.ptr)
            true
        } finally {
            FT_Stroker_Done(stroker)
        }
    }

    private companion object {
        /** Path units are often a 24th of an icon; 26.6 alone would round its curves to 1/64. */
        const val FINE = 64f * 16f

        const val ON = 1
        const val CONIC = 0
        const val CUBIC = 2
    }
}

/**
 * Fills [outline] into [into] with FreeType's anti-aliasing rasteriser, as one byte of coverage
 * a pixel. With [translate], the bitmap is sized to the outline's pixels and placed where they
 * are (for glyphs); otherwise [into] is sized and placed already and the outline is in its
 * coordinates (for paths). Returns whether any pixel is covered.
 */
private fun render(outline: CPointer<FT_Outline>, into: GlyphBitmap, translate: Boolean = true): Boolean = memScoped {
    if (translate) {
        val box = alloc<FT_BBox>()
        FT_Outline_Get_CBox(outline, box.ptr)
        val left = floor(box.xMin / 64f).toInt()
        val right = ceil(box.xMax / 64f).toInt()
        val bottom = floor(box.yMin / 64f).toInt()
        val top = ceil(box.yMax / 64f).toInt()
        if (right <= left || top <= bottom) return@memScoped false
        into.reset(right - left, top - bottom, color = false)
        into.left = left
        into.top = -top
        FT_Outline_Translate(outline, (-left * 64L).convert(), (-bottom * 64L).convert())
    }
    val width = into.width
    val height = into.height
    into.pixels.usePinned { pinned ->
        val bitmap = alloc<FT_Bitmap>().apply {
            rows = height.toUInt()
            this.width = width.toUInt()
            pitch = width
            buffer = pinned.addressOf(0).reinterpret()
            num_grays = 256u
            pixel_mode = FT_PIXEL_MODE_GRAY.toUByte()
        }
        if (FT_Outline_Get_Bitmap(FreeTypeFonts.library, outline, bitmap.ptr) != 0) return@memScoped false
    }
    for (i in 0 until width * height) if (into.pixels[i].toInt() != 0) return@memScoped true
    false
}
