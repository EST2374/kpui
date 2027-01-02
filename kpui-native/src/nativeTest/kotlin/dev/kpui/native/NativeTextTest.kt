package dev.kpui.native

import dev.kpui.FontRun
import dev.kpui.FontWeight
import dev.kpui.TextStyle
import dev.kpui.gpu.GlyphBitmap
import dev.kpui.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The three layers of the native text system and its rasterisers, each on its own. */
class NativeTextTest {
    private val fonts = FreeTypeFonts
    private val shaper = HarfBuzzShaper()
    private val regular = fonts.font(null, FontWeight.Normal, false)

    @Test
    fun theSameRequestGivesTheSameFont() {
        assertEquals(regular, fonts.font(null, FontWeight.Normal, false))
        assertNotEquals(regular, fonts.font(null, FontWeight.Bold, false))
        val metrics = fonts.metrics(regular, 14f)
        assertTrue(metrics.ascent > 8f && metrics.descent > 2f, "ascent ${metrics.ascent}, descent ${metrics.descent}")
        assertTrue(metrics.lineThickness > 0f && metrics.underlineOffset > 0f && metrics.strikeoutOffset > 0f)
    }

    @Test
    fun ligaturesAndAdvances() {
        val text = "office"
        val runs = shaper.shape(text, 0, text.length, listOf(FontRun(text.length, regular)), 14f)
        assertEquals(1, runs.size)
        val run = runs[0]
        // "ffi" is one glyph in the UI fonts kpui looks for; at least, nothing is lost.
        assertTrue(run.glyphs.size <= text.length)
        assertEquals(0, run.level)
        assertTrue(run.advance > 20f && run.advance < 60f, "advance ${run.advance}")
        for (i in 1 until run.glyphs.size) assertTrue(run.positions[2 * i] > run.positions[2 * i - 2])
    }

    @Test
    fun rightToLeftRunsHaveAnOddLevelAndVisualOrder() {
        val text = "ab שלום cd"
        val fontRuns = ArrayList<FontRun>()
        var font = regular
        var i = 0
        while (i < text.length) {
            val needed = if (fonts.covers(regular, text[i].code)) regular else assertNotNull(fonts.fallback(regular, text[i].code))
            if (fontRuns.isNotEmpty() && needed == font) fontRuns[fontRuns.size - 1] = FontRun(i + 1, font)
            else fontRuns.add(FontRun(i + 1, needed))
            font = needed
            i++
        }
        val runs = shaper.shape(text, 0, text.length, fontRuns, 14f)
        val hebrew = runs.first { it.start <= 3 && it.end > 3 }
        assertEquals(1, hebrew.level and 1)
        // Visual order: the first glyph on the left is the last letter of the word.
        assertTrue(hebrew.clusters.first() > hebrew.clusters.last())
        assertTrue(runs.zipWithNext().all { (a, b) -> a.end == b.start })
    }

    @Test
    fun charactersTheFontLacksAreFoundElsewhere() {
        // Hebrew: Latin UI fonts lack it, and fonts-noto-core, which CI installs for the gallery's
        // screenshots, has it in a font of its own. (CJK is not there, so it cannot be the test.)
        val alef = 0x05D0
        if (fonts.covers(regular, alef)) return
        val other = assertNotNull(fonts.fallback(regular, alef), "no font on this machine has א")
        assertNotEquals(regular, other)
        assertTrue(fonts.covers(other, alef))
    }

    @Test
    fun aHeartIsAlsoFoundInColour() {
        val heart = 0x2764
        val picture = fonts.emoji(regular, heart) ?: return // no emoji font on this machine
        println("DIAG emoji font ${fonts.face(picture).file} color ${fonts.face(picture).color} covers ${fonts.covers(picture, heart)} ${"kK1ßжא中ก".map { "$it ${fonts.covers(picture, it.code)}" }} regular ${fonts.face(regular).file}")
        assertTrue(fonts.face(picture).color)
        assertTrue(fonts.covers(picture, heart))
        assertEquals(null, fonts.emoji(regular, 'k'.code))
    }

    @Test
    fun linesBreakAfterSpacesAndNotInsideWords() {
        assertContentEquals(intArrayOf(6), shaper.lineBreaks("hello world", 0, 11))
        assertContentEquals(intArrayOf(), shaper.lineBreaks("hello", 0, 5))
        assertContentEquals(intArrayOf(9), shaper.lineBreaks("xx hello world", 3, 14))
    }

    @Test
    fun theTextSystemLaysOutLines() {
        val layout = NativeTextSystem().layout("one two three four", TextStyle(fontSize = 14f), maxWidth = 60f)
        assertTrue(layout.lineCount >= 2, "lines ${layout.lineCount}")
        assertTrue(layout.width <= 60f)
    }

    @Test
    fun glyphsAndPathsHavePixels() {
        val into = GlyphBitmap()
        val glyph = shaper.shape("A", 0, 1, listOf(FontRun(1, regular)), 14f)[0].glyphs[0]
        assertTrue(FreeTypeGlyphRasterizer().rasterize(regular, glyph, 14f, 0.25f, 0, into))
        assertTrue(into.width in 6..14 && into.height in 8..14, "${into.width}x${into.height}")
        // The glyph stands on the baseline: its bitmap ends there.
        assertEquals(0, into.top + into.height)

        val square = Path().apply { moveTo(0f, 0f); lineTo(10f, 0f); lineTo(10f, 10f); lineTo(0f, 10f); close() }
        assertTrue(FreeTypePathRasterizer().rasterize(square, 1f, 1f, 0f, 0f, false, 0f, into))
        // Fully inside the square, nothing outside it.
        assertEquals(255, into.pixels[(5 - into.top) * into.width + (5 - into.left)].toInt() and 0xFF)
        assertEquals(0, into.pixels[0].toInt())
        assertTrue(FreeTypePathRasterizer().rasterize(square, 2f, 2f, 0f, 0f, true, 1f, into))
        assertEquals(0, into.pixels[(10 - into.top) * into.width + (10 - into.left)].toInt(), "a stroke is hollow")
        // A square in a square that runs the same way round: a hole by the even-odd rule only.
        val two = Path.svg("M0 0H12V12H0z M4 4H8V8H4z")
        fun middle(path: Path): Int {
            assertTrue(FreeTypePathRasterizer().rasterize(path, 1f, 1f, 0f, 0f, false, 0f, into))
            return into.pixels[(6 - into.top) * into.width + (6 - into.left)].toInt() and 0xFF
        }
        assertEquals(255, middle(two))
        assertEquals(0, middle(two.evenOdd()))
    }

    // The colour emoji of most Linux desktops are a font of bitmaps, which has no ascent of its
    // own. Where the machine has no such font the text's font draws a box, as high as its line.
    @Test
    fun aLineOfEmojiAloneIsAsHighAsALine() {
        val system = NativeTextSystem()
        val style = TextStyle(fontSize = 14f)
        val line = system.layout("a", style, maxWidth = 200f).height
        for (text in listOf("\uD83D\uDE00", "\uD83D\uDC4D\uD83C\uDFFD", "\uD83C\uDDE6\uD83C\uDDF9")) {
            val height = system.layout(text, style, maxWidth = 200f).height
            assertTrue(height > line * 0.7f && height < line * 1.6f, "$height beside a line of $line")
        }
    }
}
