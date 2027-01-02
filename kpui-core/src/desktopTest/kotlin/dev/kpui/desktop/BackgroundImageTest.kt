package dev.kpui.desktop

import dev.kpui.*
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** A picture as the ground of a box ([bgImage]), in pixels. */
class BackgroundImageTest {
    // The left half red, the right one blue, and clear at the top.
    private val image = decodeImage(
        ByteArrayOutputStream().also { out ->
            val picture = BufferedImage(40, 20, BufferedImage.TYPE_INT_ARGB)
            for (y in 0 until 20) for (x in 0 until 40) picture.setRGB(x, y, if (y < 5) 0 else if (x < 20) 0xFFFF0000.toInt() else 0xFF0000FF.toInt())
            ImageIO.write(picture, "png", out)
        }.toByteArray(),
    )

    private fun draw(block: Div.() -> Unit): BufferedImage {
        val window = HeadlessWindow(100, 100, scale = 1f) {
            object : View() {
                override fun render() = div { sizeFull(); bg(Color.White); p(10.px); div { w(80.px); h(80.px); block() } }
            }
        }
        return ImageIO.read(window.renderPng().inputStream())
    }

    private fun BufferedImage.at(x: Int, y: Int) = getRGB(x, y) and 0xFFFFFF

    @Test
    fun itLiesOnTheColourAndUnderWhatIsInTheBox() {
        val picture = draw { bg(rgb(0x00FF00)); bgImage(image, ObjectFit.Fill); div { w(10.px); h(80.px); bg(Color.Black) } }
        assertEquals(0x00FF00, picture.at(50, 20), "where the picture is clear")
        assertEquals(0xFF0000, picture.at(30, 60))
        assertEquals(0x0000FF, picture.at(80, 60))
        assertEquals(0x000000, picture.at(12, 60), "the child")
        assertEquals(0xFFFFFF, picture.at(5, 60), "not beside the box")
    }

    @Test
    fun itKeepsInsideTheBorderAndTheCorners() {
        val picture = draw { bgImage(image, ObjectFit.Cover); border(4.px, rgb(0x00FF00)); rounded(20.px) }
        assertEquals(0x00FF00, picture.at(12, 50), "the border")
        assertEquals(0xFF0000, picture.at(16, 50))
        assertEquals(0x0000FF, picture.at(84, 50))
        assertEquals(0xFFFFFF, picture.at(11, 88), "the corner")
    }

    @Test
    fun itFitsAsAskedAndNullTakesItAway() {
        assertEquals(0xFFFFFF, draw { bgImage(image); bgImage(null) }.at(30, 60))
        val contained = draw { bgImage(image, ObjectFit.Contain) }
        assertEquals(0xFFFFFF, contained.at(30, 80), "room that it leaves")
        assertEquals(0xFF0000, contained.at(30, 55))
    }

    @Test
    fun thePixelsOfAPictureCanBeRead() {
        val pixels = image.readPixels()!!
        assertEquals(800, pixels.size)
        assertContentEquals(intArrayOf(0, 0xFFFF0000.toInt(), 0xFF0000FF.toInt()), intArrayOf(pixels[0], pixels[10 * 40], pixels[10 * 40 + 39]))
    }
}
