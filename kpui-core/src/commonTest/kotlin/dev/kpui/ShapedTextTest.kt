package dev.kpui

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.math.ceil
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** One font: 0.8 em above the baseline and 0.2 em below it, lines a tenth of an em thick. */
internal class FakeFonts : FontSystem {
    override fun font(family: String?, weight: FontWeight, italic: Boolean) = FontId(if (family == "tall") 1 else 0)

    override fun metrics(font: FontId, size: Float): FontMetrics {
        val scale = if (font.value == 2) 2f else 1f
        return FontMetrics(
            ascent = 0.8f * size * scale, descent = 0.2f * size * scale, leading = 0f,
            underlineOffset = 0.1f * size, strikeoutOffset = 0.3f * size, lineThickness = 0.1f * size,
        )
    }

    // `*` and `#` are missing from the fonts 0 and 1 and come from font 2; `?` is in no font.
    override fun covers(font: FontId, codePoint: Int) = when (codePoint.toChar()) {
        '*', '#' -> font.value == 2
        '?' -> false
        else -> font.value != 2
    }

    override fun fallback(font: FontId, codePoint: Int) = if (codePoint.toChar() == '?') null else FontId(2)
}

/**
 * A shaper for tests. Every character is one glyph half an em wide, with these exceptions that
 * stand for what real text does:
 *
 * - capital letters run right to left, the usual stand-in for Hebrew and Arabic in bidi tests;
 * - "fi" becomes one glyph, a ligature;
 * - `#` runs right to left as well. It and `*` are the two characters [FakeFonts] has in
 *   another font only, which is twice as tall.
 *
 * A line may break after a space and after a hyphen.
 */
internal class FakeShaper : TextShaper {
    var shaped = 0

    private fun isRtl(char: Char) = char in 'A'..'Z' || char == '#'

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun> {
        shaped++
        val runs = ArrayList<GlyphRun>()
        var from = start
        for (font in fonts) {
            while (from < font.end) {
                val rtl = isRtl(text[from])
                var to = from + 1
                while (to < font.end && isRtl(text[to]) == rtl) to++
                runs.add(run(text, from, to, font.font, size, if (rtl) 1 else 0))
                from = to
            }
        }
        return runs
    }

    /**
     * In a paragraph that runs right to left, lower-case letters and digits read left to right
     * at level 2, and what is neither (a space, a full stop) goes with its neighbours where
     * both read left to right, and with the paragraph otherwise.
     */
    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun> {
        if (!rtl) return shape(text, start, end, fonts, size)
        shaped++
        fun strong(char: Char) = if (isRtl(char)) 1 else if (char.isLetterOrDigit()) 2 else 0
        val levels = IntArray(end - start) { strong(text[start + it]) }
        var i = 0
        while (i < levels.size) {
            if (levels[i] != 0) {
                i++
                continue
            }
            var after = i
            while (after < levels.size && levels[after] == 0) after++
            val before = if (i > 0) levels[i - 1] else 1
            val next = if (after < levels.size) levels[after] else 1
            for (k in i until after) levels[k] = if (before == 2 && next == 2) 2 else 1
            i = after
        }
        val runs = ArrayList<GlyphRun>()
        var from = start
        for (font in fonts) {
            while (from < font.end) {
                val level = levels[from - start]
                var to = from + 1
                while (to < font.end && levels[to - start] == level) to++
                runs.add(run(text, from, to, font.font, size, level))
                from = to
            }
        }
        return runs
    }

    private fun run(text: String, from: Int, to: Int, font: FontId, size: Float, level: Int): GlyphRun {
        val rtl = level and 1 == 1
        val clusters = ArrayList<Int>()
        var i = from
        while (i < to) {
            clusters.add(i)
            i += if (text.startsWith("fi", i) && i + 1 < to) 2 else 1
        }
        if (rtl) clusters.reverse()
        val advance = size / 2f
        return GlyphRun(
            text, from, to, font, size, level,
            glyphs = IntArray(clusters.size) { text[clusters[it]].code },
            positions = FloatArray(2 * clusters.size) { if (it % 2 == 0) (it / 2) * advance else 0f },
            clusters = clusters.toIntArray(),
            advance = clusters.size * advance,
        )
    }

    override fun lineBreaks(text: String, start: Int, end: Int): IntArray =
        (start + 1 until end).filter { (text[it - 1] == ' ' && text[it] != ' ') || text[it - 1] == '-' }.toIntArray()
}

/** Lines, carets and the scene of text laid out by common code, on top of a shaper for tests. */
class ShapedTextTest {
    private val shaper = FakeShaper()
    private val system = ShapedTextSystem(FakeFonts(), shaper)

    /** Text at 10 px: every glyph is 5 wide and every line 10 tall, with the baseline at 8. */
    private fun layout(
        text: String,
        maxWidth: Float = Float.POSITIVE_INFINITY,
        maxLines: Int = Int.MAX_VALUE,
        ellipsis: Boolean = false,
        style: TextStyle = TextStyle(fontSize = 10f),
    ) = system.layout(text, style, maxWidth, maxLines, ellipsis) as ShapedTextLayout

    private fun ShapedTextLayout.texts() = lines.map { text.substring(it.start, it.end) }

    /** What is drawn of a line, left to right: the characters its glyphs came from. */
    private fun TextLine.drawn() = runs.joinToString("") { run -> run.glyphs.map { it.toChar() }.joinToString("") }

    /** Everything of a line that is drawn, pressed or measured. */
    private fun TextLine.all() = listOf(
        start, end, top, height, baseline, left, width, caretEnd, exactBaseline, visibleWidth, leading, isRtl,
        runX.toList(), runs.map { listOf(it.start, it.end, it.advance, it.level) }, drawn(),
    )

    @Test
    fun aLayoutWithoutAWidthIsTheOneAtAnyWidthThatHoldsIt() {
        // What `Text` relies on to lay a text out once: measured without a width, it gets the
        // room it asked for, and the layout at that width is the same line for line.
        val texts = listOf(
            "hello world", "hello   ", "  indent", "a\nlonger line\n\nend ", "fi-fi fi", "*tall* and low",
            "abc DEF ghi ", "",
        )
        for (text in texts) {
            val free = layout(text)
            for (width in listOf(free.width, ceil(free.width), free.width + 37.5f)) {
                assertTrue(free.staysAt(width), "\"$text\" at $width")
                val bounded = layout(text, maxWidth = width)
                assertEquals(free.lines.map { it.all() }, bounded.lines.map { it.all() }, "\"$text\" at $width")
                assertEquals(free.width, bounded.width)
                assertEquals(free.height, bounded.height)
            }
        }
        // An ellipsis that nothing is cut off for is none.
        assertTrue(layout("one", maxLines = 1, ellipsis = true).staysAt(15f))
    }

    @Test
    fun aLayoutThatAWidthWouldMoveOrCutIsNotTakenForTheOneAtThatWidth() {
        val size = TextStyle(fontSize = 10f)
        // Too narrow: it wraps.
        assertFalse(layout("hello world").staysAt(54f))
        // Centred and at the end, a line is placed by the width.
        assertFalse(layout("hello", style = size.copy(align = TextAlign.Center)).staysAt(100f))
        assertFalse(layout("hello", style = size.copy(align = TextAlign.End)).staysAt(100f))
        // A paragraph from the right starts at the right edge.
        assertFalse(layout("HELLO", style = size.copy(direction = TextDirection.Rtl)).staysAt(100f))
        assertFalse(layout("abc\n\u05E9\u05DC\u05D5\u05DD", style = size.copy(direction = TextDirection.Auto)).staysAt(100f))
        // The ellipsis takes its room from the width.
        assertFalse(layout("one\ntwo", maxLines = 1, ellipsis = true).staysAt(100f))
        // And one made at a width says nothing about another width.
        assertFalse(layout("hello", maxWidth = 100f).staysAt(100f))
    }

    /** Counts the layouts a window asks its text system for; its cache answers the rest. */
    private class Counting(private val system: TextSystem) : TextSystem {
        var layouts = 0

        override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
            layouts++
            return system.layout(text, style, maxWidth, maxLines, ellipsis)
        }

        override fun layout(
            text: String, style: TextStyle, runs: List<StyleRun>, maxWidth: Float, maxLines: Int, ellipsis: Boolean,
        ): TextLayout {
            layouts++
            return system.layout(text, style, runs, maxWidth, maxLines, ellipsis)
        }
    }

    private class CountingHost(override val textSystem: TextSystem) : WindowHost {
        override var clipboardText: String? = null

        override fun requestFrame() {}
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}
    }

    private class Page(private val content: Div.() -> Unit) : View() {
        override fun render(): Element = div { sizeFull(); textSize(10.px); content() }
    }

    @Test
    fun aTextThatGetsTheRoomItAskedForIsLaidOutOnce() {
        val counting = Counting(system)
        val window = Window(CountingHost(counting), Page {
            div {
                row()
                text("one ")
                text("two") { px(4.px) }
                text("three") { span(0, 2) { bold() } }
            }
            // In a column a text is as wide as the column, and still the layout it was measured with.
            text("a line of its own")
        })
        val scene = window.draw(200f, 200f)
        assertEquals(4, counting.layouts, "one layout a text")
        val texts = scene.ops.filterIsInstance<DrawOp.Glyphs>().associate { it.text to it.x }
        // "three" is two runs, its first two letters bold.
        assertEquals(mapOf("one " to 0f, "two" to 24f, "th" to 43f, "ree" to 53f, "a line of its own" to 0f), texts)
        // And none in the frames after.
        window.draw(200f, 200f)
        assertEquals(4, counting.layouts)
        window.dispose()
    }

    @Test
    fun aTextTheWidthPlacesIsLaidOutAtThatWidth() {
        val counting = Counting(system)
        val window = Window(CountingHost(counting), Page {
            text("mid") { textCenter() }
            text("wraps where the box ends") { w(60.px) }
        })
        val glyphs = window.draw(200f, 200f).ops.filterIsInstance<DrawOp.Glyphs>()
        // 15 wide in the middle of 200.
        assertEquals(92.5f, glyphs.single { it.text == "mid" }.x)
        assertEquals(listOf("wraps where ", "the box ends"), glyphs.filter { it.text != "mid" }.map { it.text })
        // Both were told their width and laid out at it, once.
        assertEquals(2, counting.layouts)
        window.dispose()
    }

    @Test
    fun aSingleLineIsAsWideAsItsGlyphs() {
        val text = layout("hello world")
        assertEquals(1, text.lineCount)
        assertEquals(55f, text.width)
        assertEquals(10f, text.height)
        assertEquals(8f, text.lines[0].baseline)
        assertEquals(55f, text.maxIntrinsicWidth)
        // "hello" and "world" are the longest words, at five glyphs each.
        assertEquals(25f, text.minIntrinsicWidth)
    }

    @Test
    fun linesBreakBetweenWordsAndSpacesHangOver() {
        // 32 px hold six glyphs: "hello" fits, the space after it hangs over, "world" does not fit.
        val text = layout("hello world again", maxWidth = 32f)
        assertEquals(listOf("hello ", "world ", "again"), text.texts())
        assertEquals(listOf(25f, 25f, 25f), text.lines.map { it.width })
        assertEquals(listOf(0f, 10f, 20f), text.lines.map { it.top })
        assertEquals(30f, text.height)
        assertEquals(25f, text.width)
        // Exactly as wide as two words and the space between them: both stay on the line.
        assertEquals(listOf("hello world ", "again"), layout("hello world again", maxWidth = 55f).texts())
    }

    @Test
    fun spacesWhereAParagraphEndsTakeRoom() {
        // An indentation is as wide as its spaces, and so is a word with spaces after it.
        val indent = layout("    ")
        assertEquals(20f, indent.width)
        assertEquals(20f, indent.lines[0].width)
        assertEquals(indent.maxIntrinsicWidth, indent.width)
        assertEquals(25f, layout("ab   ").width)
        // Before a hard break as well, and the caret goes after them.
        val broken = layout("ab  \ncd")
        assertEquals(listOf(20f, 10f), broken.lines.map { it.width })
        assertEquals(20f, broken.caretX(4))
        // At most as wide as the line: there they hang over, and the text does not wrap for them.
        val narrow = layout("hello world  ", maxWidth = 32f)
        assertEquals(listOf("hello ", "world  "), narrow.texts())
        assertEquals(listOf(25f, 32f), narrow.lines.map { it.width })
        assertEquals(listOf("ab  "), layout("ab  ", maxWidth = 12f).texts())
        assertEquals(12f, layout("ab  ", maxWidth = 12f).width)
    }

    @Test
    fun alignmentAndUnderlineGoByWhatIsVisible() {
        val style = TextStyle(fontSize = 10f, align = TextAlign.End, underline = true)
        val text = layout("ab  ", maxWidth = 40f, style = style)
        // The spaces hang over the end of the line, as in a Skia paragraph.
        assertEquals(30f, text.lines[0].left)
        assertEquals(20f, text.width)
        val scene = Scene()
        scene.text(text, 0f, 0f)
        assertEquals(listOf(Rect(30f, 8.5f, 10f, 1f)), scene.ops.filterIsInstance<DrawOp.Quad>().map { it.bounds })
        // Nothing under a text of spaces only.
        val spaces = Scene()
        spaces.text(layout("   ", style = style), 0f, 0f)
        assertTrue(spaces.ops.none { it is DrawOp.Quad })
    }

    @Test
    fun aWordThatIsTooLongIsBrokenWhereTheLineIsFull() {
        val text = layout("ab abcdefgh", maxWidth = 20f)
        assertEquals(listOf("ab ", "abcd", "efgh"), text.texts())
        // Narrower than a glyph: one per line all the same, or layout would never end.
        assertEquals(listOf("a", "b"), layout("ab", maxWidth = 2f).texts())
    }

    @Test
    fun hardBreaksStartLinesAndEmptyLinesHaveHeight() {
        val text = layout("one\n\nthree\r\nfour\n")
        assertEquals(listOf("one", "", "three", "four", ""), text.texts())
        assertEquals(50f, text.height)
        assertEquals(25f, text.width)
        assertEquals(0f, layout("").width)
        assertEquals(10f, layout("").height)
    }

    /** Digits as a proportional font has them, at 10 px: a 1 is 2 wide, an 8 is 6, everything else 5. */
    private class ProportionalDigits : TextShaper {
        private fun width(char: Char, size: Float) = size / 10f * when (char) { '1' -> 2f; '8' -> 6f; else -> 5f }

        override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun> {
            val positions = FloatArray(2 * (end - start))
            var x = 0f
            for (i in start until end) {
                positions[2 * (i - start)] = x
                x += width(text[i], size)
                // Two 1s are set closer, as kerning does.
                if (text[i] == '1' && i + 1 < end && text[i + 1] == '1') x -= size / 10f
            }
            val glyphs = IntArray(end - start) { text[start + it].code }
            return listOf(GlyphRun(text, start, end, fonts[0].font, size, 0, glyphs, positions, IntArray(end - start) { start + it }, x))
        }

        override fun lineBreaks(text: String, start: Int, end: Int): IntArray = IntArray(0)
    }

    @Test
    fun tabularDigitsAreAllAsWideAsTheWidest() {
        val system = ShapedTextSystem(FakeFonts(), ProportionalDigits())
        fun layout(text: String, style: TextStyle) = system.layout(text, style, Float.POSITIVE_INFINITY, Int.MAX_VALUE, false) as ShapedTextLayout
        val plain = TextStyle(fontSize = 10f)
        val even = plain.copy(tabularNums = true)
        assertEquals(10f, layout("11:1", plain).width)
        for (text in listOf("11:1", "18:8", "00:1", "88:8")) assertEquals(23f, layout(text, even).width, text)

        // Each in the middle of its 6 points, and what follows after them: the colon at 12.
        val run = layout("18:1", even).lines[0].runs.single()
        assertEquals(listOf(2f, 6f, 12f, 19f), run.glyphs.indices.map { run.positions[2 * it] })
        assertEquals(12f, layout("11:1", even).caretX(2), "the caret goes with them")
        assertEquals("ab", layout("ab", even).lines[0].drawn())
        assertEquals(46f, layout("11:1", even.copy(fontSize = 20f)).width, "at another size")
    }

    @Test
    fun aVariationSelectorAsksForTheColouredFont() {
        // Font 2 draws an "h" in colour; the text's own font has one too.
        val fonts = object : FontSystem by FakeFonts() {
            override fun emoji(font: FontId, codePoint: Int) = if (codePoint == 'h'.code) FontId(2) else null
        }
        fun runs(text: String) = (ShapedTextSystem(fonts, FakeShaper()).layout(text, TextStyle(fontSize = 10f), Float.POSITIVE_INFINITY, Int.MAX_VALUE, false) as ShapedTextLayout)
            .lines[0].runs.map { text.substring(it.start, it.end) to it.font.value }
        assertEquals(listOf("oh oh" to 0), runs("oh oh"))
        assertEquals(listOf("o" to 0, "h\uFE0F" to 2, " oh" to 0), runs("oh\uFE0F oh"))
        assertEquals(listOf("o\uFE0Fh" to 0), runs("o\uFE0Fh"), "one that has no picture stays")
    }

    @Test
    fun aTabReachesToTheNextStop() {
        // A space is 5 wide, so a stop is every 40.
        fun after(text: String) = layout(text).let { it.caretX(it.text.lastIndexOf('\t') + 1) }
        assertEquals(40f, after("\tb"))
        assertEquals(40f, after("a\tb"))
        assertEquals(40f, after("abcdefg\tb"))
        // One that starts at a stop goes on to the next.
        assertEquals(80f, after("abcdefgh\tb"))
        assertEquals(80f, after("a\t\tb"))
        assertEquals(120f, after("a\tabcdefghi\tb"))
        val text = layout("a\tb")
        assertEquals("a b", text.lines[0].drawn(), "a font has no glyph for a tab but a box")
        assertEquals(45f, text.width)
        assertEquals(listOf(0f, 5f, 40f, 45f), (0..3).map { text.caretX(it) })
        // Columns stand below each other, however wide the first one is.
        val table = layout("a\t1\nabcde\t22\n\t3")
        assertEquals(listOf(40f, 40f, 40f), table.lines.map { line -> line.runX.last() })
        // Digits of one width go with it.
        assertEquals(45f, layout("1\t2", style = TextStyle(fontSize = 10f, tabularNums = true)).width)
    }

    @Test
    fun aTabInAParagraphRightToLeft() {
        // The tab lies left of what comes before it, and is as wide as the way to the stop.
        val text = layout("AB\tC", style = TextStyle(fontSize = 10f, direction = TextDirection.Rtl))
        assertEquals("C BA", text.lines[0].drawn())
        assertEquals(45f, text.width)
        // In a paragraph left to right the parts beside it keep their order.
        assertEquals("BA C", layout("AB\tC", style = TextStyle(fontSize = 10f, direction = TextDirection.Ltr)).lines[0].drawn())
    }

    @Test
    fun maxLinesCutsOffAndTheEllipsisSaysSo() {
        val words = "hello world again"
        assertEquals(listOf("hello ", "world "), layout(words, maxWidth = 32f, maxLines = 2).texts())

        // On the last line that may be used, as many glyphs as fit next to the ellipsis.
        val cut = layout(words, maxWidth = 42f, maxLines = 1, ellipsis = true)
        assertEquals(1, cut.lineCount)
        assertEquals("hello w…", cut.lines[0].drawn())
        assertEquals(40f, cut.width)
        // The space before the ellipsis goes: "hello…", not "hello …".
        assertEquals("hello…", layout(words, maxWidth = 37f, maxLines = 1, ellipsis = true).lines[0].drawn())
        // Text that fits is left alone, and so is text that may take any width.
        assertEquals("hello", layout("hello", maxWidth = 25f, maxLines = 1, ellipsis = true).lines[0].drawn())
        assertEquals(words, layout(words, maxLines = 1, ellipsis = true).lines[0].drawn())
        // A second paragraph that is cut off counts as text left over.
        assertEquals("ab…", layout("ab\ncd", maxWidth = 100f, maxLines = 1, ellipsis = true).lines[0].drawn())
    }

    @Test
    fun linesAreAlignedInTheWidthTheyWereGiven() {
        val centred = layout("ab abcd", maxWidth = 30f, style = TextStyle(fontSize = 10f, align = TextAlign.Center))
        assertEquals(listOf("ab ", "abcd"), centred.texts())
        assertEquals(listOf(10f, 5f), centred.lines.map { it.left })
        val end = layout("ab abcd", maxWidth = 30f, style = TextStyle(fontSize = 10f, align = TextAlign.End))
        assertEquals(listOf(20f, 10f), end.lines.map { it.left })
        assertEquals(20f, end.caretX(0))
        // Without a width there is nothing to align in.
        assertEquals(0f, layout("ab", style = TextStyle(fontSize = 10f, align = TextAlign.End)).lines[0].left)
    }

    @Test
    fun lineHeightAndFallbackFontsMakeLinesTaller() {
        val spaced = layout("ab\ncd", style = TextStyle(fontSize = 10f, lineHeight = 1.5f))
        assertEquals(listOf(15f, 15f), spaced.lines.map { it.height })
        // What is above and below the baseline grows alike: 0.8 of 15 is 12.
        assertEquals(listOf(12f, 27f), spaced.lines.map { it.baseline })

        // `*` comes from a font twice as tall, in a run of its own.
        val mixed = layout("a*b\ncd")
        assertEquals(listOf(FontId(0), FontId(2), FontId(0)), mixed.lines[0].runs.map { it.font })
        assertEquals(listOf(20f, 10f), mixed.lines.map { it.height })
        assertEquals(listOf(16f, 28f), mixed.lines.map { it.baseline })
    }

    @Test
    fun charactersTheFontLacksComeFromAFallbackAndOnlyThose() {
        fun fonts(text: String) =
            layout(text).lines[0].runs.map { run -> run.text.substring(run.start, run.end) to run.font.value }
        // The space after the borrowed characters is from the font of the text again.
        assertEquals(listOf("a " to 0, "**" to 2, " b" to 0), fonts("a ** b"))
        // An accent stays with its letter, whichever font that is from.
        assertEquals(listOf("a" to 0, "*\u0301*" to 2, "b" to 0), fonts("a*\u0301*b"))
        assertEquals(listOf("ab\u0301c" to 0), fonts("ab\u0301c"))
        // What no font has stays in the font of the text, which draws its box for it.
        assertEquals(listOf("a?b" to 0), fonts("a?b"))
        assertEquals(listOf("*" to 2, "?" to 0), fonts("*?"))
    }

    @Test
    fun theCaretFollowsGlyphsAndDividesLigatures() {
        val text = layout("a fig")
        // 'f' and 'i' share a glyph; the caret between them is in its middle.
        assertEquals(listOf(0f, 5f, 10f, 12.5f, 15f, 20f), (0..5).map { text.caretX(it) })
        val clicks = listOf(-9f, 2f, 3f, 11f, 12f, 16f, 18f, 99f)
        assertEquals(listOf(0, 0, 1, 2, 3, 4, 5, 5), clicks.map { text.offsetAt(it, 0f) })
    }

    @Test
    fun theCaretKnowsItsLine() {
        val text = layout("hello world again", maxWidth = 32f)
        assertEquals(listOf(0, 0, 1, 1, 2, 2), listOf(0, 5, 6, 11, 12, 17).map { text.lineAt(it) })
        // Offset 6 is where the second line starts, not where the first one ends.
        assertEquals(0f, text.caretX(6))
        assertEquals(25f, text.caretX(5))
        assertEquals(25f, text.caretX(17))
        assertEquals(listOf(0, 1, 2, 2), listOf(-5f, 10f, 29f, 500f).map { text.lineAtY(it) })
        assertEquals(8, text.offsetAt(11f, 15f))
        // Beyond the end of a wrapped line the caret stays before the space it ends with.
        assertEquals(5, text.offsetAt(500f, 0f))
        assertEquals(17, text.offsetAt(500f, 25f))
        // On a line that was not wrapped, trailing spaces can be reached.
        assertEquals(4, layout("ab  ").offsetAt(500f, 0f))
    }

    @Test
    fun rightToLeftRunsAreDrawnReversedAndTheCaretRunsBackwards() {
        // Capitals run right to left: "abc" then FED (D leftmost) then " gh".
        val text = layout("abcDEF gh")
        val line = text.lines[0]
        assertEquals("abcFED gh", line.drawn())
        assertEquals(listOf(0, 1, 0), line.runs.map { it.level })
        assertEquals(listOf(0f, 15f, 30f), line.runX.toList())
        // Before 'D' the caret is at the right end of the run, after 'F' at its left end.
        assertEquals(30f, text.caretX(3))
        assertEquals(25f, text.caretX(4))
        assertEquals(20f, text.caretX(5))
        assertEquals(30f, text.caretX(6))
        assertEquals(40f, text.caretX(8))
        // A click on the left half of 'F' (drawn at 15..20) puts the caret after it.
        assertEquals(6, text.offsetAt(16f, 0f))
        assertEquals(5, text.offsetAt(19f, 0f))
        assertEquals(4, text.offsetAt(26f, 0f))
        assertEquals(3, text.offsetAt(29f, 0f))
    }

    @Test
    fun aRightToLeftRunThatIsBrokenKeepsItsOrderOnEachLine() {
        // Six capitals in lines of four glyphs: the first four characters, then the other two.
        val text = layout("ABCDEF", maxWidth = 20f)
        assertEquals(listOf("ABCD", "EF"), text.texts())
        assertEquals(listOf("DCBA", "FE"), text.lines.map { it.drawn() })
        assertEquals(20f, text.caretX(0))
        assertEquals(10f, text.caretX(4))
        // Right-to-left runs next to each other swap places as well: here the font changes.
        val mixed = layout("AB#CD")
        assertEquals(3, mixed.lines[0].runs.size)
        assertEquals("DC#BA", mixed.lines[0].drawn())
        // Between them, text that runs left to right keeps its place in the middle.
        assertEquals("BA*DC", layout("AB*CD").lines[0].drawn())
    }

    @Test
    fun aLayoutIsPaintedAsGlyphRunsAndLines() {
        val scene = Scene()
        val red = rgb(0xFF0000)
        val style = TextStyle(fontSize = 10f, color = red, underline = true, strikethrough = true)
        scene.text(layout("ab cd", maxWidth = 12f, style = style), 100f, 50f)
        val glyphs = scene.ops.filterIsInstance<DrawOp.Glyphs>()
        assertEquals(listOf("ab ", "cd"), glyphs.map { it.text })
        assertEquals(listOf(100f, 100f), glyphs.map { it.x })
        // On the baselines of the two lines.
        assertEquals(listOf(58f, 68f), glyphs.map { it.y })
        assertTrue(glyphs.all { it.color == red })
        // Under and through each line, as wide as what is visible of it.
        val lines = scene.ops.filterIsInstance<DrawOp.Quad>()
        assertEquals(
            listOf(
                Rect(100f, 58.5f, 10f, 1f), Rect(100f, 54.5f, 10f, 1f),
                Rect(100f, 68.5f, 10f, 1f), Rect(100f, 64.5f, 10f, 1f),
            ),
            lines.map { it.bounds },
        )
        assertTrue(lines.all { it.fill == red })
        // Nothing of it is a text that only one platform could draw.
        assertTrue(scene.ops.none { it is DrawOp.Text })
    }

    @Test
    fun textIsShapedOnceForAllWidthsAndColours() {
        val words = "hello world again"
        layout(words)
        val runs = layout(words).lines[0].runs
        layout(words, maxWidth = 32f)
        layout(words, maxWidth = 55f, style = TextStyle(fontSize = 10f, color = rgb(0x00FF00), underline = true))
        assertEquals(1, shaper.shaped)
        // A line that holds a whole run uses the run itself, with what a renderer keeps in it.
        assertSame(runs[0], layout(words, maxWidth = 500f).lines[0].runs[0])
        // Another size or font is another shape.
        layout(words, style = TextStyle(fontSize = 12f))
        layout(words, style = TextStyle(fontSize = 10f, fontFamily = "tall"))
        assertEquals(3, shaper.shaped)
    }

    @Test
    fun anEqualTextThatIsAnotherStringKeepsItsCaret() {
        // A text field after a backspace: its new value equals one typed earlier, but is another
        // String. The shape comes from the cache, and the caret must still find the runs.
        val typed = buildString { append("hal"); append('y') }
        layout(typed)
        val deleted = buildString { append("halyy") }.substring(0, 4)
        assertNotSame(typed, deleted)
        val text = layout(deleted)
        assertEquals(1, shaper.shaped)
        assertEquals(20f, text.caretX(Caret(4, upstream = true)))
        assertEquals(20f, text.caretX(4))
        assertEquals(10f, text.caretX(2))
        assertEquals(4, text.offsetAt(99f, 0f))
        assertContentEquals(layout(typed).selectionBoxes(1, 3), text.selectionBoxes(1, 3))
    }

    @Test
    fun glyphsAreMatchedToCharactersByWhereTheyStart() {
        fun clusters(start: Int, advances: List<Float>, rtl: Boolean, vararg glyphX: Float) =
            clustersFromAdvances(start, advances.toFloatArray(), advances.size, rtl, glyphX, glyphX.size).toList()

        // One glyph per character.
        assertEquals(listOf(10, 11, 12), clusters(10, listOf(5f, 5f, 5f), false, 0f, 5f, 10f))
        // "afib": 'f' and 'i' are one glyph, so 'i' has no width of its own.
        assertEquals(listOf(0, 1, 3), clusters(0, listOf(5f, 8f, 0f, 5f), false, 0f, 5f, 13f))
        // A letter with an accent on it: two glyphs for one cluster, the accent drawn back over it.
        assertEquals(listOf(0, 1, 1, 3), clusters(0, listOf(5f, 6f, 0f, 5f), false, 0f, 5f, 8.5f, 11f))
        // A glyph that starts a little before its cluster still belongs to it.
        assertEquals(listOf(0, 1), clusters(0, listOf(5f, 5f), false, 0f, 4.8f))

        // Right to left: the first character is the rightmost glyph.
        assertEquals(listOf(12, 11, 10), clusters(10, listOf(5f, 5f, 5f), true, 0f, 5f, 10f))
        // With a ligature of the first two characters, which is then the wide glyph on the right.
        assertEquals(listOf(2, 0), clusters(0, listOf(8f, 0f, 5f), true, 0f, 5f))
        // And with a mark on the last character, which is the leftmost.
        assertEquals(listOf(1, 1, 0), clusters(0, listOf(5f, 6f, 0f), true, 0f, 2f, 6f))
        assertEquals(emptyList(), clusters(0, emptyList(), false))
    }

    @Test
    fun aSelectionIsOneBoxPerStretchOfOneDirection() {
        // Drawn as abc FED " gh": 'c' at 10..15, D at 25..30, E at 20..25, F at 15..20.
        val text = layout("abcDEF gh")
        // From 'c' to 'E': 'c' on the left of the Hebrew-like word, D and E at its right end.
        assertEquals(listOf(10f, 0f, 5f, 10f, 20f, 0f, 10f, 10f), text.selectionBoxes(2, 5).toList())
        // From 'F' on: the left end of the word, then the text after it.
        assertEquals(listOf(15f, 0f, 5f, 10f, 30f, 0f, 10f, 10f), text.selectionBoxes(5, 8).toList())
        // The whole word, and the whole line, are one stretch each.
        assertEquals(listOf(15f, 0f, 15f, 10f), text.selectionBoxes(3, 6).toList())
        assertEquals(listOf(0f, 0f, 45f, 10f), text.selectionBoxes(0, 9).toList())
        assertEquals(emptyList(), text.selectionBoxes(4, 4).toList())
    }

    @Test
    fun aSelectionCoversTheLinesItRunsOver() {
        // "hello |world |again": the spaces at the end of a line are selected with it.
        val text = layout("hello world again", maxWidth = 32f)
        assertEquals(
            listOf(15f, 0f, 15f, 10f, 0f, 10f, 30f, 10f, 0f, 20f, 10f, 10f),
            text.selectionBoxes(3, 14).toList(),
        )
        // Half a ligature is half its glyph, as the caret has it.
        assertEquals(listOf(12.5f, 0f, 7.5f, 10f), layout("a fig").selectionBoxes(3, 5).toList())
        // What the ellipsis replaces is not on screen, and the ellipsis is no character of the text.
        val cut = layout("hello world again", maxWidth = 42f, maxLines = 1, ellipsis = true)
        assertEquals(listOf(0f, 0f, 35f, 10f), cut.selectionBoxes(0, 17).toList())
    }

    @Test
    fun aTextInputHighlightsEachStretchOfASelection() {
        val selection = rgb(0x00FF00)
        val view = object : View() {
            var value by state("abcDEF gh")

            override fun render(): Element = div {
                textSize(10.px)
                textInput(value, { value = it }) { w(150.px); selectionColor(selection) }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        window.mouseDown(5f, 5f)
        window.mouseUp(5f, 5f)
        window.keyDown(Keys.Home)
        // Five steps to the right on screen: past 'abc', to the left end of FED, and two letters
        // into it, which is backwards through the text, to before 'E' (offset 4).
        repeat(5) { window.keyDown(Keys.Right, Modifiers(shift = true)) }
        window.draw(200f, 200f)
        // The selection is 'abc' and D, the characters 0 to 4: two boxes with F and E between
        // them, not one from 'a' to the caret.
        val boxes = window.scene.ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == selection }.map { it.bounds }
        assertEquals(listOf(Rect(0f, 0f, 15f, 10f), Rect(25f, 0f, 5f, 10f)), boxes)
    }

    @Test
    fun theCaretMovesByWhatIsOnScreen() {
        // Drawn as abc FED " gh"; where two runs meet, one place has two offsets.
        val text = layout("abcDEF gh")
        fun walk(from: Caret, rightward: Boolean): List<Pair<Int, Float>> {
            val seen = ArrayList<Pair<Int, Float>>()
            var caret = from
            while (true) {
                val next = text.moveCaret(caret, rightward)
                if (next == caret) return seen
                caret = next
                seen.add(caret.offset to text.caretX(caret))
            }
        }
        // From the left end every place on the line comes once, from left to right; inside FED
        // the offsets count down.
        assertEquals(
            listOf(1 to 5f, 2 to 10f, 3 to 15f, 5 to 20f, 4 to 25f, 3 to 30f, 7 to 35f, 8 to 40f, 9 to 45f),
            walk(Caret(0, upstream = true), rightward = true),
        )
        // And back, to the left end.
        assertEquals(
            listOf(8 to 40f, 7 to 35f, 6 to 30f, 4 to 25f, 5 to 20f, 6 to 15f, 2 to 10f, 1 to 5f, 0 to 0f),
            walk(Caret(9), rightward = false),
        )
    }

    @Test
    fun aCaretAtTheEdgeOfARunStaysWhereItWasPut() {
        val text = layout("abcDEF gh")
        // Offset 3 is after 'c' (upstream, at 15) and before D (at 30, where FED starts).
        assertEquals(15f, text.caretX(Caret(3, upstream = true)))
        assertEquals(30f, text.caretX(Caret(3)))
        assertEquals(30f, text.caretX(3))
        // A click just after 'c' puts the caret there, not at the other end of FED.
        assertEquals(Caret(3, upstream = true), text.caretAt(14f, 5f))
        // A click on the right half of D, at the right end of FED, is before D.
        assertEquals(Caret(3), text.caretAt(29f, 5f))
        // Past either end of the line: its start on the left, the end of the text on the right.
        assertEquals(Caret(0), text.caretAt(-5f, 5f))
        assertEquals(Caret(9), text.caretAt(99f, 5f))
    }

    @Test
    fun theEndOfATextThatEndsRightToLeftIsAtTheRightEndOfTheLine() {
        // "ab" then CD drawn as DC: the end of the text, offset 4, is at the right of the line,
        // where a letter typed in a paragraph that runs left to right goes, not at the left of DC.
        val text = layout("abCD")
        assertEquals(20f, text.caretX(4))
        assertEquals(10f, text.caretX(Caret(4, upstream = true)))
        // And a text that starts right to left: its start is the left end of the line for an
        // upstream caret, before C at the right end of DC for the other one.
        val starting = layout("CDab")
        assertEquals(0f, starting.caretX(Caret(0, upstream = true)))
        assertEquals(10f, starting.caretX(Caret(0)))
    }

    @Test
    fun theArrowsMoveTheCaretOfATextInputAcrossALine() {
        val view = object : View() {
            var value by state("abcDEF gh")

            override fun render(): Element = div {
                textSize(10.px)
                textInput(value, { value = it }) { w(150.px) }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        window.mouseDown(14f, 5f)
        window.mouseUp(14f, 5f)
        // The click put the caret after 'c'. One step right is the left end of FED, which is
        // the same place, so the caret goes on into the word: between F and E on screen, which
        // is before F in the text.
        window.keyDown(Keys.Right)
        window.textInput("x")
        assertEquals("abcDExF gh", view.value)
        // Home goes to the left end of the line, and what is typed there starts the text.
        window.keyDown(Keys.Home)
        window.textInput(">")
        assertEquals(">abcDExF gh", view.value)
        // End goes to the end of the text.
        window.keyDown(Keys.End)
        window.textInput("!")
        assertEquals(">abcDExF gh!", view.value)
    }

    private fun host() = object : WindowHost {
        override val textSystem = system
        override var clipboardText: String? = null
        override fun requestFrame() {}
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}
    }

    @Test
    fun aViewPaintsShapedText() {
        // The whole way: a `Text` element measures and paints with a shaped text system.
        val view = object : View() {
            override fun render(): Element = div {
                div {
                    w(40.px); textSize(10.px)
                    text("hello world")
                }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        val glyphs = window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
        assertEquals(listOf("hello ", "world"), glyphs.map { it.text })
        assertEquals(listOf(8f, 18f), glyphs.map { it.y })
    }

    @Test
    fun aTextCutOffAtAHardBreakHasRoomForItsEllipsis() {
        // In a row a text is as wide as it asks to be. What it asks for has to count the
        // ellipsis that stands for the second line, or the ellipsis costs it a letter.
        val view = object : View() {
            override fun render(): Element = div {
                row(); itemsStart(); textSize(10.px)
                text("ab\ncd") { ellipsis() }
                text("hello\nworld") { maxLines(1) }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        val glyphs = window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
        assertEquals(listOf("ab", "…", "hello"), glyphs.map { it.text })
        // "ab…" is three glyphs wide; the text without an ellipsis starts right after it.
        assertEquals(listOf(0f, 10f, 15f), glyphs.map { it.x })
        // Which is what the text is measured as: at any width, three glyphs.
        val measured = layout("ab\ncd", maxLines = 1, ellipsis = true)
        assertEquals("ab…", measured.lines[0].drawn())
        assertEquals(15f, measured.width)
    }

    @Test
    fun anEllipsisGoesWithSeveralLinesInEitherOrder() {
        val view = object : View() {
            override fun render(): Element = div {
                div {
                    col(); w(30.px); textSize(10.px)
                    text("ab cd ef gh ij kl") { maxLines(2); ellipsis() }
                    text("ab cd ef gh ij kl") { ellipsis(); maxLines(2) }
                    text("ab cd ef gh ij kl") { ellipsis() }
                }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        val glyphs = window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
        val lines = glyphs.groupBy { it.y }.values.map { line -> line.joinToString("") { it.text } }
        assertEquals(listOf("ab cd ", "ef gh…", "ab cd ", "ef gh…", "ab cd…"), lines)
    }

    @Test
    fun aTextShadowIsInheritedPaintedBeforeAllGlyphsAndSwitchedOff() {
        val shadow = TextShadow(Color.Black.withAlpha(0.5f), offsetX = 1f, offsetY = 2f, blur = 3f)
        val view = object : View() {
            override fun render(): Element = div {
                textSize(10.px); textShadow(shadow)
                div { w(40.px); text("hello world") }
                text("plain") { textShadow(TextShadow.None) }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        val ops = window.scene.ops.filter { it is DrawOp.Glyphs || it is DrawOp.GlyphShadow }
        // The shadows of both lines come before their glyphs, so the second line's shadow does
        // not fall over the first line; the text that switched it off has none.
        assertEquals(listOf("shadow", "shadow", "hello ", "world", "plain"), ops.map {
            if (it is DrawOp.GlyphShadow) "shadow" else (it as DrawOp.Glyphs).text
        })
        val shadows = ops.filterIsInstance<DrawOp.GlyphShadow>()
        assertEquals(listOf(shadow, shadow), shadows.map { it.shadow })
        // At the place of the glyphs: the offset is the renderer's to add.
        val glyphs = ops.filterIsInstance<DrawOp.Glyphs>()
        assertEquals(glyphs.take(2).map { it.x to it.y }, shadows.map { it.x to it.y })
    }

    @Test
    fun aRendererWithoutBlurDrawsAShadowAsFaintCopies() {
        val drawn = ArrayList<Pair<Float, Color>>()
        val visitor = object : SceneVisitor {
            override fun quad(
                x: Float, y: Float, width: Float, height: Float,
                topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, fill: Fill?,
                borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float, borderColor: Color,
            ) {}
            override fun shadow(
                x: Float, y: Float, width: Float, height: Float,
                topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, shadow: BoxShadow,
            ) {}
            override fun text(layout: TextLayout, x: Float, y: Float) {}
            override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) { drawn.add(x to color) }
            override fun picture(
                image: Image, x: Float, y: Float, width: Float, height: Float,
                sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
                topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            ) {}
            override fun vector(path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, fill: Color, stroke: Color, strokeWidth: Float) {}
            override fun pushClip(x: Float, y: Float, width: Float, height: Float, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float) {}
            override fun popClip() {}
            override fun pushLayer(opacity: Float) {}
            override fun popLayer() {}
            override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) {}
        }
        val view = object : View() {
            override fun render(): Element = div { textSize(10.px); text("hi") { textShadow(Color.Black, 6.px, offsetX = 2.px) } }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        window.scene.replay(visitor)
        // 17 faint copies around x = 2, then the glyphs themselves.
        assertEquals(18, drawn.size)
        assertEquals(2f, drawn[0].first)
        assertTrue(drawn.dropLast(1).all { it.second.alpha in 1..254 }, "${drawn.map { it.second.alpha }}")
        // The outer ring reaches two thirds of the blur, 4 px, to either side.
        val xs = drawn.dropLast(1).map { it.first }
        assertEquals(-2f, xs.min(), 0.01f)
        assertEquals(6f, xs.max(), 0.01f)
        assertEquals(0f, drawn.last().first)
    }

    @Test
    fun anIndentationPushesTheTextBesideIt() {
        // A line of code as an editor builds it: the indentation is a text of its own.
        val view = object : View() {
            override fun render(): Element = div {
                row(); textSize(10.px)
                text("    ") { flexNone() }
                text("val") { flexNone() }
                text(" x") { flexNone() }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        val glyphs = window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
        assertEquals(listOf("    ", "val", " x"), glyphs.map { it.text })
        assertEquals(listOf(0f, 20f, 35f), glyphs.map { it.x })
    }

    @Test
    fun aFieldScrollsToTheSpacesTypedAtItsEnd() {
        val caretColor = rgb(0xFF00FF)
        val view = object : View() {
            var value by state("hello world")

            override fun render(): Element = div {
                textSize(10.px)
                textInput(value, { value = it }) { w(40.px); caretColor(caretColor) }
            }
        }
        val window = Window(host(), view)
        window.draw(200f, 200f)
        window.mouseDown(14f, 5f)
        window.mouseUp(14f, 5f)
        fun caret(): Float {
            window.draw(200f, 200f)
            return window.scene.ops.filterIsInstance<DrawOp.Quad>().single { it.fill == caretColor }.bounds.x
        }
        window.keyDown(Keys.End)
        val atEnd = caret()
        // The field scrolls on by the spaces, and the caret stays at its right edge, in view.
        window.textInput("  ")
        assertEquals("hello world  ", view.value)
        assertEquals(atEnd, caret())
    }

    @Test
    fun aFieldNobodyIsInShowsTheStartOfItsText() {
        val caretColor = rgb(0xFF00FF)
        val view = object : View() {
            var value by state("a title far wider than its field")

            override fun render(): Element = div {
                col(); textSize(10.px)
                textInput(value, { value = it }) { id("title"); w(60.px); caretColor(caretColor) }
                textInput("", {}) { id("other"); w(60.px) }
            }
        }
        val window = Window(host(), view)
        fun textX(): Float {
            window.draw(200f, 200f)
            return window.scene.ops.filterIsInstance<DrawOp.Glyphs>().first { it.text.startsWith("a title") }.x
        }
        fun caret(): Float = window.scene.ops.filterIsInstance<DrawOp.Quad>().single { it.fill == caretColor }.bounds.x
        // Its caret is after the last letter, out of sight, but the field shows the first word.
        assertEquals(0f, textX())
        // From the keyboard the caret comes into view at the end, at the field's right edge.
        window.focusNext()
        assertTrue(textX() < -90f)
        assertEquals(59f, caret())
        // Once the focus goes on, the start shows again.
        window.focusNext()
        assertEquals(0f, textX())
        // A click lands where it is, on the start that shows, without scrolling.
        window.mouseDown(12f, 5f)
        window.mouseUp(12f, 5f)
        assertEquals(0f, textX())
        assertEquals(10f, caret())
        window.textInput("#")
        assertEquals("a #title far wider than its field", view.value)
    }
}
