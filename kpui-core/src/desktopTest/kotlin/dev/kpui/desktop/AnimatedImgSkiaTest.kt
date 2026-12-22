package dev.kpui.desktop

import dev.kpui.*
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Animated GIFs and WebPs as Skia draws them: the colours where they belong, and nothing where a frame is clear. */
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

    private class WebpPage(val bounce: AnimatedImage, val fade: AnimatedImage) : View() {
        override fun render(): Element = div {
            size(160.px, 72.px); row(); itemsStart(); bg(rgb(0x204060))
            img(bounce) { flexNone(); size(96.px, 72.px) }
            img(fade) { flexNone(); size(48.px) }
        }
    }

    @Test
    fun webpFramesAreDrawnWithTheirSoftEdgesOverThePage() {
        val bounce = AnimatedImage.webp(Base64.decode(WebpSamples.bounce))
        val fade = AnimatedImage.webp(Base64.decode(WebpSamples.fade))
        val window = HeadlessWindow(160, 72) { WebpPage(bounce, fade) }
        try {
            var picture = window.pixels("webp-start")
            // The bounce at three times its size: the bar at its foot, the ball at (6, 10) in its
            // own pixels, the page through what it leaves clear.
            assertEquals(0x2E7DD7, picture.getRGB(48, 66) and 0xFFFFFF, "the bar")
            assertEquals(0xF0B440, picture.getRGB(18, 30) and 0xFFFFFF, "the ball where it starts")
            assertEquals(0x204060, picture.getRGB(80, 10) and 0xFFFFFF, "the page through the bounce")
            // The fade at twice its size: red in the middle, the page at its corner, and between
            // them an edge that is neither.
            val middle = picture.getRGB(96 + 24, 24) and 0xFFFFFF
            assertTrue(near(middle, 0xE8574F, 6), "the dot's first colour, not ${middle.toString(16)}")
            assertEquals(0x204060, picture.getRGB(96 + 1, 1) and 0xFFFFFF, "the page at the fade's corner")
            val edge = picture.getRGB(96 + 24, 24 - 19) and 0xFFFFFF
            assertTrue(edge != 0x204060 && !near(edge, 0xE8574F, 6), "a soft edge, not ${edge.toString(16)}")

            // 250 ms on: the ball three steps further, the dot on its third colour (a frame is 120 ms).
            window.advance(250)
            picture = window.pixels("webp-later")
            assertEquals(0xF0B440, picture.getRGB(18 + 36, 30) and 0xFFFFFF, "the ball three steps on")
            assertEquals(0x204060, picture.getRGB(6, 30) and 0xFFFFFF, "where the ball was, the page again")
            val later = picture.getRGB(96 + 24, 24) and 0xFFFFFF
            assertTrue(near(later, 0x4FA37A, 6), "the dot's third colour, not ${later.toString(16)}")
        } finally {
            window.dispose()
        }
    }

    private fun near(rgb: Int, want: Int, within: Int): Boolean =
        (0 until 3).all { kotlin.math.abs(((rgb shr (it * 8)) and 0xFF) - ((want shr (it * 8)) and 0xFF)) <= within }
}
