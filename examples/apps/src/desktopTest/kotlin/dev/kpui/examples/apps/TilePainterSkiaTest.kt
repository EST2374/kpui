package dev.kpui.examples.apps

import dev.kpui.examples.apps.maps.MapPalette
import dev.kpui.examples.apps.maps.MapStyle
import dev.kpui.examples.apps.maps.Mercator
import dev.kpui.examples.apps.maps.SampleTown
import dev.kpui.examples.apps.maps.SampleVectorTiles
import dev.kpui.examples.apps.maps.TileId
import dev.kpui.examples.apps.maps.TilePainter
import dev.kpui.examples.apps.maps.TilePicture
import dev.kpui.examples.apps.maps.VectorTile
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertTrue
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathEffect
import org.jetbrains.skia.Surface

/** [TilePainter], which draws the native programs' map, against Skia, which draws the desktop's. */
class TilePainterSkiaTest {
    @Test
    fun drawsTheMapAsSkiaDoes() {
        val town = SampleTown.point(0.0, 0.0)
        for (level in listOf(12, 13, 15)) for (dark in listOf(false, true)) {
            val count = 1 shl level
            val tile = TileId(level, (Mercator.x(town.longitude) * count).toInt(), (Mercator.y(town.latitude) * count).toInt())
            val source = MapStyle.sourceOf(tile, 14)
            val vector = VectorTile.decode(SampleVectorTiles.tile(source)!!, MapStyle.LAYERS)
            val picture = MapStyle.picture(vector, source, tile, 512, if (dark) MapPalette.Dark else MapPalette.Light).withoutNames()
            assertTrue(picture.shapes.size > 3, "something to draw at level $level")
            val own = TilePainter().paint(picture)
            val skia = skia(picture)
            val name = "$level${if (dark) "-dark" else ""}"
            save(own, 512, "tile-$name-kpui")
            save(skia, 512, "tile-$name-skia")
            var off = 0
            var most = 0
            for (i in own.indices) {
                val difference = abs((own[i].toInt() and 0xFF) - (skia[i].toInt() and 0xFF))
                most = max(most, difference)
                if (difference > 24) off++
            }
            println("Tile $name: ${picture.shapes.size} shapes, $off of ${own.size} bytes more than 24 away, the furthest $most")
            assertTrue(off < own.size / 500, "$off bytes of tile $name are not what Skia draws")
        }
    }

    private fun skia(picture: TilePicture): ByteArray {
        val surface = Surface.makeRasterN32Premul(picture.pixels, picture.pixels)
        val canvas = surface.canvas
        canvas.clear(picture.background.argb)
        val paint = Paint().apply { isAntiAlias = true }
        for (shape in picture.shapes) {
            val builder = PathBuilder()
            var from = 0
            for (end in shape.ends) {
                builder.moveTo(shape.coords[from * 2], shape.coords[from * 2 + 1])
                for (i in from + 1 until end) builder.lineTo(shape.coords[i * 2], shape.coords[i * 2 + 1])
                if (shape.closed) builder.closePath()
                from = end
            }
            val path = builder.detach()
            shape.fill?.let {
                paint.mode = PaintMode.FILL
                paint.pathEffect = null
                paint.color = it.argb
                canvas.drawPath(path, paint)
            }
            shape.stroke?.let {
                paint.mode = PaintMode.STROKE
                paint.color = it.argb
                paint.strokeWidth = shape.width
                paint.strokeCap = if (shape.dash > 0f || shape.closed) PaintStrokeCap.BUTT else PaintStrokeCap.ROUND
                paint.strokeJoin = PaintStrokeJoin.ROUND
                paint.pathEffect = if (shape.dash > 0f) PathEffect.makeDash(floatArrayOf(shape.dash, shape.dash), 0f) else null
                canvas.drawPath(path, paint)
            }
        }
        val info = ImageInfo(picture.pixels, picture.pixels, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(info) }
        surface.readPixels(bitmap, 0, 0)
        return bitmap.readPixels()!!
    }

    // For looking at, in examples/apps/build/tiles/.
    private fun save(pixels: ByteArray, side: Int, name: String) {
        val image = Image.makeRaster(ImageInfo(side, side, ColorType.RGBA_8888, ColorAlphaType.PREMUL), pixels, side * 4)
        File("build/tiles").mkdirs()
        File("build/tiles/$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }
}
