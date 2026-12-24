package dev.kpui.gpu

import dev.kpui.Path
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathFillMode
import org.jetbrains.skia.Surface
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import org.jetbrains.skia.Path as SkiaPath

/**
 * Draws path masks for the [GlyphAtlas] with Skia, with the paint the Skia renderer uses: smooth
 * edges, and round caps and joins for outlines. The Skia path made of a [Path] is kept in
 * [Path.platformPath], where the Skia renderer keeps the same.
 */
class SkiaPathRasterizer : PathRasterizer {
    private val paint = Paint().apply {
        color = 0xFF000000.toInt()
        isAntiAlias = true
        strokeCap = PaintStrokeCap.ROUND
        strokeJoin = PaintStrokeJoin.ROUND
    }
    private var surface: Surface? = null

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
        val native = path.platformPath as? SkiaPath ?: build(path).also { path.platformPath = it }
        val bounds = native.bounds
        if (!stroke && (bounds.width <= 0f || bounds.height <= 0f)) return false
        // An outline reaches half its width beyond the path; a hairline (width 0) a pixel.
        val reach = (if (stroke) strokeWidth / 2f * max(abs(scaleX), abs(scaleY)) else 0f) + 2f
        val x0 = min(bounds.left * scaleX, bounds.right * scaleX) + subpixelX
        val x1 = max(bounds.left * scaleX, bounds.right * scaleX) + subpixelX
        val y0 = min(bounds.top * scaleY, bounds.bottom * scaleY) + subpixelY
        val y1 = max(bounds.top * scaleY, bounds.bottom * scaleY) + subpixelY
        val left = floor(x0 - reach).toInt()
        val top = floor(y0 - reach).toInt()
        val width = ceil(x1 + reach).toInt() - left
        val height = ceil(y1 + reach).toInt() - top
        if (width <= 0 || height <= 0) return false

        val target = surfaceFor(width, height)
        val canvas = target.canvas
        canvas.clear(0)
        canvas.save()
        canvas.translate(subpixelX - left, subpixelY - top)
        canvas.scale(scaleX, scaleY)
        paint.mode = if (stroke) PaintMode.STROKE else PaintMode.FILL
        paint.strokeWidth = if (stroke) strokeWidth else 0f
        canvas.drawPath(native, paint)
        canvas.restore()

        into.reset(width, height, color = false)
        into.left = left
        into.top = top
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo.makeA8(width, height))
        target.readPixels(bitmap, 0, 0)
        val bytes = bitmap.readPixels() ?: return false
        bitmap.close()
        bytes.copyInto(into.pixels, 0, 0, width * height)
        for (i in 0 until width * height) if (into.pixels[i].toInt() != 0) return true
        return false
    }

    private fun surfaceFor(width: Int, height: Int): Surface {
        val current = surface
        if (current != null && current.width >= width && current.height >= height) return current
        // Its size is read before it is closed: a closed surface has no size to give.
        val made = Surface.makeRaster(
            ImageInfo.makeA8(max(width, current?.width ?: 64), max(height, current?.height ?: 64)),
        )
        current?.close()
        surface = made
        return made
    }

    private fun build(source: Path): SkiaPath {
        val builder = PathBuilder(if (source.isEvenOdd) PathFillMode.EVEN_ODD else PathFillMode.WINDING)
        fun p(i: Int) = source.coordinate(i)
        var i = 0
        for (k in 0 until source.verbCount) {
            when (source.verb(k)) {
                Path.Verb.Move -> { builder.moveTo(p(i), p(i + 1)); i += 2 }
                Path.Verb.Line -> { builder.lineTo(p(i), p(i + 1)); i += 2 }
                Path.Verb.Quad -> { builder.quadTo(p(i), p(i + 1), p(i + 2), p(i + 3)); i += 4 }
                Path.Verb.Cubic -> { builder.cubicTo(p(i), p(i + 1), p(i + 2), p(i + 3), p(i + 4), p(i + 5)); i += 6 }
                Path.Verb.Close -> builder.closePath()
            }
        }
        return builder.detach()
    }
}
