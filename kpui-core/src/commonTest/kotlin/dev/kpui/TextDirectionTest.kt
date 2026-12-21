package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Paragraphs that run right to left ([TextDirection]), laid out by common code on top of the
 * test shaper: capital letters stand for Hebrew and Arabic, every glyph is 5 wide at 10 px and
 * every line 10 tall.
 */
class TextDirectionTest {
    private val shaper = FakeShaper()
    private val system = ShapedTextSystem(FakeFonts(), shaper)
    private val rtl = TextStyle(fontSize = 10f, direction = TextDirection.Rtl)
    private val yellow = rgb(0xFFFF00)

    private fun layout(
        text: String,
        maxWidth: Float = Float.POSITIVE_INFINITY,
        style: TextStyle = rtl,
        maxLines: Int = Int.MAX_VALUE,
        ellipsis: Boolean = false,
    ) = system.layout(text, style, maxWidth, maxLines, ellipsis) as ShapedTextLayout

    /** What is drawn of a line, left to right: the characters its glyphs came from. */
    private fun TextLine.drawn() = runs.joinToString("") { run -> run.glyphs.map { it.toChar() }.joinToString("") }

    private fun ShapedTextLayout.drawn() = lines.map { it.drawn() }

    @Test
    fun aParagraphFromTheRightStartsAtTheRightEdge() {
        val line = layout("ABC DEF", 100f).lines.single()
        assertTrue(line.isRtl)
        assertEquals("FED CBA", line.drawn())
        // Seven glyphs that end at the right edge.
        assertEquals(65f, line.left)
        assertEquals(35f, line.width)
        assertEquals(65f, line.runX[0])
        // The same text in a paragraph from the left starts at the left.
        val ltr = layout("ABC DEF", 100f, rtl.copy(direction = TextDirection.Ltr)).lines.single()
        assertFalse(ltr.isRtl)
        assertEquals(0f, ltr.left)
    }

    @Test
    fun wordsOfTwoScriptsAreOrderedFromTheRight() {
        // The first word is at the right end, and the Latin word between the two reads as ever.
        assertEquals(listOf("IHG def CBA"), layout("ABC def GHI", 100f).drawn())
        assertEquals(listOf("CBA def IHG"), layout("ABC def GHI", 100f, rtl.copy(direction = TextDirection.Ltr)).drawn())
        // Two Latin words in a row stay together, in their order.
        assertEquals(listOf("LKJ def ghi CBA"), layout("ABC def ghi JKL", 100f).drawn())
    }

    @Test
    fun aFullStopEndsTheSentenceOnTheLeft() {
        // What has no direction of its own goes where the paragraph goes: after Latin words
        // that is their left.
        assertEquals(listOf(".hello world"), layout("hello world.", 100f).drawn())
        assertEquals(listOf("hello world."), layout("hello world.", 100f, rtl.copy(direction = TextDirection.Ltr)).drawn())
    }

    @Test
    fun theSpacesAWrappedLineEndsWithHangOverTheLeft() {
        val layout = layout("ABC DEF GHI", 35f)
        assertEquals(listOf(" FED CBA", "IHG"), layout.drawn())
        val first = layout.lines[0]
        // Seven characters fill the line; the space after them starts left of it.
        assertEquals(0f, first.left)
        assertEquals(35f, first.width)
        assertEquals(-5f, first.runX[0])
        val second = layout.lines[1]
        assertEquals(20f, second.left)
        assertEquals(20f, second.runX[0])
        assertEquals(35f, layout.width)
    }

    @Test
    fun aSpaceThatEndsALineLeavesTheWordBeforeIt() {
        // "def ghi" is one stretch that reads left to right, and the line is broken inside it.
        // The space after "def" then ends the line: it goes to the far left, not between
        // "def" and what is to its right.
        val layout = layout("ABC def ghi JKL", 40f)
        assertEquals(listOf(" def CBA", "LKJ ghi"), layout.drawn())
        val line = layout.lines[0]
        assertEquals(listOf(1, 2, 1), line.runs.map { it.level })
        // Seven characters seen, right-aligned in room for eight.
        assertEquals(5f, line.left)
        assertEquals(listOf(0f, 5f, 20f), line.runX.toList())
        // No caret among those spaces, as on any wrapped line.
        assertEquals(7, layout.lineEnd(0))
    }

    @Test
    fun startAndEndAreTheSidesOfTheParagraph() {
        fun left(align: TextAlign, direction: TextDirection) =
            layout("ABC", 100f, rtl.copy(align = align, direction = direction)).lines[0].runX[0]
        assertEquals(85f, left(TextAlign.Start, TextDirection.Rtl))
        assertEquals(0f, left(TextAlign.End, TextDirection.Rtl))
        assertEquals(42.5f, left(TextAlign.Center, TextDirection.Rtl))
        assertEquals(0f, left(TextAlign.Start, TextDirection.Ltr))
        assertEquals(85f, left(TextAlign.End, TextDirection.Ltr))
    }

    @Test
    fun spacesThatEndAParagraphCountOnItsLeft() {
        // Typed into a field, or an indentation from the other side: they take room.
        val line = layout("ABC  ", 100f).lines.single()
        assertEquals("  CBA", line.drawn())
        assertEquals(25f, line.width)
        assertEquals(75f, line.left)
        assertEquals(75f, line.runX[0])
        // The caret after them is at the left end.
        assertEquals(75f, layout("ABC  ", 100f).caretX(5))
        // Without a width to stand in, the line starts at 0 with its spaces.
        val loose = layout("ABC  ").lines.single()
        assertEquals(0f, loose.left)
        assertEquals(0f, loose.runX[0])
        assertEquals(25f, loose.width)
    }

    @Test
    fun theEllipsisIsAtTheLeftEnd() {
        val layout = layout("ABC DEF GHI", 35f, maxLines = 1, ellipsis = true)
        val line = layout.lines.single()
        assertEquals("…ED CBA", line.drawn())
        assertEquals(0f, line.runX[0])
        assertEquals(35f, line.width)
        // In a paragraph from the left it is where it was.
        val ltr = layout("abc def ghi", 35f, rtl.copy(direction = TextDirection.Ltr), maxLines = 1, ellipsis = true)
        assertEquals("abc de…", ltr.lines.single().drawn())
    }

    @Test
    fun theCaretStartsAtTheRight() {
        val layout = layout("ABC", 100f)
        assertEquals(100f, layout.caretX(0))
        assertEquals(95f, layout.caretX(1))
        assertEquals(85f, layout.caretX(3))
        // A click past either end.
        assertEquals(Caret(0), layout.caretAt(140f, 5f))
        assertEquals(Caret(3), layout.caretAt(-20f, 5f))
        assertEquals(Caret(3), layout.caretAt(60f, 5f))
        // A paragraph without characters has its caret where it would start.
        assertEquals(100f, layout("", 100f).caretX(0))
        assertEquals(0f, layout("", 100f, rtl.copy(direction = TextDirection.Ltr)).caretX(0))
        // Latin alone in such a paragraph: still read left to right, placed at the right.
        val latin = layout("abc", 100f)
        assertEquals(85f, latin.caretX(0))
        // After its last letter there are two places, as wherever directions meet: next to
        // the letter, where typing leaves the caret, and where the paragraph goes on.
        assertEquals(100f, latin.caretX(Caret(3, upstream = true)))
        assertEquals(85f, latin.caretX(3))
        assertEquals(Caret(3), latin.caretAt(-20f, 5f))
    }

    @Test
    fun theCaretGoesOnToTheNextLineAtTheLeftEnd() {
        val layout = layout("ABC DEF", 15f)
        assertEquals(listOf(" CBA", "FED"), layout.drawn())
        // Leftwards through the first line, then on at the right end of the second.
        val walk = ArrayList<Caret>()
        var caret = Caret(0)
        while (true) {
            walk.add(caret)
            val next = layout.moveCaret(caret, rightward = false)
            if (next == caret) break
            caret = next
        }
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), walk.map { it.offset })
        assertEquals(listOf(15f, 10f, 5f, 0f, 15f, 10f, 5f, 0f), walk.map { layout.caretX(it) })
        // And back the same way.
        val back = ArrayList<Int>()
        while (true) {
            back.add(caret.offset)
            val next = layout.moveCaret(caret, rightward = true)
            if (next == caret) break
            caret = next
        }
        assertEquals(listOf(7, 6, 5, 4, 3, 2, 1, 0), back)
    }

    @Test
    fun aSelectionIsWhereItsCharactersAre() {
        val layout = layout("ABC DEF GHI", 35f)
        // "ABC" at the right end of the first line.
        assertEquals(listOf(20f, 0f, 15f, 10f), layout.selectionBoxes(0, 3).toList())
        // "GHI" on the second, right-aligned.
        assertEquals(listOf(20f, 10f, 15f, 10f), layout.selectionBoxes(8, 11).toList())
    }

    @Test
    fun aLineUnderTheTextIsUnderWhatIsSeen() {
        val scene = Scene()
        scene.text(layout("ABC DEF GHI", 35f, rtl.copy(underline = true)), 100f, 50f)
        val lines = scene.ops.filterIsInstance<DrawOp.Quad>().map { it.bounds }
        // Not under the space that hangs over the left of the first line.
        assertEquals(listOf(Rect(100f, 58.5f, 35f, 1f), Rect(120f, 68.5f, 15f, 1f)), lines)
    }

    @Test
    fun theBackgroundOfAStretchStopsBeforeTheSpacesThatHangOver() {
        val runs = listOf(StyleRun(4, rtl), StyleRun(8, rtl, yellow), StyleRun(11, rtl))
        val scene = Scene()
        scene.text(system.layout("ABC DEF GHI", rtl, runs, 35f), 100f, 50f)
        // "DEF" is the left half of the first line; the space after it is left of the line.
        assertEquals(listOf(Rect(100f, 50f, 15f, 10f)), scene.ops.filterIsInstance<DrawOp.Quad>().map { it.bounds })
    }

    @Test
    fun aParagraphFindsItsDirectionByItsFirstLetter() {
        assertTrue(startsRightToLeft("שלום", 0, 4))
        assertTrue(startsRightToLeft("مرحبا world", 0, 11))
        assertFalse(startsRightToLeft("hello שלום", 0, 10))
        // Digits, punctuation, spaces and emoji say nothing.
        assertTrue(startsRightToLeft("12 (😀) שלום", 0, 12))
        assertFalse(startsRightToLeft("12 (😀) abc", 0, 11))
        assertFalse(startsRightToLeft("123 !?", 0, 6))
        assertFalse(startsRightToLeft("", 0, 0))
        // The marks made for saying it, and scripts beyond the first plane.
        assertTrue(startsRightToLeft("\u200Fabc", 0, 4))
        assertFalse(startsRightToLeft("\u200Eשלום", 0, 5))
        assertTrue(startsRightToLeft("\uD83A\uDD00", 0, 2), "Adlam")
        assertFalse(startsRightToLeft("\uD840\uDC00", 0, 2), "a Chinese character of plane 2")
        // Only the range asked about.
        assertFalse(startsRightToLeft("שלום abc", 5, 8))
    }

    @Test
    fun everyParagraphOfATextDecidesForItself() {
        val auto = rtl.copy(direction = TextDirection.Auto)
        val layout = layout("abc\nשלום abc\n123\n", 100f, auto)
        assertEquals(listOf(false, true, false, false), layout.lines.map { it.isRtl })
        assertEquals(listOf(0f, 60f, 0f, 0f), layout.lines.map { it.left })
        // Told to, all of them run from the right.
        assertTrue(layout("abc\nשלום abc\n123\n", 100f).lines.all { it.isRtl })
    }

    @Test
    fun theSameTextIsKeptOncePerDirection() {
        val before = shaper.shaped
        val from = layout("hello world.", 100f)
        val to = layout("hello world.", 100f, rtl.copy(direction = TextDirection.Ltr))
        assertEquals(before + 2, shaper.shaped)
        assertEquals(".hello world", from.lines[0].drawn())
        assertEquals("hello world.", to.lines[0].drawn())
        layout("hello world.", 60f)
        layout("hello world.", 60f, rtl.copy(align = TextAlign.Center))
        assertEquals(before + 2, shaper.shaped, "another width or alignment shapes nothing again")
    }

    // ---------------------------------------------------------------------------------------------
    // Elements
    // ---------------------------------------------------------------------------------------------

    private fun window(view: View): Window {
        val window = Window(
            object : WindowHost {
                override val textSystem = system
                override var clipboardText: String? = null
                override fun requestFrame() {}
                override fun requestFrameAfter(delayMillis: Long) {}
                override fun setCursor(cursor: Cursor) {}
                override fun setTextInputActive(active: Boolean) {}
            },
            view,
        )
        window.draw(400f, 400f)
        return window
    }

    @Test
    fun theDirectionIsInheritedAsTheOtherTextStylesAre() {
        val window = window(
            object : View() {
                override fun render(): Element = div {
                    div {
                        w(100.px); textSize(10.px); textDirection(TextDirection.Rtl)
                        text("ABC")
                        text("abc.") { textDirection(TextDirection.Ltr) }
                        text("abc.") { textEnd() }
                    }
                }
            },
        )
        val glyphs = window.scene.ops.filterIsInstance<DrawOp.Glyphs>()
        // The first at the right edge; the second runs from the left again; the third, a
        // paragraph from the right aligned to its end, starts at the left with its full stop.
        assertEquals(listOf("ABC", "abc.", ".", "abc"), glyphs.map { it.text })
        assertEquals(listOf(85f, 0f, 0f, 5f), glyphs.map { it.x })
    }

    @Test
    fun aTextFieldFromTheRightStartsAtItsRightEdge() {
        class Field : View() {
            var value by state("")
            override fun render(): Element = div {
                div {
                    w(100.px); textSize(10.px); textDirection(TextDirection.Rtl)
                    textInput(value, { value = it }) { id("field") }
                }
            }
        }
        val view = Field()
        val window = window(view)
        window.click("field")
        window.draw(400f, 400f)
        val box = window.boundsOf("field")
        fun caret() = window.scene.ops.filterIsInstance<DrawOp.Quad>().last { it.bounds.width < 3f }.bounds
        // Empty: the caret waits at the right edge, inside the field.
        assertEquals(box.right - 1f, caret().x)
        window.textInput("ABC")
        window.draw(400f, 400f)
        assertEquals("ABC", view.value)
        val glyphs = window.scene.ops.filterIsInstance<DrawOp.Glyphs>().single()
        assertEquals(box.right - 1f - 15f, glyphs.x, "the text ends where the caret started")
        // After typing, the caret is at the text's left end.
        assertEquals(glyphs.x, caret().x)
        // A click right of the text puts the caret before its first character.
        window.click(box.right - 0.5f, box.center.y)
        window.draw(400f, 400f)
        assertEquals(box.right - 1f, caret().x)
        // A click on a letter finds it where it is drawn: between "A", the rightmost, and "B".
        window.click(box.right - 1f - 5.5f, box.center.y)
        window.draw(400f, 400f)
        assertEquals(box.right - 1f - 5f, caret().x)
        window.textInput("#")
        assertEquals("A#BC", view.value)
    }

    @Test
    fun aTextFieldFromTheRightScrollsATextThatIsTooLong() {
        class Field : View() {
            var value by state("ABCDEFGHIJKLMNOPQRSTUVWXYZ")
            override fun render(): Element = div {
                div {
                    w(100.px); textSize(10.px); textDirection(TextDirection.Rtl)
                    textInput(value, { value = it }) { id("field") }
                }
            }
        }
        val view = Field()
        val window = window(view)
        window.draw(400f, 400f)
        val box = window.boundsOf("field")
        // The left end of the text, in however many runs it is drawn.
        fun text() = window.scene.ops.filterIsInstance<DrawOp.Glyphs>().minBy { it.x }
        // 130 wide in a field of 100. The caret starts after the last letter, as in every
        // field, which is the left end here: that end shows.
        assertEquals(box.x, text().x)
        // A click near the right edge is on the seventh letter from the right, of which 30
        // are out of sight on that side: typing lands after it.
        window.click(box.right - 7f, box.center.y)
        window.draw(400f, 400f)
        assertEquals(box.x, text().x, "a click on what shows does not scroll")
        window.textInput("#")
        assertEquals("ABCDEFG#HIJKLMNOPQRSTUVWXYZ", view.value)
        // Home is at the right: the field scrolls there, and back with End.
        window.keyDown(Keys.Home)
        window.draw(400f, 400f)
        assertEquals(box.right - 1f - 135f, text().x)
        window.keyDown(Keys.End)
        window.draw(400f, 400f)
        assertEquals(box.x, text().x)
    }
}
