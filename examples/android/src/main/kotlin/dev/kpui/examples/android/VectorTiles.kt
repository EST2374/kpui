package dev.kpui.examples.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import dev.kpui.Image
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.TileShape

/**
 * Draws one tile of the vector map with `android.graphics` (the maps app's
 * `MapsPlatform.drawTiles` on Android): what [picture] lists, in its order, into a bitmap a
 * frame then draws as any other picture. Called off the UI thread, a tile at a time; a bitmap's
 * own canvas draws on the CPU wherever it is called from.
 */
internal fun drawTile(picture: TilePicture): Image? {
    val bitmap = try {
        Bitmap.createBitmap(picture.pixels, picture.pixels, Bitmap.Config.ARGB_8888)
    } catch (e: OutOfMemoryError) {
        // The tile stays empty and is asked for again when the map comes to rest.
        return null
    }
    val canvas = Canvas(bitmap)
    canvas.drawColor(picture.background.argb)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val path = Path()
    for (shape in picture.shapes) {
        trace(shape, path)
        shape.fill?.let { fill ->
            paint.style = Paint.Style.FILL
            paint.pathEffect = null
            paint.color = fill.argb
            canvas.drawPath(path, paint)
        }
        shape.stroke?.let { stroke ->
            paint.style = Paint.Style.STROKE
            paint.color = stroke.argb
            paint.strokeWidth = shape.width
            // Streets end and bend round; a dashed line's dashes are cut straight.
            paint.strokeCap = if (shape.dash > 0f || shape.closed) Paint.Cap.BUTT else Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.pathEffect = if (shape.dash > 0f) DashPathEffect(floatArrayOf(shape.dash, shape.dash), 0f) else null
            canvas.drawPath(path, paint)
            paint.pathEffect = null
        }
    }
    if (picture.texts.isNotEmpty()) {
        val letters = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
        letters.textAlign = Paint.Align.CENTER
        letters.strokeJoin = Paint.Join.ROUND
        for (text in picture.texts) {
            letters.textSize = text.size
            // The text's middle on the point: its letters' middle on the line.
            val y = -(letters.ascent() + letters.descent()) / 2f
            canvas.save()
            canvas.translate(text.x, text.y)
            canvas.rotate(text.angle)
            letters.style = Paint.Style.STROKE
            letters.strokeWidth = text.size * 0.28f
            letters.color = text.halo.argb
            canvas.drawText(text.text, 0f, y, letters)
            letters.style = Paint.Style.FILL
            letters.color = text.color.argb
            canvas.drawText(text.text, 0f, y, letters)
            canvas.restore()
        }
    }
    return Image(bitmap.width, bitmap.height, bitmap)
}

private fun trace(shape: TileShape, path: Path) {
    path.rewind()
    val coords = shape.coords
    var from = 0
    for (end in shape.ends) {
        path.moveTo(coords[from * 2], coords[from * 2 + 1])
        for (i in from + 1 until end) path.lineTo(coords[i * 2], coords[i * 2 + 1])
        if (shape.closed) path.close()
        from = end
    }
}
