package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A finger's text selection in a [TextInput] (roadmap I5), with the fake text: 6 px a character. */
class TouchSelectionTest {
    private class Field(initial: String) : View() {
        var text by state(initial)
        override fun render(): Element = div {
            p(Px(40f))
            textInput(text, { text = it }) { w(Px(120f)); h(Px(20f)); textSize(Px(10f)) }
        }
    }

    private val host = FakeHost()

    private fun window(text: String = "hello brave world"): Pair<Window, Field> {
        val view = Field(text)
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(300f, 300f)
        return window to view
    }

    private var time = 0L

    private fun Window.after(millis: Long) {
        time += millis
        testNanos = time * 1_000_000L
        draw(300f, 300f)
    }

    private fun Window.tap(x: Float, y: Float) {
        touchDown(0, x, y, time)
        after(50)
        touchUp(0, x, y, time)
        after(400)
    }

    private fun Window.longPress(x: Float, y: Float) {
        touchDown(0, x, y, time)
        after(500)
        touchUp(0, x, y, time)
        after(16)
    }

    private fun Window.selection(): String = find { it.key == "selectionStart" || it.key == "selectionEnd" || it.key == "caretHandle" }
        .joinToString { it.key.toString() }

    private fun Window.has(key: String) = find { it.key == key }.isNotEmpty()

    // The field's text starts at x 40; "hello" is 0..5, "brave" 6..11, "world" 12..17.
    private fun x(offset: Int) = 40f + offset * 6f

    @Test
    fun aTapPlacesTheCaretWithAHandleAndNoToolbar() {
        val (window, _) = window()
        window.tap(x(8), 50f)
        assertTrue(window.focused != null, "the tap focuses the field")
        assertEquals("caretHandle", window.selection())
        assertFalse(window.has("copy"))
        // The handle hangs below the caret, centred on it.
        val handle = window.boundsOf("caretHandle")
        assertEquals(x(8), handle.x + handle.width / 2f, 0.5f)
        assertTrue(handle.y >= 50f, "below the line, not over it: ${handle.y}")
    }

    @Test
    fun aFieldThatIsLeftStaysLeftAsItsHandleGoes() {
        // The handle hangs in a popover, which gave the focus back to the field as it closed.
        val (window, _) = window()
        window.tap(x(8), 50f)
        window.blur()
        repeat(3) { window.after(16) }
        assertNull(window.focused)
        assertFalse(window.has("caretHandle"))
    }

    @Test
    fun aDragOverTheFieldSelectsNothing() {
        val (window, _) = window()
        window.touchDown(0, x(2), 50f, 0)
        window.touchMove(0, x(10), 50f, 20)
        window.touchUp(0, x(10), 50f, 40)
        window.after(16)
        // At most the caret where the finger lifted, as for a tap; never a selection.
        assertFalse(window.has("selectionStart"))
    }

    @Test
    fun aLongPressSelectsAWordAndOpensTheToolbar() {
        val (window, view) = window()
        host.clipboardText = null
        window.longPress(x(8), 50f)
        assertEquals("selectionStart, selectionEnd", window.selection())
        assertTrue(window.has("cut") && window.has("copy") && window.has("selectAll"))
        assertFalse(window.has("paste"), "nothing to paste")
        window.click("copy")
        window.after(16)
        assertEquals("brave", host.clipboardText)
        assertEquals("hello brave world", view.text)
        assertFalse(window.has("copy"), "copied, the toolbar closes")
    }

    @Test
    fun aDoubleTapSelectsAWord() {
        val (window, view) = window()
        window.touchDown(0, x(14), 50f, 0)
        window.touchUp(0, x(14), 50f, 50)
        window.touchDown(0, x(14), 50f, 150)
        window.touchUp(0, x(14), 50f, 200)
        window.after(16)
        assertTrue(window.has("cut"))
        window.click("cut")
        window.after(16)
        assertEquals("hello brave ", view.text)
        assertEquals("world", host.clipboardText)
    }

    @Test
    fun draggingAHandleMovesThatEndAndShowsTheMagnifier() {
        val (window, view) = window()
        window.longPress(x(8), 50f)
        val end = window.boundsOf("selectionEnd")
        val grabX = end.x + 5f
        val grabY = end.y + 5f
        window.touchDown(0, grabX, grabY, time)
        window.touchMove(0, grabX + 30f, grabY, time + 20)
        window.after(20)
        // The magnifier paints the field's text a second time, above the finger.
        assertEquals(2, window.find { it.text == "hello brave world" }.size, "the magnifier shows")
        assertFalse(window.has("copy"), "no toolbar while dragging")
        // Five characters further: the end of "world".
        window.touchMove(0, grabX + 36f, grabY, time + 40)
        window.touchUp(0, grabX + 36f, grabY, time + 60)
        window.after(16)
        assertEquals(1, window.find { it.text == "hello brave world" }.size, "the magnifier goes")
        assertTrue(window.has("copy"), "the toolbar comes back")
        window.click("copy")
        assertEquals("brave world", host.clipboardText)
        assertEquals("hello brave world", view.text)
    }

    @Test
    fun aTapOnTheCaretOffersPasteAndTypingEndsTheTouchUi() {
        val (window, view) = window()
        host.clipboardText = "big "
        window.tap(x(6), 50f)
        assertFalse(window.has("paste"))
        window.tap(x(6), 50f)
        assertTrue(window.has("paste"))
        window.click("paste")
        window.after(16)
        assertEquals("hello big brave world", view.text)
        window.textInput("!")
        window.after(16)
        assertEquals("", window.selection(), "typing hides the handle")
    }

    @Test
    fun aSoftKeyboardTypingThroughAnInputMethodHidesTheHandle() {
        val (window, view) = window()
        window.tap(x(5), 50f)
        assertEquals("caretHandle", window.selection())
        // Android's keyboards type by composing and committing, not with key events.
        window.commitComposition("!")
        window.after(16)
        assertEquals("hello! brave world", view.text)
        assertEquals("", window.selection(), "typing hides the handle")
        window.tap(x(6), 50f)
        window.setComposition("x")
        window.after(16)
        assertEquals("", window.selection())
    }

    @Test
    fun aMouseNeverShowsHandles() {
        val (window, _) = window()
        window.mouseDown(x(2), 50f)
        window.mouseMove(x(10), 50f)
        window.mouseUp(x(10), 50f)
        window.after(16)
        assertEquals("", window.selection())
        assertNull(window.find { it.key == "copy" }.firstOrNull())
    }

    @Test
    fun aHandleDraggedDownInAListDoesNotScrollIt() {
        val handle = ScrollHandle()
        val view = object : View() {
            var text by state("hello brave world")
            override fun render(): Element = div {
                size(Px(300f)); overflowYScroll(); trackScroll(handle)
                div { p(Px(40f)); textInput(text, { text = it }) { w(Px(120f)); h(Px(20f)); textSize(Px(10f)) } }
                div { h(Px(1000f)) }
            }
        }
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(300f, 300f)
        window.longPress(x(8), 50f)
        val end = window.boundsOf("selectionEnd")
        window.touchDown(0, end.center.x, end.center.y, time)
        window.touchMove(0, end.center.x + 2f, end.center.y + 40f, time + 20)
        window.touchMove(0, end.center.x + 4f, end.center.y + 80f, time + 40)
        window.touchUp(0, end.center.x + 4f, end.center.y + 80f, time + 60)
        window.after(16)
        assertEquals(0f, handle.scrollY)
        assertTrue(window.has("copy"))
    }

    @Test
    fun aLongPressThenADragExtendsByWholeWords() {
        val (window, _) = window()
        window.touchDown(0, x(8), 50f, time)
        window.after(500)
        // The lift's own move, where the finger already was, keeps the word.
        window.touchMove(0, x(8) + 1f, 50f, time)
        window.touchUp(0, x(8) + 1f, 50f, time + 10)
        window.after(16)
        window.click("copy")
        assertEquals("brave", host.clipboardText)

        window.touchDown(0, x(8), 50f, time)
        window.after(500)
        // Into "world": all of it joins.
        window.touchMove(0, x(13), 50f, time)
        window.touchUp(0, x(13), 50f, time + 10)
        window.after(16)
        window.click("copy")
        assertEquals("brave world", host.clipboardText)
    }
}
