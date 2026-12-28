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

    /**
     * A square that fills the canvas shows its picture as a picture drawn there would be,
     * though its corners alone would make it one even blur; turned away from the camera, a
     * place on it is where perspective puts it.
     */
    @Test
    fun aModelShowsItsPictureBetweenItsVertices() {
        val board = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 64) for (x in 0 until 64) board.setRGB(x, y, if ((x / 8 + y / 8) % 2 == 0) 0xF0F0F0 else 0x203060)
        val numbers = floatArrayOf(
            -1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f, -1f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f,
        )
        val buffer = ByteBuffer.allocate(numbers.size * 4 + 6).order(ByteOrder.LITTLE_ENDIAN)
        for (number in numbers) buffer.putFloat(number)
        for (corner in intArrayOf(0, 1, 2, 0, 2, 3)) buffer.put(corner.toByte())
        val base64 = Base64.getEncoder()
        val file = """{"asset":{"version":"2.0"},"nodes":[{"mesh":0}],""" +
            """"meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"TEXCOORD_0":2},"indices":3,"material":0}]}],""" +
            """"materials":[{"extensions":{"KHR_materials_unlit":{}},"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],"textures":[{"source":0}],""" +
            """"images":[{"uri":"data:image/png;base64,${base64.encodeToString(encoded(board, "png"))}"}],""" +
            """"accessors":[{"bufferView":0,"componentType":5126,"count":4,"type":"VEC3"},{"bufferView":1,"componentType":5126,"count":4,"type":"VEC3"},""" +
            """{"bufferView":2,"componentType":5126,"count":4,"type":"VEC2"},{"bufferView":3,"componentType":5121,"count":6,"type":"SCALAR"}],""" +
            """"bufferViews":[{"buffer":0,"byteLength":48},{"buffer":0,"byteOffset":48,"byteLength":48},{"buffer":0,"byteOffset":96,"byteLength":32},{"buffer":0,"byteOffset":128,"byteLength":6}],""" +
            """"buffers":[{"byteLength":134,"uri":"data:application/octet-stream;base64,${base64.encodeToString(buffer.array())}"}]}"""
        val model = Model3D.gltf(file.encodeToByteArray())
        showsTheBoard("model") { model(model.pose(), it) }
    }

    /** Draws a square from -1 to 1 with a board of 8 by 8 fields on it, straight on and at a slant, and looks at each field. */
    private fun showsTheBoard(name: String, light: Lighting = Lighting(), draw: Scene3DScope.(Transform3D) -> Unit) {
        for (angle in listOf(0f, 50f)) {
            val turn = Transform3D().rotateY(angle)
            val camera = Camera(Point3D(0f, 0f, 4f), fieldOfView = 40f)
            var scope: Scene3DScope? = null
            val window = HeadlessWindow(400, 400) {
                object : View() {
                    override fun render(): Element = canvas({ sizeFull() }) { scene3d(camera, light) { scope = this; draw(turn) } }
                }
            }
            val picture = ImageIO.read(window.renderPng().inputStream())
            ImageIO.write(picture, "png", java.io.File("build/$name-picture-${angle.toInt()}.png"))
            // The middle of each field.
            for (row in 0 until 8) for (column in 0 until 8) {
                val at = scope!!.project(turn.apply(Point3D((column + 0.5f) / 4f - 1f, 1f - (row + 0.5f) / 4f, 0f)))!!
                near(if ((row + column) % 2 == 0) 0xF0F0F0 else 0x203060, Color(picture.getRGB(at.x.toInt(), at.y.toInt())), 3)
            }
            window.dispose()
        }
    }

    @Test
    fun anImageLiesOnARectangleAndIsClearWhereItIs() {
        val board = BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB)
        // The light fields are clear: there the wall behind shows.
        for (y in 0 until 64) for (x in 0 until 64) board.setRGB(x, y, if ((x / 8 + y / 8) % 2 == 0) 0 else 0xFF203060.toInt())
        val sign = Mesh.picture(decodeImage(encoded(board, "png")), 2f, 2f)
        val wall = Mesh.picture(decodeImage(encoded(BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB).also { it.setRGB(0, 0, 0xF0F0F0) }, "png")), 2f, 2f)
        showsTheBoard("sign", Lighting(color = Color.Black, ambient = Color.White)) {
            mesh(wall, it)
            mesh(sign, it, layer = 1)
        }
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
