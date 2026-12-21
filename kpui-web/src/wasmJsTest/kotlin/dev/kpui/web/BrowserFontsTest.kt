package dev.kpui.web

import dev.kpui.FontRun
import dev.kpui.FontWeight
import dev.kpui.TextStyle
import dev.kpui.View
import dev.kpui.div
import dev.kpui.gpu.GlyphBitmap
import dev.kpui.px
import dev.kpui.text
import dev.kpui.textSize
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Characters that no font of the page has come from the browser's own fonts ([BrowserFonts]):
 * a page with one Latin font alone (Inter, or Noto Sans) shows an emoji, Devanagari and Hebrew it lacks, drawn by the
 * browser on a canvas, in colour where the browser draws colour.
 */
class BrowserFontsTest {
    /**
     * One plain Latin face alone, as a page that brought one font has it: Inter's regular face
     * where the machine has it, Noto Sans's (Debian's fonts-noto-core, as CI installs it)
     * otherwise. Neither has emoji, Devanagari, Hebrew or Chinese.
     */
    private suspend fun oneFontOnly(): WebFonts {
        val list = fetchFontList().await<JsAny>()
        val fonts = WebFonts()
        val wanted = listOf("Inter-Regular.otf", "Inter-Regular.ttf", "NotoSans-Regular.ttf", "NotoSans-Regular.otf")
        val found = wanted.firstNotNullOfOrNull { name -> (0 until jsLength(list)).firstOrNull { fontFile(list, it).endsWith("/$name") } }
        check(found != null) { "Neither Inter's nor Noto Sans's regular face is among the machine's fonts" }
        fonts.load(fontListUrl(list, found), fontListIndex(list, found))
        check(fonts.families.size == 1) { "one family, not ${fonts.families}" }
        return fonts
    }

    @Test
    fun charactersNoFontHasComeFromTheBrowser() = runTest(timeout = 5.minutes) {
        val fonts = oneFontOnly()
        val inter = fonts.font(null, FontWeight.Normal, false)
        val emoji = 0x1F600
        assertFalse(fonts.covers(inter, emoji))
        val browser = fonts.fallback(inter, emoji)
        assertTrue(browser != null && fonts.isBrowser(browser), "the browser's fonts take the emoji: $browser")
        browser!!
        assertEquals(browser, fonts.fallback(inter, 0x0915), "one face of the browser's for the style")
        // A bold face asks the browser for bold.
        val bold = fonts.fallback(fonts.font(null, FontWeight.Bold, false), emoji)!!
        assertTrue(fonts.isBrowser(bold) && bold != browser)
        assertEquals(700, fonts.browser.style(bold).weight)

        // Turned off, nothing has the character, as on a desktop without such a font.
        fonts.browserFallback = false
        assertEquals(null, fonts.fallback(inter, emoji))
        fonts.browserFallback = true

        val metrics = fonts.metrics(browser, 20f)
        assertTrue(metrics.ascent > 10f && metrics.descent > 2f, "the canvas's box of the font: $metrics")
    }

    @Test
    fun clustersAreGlyphsInVisualOrder() = runTest(timeout = 5.minutes) {
        val fonts = oneFontOnly()
        val shaper = WebShaper(fonts)
        val inter = fonts.font(null, FontWeight.Normal, false)
        // A family of four with a joiner between each, a flag, a skin tone and a letter with an accent.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        val text = "a${family}\uD83C\uDDE6\uD83C\uDDF9\uD83D\uDC4D\uD83C\uDFFDb"
        val browser = fonts.fallback(inter, 0x1F468)!!
        val runs = shaper.shape(text, 0, text.length, listOf(FontRun(1, inter), FontRun(text.length - 1, browser), FontRun(text.length, inter)), 20f)
        assertEquals(3, runs.size)
        val run = runs[1]
        assertEquals(3, run.glyphs.size, "a glyph for each cluster: the family, the flag and the thumb")
        assertEquals(listOf(1, 1 + family.length, 1 + family.length + 4), run.clusters.toList())
        assertTrue(run.positions[2] > 0f && run.positions[4] > run.positions[2] && run.advance > run.positions[4])
        assertEquals(family, fonts.browser.grapheme(run.glyphs[0]))

        // Right to left, the clusters come in visual order: the last one first.
        val hebrew = "\u05E9\u05DC\u05D5\u05DD"
        val shaped = shaper.shape(hebrew, 0, hebrew.length, listOf(FontRun(hebrew.length, fonts.fallback(fonts.font(null, FontWeight.Normal, false), 0x05E9)!!)), 20f)
        val glyphs = shaped.single()
        assertEquals(listOf(3, 2, 1, 0), glyphs.clusters.toList())
        assertEquals("\u05DD", fonts.browser.grapheme(glyphs.glyphs[0]))
    }

    @Test
    fun theBrowserDrawsTheGlyphs() = runTest(timeout = 5.minutes) {
        val fonts = oneFontOnly()
        val inter = fonts.font(null, FontWeight.Normal, false)
        val browser = fonts.fallback(inter, 0x1F600)!!
        val rasterizer = WebGlyphRasterizer(fonts)
        val bitmap = GlyphBitmap()

        // An emoji in colour, premultiplied: no channel above the alpha. Only where the machine
        // has a colour emoji font for the browser to use (CI installs none; without one the
        // browser draws a box for it, or nothing).
        val smile = fonts.browser.glyph("\uD83D\uDE00")
        if (rasterizer.rasterize(browser, smile, 32f, 0f, 128, bitmap) && bitmap.color) {
            assertTrue(bitmap.width in 20..48 && bitmap.height in 20..48, "about the size asked for: ${bitmap.width} × ${bitmap.height}")
            assertTrue(bitmap.top < 0 && bitmap.top > -40, "above the baseline: ${bitmap.top}")
            var opaque = 0
            for (i in 0 until bitmap.width * bitmap.height) {
                val alpha = bitmap.pixels[4 * i + 3].toInt() and 0xFF
                for (c in 0 until 3) assertTrue((bitmap.pixels[4 * i + c].toInt() and 0xFF) <= alpha, "premultiplied")
                if (alpha == 255) opaque++
            }
            assertTrue(opaque > bitmap.width * bitmap.height / 4, "the emoji is filled: $opaque")
        } else {
            println("BrowserFontsTest: the browser has no colour emoji here; its colour is not checked")
        }

        // A letter as coverage, which the text's colour fills; a quarter pixel to the right
        // moves its ink, not its box.
        val ka = fonts.browser.glyph("\u0915")
        assertTrue(rasterizer.rasterize(browser, ka, 32f, 0f, 128, bitmap))
        assertFalse(bitmap.color, "a letter is drawn as coverage")
        val left = bitmap.left
        val ink = bitmap.pixels.copyOf(bitmap.width * bitmap.height)
        assertTrue(ink.count { it.toInt() and 0xFF == 255 } > 20, "the letter has solid pixels")
        assertTrue(rasterizer.rasterize(browser, ka, 32f, 0.5f, 128, bitmap))
        assertTrue(bitmap.left >= left && bitmap.left <= left + 1)

        // A space has no pixels.
        assertFalse(rasterizer.rasterize(browser, fonts.browser.glyph(" "), 32f, 0f, 128, bitmap))
    }

    private class Line(val content: String) : View() {
        override fun render() = div {
            text(content) { textSize(28.px) }
        }
    }

    /** A page with one font alone shows the characters it lacks, through the whole pipeline. */
    @Test
    fun aWindowShowsWhatItsFontsLack() = runTest(timeout = 5.minutes) {
        val fonts = oneFontOnly()
        val shown = "Hi \uD83D\uDE00 \u0928\u092E\u0938\u094D\u0924\u0947 \u05E9\u05DC\u05D5\u05DD \u4F60\u597D!"
        // Whether the browser draws emoji in colour here (see theBrowserDrawsTheGlyphs).
        val colourEmoji = GlyphBitmap().let { probe ->
            val browser = fonts.fallback(fonts.font(null, FontWeight.Normal, false), 0x1F600)!!
            WebGlyphRasterizer(fonts).rasterize(browser, fonts.browser.glyph("\uD83D\uDE00"), 28f, 0f, 128, probe) && probe.color
        }
        val window = HeadlessWindow(fonts, 420, 60, scale = 2f) { Line(shown) }
        try {
            val pixels = window.render()
            keepPicture("browser-fonts", window.pixelWidth, window.pixelHeight, pixels)
            var colored = 0
            var dark = 0
            for (p in pixels) {
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                if (maxOf(r, g, b) - minOf(r, g, b) > 60) colored++
                if (r < 100 && g < 100 && b < 100) dark++
            }
            if (colourEmoji) assertTrue(colored > 300, "the emoji is in colour: $colored pixels")
            assertTrue(dark > 1500, "the text is drawn: $dark pixels")
            // Every character takes room, and the line is one line.
            val layout = window.textSystem.layout(shown, TextStyle(fontSize = 28f))
            assertEquals(1, layout.lineCount)
            assertTrue(layout.width > 250f, "the line is as long as its parts: ${layout.width}")
        } finally {
            window.dispose()
        }

        // Without the browser's fonts, what the font lacks is its box, as before.
        fonts.browserFallback = false
        val boxes = HeadlessWindow(fonts, 420, 60, scale = 2f) { Line(shown) }
        try {
            val pixels = boxes.render()
            keepPicture("browser-fonts-off", boxes.pixelWidth, boxes.pixelHeight, pixels)
            assertTrue(pixels.none { p -> val r = (p ushr 16) and 0xFF; val b = p and 0xFF; kotlin.math.abs(r - b) > 60 }, "no colour without the browser")
        } finally {
            boxes.dispose()
        }
    }
}

private fun fetchFontList(): Promise<JsAny> = js("fetch('/kpui/fonts').then(r => r.json())")

private fun fontFile(list: JsAny, index: Int): String = js("list[index].file")

private fun fontListUrl(list: JsAny, index: Int): String = js("list[index].url")

private fun fontListIndex(list: JsAny, index: Int): Int = js("list[index].index")
