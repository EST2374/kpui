package dev.kpui.web

import dev.kpui.FontId
import dev.kpui.Path
import dev.kpui.gpu.GlyphBitmap
import dev.kpui.gpu.GlyphRasterizer
import dev.kpui.gpu.PathRasterizer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** How far a curve's lines may stray from it, in pixels. */
private const val FLATNESS = 0.02f

/**
 * Draws glyphs for the [dev.kpui.gpu.GlyphAtlas] from the outlines HarfBuzz gives, as FreeType
 * draws them for kpui-native: hinted lightly and vertically ([hintVertically]), as Skia's are on
 * Linux, and filled by their exact [Coverage]. A bold or italic that a family lacks is made as
 * Skia makes it: the outline moved outwards by a 48th of the size on each side, or leant a
 * quarter of the height to the right.
 *
 * Colour glyphs (emoji as PNGs in the font's `CBDT` table) are decoded here ([decodePng]) and
 * scaled from the font's size with a box filter, as kpui-native scales FreeType's. Glyphs of
 * the browser's own fonts are drawn by the browser ([BrowserFonts.rasterize]).
 */
class WebGlyphRasterizer(private val fonts: WebFonts) : GlyphRasterizer {
    private val coverage = Coverage()
    private val polylines = Polylines(FLATNESS)

    override fun rasterize(
        font: FontId,
        glyph: Int,
        size: Float,
        subpixelX: Float,
        luminance: Int,
        into: GlyphBitmap,
    ): Boolean {
        if (fonts.isBrowser(font)) return fonts.browser.rasterize(font, glyph, size, subpixelX, into)
        val face = fonts.face(font)
        val hbFont = face.font
        if (face.color) return colorGlyph(face, glyph, size, subpixelX, into)
        // A CFF face is hinted with its own hints, as FreeType does; others with the auto-hinter.
        val cff = face.cffOutline(glyph, size)
        val outline: Outline
        val scale: Float
        val ys: FloatArray
        if (cff != null) {
            outline = cff
            scale = 1f
            ys = cff.ys
        } else {
            // Outlines in font units; the shaper sets its own scale before each run.
            hbFont.setScale(face.upem, face.upem)
            val svg = hbFont.glyphToPath(glyph)
            if (svg.isEmpty()) return false
            outline = Outline.parse(svg)
            scale = size / face.upem
            val metrics = face.hints.styleOf(glyph)?.let { face.hints.metrics(it) }
            ys = if (metrics != null) hintVertically(outline, face.upem, size, metrics) else hintCjk(outline, size, face.hints.cjk)
        }
        if (outline.xs.isEmpty()) return false
        val lean = if (face.slant) SLANT else 0f

        // The outline in pixels, y downwards, leant for a synthetic italic.
        polylines.clear()
        var p = 0
        fun x(i: Int) = outline.xs[i] * scale + lean * ys[i]
        fun y(i: Int) = -ys[i]
        for (command in outline.commands) {
            when (command) {
                'M' -> { polylines.moveTo(x(p), y(p)); p++ }
                'L' -> { polylines.lineTo(x(p), y(p)); p++ }
                'Q' -> { polylines.quadTo(x(p), y(p), x(p + 1), y(p + 1)); p += 2 }
                'C' -> { polylines.cubicTo(x(p), y(p), x(p + 1), y(p + 1), x(p + 2), y(p + 2)); p += 3 }
                'Z' -> polylines.close()
            }
        }
        if (face.embolden) embolden(polylines, size / 48f)

        val points = polylines.points
        var x0 = Float.POSITIVE_INFINITY
        var x1 = Float.NEGATIVE_INFINITY
        var y0 = Float.POSITIVE_INFINITY
        var y1 = Float.NEGATIVE_INFINITY
        for (i in 0 until polylines.count) {
            x0 = min(x0, points[2 * i]); x1 = max(x1, points[2 * i])
            y0 = min(y0, points[2 * i + 1]); y1 = max(y1, points[2 * i + 1])
        }
        if (x1 <= x0 || y1 <= y0) return false
        val left = floor(x0 + subpixelX).toInt()
        val top = floor(y0).toInt()
        // A pixel more on the right: the coverage of a line ends in the pixel after it.
        val width = ceil(x1 + subpixelX).toInt() - left + 1
        val height = ceil(y1).toInt() - top
        if (width <= 0 || height <= 0) return false
        into.reset(width, height, color = false)
        into.left = left
        into.top = top
        coverage.reset(width, height)
        fill(polylines, coverage, 1f, 0f, 0f, 1f, subpixelX - left, -top.toFloat())
        return coverage.write(into.pixels)
    }

    /** A bitmap glyph from the font's largest size, scaled down with a box filter. */
    private fun colorGlyph(face: WebFonts.Face, glyph: Int, size: Float, subpixelX: Float, into: GlyphBitmap): Boolean {
        val ppem = face.strikePpem
        if (ppem <= 0) return false
        val pixels = decodePng(face.font.getGlyphColorPng(glyph)?.toByteArray() ?: return false) ?: return false
        val (bearingX, bearingY) = face.bitmapBearings(glyph) ?: return false
        val scale = size / ppem
        val sourceWidth = pixels.width
        val sourceHeight = pixels.height
        val x0 = bearingX * scale + subpixelX
        val y0 = -bearingY * scale
        val left = floor(x0).toInt()
        val top = floor(y0).toInt()
        val width = ceil(x0 + sourceWidth * scale).toInt() - left
        val height = ceil(y0 + sourceHeight * scale).toInt() - top
        if (width <= 0 || height <= 0) return false
        into.reset(width, height, color = true)
        into.left = left
        into.top = top
        val source = pixels.argb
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
                    val c = source[sy * sourceWidth + sx]
                    sum[0] += ((c ushr 16) and 0xFF) * w
                    sum[1] += ((c ushr 8) and 0xFF) * w
                    sum[2] += (c and 0xFF) * w
                    sum[3] += (c ushr 24) * w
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
        /** Skia's synthetic italic leans a quarter of the height to the right. */
        const val SLANT = 0.25f
    }
}

/**
 * Moves every polygon's points [amount] pixels away from the ink, along the bisector of their
 * corners, as FreeType's `FT_Outline_Embolden` does for a bold made from a regular face.
 */
private fun embolden(polylines: Polylines, amount: Float) {
    val p = polylines.points
    // Which side the ink is on follows from the way the outlines run, as a whole.
    var area = 0f
    for (index in polylines.starts.indices) {
        val start = polylines.starts[index]
        val n = polylines.size(index)
        for (k in 0 until n) {
            val i = start + k
            val j = start + (k + 1) % n
            area += p[2 * i] * p[2 * j + 1] - p[2 * j] * p[2 * i + 1]
        }
    }
    val side = if (area > 0f) -1f else 1f
    for (index in polylines.starts.indices) {
        val start = polylines.starts[index]
        val n = polylines.size(index)
        if (n < 3) continue
        val moved = FloatArray(2 * n)
        for (k in 0 until n) {
            val i = start + k
            val prev = start + (k + n - 1) % n
            val next = start + (k + 1) % n
            val (ax, ay) = unitNormal(p[2 * prev], p[2 * prev + 1], p[2 * i], p[2 * i + 1])
            val (bx, by) = unitNormal(p[2 * i], p[2 * i + 1], p[2 * next], p[2 * next + 1])
            // The miter: as far along the bisector as keeps both edges [amount] away, within reason.
            val dot = (ax * bx + ay * by).coerceAtLeast(-0.75f)
            val mx = (ax + bx) / (1f + dot)
            val my = (ay + by) / (1f + dot)
            moved[2 * k] = p[2 * i] + side * mx * amount
            moved[2 * k + 1] = p[2 * i + 1] + side * my * amount
        }
        moved.copyInto(p, 2 * start)
    }
}

private fun unitNormal(x0: Float, y0: Float, x1: Float, y1: Float): Pair<Float, Float> {
    val l = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0))
    return if (l == 0f) 0f to 0f else -(y1 - y0) / l to (x1 - x0) / l
}

/**
 * Draws path masks for the [dev.kpui.gpu.GlyphAtlas] by their exact [Coverage]: filled by the
 * path's own rule, or stroked with round caps and joins, as the Skia renderer does.
 */
class WebPathRasterizer : PathRasterizer {
    private val coverage = Coverage()
    private var shape = Polylines(1f)
    private var outline = Polylines(1f)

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
        val units = max(abs(scaleX), abs(scaleY))
        // An outline reaches half its width beyond the path; a hairline (width 0) a pixel.
        val reach = (if (stroke) strokeWidth / 2f * units else 0f) + 2f
        val left = floor(minX + subpixelX - reach).toInt()
        val top = floor(minY + subpixelY - reach).toInt()
        val width = ceil(maxX + subpixelX + reach).toInt() - left
        val height = ceil(maxY + subpixelY + reach).toInt() - top
        if (width <= 0 || height <= 0) return false
        into.reset(width, height, color = false)
        into.left = left
        into.top = top

        // The path in its own units, its curves cut finely enough for its scale.
        val tolerance = FLATNESS / units
        shape = Polylines(tolerance)
        var i = 0
        for (k in 0 until path.verbCount) when (path.verb(k)) {
            Path.Verb.Move -> { shape.moveTo(p(i), p(i + 1)); i += 2 }
            Path.Verb.Line -> { shape.lineTo(p(i), p(i + 1)); i += 2 }
            Path.Verb.Quad -> { shape.quadTo(p(i), p(i + 1), p(i + 2), p(i + 3)); i += 4 }
            Path.Verb.Cubic -> { shape.cubicTo(p(i), p(i + 1), p(i + 2), p(i + 3), p(i + 4), p(i + 5)); i += 6 }
            Path.Verb.Close -> shape.close()
        }
        val filled = if (stroke) {
            // A hairline is a pixel wide whatever the scale.
            val wide = if (strokeWidth > 0f) strokeWidth else 1f / units
            outline = Polylines(tolerance)
            stroke(shape, wide, tolerance, outline)
            outline
        } else {
            shape
        }
        coverage.reset(width, height)
        fill(filled, coverage, scaleX, 0f, 0f, scaleY, subpixelX - left, subpixelY - top)
        return coverage.write(into.pixels, evenOdd = path.isEvenOdd && !stroke)
    }
}
