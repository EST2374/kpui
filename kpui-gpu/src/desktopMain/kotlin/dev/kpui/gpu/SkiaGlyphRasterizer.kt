package dev.kpui.gpu

import dev.kpui.FontId
import dev.kpui.desktop.SkiaFonts
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Point
import org.jetbrains.skia.Surface
import org.jetbrains.skia.TextBlobBuilder
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Draws glyphs for the [GlyphAtlas] with Skia, in the fonts of [SkiaFonts], so that a glyph in
 * the atlas has the very pixels the Skia renderer gives it. Colour glyphs (emoji in COLR, CBDT,
 * sbix or SVG fonts) come out in colour.
 */
class SkiaGlyphRasterizer : GlyphRasterizer {
    private val paint = Paint().apply {
        color = 0xFF000000.toInt()
        isAntiAlias = true
    }
    private val colorFonts = HashMap<Int, Boolean>()
    private var surface: Surface? = null
    private var colorSurface: Surface? = null

    override fun rasterize(
        font: FontId,
        glyph: Int,
        size: Float,
        subpixelX: Float,
        luminance: Int,
        into: GlyphBitmap,
    ): Boolean {
        val skiaFont = SkiaFonts.skiaFont(font, size)
        val ids = shortArrayOf(glyph.toShort())
        val bounds = skiaFont.getBounds(ids)[0]
        if (bounds.isEmpty) return false
        // A pixel more on each side: smoothing and hinting reach a little beyond the outline.
        val left = floor(bounds.left + subpixelX).toInt() - 1
        val top = floor(bounds.top).toInt() - 1
        val width = ceil(bounds.right + subpixelX).toInt() + 1 - left
        val height = ceil(bounds.bottom).toInt() + 1 - top
        val color = colorFonts.getOrPut(font.value) {
            val tags = skiaFont.typeface?.tableTags ?: emptyArray()
            tags.any { it == "COLR" || it == "CBDT" || it == "sbix" || it == "SVG " }
        }
        val target = surfaceFor(width, height, color)
        val canvas = target.canvas
        canvas.clear(0)
        val blob = TextBlobBuilder()
            .appendRunPos(skiaFont, ids, arrayOf(Point(subpixelX - left, -top.toFloat())))
            .build() ?: return false
        // Skia picks the mask's correction for brightness from the paint, as it does on screen.
        val l = luminance.coerceIn(0, 255)
        paint.color = (0xFF shl 24) or (l shl 16) or (l shl 8) or l
        canvas.drawTextBlob(blob, 0f, 0f, paint)
        blob.close()

        into.reset(width, height, color)
        into.left = left
        into.top = top
        val bitmap = Bitmap()
        bitmap.allocPixels(if (color) ImageInfo.makeN32Premul(width, height) else ImageInfo.makeA8(width, height))
        target.readPixels(bitmap, 0, 0)
        val bytes = bitmap.readPixels() ?: return false
        bitmap.close()
        if (color) {
            // N32 is BGRA in memory on the machines Skiko runs on; the atlas keeps RGBA.
            for (i in 0 until width * height) {
                into.pixels[4 * i] = bytes[4 * i + 2]
                into.pixels[4 * i + 1] = bytes[4 * i + 1]
                into.pixels[4 * i + 2] = bytes[4 * i]
                into.pixels[4 * i + 3] = bytes[4 * i + 3]
            }
        } else {
            bytes.copyInto(into.pixels, 0, 0, width * height)
        }
        var ink = false
        val count = width * height * (if (color) 4 else 1)
        for (i in 0 until count) if (into.pixels[i].toInt() != 0) { ink = true; break }
        return ink
    }

    /** A surface at least [width] by [height], kept for the next glyph. */
    private fun surfaceFor(width: Int, height: Int, color: Boolean): Surface {
        val current = if (color) colorSurface else surface
        if (current != null && current.width >= width && current.height >= height) return current
        // Its size is read before it is closed: a closed surface has no size to give.
        val w = max(width, current?.width ?: 0).coerceAtLeast(64)
        val h = max(height, current?.height ?: 0).coerceAtLeast(64)
        current?.close()
        val made = Surface.makeRaster(if (color) ImageInfo.makeN32Premul(w, h) else ImageInfo.makeA8(w, h))
        if (color) colorSurface = made else surface = made
        return made
    }
}
