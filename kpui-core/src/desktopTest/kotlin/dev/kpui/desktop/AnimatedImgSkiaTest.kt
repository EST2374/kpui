package dev.kpui.desktop

import dev.kpui.*
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

/** Animated GIFs as Skia draws them: the colours where they belong, and nothing where a frame is clear. */
class AnimatedImgSkiaTest {
    private class Page(val ball: AnimatedImage, val sticker: AnimatedImage) : View() {
        override fun render(): Element = div {
            size(120.px, 60.px); row(); itemsStart(); bg(rgb(0x204060))
            img(ball) { flexNone() }
            img(sticker) { flexNone(); size(48.px) }
        }
    }

    private fun HeadlessWindow.pixels(name: String): java.awt.image.BufferedImage {
        val png = renderPng()
        File("build/animated").mkdirs()
        File("build/animated/$name.png").writeBytes(png)
        return ImageIO.read(ByteArrayInputStream(png))
    }

    @Test
    fun theFramesAreDrawnInTheirColoursAndClearWhereTheyAreClear() {
        val ball = AnimatedImage.gif(Base64.decode(GifSamples.ball))
        val sticker = AnimatedImage.gif(Base64.decode(GifSamples.sticker))
        val window = HeadlessWindow(120, 60) { Page(ball, sticker) }
        try {
            var picture = window.pixels("start")
            // The ball's sky, and the ball itself on its first frame, at (2..10, 6..14).
            assertEquals(0x182850, picture.getRGB(30, 2) and 0xFFFFFF, "the sky")
            assertEquals(0xF0C828, picture.getRGB(6, 10) and 0xFFFFFF, "the ball where it starts")
            // The sticker at twice its size: the page shows through its clear corner, its tip is red.
            assertEquals(0x204060, picture.getRGB(42, 2) and 0xFFFFFF, "through the sticker's corner")
            assertEquals(0xE63C3C, picture.getRGB(40 + 24, 30) and 0xFFFFFF, "the sticker's first colour")

            // 250 ms on, the ball is three steps further and the sticker on its third colour.
            window.advance(250)
            picture = window.pixels("later")
            assertEquals(0x182850, picture.getRGB(6, 10) and 0xFFFFFF, "where the ball was")
            assertEquals(0xF0C828, picture.getRGB(6 + 18, 10) and 0xFFFFFF, "the ball three steps on")
            assertEquals(0x466EF0, picture.getRGB(40 + 24, 30) and 0xFFFFFF, "the sticker's third colour")
            assertEquals(0x204060, picture.getRGB(42, 2) and 0xFFFFFF, "still clear, after frames were cleared away")
        } finally {
            window.dispose()
        }
    }
}
