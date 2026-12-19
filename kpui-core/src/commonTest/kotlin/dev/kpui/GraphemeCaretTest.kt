package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Carets, clicks, line ends and the editing keys go by what a reader counts as one character
 * ([Graphemes]). On text laid out by common code with the test shaper, which makes a glyph of
 * every `Char`, as a font does that has no glyph for an accented letter or a family: at 10 px
 * each is 5 wide.
 */
class GraphemeCaretTest {
    private val system = ShapedTextSystem(FakeFonts(), FakeShaper())

    private fun layout(text: String, maxWidth: Float = Float.POSITIVE_INFINITY, maxLines: Int = Int.MAX_VALUE, ellipsis: Boolean = false) =
        system.layout(text, TextStyle(fontSize = 10f), maxWidth, maxLines, ellipsis) as ShapedTextLayout

    /** The offsets a caret passes from [from] to the end of the line it is on. */
    private fun ShapedTextLayout.walk(from: Int, rightward: Boolean): List<Int> {
        val seen = ArrayList<Int>()
        var caret = Caret(from)
        while (true) {
            val next = moveCaret(caret, rightward)
            if (next == caret) return seen
            caret = next
            seen.add(caret.offset)
        }
    }

    private class ShapedHost : WindowHost {
        override val textSystem = ShapedTextSystem(FakeFonts(), FakeShaper())
        override var clipboardText: String? = null

        override fun requestFrame() {}
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}
    }

    private class Field(initial: String, private val more: TextInput.() -> Unit) : View() {
        var text by state(initial)

        override fun render(): Element = div {
            textInput(text, { text = it }) { id("field"); w(150.px); textSize(10.px); more() }
        }
    }

    /** A field 150 wide that holds [text], focused, with the caret at the end. */
    private fun field(text: String, host: WindowHost = ShapedHost(), more: TextInput.() -> Unit = {}): Pair<Window, Field> {
        val view = Field(text, more)
        val window = Window(host, view)
        window.draw(200f, 200f)
        window.click(149f, 5f)
        window.draw(200f, 200f)
        return window to view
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
    fun theCaretStepsOverALetterWithItsAccent() {
        // a, e, a combining acute, b: four glyphs, three characters.
        val text = layout("ae\u0301b")
        assertEquals(listOf(1, 3, 4), text.walk(0, rightward = true))
        assertEquals(listOf(3, 1, 0), text.walk(4, rightward = false))
    }

    @Test
    fun aClickGoesToTheNearerEndOfTheCharacter() {
        val text = layout("ae\u0301b")
        // "e" and its accent are drawn from 5 to 15: left of the middle is before them, right of it after.
        assertEquals(Caret(1), text.caretAt(8f, 5f))
        assertEquals(Caret(3), text.caretAt(12f, 5f))
        assertEquals(3, text.offsetAt(12f, 5f))
        assertEquals(1, text.offsetAt(8f, 5f))
    }

    @Test
    fun aFamilyIsOnePlaceForTheCaret() {
        // x, then man, joiner, woman, joiner, girl (eight `Char`s, drawn from 5 to 45), then y.
        val text = layout("x👨\u200D👩\u200D👧y")
        assertEquals(listOf(1, 9, 10), text.walk(0, rightward = true))
        assertEquals(listOf(9, 1, 0), text.walk(10, rightward = false))
        assertEquals(Caret(1), text.caretAt(20f, 5f))
        assertEquals(Caret(9), text.caretAt(30f, 5f))
    }

    @Test
    fun aGlyphOfSeveralCharactersIsSharedAmongThoseAReaderCounts() {
        // Two glyphs 10 wide: one for "e" with its accent, one for the ligature "fi".
        val run = GlyphRun(
            "e\u0301fi", 0, 4, FontId(0), 10f, 0,
            glyphs = intArrayOf(1, 2), positions = floatArrayOf(0f, 0f, 10f, 0f), clusters = intArrayOf(0, 2), advance = 20f,
        )
        // Inside the ligature the caret stands half-way; between letter and accent there is no place.
        assertEquals(15f, run.caret(3))
        assertEquals(0f, run.caret(1))
        assertEquals(0, run.offsetAt(4f))
        assertEquals(2, run.offsetAt(6f))
        assertEquals(2, run.offsetAt(11f))
        assertEquals(3, run.offsetAt(14f))
        assertEquals(4, run.offsetAt(19f))
    }

    @Test
    fun aLineNeverEndsInsideACharacter() {
        // Three glyphs fit in 17 px, but the third is the second letter without its accent.
        val text = layout("e\u0301e\u0301e\u0301", maxWidth = 17f)
        assertEquals(listOf("e\u0301", "e\u0301", "e\u0301"), text.lines.map { text.text.substring(it.start, it.end) })
    }

    @Test
    fun anEllipsisDoesNotTakeAnAccentFromItsLetter() {
        // Room for three glyphs and the ellipsis: "ab" and "e", whose accent would be cut off.
        val text = layout("abe\u0301cd", maxWidth = 22f, maxLines = 1, ellipsis = true)
        assertEquals(2, text.lines[0].end)
    }

    @Test
    fun arrowKeysAndDeleteGoByCharactersInAField() {
        // "e" with an accent, a thumb with a skin tone, x.
        val (window, view) = field("e\u0301👍🏽x")
        window.press(Keys.Left)
        window.press(Keys.Left)
        window.type("|")
        assertEquals("e\u0301|👍🏽x", view.text)
        window.press(Keys.Delete)
        assertEquals("e\u0301|x", view.text, "the whole emoji, not its first half")
        window.press(Keys.Home)
        window.press(Keys.Delete)
        assertEquals("|x", view.text, "the letter and its accent")
    }

    @Test
    fun shiftAndAnArrowSelectAWholeCharacter() {
        val (window, view) = field("👨\u200D👩\u200D👧x")
        window.press(Keys.Home)
        window.press(Keys.Right, Modifiers(shift = true))
        window.type("y")
        assertEquals("yx", view.text)
    }

    @Test
    fun backspaceTakesAnEmojiWholeAndAnAccentAlone() {
        val (window, view) = field("e\u0301👨\u200D👩\u200D👧")
        window.press(Keys.Backspace)
        assertEquals("e\u0301", view.text)
        window.press(Keys.Backspace)
        assertEquals("e", view.text, "the letter stays for another accent")
        window.press(Keys.Backspace)
        assertEquals("", view.text)
    }

    @Test
    fun aPasswordLosesOneDotAtATime() {
        // Its dots count code points, so that nothing shows what kind of character was typed.
        val (window, view) = field("👍🏽") { password() }
        window.press(Keys.Backspace)
        assertEquals("👍", view.text)
    }

    @Test
    fun aWordStepTakesAccentsWithTheirWord() {
        val (window, view) = field("cafe\u0301 au")
        window.press(Keys.Left, Modifiers(control = true))
        window.press(Keys.Left, Modifiers(control = true))
        window.press(Keys.Right, Modifiers(control = true))
        window.type("|")
        assertEquals("cafe\u0301| au", view.text)
    }

    @Test
    fun aDoubleClickSelectsAWordWithItsAccents() {
        val (window, view) = field("cafe\u0301 au")
        window.mouseDown(7f, 5f, clickCount = 2)
        window.mouseUp(7f, 5f, clickCount = 2)
        window.draw(200f, 200f)
        window.type("the")
        assertEquals("the au", view.text)
    }

    @Test
    fun aClickGoesToAnEndOfTheCharacterWhateverTheTextSystem() {
        // A host's own text system that knows only `Char`s, each 6 wide at 10 px.
        val (window, view) = field("👨\u200D👩\u200D👧x", FakeHost())
        // On the woman, the fourth and fifth `Char` of eight: nearer to the start of the family.
        window.click(21f, 5f)
        window.draw(200f, 200f)
        window.type("a")
        assertEquals("a👨\u200D👩\u200D👧x", view.text)
        // On the girl: nearer to its end. The family now starts one character further right.
        window.click(6f + 41f, 5f)
        window.draw(200f, 200f)
        window.type("b")
        assertEquals("a👨\u200D👩\u200D👧bx", view.text)
    }
}
