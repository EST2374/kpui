package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The multi-line editor from [textArea] (roadmap I1), on text laid out by common code with the
 * test shaper: at 10 px every character is 5 wide and every line 10 tall.
 */
class TextAreaTest {
    private class LinesHost : WindowHost {
        override val textSystem = ShapedTextSystem(FakeFonts(), FakeShaper())
        override var clipboardText: String? = null
        var picture: PickedFile? = null
        override val clipboardHasPicture: Boolean get() = picture != null
        override fun clipboardPicture(): PickedFile? = picture
        var imeActive = false

        override fun requestFrame() {}
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) { imeActive = active }
    }

    private class Notes(initial: String, private val area: TextInput.() -> Unit) : View() {
        var text by state(initial)
        var submitted = 0

        override fun render(): Element = div {
            textArea(text, { text = it }) {
                id("area"); w(100.px); textSize(10.px); onSubmit { submitted++ }
                area()
            }
        }
    }

    private val host = LinesHost()

    private fun open(text: String, area: TextInput.() -> Unit = {}): Pair<Window, Notes> {
        val view = Notes(text, area)
        val window = Window(host, view)
        window.draw(200f, 200f)
        return window to view
    }

    /** Puts the caret at column [column] of line [line] with a click, then draws. */
    private fun Window.clickAt(line: Int, column: Int) {
        click(column * 5f, line * 10f + 5f)
        draw(200f, 200f)
    }

    private fun Window.press(key: String, modifiers: Modifiers = Modifiers.None) {
        keyDown(key, modifiers)
        draw(200f, 200f)
    }

    private fun Window.type(text: String) {
        textInput(text)
        draw(200f, 200f)
    }

    @Test
    fun enterBreaksTheLineAndCtrlEnterSubmits() {
        val (window, view) = open("")
        window.clickAt(0, 0)
        assertTrue(host.imeActive)
        assertTrue(window.acceptsMultiLineText)
        window.type("ab")
        window.press(Keys.Enter)
        window.type("cd")
        assertEquals("ab\ncd", view.text)
        assertEquals(0, view.submitted)
        window.press(Keys.Enter, Modifiers(control = true))
        assertEquals(1, view.submitted)
        assertEquals("ab\ncd", view.text)
    }

    @Test
    fun typedAndPastedLineBreaksStayInAnAreaAsLineFeeds() {
        val (window, view) = open("")
        window.clickAt(0, 0)
        window.type("a\r\nb")
        host.clipboardText = "c\rd"
        window.press("v", Modifiers(control = true))
        assertEquals("a\nbc\nd", view.text)
    }

    @Test
    fun aPictureGoesToTheFieldThatTakesOneAndItsPlaceIsKnown() {
        val taken = ArrayList<PictureEvent>()
        val (window, view) = open("abcd") { onPastePicture { taken += it } }
        window.clickAt(0, 2)
        assertTrue(window.acceptsPictures)
        val picture = PickedFile("shot.png", 3, "image/png") { byteArrayOf(1, 2, 3) }
        host.picture = picture
        // What Android gives as the text of a copied picture: its address, which nobody wants.
        host.clipboardText = "content://shots/1"
        window.press("v", Modifiers(control = true))
        assertEquals(picture, taken.single().picture)
        assertEquals("abcd" to (2 to 2), taken[0].let { it.text to (it.selectionStart to it.selectionEnd) })
        assertEquals("abcd", view.text)

        // From the soft keyboard's own clipboard.
        assertTrue(window.pastePicture(picture))
        assertEquals(2, taken.size)

        // Without a picture the text is pasted as ever.
        host.picture = null
        host.clipboardText = "X"
        window.press("v", Modifiers(control = true))
        assertEquals("abXcd", view.text)
    }

    @Test
    fun aFieldWithoutAHandlerOrOneThatPassesPastesTheText() {
        val picture = PickedFile("cells.png", null, "image/png") { ByteArray(0) }
        host.picture = picture
        host.clipboardText = "text"
        val (plain, plainView) = open("")
        plain.clickAt(0, 0)
        assertFalse(plain.acceptsPictures)
        assertFalse(plain.pastePicture(picture))
        plain.press("v", Modifiers(control = true))
        assertEquals("text", plainView.text)

        val (passing, passingView) = open("") { onPastePicture { it.propagate() } }
        passing.clickAt(0, 0)
        assertFalse(passing.pastePicture(picture))
        passing.press("v", Modifiers(control = true))
        assertEquals("text", passingView.text)
    }

    @Test
    fun upAndDownKeepTheColumnAcrossAShortLine() {
        val (window, view) = open("abcdef\nab\nabcdef")
        window.clickAt(0, 5)
        window.press(Keys.Down)
        window.press(Keys.Down)
        window.type("X")
        assertEquals("abcdef\nab\nabcdeXf", view.text)
        // Typing set a new column, 6; up again lands at the end of the short line.
        window.press(Keys.Up)
        window.type("Y")
        assertEquals("abcdef\nabY\nabcdeXf", view.text)
    }

    @Test
    fun upOnTheFirstLineGoesToTheStartAndDownOnTheLastToTheEnd() {
        val (window, view) = open("abc\ndef")
        window.clickAt(0, 2)
        window.press(Keys.Up)
        window.type("<")
        window.clickAt(1, 1)
        window.press(Keys.Down)
        window.type(">")
        assertEquals("<abc\ndef>", view.text)
    }

    @Test
    fun aSelectionExtendsAcrossLines() {
        val (window, view) = open("abcdef\nghijkl")
        window.clickAt(0, 2)
        window.press(Keys.Down, Modifiers(shift = true))
        window.press("c", Modifiers(control = true))
        assertEquals("cdef\ngh", host.clipboardText)
        window.type("-")
        assertEquals("ab-ijkl", view.text)
    }

    @Test
    fun linesWrapAtTheWidthAndHomeAndEndActOnTheLineOnScreen() {
        // 40 px hold eight characters: "aaaa ", "bbbb ", "cccc".
        val (window, view) = open("aaaa bbbb cccc") { w(40.px) }
        assertEquals(30f, window.boundsOf("area").height, "three lines")
        window.clickAt(1, 2)
        window.press(Keys.End)
        window.type("X")
        assertEquals("aaaa bbbbX cccc", view.text)
        window.clickAt(1, 2)
        window.press(Keys.Home)
        window.type("Y")
        assertEquals("aaaa YbbbbX cccc", view.text)
        // Ctrl+Home goes to the start of the text, as in other editors.
        window.clickAt(2, 2)
        window.press(Keys.Home, Modifiers(control = true))
        window.type("Z")
        assertEquals("Zaaaa YbbbbX cccc", view.text)
    }

    @Test
    fun downOnAWrappedLineGoesToTheNextLineOnScreen() {
        val (window, view) = open("aaaa bbbb cccc") { w(40.px) }
        window.clickAt(0, 1)
        window.press(Keys.Down)
        window.type("X")
        assertEquals("aaaa bXbbb cccc", view.text)
    }

    @Test
    fun withoutWrappingLinesRunOnAndTheAreaScrollsSideways() {
        val (window, view) = open("aaaa bbbb cccc") { w(40.px); wrap(false) }
        assertEquals(10f, window.boundsOf("area").height, "one line")
        window.clickAt(0, 0)
        window.press(Keys.End)
        window.type("X")
        assertEquals("aaaa bbbb ccccX", view.text)
        // The caret at the end is kept in view: the text was moved to the left.
        val line = window.find { it.text == "aaaa bbbb ccccX" }.single()
        assertTrue(line.bounds.x < 0f, "scrolled to $line")
    }

    @Test
    fun theAreaIsMinLinesTallAndGrowsWithItsText() {
        val (window, view) = open("") { minLines(3) }
        assertEquals(30f, window.boundsOf("area").height)
        view.text = "1\n2\n3\n4"
        window.draw(200f, 200f)
        assertEquals(40f, window.boundsOf("area").height)
    }

    @Test
    fun pageDownMovesByTheVisibleHeightAndScrolls() {
        val text = (0 until 10).joinToString("\n")
        val (window, view) = open(text) { h(30.px) }
        window.clickAt(0, 0)
        window.press(Keys.PageDown)
        window.type("X")
        assertEquals("0\n1\n2\nX3\n4\n5\n6\n7\n8\n9", view.text)
        // Line 3 is near the top of the area now, below the margin a revealed caret keeps, and
        // the first line is scrolled away.
        val line = window.find { it.text == "X3" }.single()
        assertTrue(line.isVisible && line.bounds.y in -2f..8f, "line 3 at $line")
        assertTrue(!window.find { it.text == "0" }.single().isVisible)
        window.press(Keys.PageUp)
        window.type("Y")
        assertEquals("Y0\n1\n2\nX3\n4\n5\n6\n7\n8\n9", view.text)
    }

    @Test
    fun theCaretMovedBelowTheAreaScrollsItIntoView() {
        val text = (0 until 10).joinToString("\n")
        val (window, _) = open(text) { h(30.px) }
        window.clickAt(0, 0)
        repeat(5) { window.press(Keys.Down) }
        // Line 5 is shown, whole, at the bottom or above.
        val line = window.find { it.text == "5" }.single()
        assertTrue(line.isVisible && line.visibleBounds.bottom <= 30f + 0.5f, "line 5 at $line")
    }

    @Test
    fun aSingleLineInputLetsUpAndDownGoOnAndHasNoLineBreaks() {
        var text = ""
        var keys = 0
        val view = object : View() {
            override fun render(): Element = div {
                onKeyDown { if (it.key == Keys.Down) keys++ }
                textInput(text, { text = it }) { w(100.px); textSize(10.px) }
            }
        }
        val window = Window(host, view)
        window.draw(200f, 200f)
        window.click(5f, 5f)
        assertTrue(!window.acceptsMultiLineText)
        window.keyDown(Keys.Down)
        assertEquals(1, keys)
        window.textInput("a\nb")
        assertEquals("a b", text)
    }

    @Test
    fun onEnterTakesTheBreakAndPutsTheCaretAfterItsReplacement() {
        val seen = ArrayList<Triple<String, Int, Int>>()
        val (window, view) = open("") {
            onEnter { event ->
                seen += Triple(event.text, event.selectionStart, event.selectionEnd)
                event.replace(event.selectionStart, event.selectionEnd, "\n- ")
            }
        }
        window.clickAt(0, 0)
        window.type("abc")
        // A selection is what the replacement takes the place of.
        window.press(Keys.Left, Modifiers(shift = true))
        window.press(Keys.Enter)
        window.type("d")
        assertEquals(listOf(Triple("abc", 2, 3)), seen)
        assertEquals("ab\n- d", view.text)
    }

    @Test
    fun onEnterTakesTheEventEvenWithoutAnEdit() {
        val (window, view) = open("") { onEnter { } }
        window.clickAt(0, 0)
        window.type("ab")
        window.press(Keys.Enter)
        window.type("c")
        // Taken and not edited: no break at all, as a handler that consumes its key.
        assertEquals("abc", view.text)
    }

    @Test
    fun aHandlerThatPropagatesLeavesTheBreakToTheField() {
        val (window, view) = open("") { onEnter { it.propagate() } }
        window.clickAt(0, 0)
        window.type("ab")
        window.press(Keys.Enter)
        window.type("c")
        assertEquals("ab\nc", view.text)
    }

    @Test
    fun theKeyboardsCommittedLineBreakMeetsTheSameHook() {
        val (window, view) = open("") {
            onEnter { it.replace(it.selectionStart, it.selectionEnd, "\n- ") }
        }
        window.clickAt(0, 0)
        window.type("ab")
        // A soft keyboard whose Enter breaks the line commits the break as text.
        window.commitComposition("\n")
        window.draw(200f, 200f)
        window.type("c")
        assertEquals("ab\n- c", view.text)
    }

    @Test
    fun ctrlEnterStillSubmitsWhenEnterIsTaken() {
        val (window, view) = open("") { onEnter { } }
        window.clickAt(0, 0)
        window.press(Keys.Enter, Modifiers(control = true))
        assertEquals(1, view.submitted)
        assertEquals("", view.text)
    }

    @Test
    fun anEnterEventEditsOnlyOnceWithinItsTextAndOnlyWhileItsHandlerRuns() {
        var kept: EnterEvent? = null
        val failures = ArrayList<String>()
        val (window, view) = open("") {
            onEnter { event ->
                kept = event
                failures += assertFailsWith<IllegalArgumentException> { event.replace(0, event.text.length + 1, "") }.message!!
                failures += assertFailsWith<IllegalArgumentException> { event.replace(2, 1, "") }.message!!
                event.replace(event.text.length, event.text.length, "!")
                failures += assertFailsWith<IllegalStateException> { event.replace(0, 0, "?") }.message!!
            }
        }
        window.clickAt(0, 0)
        window.type("ab")
        window.press(Keys.Enter)
        assertEquals(3, failures.size)
        assertEquals("ab!", view.text)
        // Kept past its handler, the event edits nothing: its offsets may no longer fit.
        assertFailsWith<IllegalStateException> { kept!!.replace(0, 0, "x") }
        window.draw(200f, 200f)
        assertEquals("ab!", view.text)
    }
}
