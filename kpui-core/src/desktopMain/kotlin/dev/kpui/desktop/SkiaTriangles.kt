package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Finish
import dev.kpui.FinishCorners
import dev.kpui.FinishShader
import dev.kpui.PictureRepeat
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.WeakHashMap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.Shader
import org.jetbrains.skia.VertexMode

/** Draws the triangles of a scene with Skia, and keeps between frames what they need for it. */
internal class SkiaTriangles {
    // Skia takes whole arrays, as many vertices as they hold: these are kept at a power of two
    // and padded with triangles of no area, so that a scene whose count changes from frame to
    // frame (a mesh turning, faces culled) does not make new ones each time. One set for each
    // power, since triangles with pictures come in runs of any length.
    private class Vertices(size: Int) {
        val positions = FloatArray(size * 2)
        val colors = IntArray(size)
        val places = FloatArray(size * 2)
        var used = 0
    }

    private val vertexPaint = Paint().apply { isAntiAlias = false; color = Color.White.argb }
    private val vertexSets = arrayOfNulls<Vertices>(32)
    private val pictureShaders = WeakHashMap<TrianglePicture, Shader>()

    /** Draws [count] triangles as [dev.kpui.Scene.triangles] has them on [canvas]. */
    fun draw(canvas: Canvas, xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, pictures: TrianglePictures?) {
        if (pictures == null) return run(canvas, xy, colors, 0, count, x, y, null)
        // Drawn in order, those that follow each other with the same picture and finish at once.
        val light = pictures.finishLight
        var from = 0
        while (from < count) {
            val picture = pictures.pictures[from]
            val finish = if (light != null) pictures.finishes[from] else null
            var to = from + 1
            while (to < count && pictures.pictures[to] === picture && (light == null || same(finish, pictures.finishes[to]))) to++
            if (finish != null) {
                val drawn = finishes.getOrPut(pictures) { FinishDrawing() }
                vertexPaint.shader = drawn.shader(finish, picture, pictures, count)
                run(canvas, xy, white(to), from, to, x, y, drawn.places(count))
                vertexPaint.shader?.close()
                vertexPaint.shader = null
            } else if (picture == null) {
                run(canvas, xy, colors, from, to, x, y, null)
            } else {
                vertexPaint.shader = pictureShaders.getOrPut(picture) { shaderOf(picture) }
                run(canvas, xy, pictures.light, from, to, x, y, pictures.places)
                vertexPaint.shader = null
            }
            from = to
        }
    }

    private fun same(a: Finish?, b: Finish?): Boolean = if (a == null || b == null) a === b else FinishShader.together(a, b)

    private fun run(canvas: Canvas, xy: FloatArray, colors: IntArray, from: Int, to: Int, x: Float, y: Float, places: FloatArray?) {
        val vertices = (to - from) * 3
        if (vertices == 0) return
        var power = 6
        while (1 shl power < vertices) power++
        val set = vertexSets[power] ?: Vertices(1 shl power).also { vertexSets[power] = it }
        val positions = set.positions
        val start = from * 6
        for (i in 0 until vertices) {
            positions[2 * i] = xy[start + 2 * i] + x
            positions[2 * i + 1] = xy[start + 2 * i + 1] + y
        }
        colors.copyInto(set.colors, 0, from * 3, to * 3)
        places?.copyInto(set.places, 0, from * 6, to * 6)
        if (set.used > vertices) {
            positions.fill(0f, 2 * vertices, 2 * set.used)
            set.colors.fill(0, vertices, set.used)
        }
        set.used = vertices
        // The vertex colours times the picture, or without a shader times the white paint.
        canvas.drawVertices(VertexMode.TRIANGLES, positions, set.colors, if (places != null) set.places else null, null, BlendMode.MODULATE, vertexPaint)
    }

    // What is drawn with a finish, by the arrays it comes in: one 3D scene has one or two.
    private val finishes = WeakHashMap<TrianglePictures, FinishDrawing>()
    private var whites = IntArray(0)

    private fun white(triangles: Int): IntArray {
        if (whites.size < triangles * 3) whites = IntArray(maxOf(triangles * 3, whites.size * 2)).also { it.fill(-1) }
        return whites
    }

    /** What the triangles with a finish of one [TrianglePictures] need: the picture of their corners, kept until they change. */
    private inner class FinishDrawing {
        private val corners = FinishCorners()
        private var edition = -1
        private var count = -1
        private var image: SkiaImage? = null
        private var cornerShader: Shader? = null
        private var places = FloatArray(0)
        private val numbers = FloatArray(FinishShader.UNIFORMS)
        private val bytes = ByteBuffer.allocate(4 * FinishShader.UNIFORMS).order(ByteOrder.nativeOrder())

        /** The places that tell the shader the triangles apart. */
        fun places(count: Int): FloatArray {
            if (places.size < count * 6) {
                places = FloatArray(maxOf(count * 6, places.size * 2))
                for (t in 0 until places.size / 6) FinishShader.place(t, places, t * 6)
            }
            return places
        }

        fun shader(finish: Finish, picture: TrianglePicture?, pictures: TrianglePictures, count: Int): Shader {
            if (edition != pictures.edition || this.count != count) {
                edition = pictures.edition
                this.count = count
                corners.fill(count, pictures)
                cornerShader?.close()
                image?.close()
                val info = ImageInfo(FinishCorners.WIDTH, corners.height, ColorType.RGBA_F16, ColorAlphaType.PREMUL, null)
                val made = SkiaImage.makeRaster(info, corners.bytes, FinishCorners.WIDTH * 8)
                image = made
                cornerShader = made.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE), null)
            }
            FinishShader.uniforms(finish, picture != null, pictures.finishLight!!, numbers)
            bytes.asFloatBuffer().put(numbers)
            return Data.makeFromBytes(bytes.array()).use { uniforms ->
                program.makeShader(
                    uniforms,
                    arrayOf(cornerShader, of(picture), of(finish.roughMetalPicture), of(finish.normalPicture), of(finish.glowPicture)), null,
                )
            }
        }

        private fun of(picture: TrianglePicture?): Shader =
            if (picture == null) nothing else pictureShaders.getOrPut(picture) { shaderOf(picture) }
    }

    /** [picture] one unit wide and high, as its places count, and smaller copies of it for when it is far away. */
    private fun shaderOf(picture: TrianglePicture): Shader {
        val image = picture.image.platformImage as SkiaImage
        val sampling = FilterMipmap(if (picture.smooth) FilterMode.LINEAR else FilterMode.NEAREST, if (picture.smooth) MipmapMode.NEAREST else MipmapMode.NONE)
        return image.makeShader(tileOf(picture.repeatX), tileOf(picture.repeatY), sampling, Matrix33.makeScale(1f / image.width, 1f / image.height))
    }

    private fun tileOf(repeat: PictureRepeat): FilterTileMode = when (repeat) {
        PictureRepeat.Clamp -> FilterTileMode.CLAMP
        PictureRepeat.Repeat -> FilterTileMode.REPEAT
        PictureRepeat.Mirror -> FilterTileMode.MIRROR
    }

    private companion object {
        val program: RuntimeEffect by lazy { RuntimeEffect.makeForShader(FinishShader.PROGRAM) }
        val nothing: Shader by lazy { Shader.makeColor(-1) }
    }
}
