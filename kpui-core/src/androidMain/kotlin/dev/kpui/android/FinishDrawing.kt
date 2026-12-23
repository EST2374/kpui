package dev.kpui.android

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import dev.kpui.Finish
import dev.kpui.FinishCorners
import dev.kpui.FinishShader
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import java.nio.ByteBuffer

/**
 * What the triangles with a [Finish] of one [TrianglePictures] are drawn with, by
 * [FinishShader.PROGRAM]: from Android 13 on and on a canvas that draws with the graphics card,
 * since a canvas that draws into a bitmap has no such programs. [shaderOf] makes the shader of
 * a picture.
 */
@TargetApi(33)
internal class FinishDrawing(private val shaderOf: (TrianglePicture) -> BitmapShader) {
    private val corners = FinishCorners()
    private var edition = -1
    private var count = -1

    // The corners' picture, a few in turn: the render thread may still draw from the last one
    // while the next frame is written.
    private val bitmaps = arrayOfNulls<Bitmap>(3)
    private var turn = 0
    private val program = RuntimeShader(FinishShader.PROGRAM)
    private val nothing = BitmapShader(
        Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP,
    )
    private val numbers = FloatArray(FinishShader.UNIFORMS)
    private val own = FloatArray(4 * FinishShader.OWN_ROWS)
    private val light = FloatArray(FinishShader.UNIFORMS - own.size)

    /** The places that tell the program the triangles apart. */
    var places = FloatArray(0)
        private set

    /** The colours to draw with: white, for what the program gives to show as it is. */
    var white = IntArray(0)
        private set

    fun shader(finish: Finish, picture: TrianglePicture?, pictures: TrianglePictures, count: Int): Shader {
        if (edition != pictures.edition || this.count != count) {
            edition = pictures.edition
            this.count = count
            corners.fill(count, pictures)
            program.setInputBuffer("corners", BitmapShader(cornersBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_NEAREST
            })
            if (places.size < count * 6) {
                places = FloatArray(maxOf(count * 6, places.size * 2))
                for (t in 0 until places.size / 6) FinishShader.place(t, places, t * 6)
                white = IntArray(places.size / 2).also { it.fill(-1) }
            }
        }
        FinishShader.uniforms(finish, picture != null, pictures.finishLight!!, numbers)
        numbers.copyInto(own, 0, 0, own.size)
        numbers.copyInto(light, 0, own.size, numbers.size)
        program.setFloatUniform("own", own)
        program.setFloatUniform("light", light)
        program.setInputBuffer("picture", of(picture))
        program.setInputBuffer("shares", of(finish.roughMetalPicture))
        program.setInputBuffer("relief", of(finish.normalPicture))
        program.setInputBuffer("glows", of(finish.glowPicture))
        return program
    }

    private fun of(picture: TrianglePicture?): BitmapShader = if (picture == null) nothing else shaderOf(picture)

    private fun cornersBitmap(): Bitmap {
        turn = (turn + 1) % bitmaps.size
        val height = corners.height
        var bitmap = bitmaps[turn]
        if (bitmap == null || bitmap.height < height) {
            // A little larger than it need be, for a scene that shows more of itself as it turns.
            bitmap = Bitmap.createBitmap(FinishCorners.WIDTH, height + height / 4 + 1, Bitmap.Config.RGBA_F16)
            bitmaps[turn] = bitmap
        }
        // It takes as many bytes as it has pixels for.
        corners.room(bitmap!!.height)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(corners.bytes, 0, bitmap.height * FinishCorners.WIDTH * 8))
        return bitmap
    }
}
