package dev.kpui.desktop

import dev.kpui.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A model's picture as a real file, decoded by Skia: `Model3DTest` has the rules, with pictures of its own making. */
class ModelTextureSkiaTest {
    private fun encoded(image: BufferedImage, format: String): ByteArray =
        ByteArrayOutputStream().also { assertTrue(ImageIO.write(image, format, it), format) }.toByteArray()

    // A triangle whose corners point at the three places ([uvs], two numbers each) of [picture].
    private fun colours(picture: ByteArray, type: String, vararg uvs: Float): List<Color> {
        val numbers = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, *uvs)
        val buffer = ByteBuffer.allocate(numbers.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (number in numbers) buffer.putFloat(number)
        val base64 = Base64.getEncoder()
        val file = """{"asset":{"version":"2.0"},"nodes":[{"mesh":0}],""" +
            """"meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"TEXCOORD_0":2},"material":0}]}],""" +
            """"materials":[{"alphaMode":"BLEND","pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],""" +
            """"textures":[{"source":0,"sampler":0}],"samplers":[{"magFilter":9728}],""" +
            """"images":[{"uri":"data:$type;base64,${base64.encodeToString(picture)}"}],""" +
            """"accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},""" +
            """{"bufferView":1,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":2,"componentType":5126,"count":3,"type":"VEC2"}],""" +
            """"bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":36},{"buffer":0,"byteOffset":72,"byteLength":24}],""" +
            """"buffers":[{"byteLength":96,"uri":"data:application/octet-stream;base64,${base64.encodeToString(buffer.array())}"}]}"""
        val model = Model3D.gltf(file.encodeToByteArray())
        val mesh = model.pose().mesh(0, 0)
        return (0 until 3).map { mesh.color(it) }
    }

    @Test
    fun aPngGivesItsColoursAndHowClearTheyAre() {
        val picture = BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB)
        picture.setRGB(0, 0, 0xFFFF0000.toInt())
        picture.setRGB(1, 0, 0xFF00FF00.toInt())
        picture.setRGB(0, 1, 0xFF0000FF.toInt())
        // Half clear: its colour must come back as it was drawn, not darkened by its alpha.
        picture.setRGB(1, 1, 0x80FFC800.toInt())
        val colours = colours(encoded(picture, "png"), "image/png", 0.25f, 0.25f, 0.25f, 0.75f, 0.75f, 0.75f)
        assertEquals(Color(0xFFFF0000.toInt()), colours[0])
        assertEquals(Color(0xFF0000FF.toInt()), colours[1])
        assertEquals(0x80, colours[2].alpha)
        // Skia keeps colours multiplied by their alpha, so a half-clear one comes back a step off.
        near(0xFFC800, colours[2], 2)
    }

    private fun near(expected: Int, actual: Color, tolerance: Int) {
        for (shift in intArrayOf(16, 8, 0)) {
            val difference = abs(((expected shr shift) and 0xFF) - ((actual.argb shr shift) and 0xFF))
            assertTrue(difference <= tolerance, "${expected.toString(16)} and ${(actual.argb and 0xFFFFFF).toString(16)}")
        }
    }

    @Test
    fun aJpegIsReadToo() {
        val picture = BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 16) for (x in 0 until 16) picture.setRGB(x, y, if (x < 8) 0xC85028 else 0x2850C8)
        val colours = colours(encoded(picture, "jpg"), "image/jpeg", 0.25f, 0.5f, 0.75f, 0.5f, 0.2f, 0.2f)
        near(0xC85028, colours[0], 12)
        near(0x2850C8, colours[1], 12)
        near(0xC85028, colours[2], 12)
    }
}
