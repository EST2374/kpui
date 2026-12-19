package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A face per weight, slant and family: 0 the plain one, 1 added for bold, 2 for italic, 4 for
 * the family "mono". All have every character and the same measures.
 */
private class FacesByStyle : FontSystem {
    override fun font(family: String?, weight: FontWeight, italic: Boolean) =
        FontId((if (weight.value >= FontWeight.Bold.value) 1 else 0) + (if (italic) 2 else 0) + (if (family == "mono") 4 else 0))

    override fun metrics(font: FontId, size: Float) = FontMetrics(
        ascent = 0.8f * size, descent = 0.2f * size, leading = 0f,
        underlineOffset = 0.1f * size, strikeoutOffset = 0.3f * size, lineThickness = 0.1f * size,
    )

    override fun covers(font: FontId, codePoint: Int) = true
    override fun fallback(font: FontId, codePoint: Int): FontId? = null
}

/** A text whose stretches look their own way: spans of a `Text`, style runs of a text system. */
class StyledTextTest {
    private val shaper = FakeShaper()
    private val system = ShapedTextSystem(FacesByStyle(), shaper)
    private val base = TextStyle(fontSize = 10f)
    private val bold = base.copy(fontWeight = FontWeight.Bold)
    private val red = rgb(0xFF0000)
    private val yellow = rgb(0xFFFF00)

    /** Text at 10 px: every glyph is 5 wide and every line 10 tall, with the baseline at 8. */
    private fun layout(
        text: String,
        runs: List<StyleRun>,
        maxWidth: Float = Float.POSITIVE_INFINITY,
        maxLines: Int = Int.MAX_VALUE,
        ellipsis: Boolean = false,
        style: TextStyle = base,
    ) = system.layout(text, style, runs, maxWidth, maxLines, ellipsis) as ShapedTextLayout

    private fun plain(text: String, maxWidth: Float = Float.POSITIVE_INFINITY) =
        system.layout(text, base, maxWidth) as ShapedTextLayout

    private fun TextLine.pieces() = runs.map { run -> run.glyphs.map { it.toChar() }.joinToString("") }

    private fun TextLine.fonts() = runs.map { it.font.value }

    private fun painted(layout: TextLayout): Scene = Scene().also { it.text(layout, 100f, 50f) }

    private fun Scene.glyphs() = ops.filterIsInstance<DrawOp.Glyphs>()

    private fun Scene.boxes() = ops.filterIsInstance<DrawOp.Quad>()

    @Test
    fun aStretchIsShapedInItsOwnFont() {
        val text = layout("one two three", listOf(StyleRun(4, base), StyleRun(7, bold), StyleRun(13, base)))
        val line = text.lines.single()
        assertEquals(listOf("one ", "two", " three"), line.pieces())
        assertEquals(listOf(0, 1, 0), line.fonts())
        assertEquals(listOf(0f, 20f, 35f), line.runX.toList())
        assertEquals(65f, text.width)
        // Italic and a family are other faces too.
        val more = layout(
            "a b c",
            listOf(StyleRun(2, base.copy(italic = true)), StyleRun(4, base.copy(fontFamily = "mono")), StyleRun(5, bold.copy(italic = true))),
        )
        assertEquals(listOf(2, 4, 3), more.lines.single().fonts())
    }

    @Test
    fun aStyledTextIsOneParagraphThatWrapsBetweenWords() {
        // "llo wor" is bold: the line breaks at the space inside it, not where the weight changes.
        val text = layout("hello world", listOf(StyleRun(2, base), StyleRun(9, bold), StyleRun(11, base)), maxWidth = 30f)
        assertEquals(2, text.lineCount)
        assertEquals(listOf("he", "llo "), text.lines[0].pieces())
        assertEquals(listOf(0, 1), text.lines[0].fonts())
        assertEquals(listOf("wor", "ld"), text.lines[1].pieces())
        assertEquals(listOf(1, 0), text.lines[1].fonts())
        // And it is as wide as the plain text: the fake faces are equally wide.
        assertEquals(plain("hello world", 30f).width, text.width)
        assertEquals(plain("hello world").minIntrinsicWidth, layout("hello world", listOf(StyleRun(2, base), StyleRun(11, bold))).minIntrinsicWidth)
    }

    @Test
    fun aColourAloneCutsARunAndShapesNothingAgain() {
        val words = "hello world"
        val whole = plain(words).lines[0].runs.single()
        val text = layout(words, listOf(StyleRun(6, base), StyleRun(11, base.copy(color = red))))
        assertEquals(1, shaper.shaped, "the same font throughout: the plain text's shape")
        assertEquals(listOf("hello ", "world"), text.lines[0].pieces())
        assertEquals(listOf(Color.Black, red), painted(text).glyphs().map { it.color })
        assertEquals(listOf(100f, 130f), painted(text).glyphs().map { it.x })
        // A style that says nothing new leaves the run whole.
        assertSame(whole, layout(words, listOf(StyleRun(11, base))).lines[0].runs.single())
        // Another face is another shape, kept for the next layout.
        layout(words, listOf(StyleRun(6, base), StyleRun(11, bold)))
        layout(words, listOf(StyleRun(6, base), StyleRun(11, bold.copy(color = red))), maxWidth = 30f)
        assertEquals(2, shaper.shaped)
    }

    @Test
    fun lettersJoinAcrossAChangeOfColour() {
        // "fi" is one glyph in the fake shaper. It stays one, with the stretch it starts in.
        val text = layout("fit", listOf(StyleRun(1, base.copy(color = red)), StyleRun(3, base)))
        assertEquals(listOf("f", "t"), text.lines[0].pieces())
        assertEquals(10f, text.width)
        assertEquals(listOf(red, Color.Black), painted(text).glyphs().map { it.color })
    }

    @Test
    fun underlineStrikethroughAndBackgroundAreUnderTheirStretchOnly() {
        val marked = base.copy(underline = true, strikethrough = true)
        val text = layout("ab cd ef", listOf(StyleRun(3, base), StyleRun(5, marked, yellow), StyleRun(8, base)))
        val ops = painted(text).ops
        val boxes = ops.filterIsInstance<DrawOp.Quad>()
        // The background first, over the line's height; then the glyphs; then the lines, in the
        // places a whole text's are (58.5 and 54.5 for a baseline at 58).
        assertEquals(
            listOf(Rect(115f, 50f, 10f, 10f), Rect(115f, 58.5f, 10f, 1f), Rect(115f, 54.5f, 10f, 1f)),
            boxes.map { it.bounds },
        )
        assertEquals(listOf<Fill?>(yellow, Color.Black, Color.Black), boxes.map { it.fill })
        assertTrue(ops.indexOf(boxes[0]) < ops.indexOfFirst { it is DrawOp.Glyphs })
        assertTrue(ops.indexOf(boxes[1]) > ops.indexOfLast { it is DrawOp.Glyphs })
        // A stretch's lines take its colour.
        val coloured = layout("ab cd", listOf(StyleRun(3, base), StyleRun(5, base.copy(color = red, underline = true))))
        assertEquals(listOf<Fill?>(red), painted(coloured).boxes().map { it.fill })
    }

    @Test
    fun whatAWholeTextHasIsNotDrawnTwice() {
        val underlined = base.copy(underline = true)
        val text = layout("ab cd", listOf(StyleRun(3, underlined), StyleRun(5, underlined.copy(color = red))), style = underlined)
        // One line under all of it, in the text's colour, as for a text without stretches.
        assertEquals(listOf(Rect(100f, 58.5f, 25f, 1f)), painted(text).boxes().map { it.bounds })
    }

    @Test
    fun stretchesNextToEachOtherShareOneBox() {
        // One background behind a bold word and a plain one: two fonts, one box without a seam.
        val text = layout(
            "ab cd ef",
            listOf(StyleRun(3, base), StyleRun(5, bold, yellow), StyleRun(6, base, yellow), StyleRun(8, base)),
        )
        assertEquals(listOf("ab ", "cd", " ", "ef"), text.lines[0].pieces())
        assertEquals(listOf(Rect(115f, 50f, 15f, 10f)), painted(text).boxes().map { it.bounds })
    }

    @Test
    fun aBoxStopsBeforeTheSpacesAWrappedLineEndsWith() {
        val text = layout("ab cd", listOf(StyleRun(5, base, yellow)), maxWidth = 12f)
        assertEquals(2, text.lineCount)
        // "ab " is 15 wide; its space hangs over the end of the line.
        assertEquals(listOf(Rect(100f, 50f, 10f, 10f), Rect(100f, 60f, 10f, 10f)), painted(text).boxes().map { it.bounds })
    }

    @Test
    fun aStretchOfRightToLeftTextIsWhereItIsRead() {
        // Capitals run right to left: "DEF" is drawn "FED", and its last two letters are red.
        val text = layout("abc DEF", listOf(StyleRun(5, base), StyleRun(7, base.copy(color = red))))
        val line = text.lines.single()
        assertEquals(listOf("abc ", "FE", "D"), line.pieces())
        val glyphs = painted(text).glyphs()
        assertEquals(listOf(Color.Black, red, Color.Black), glyphs.map { it.color })
        assertEquals(listOf(100f, 120f, 130f), glyphs.map { it.x })
    }

    @Test
    fun caretsAndSelectionsAreThoseOfThePlainText() {
        val words = "abc DEF fit gh"
        val styled = layout(
            words,
            listOf(StyleRun(2, base), StyleRun(6, base.copy(color = red)), StyleRun(8, base), StyleRun(14, base.copy(color = red))),
            maxWidth = 40f,
        )
        val same = plain(words, 40f)
        assertEquals(same.lineCount, styled.lineCount)
        for (offset in 0..words.length) {
            assertEquals(same.caretX(offset), styled.caretX(offset), "caret before $offset")
            assertEquals(same.lineAt(offset), styled.lineAt(offset))
        }
        assertEquals(same.selectionBoxes(1, 12).toList(), styled.selectionBoxes(1, 12).toList())
        for (x in listOf(0f, 7f, 18f, 26f, 33f)) for (y in listOf(5f, 15f)) {
            assertEquals(same.offsetAt(x, y), styled.offsetAt(x, y), "at $x, $y")
        }
    }

    @Test
    fun theEllipsisLooksAsTheTextDoes() {
        val text = layout("hello world", listOf(StyleRun(11, base.copy(color = red))), maxWidth = 30f, maxLines = 1, ellipsis = true)
        val glyphs = painted(text).glyphs()
        assertEquals(listOf(red, Color.Black), glyphs.map { it.color })
        assertEquals("…", glyphs.last().text)
    }

    @Test
    fun aTextSystemWithOneLookPerTextStillLaysItOut() {
        val layout = FakeTextSystem().layout("hello", base, listOf(StyleRun(5, bold)))
        assertEquals(5 * 6f, layout.width)
    }

    // ---------------------------------------------------------------------------------------------
    // The element
    // ---------------------------------------------------------------------------------------------

    private fun host() = object : WindowHost {
        override val textSystem = system
        override var clipboardText: String? = null
        override fun requestFrame() {}
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}
    }

    private fun draw(width: Float = 200f, content: Div.() -> Unit): Scene {
        val view = object : View() {
            // The root is as wide as the window; the box inside has the width asked for.
            override fun render(): Element = div {
                div {
                    w(width.px); textSize(10.px)
                    content()
                }
            }
        }
        val window = Window(host(), view)
        window.draw(400f, 400f)
        return window.scene
    }

    @Test
    fun aSpanOfATextLooksItsOwnWay() {
        val scene = draw {
            text("read the guide today") {
                span(5, 14) { bold(); textColor(red) }
            }
        }
        val glyphs = scene.glyphs()
        assertEquals(listOf("read ", "the guide", " today"), glyphs.map { it.text })
        assertEquals(listOf(0, 1, 0), glyphs.map { it.run.font.value })
        assertEquals(listOf(Color.Black, red, Color.Black), glyphs.map { it.color })
    }

    @Test
    fun aTextIsBuiltPieceByPiece() {
        var built: Text? = null
        val scene = draw {
            built = text {
                append("read ")
                span("the guide") { italic(); underline() }
                append(" or ")
                span("ask") { fontFamily("mono"); bg(yellow) }
                append(".")
            }
        }
        assertEquals("read the guide or ask.", built!!.content)
        val glyphs = scene.glyphs()
        assertEquals(listOf("read ", "the guide", " or ", "ask", "."), glyphs.map { it.text })
        assertEquals(listOf(0, 2, 0, 4, 0), glyphs.map { it.run.font.value })
        // Behind "ask" (18 characters in, 3 wide) and under "the guide" (5 in, 9 wide).
        assertEquals(listOf(Rect(90f, 0f, 15f, 10f), Rect(25f, 8.5f, 45f, 1f)), scene.boxes().map { it.bounds })
        // The same as a chain, on a text that has its words already.
        val chained = text("read the guide or ask.").span(5, 14) { italic(); underline() }
        assertEquals("read the guide or ask.", chained.content)
    }

    @Test
    fun spansWrapAsOneTextAndInheritWhatTheyDoNotSet() {
        val scene = draw(width = 40f) {
            textColor(red); bold()
            text {
                append("hello ")
                span("wor") { fontWeight(FontWeight.Normal) }
                append("ld")
            }
        }
        val glyphs = scene.glyphs()
        assertEquals(listOf("hello ", "wor", "ld"), glyphs.map { it.text })
        assertEquals(listOf(8f, 18f, 18f), glyphs.map { it.y }, "the word is not broken where its weight changes")
        assertEquals(listOf(1, 0, 1), glyphs.map { it.run.font.value })
        assertTrue(glyphs.all { it.color == red })
    }

    @Test
    fun aLaterSpanWinsWhereTwoOverlap() {
        val blue = rgb(0x0000FF)
        val scene = draw {
            text("abcdef") {
                span(0, 4) { textColor(red); bold() }
                span(2, 6) { textColor(blue) }
            }
        }
        val glyphs = scene.glyphs()
        assertEquals(listOf("ab", "cd", "ef"), glyphs.map { it.text })
        assertEquals(listOf(red, blue, blue), glyphs.map { it.color })
        assertEquals(listOf(1, 1, 0), glyphs.map { it.run.font.value })
    }

    @Test
    fun aSpanKeepsTheSizeAndAlignmentOfItsText() {
        val scene = draw {
            text("ab cd") { span(3, 5) { textSize(30.px); textCenter(); lineHeight(3f) } }
        }
        // Nothing of that is a stretch's own: one run of 10 px glyphs on the first baseline.
        val glyphs = scene.glyphs()
        assertEquals(listOf("ab cd"), glyphs.map { it.text })
        assertEquals(listOf(10f), glyphs.map { it.run.size })
        assertEquals(listOf(8f), glyphs.map { it.y })
    }

    @Test
    fun aSpanMustLieInsideItsText() {
        assertFailsWith<IllegalArgumentException> { text("abc").span(2, 5) { bold() } }
        assertFailsWith<IllegalArgumentException> { text("abc").span(2, 1) { bold() } }
        // An empty one is nothing.
        val text = text("abc").span(1, 1) { bold() }
        val described = ArrayList<String>().also { text.describe(it) }
        assertTrue(described.none { it.startsWith("span") })
    }

    @Test
    fun aChangeOfASpanIsAChangeOfTheElement() {
        fun described(color: Color) = ArrayList<String>().also { text("abc").span(0, 2) { textColor(color) }.describe(it) }
        assertEquals(described(red), described(red))
        assertTrue(described(red) != described(yellow))
    }

    @Test
    fun aViewThatDrawsAgainKeepsItsStyledLayout() {
        var renders = 0
        val view = object : View() {
            var label by state("a")
            override fun render(): Element = div {
                renders++
                textSize(10.px)
                text("one two three") { span(4, 7) { bold() } }
                text(label)
            }
        }
        val window = Window(host(), view)
        window.draw(400f, 400f)
        val shapedOnce = shaper.shaped
        view.label = "b"
        window.draw(400f, 400f)
        assertEquals(2, renders)
        // The new element asked for the same styled text: only "b" was shaped.
        assertEquals(shapedOnce + 1, shaper.shaped)
    }
}
