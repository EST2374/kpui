package dev.kpui.examples.desktop

import dev.kpui.Image
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.TileShape
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathEffect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.Typeface

// The face the street names are written in: the one the window's own text falls back to.
private val streetFace: Typeface? by lazy {
    FontMgr.default.matchFamilyStyle("Inter", FontStyle.NORMAL) ?: FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL)
}

/**
 * Draws one tile of the vector map with Skia (the maps app's `MapsPlatform.drawTiles` on the
 * desktop): what [picture] lists, in its order, into a picture a frame then draws as any
 * other. Called off the UI thread, a tile at a time.
 */
internal fun drawTile(picture: TilePicture): Image? {
    val surface = Surface.makeRasterN32Premul(picture.pixels, picture.pixels)
    val canvas = surface.canvas
    canvas.clear(picture.background.argb)
    Paint().use { paint ->
        paint.isAntiAlias = true
        for (shape in picture.shapes) {
            val path = path(shape)
            shape.fill?.let { fill ->
                paint.mode = PaintMode.FILL
                paint.pathEffect = null
                paint.color = fill.argb
                canvas.drawPath(path, paint)
            }
            shape.stroke?.let { stroke ->
                paint.mode = PaintMode.STROKE
                paint.color = stroke.argb
                paint.strokeWidth = shape.width
                // Streets end and bend round; a dashed line's dashes are cut straight.
                paint.strokeCap = if (shape.dash > 0f || shape.closed) PaintStrokeCap.BUTT else PaintStrokeCap.ROUND
                paint.strokeJoin = PaintStrokeJoin.ROUND
                val dashes = if (shape.dash > 0f) PathEffect.makeDash(floatArrayOf(shape.dash, shape.dash), 0f) else null
                paint.pathEffect = dashes
                canvas.drawPath(path, paint)
                paint.pathEffect = null
                dashes?.close()
            }
            path.close()
        }
        val face = streetFace
        if (face != null) {
            for (text in picture.texts) {
                Font(face, text.size).use { font ->
                    font.isSubpixel = true
                    val width = font.measureTextWidth(text.text)
                    val metrics = font.metrics
                    // The text's middle on the point: half its width back, and its letters' middle on the line.
                    val x = -width / 2f
                    val y = -(metrics.ascent + metrics.descent) / 2f
                    canvas.save()
                    canvas.translate(text.x, text.y)
                    canvas.rotate(text.angle)
                    paint.mode = PaintMode.STROKE
                    paint.strokeWidth = text.size * 0.28f
                    paint.strokeJoin = PaintStrokeJoin.ROUND
                    paint.color = text.halo.argb
                    canvas.drawString(text.text, x, y, font, paint)
                    paint.mode = PaintMode.FILL
                    paint.color = text.color.argb
                    canvas.drawString(text.text, x, y, font, paint)
                    canvas.restore()
                }
            }
        }
    }
    val drawn = surface.makeImageSnapshot()
    surface.close()
    return Image(drawn.width, drawn.height, drawn)
}

private fun path(shape: TileShape): org.jetbrains.skia.Path {
    val builder = PathBuilder()
    val coords = shape.coords
    var from = 0
    for (end in shape.ends) {
        builder.moveTo(coords[from * 2], coords[from * 2 + 1])
        for (i in from + 1 until end) builder.lineTo(coords[i * 2], coords[i * 2 + 1])
        if (shape.closed) builder.closePath()
        from = end
    }
    val path = builder.detach()
    builder.close()
    return path
}

