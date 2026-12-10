package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Text that is selected and copied but not edited, [readOnlyText] (roadmap I5, part 2); 6 px a character. */
class ReadOnlyTextTest {
    private class Page : View() {
        var clicks = 0
        override fun render(): Element = div {
            p(Px(40f))
            textInput("field", {}) { id("field"); w(Px(120f)); h(Px(20f)); textSize(Px(10f)) }
            div {
                // A row, so that the text is as wide as it is, not stretched to the page.
                row()
                onClick { clicks++ }
                readOnlyText("hello brave world") { id("shown"); textSize(Px(10f)) }
            }
        }
    }

    private val host = FakeHost()
    private var time = 0L

    private fun window(): Pair<Window, Page> {
        val view = Page()
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(300f, 300f)
        return window to view
    }

    private fun Window.after(millis: Long) {
        time += millis
        testNanos = time * 1_000_000L
        draw(300f, 300f)
    }

    private fun Window.longPress(x: Float, y: Float) {
        touchDown(0, x, y, time)
        after(500)
        touchUp(0, x, y, time)
        after(16)
    }

    private fun Window.tap(x: Float, y: Float) {
        touchDown(0, x, y, time)
        after(50)
        touchUp(0, x, y, time)
        after(400)
    }

    private fun Window.has(key: String) = find { it.key == key }.isNotEmpty()

    private fun Window.line(): Float = boundsOf("shown").let { it.y + it.height / 2f }

    private fun Window.x(offset: Int): Float = boundsOf("shown").x + offset * 6f

    @Test
    fun itIsAsWideAsItsTextAndTakesNoKeyboard() {
        val (window, _) = window()
        assertEquals(17 * 6f, window.boundsOf("shown").width, 1.5f)
        window.mouseDown(window.x(2), window.line())
        window.mouseUp(window.x(2), window.line())
        window.after(16)
        assertFalse(host.imeActive, "no soft keyboard for text that only shows")
        assertFalse(window.acceptsTextInput)
    }

    @Test
    fun aMouseSelectsAndCopiesButNothingEdits() {
        val (window, _) = window()
        window.mouseDown(window.x(6), window.line(), clickCount = 2)
        window.mouseUp(window.x(6), window.line(), clickCount = 2)
        window.after(16)
        window.keyDown("c", Modifiers(control = true))
        assertEquals("brave", host.clipboardText)
        // Typing, deleting and pasting leave it as it is; the keys go on to what is around it.
        assertFalse(window.textInput("x"))
        assertFalse(window.keyDown(Keys.Backspace))
        window.after(16)
        window.keyDown("a", Modifiers(control = true))
        window.keyDown("c", Modifiers(control = true))
        assertEquals("hello brave world", host.clipboardText)
    }

    @Test
    fun aLongPressSelectsAWordWithHandlesAndAToolbarToCopy() {
        val (window, _) = window()
        window.longPress(window.x(8), window.line())
        assertTrue(window.has("selectionStart") && window.has("selectionEnd"))
        assertFalse(window.has("cut"), "nothing to cut from text that only shows")
        assertFalse(window.has("paste"))
        assertTrue(window.has("selectAll"))
        host.clipboardText = null
        window.click("copy")
        window.after(16)
        assertEquals("brave", host.clipboardText)
        // Copied, the selection is gone, and no caret or handle stays behind.
        assertFalse(window.has("selectionStart"))
        assertFalse(window.has("caretHandle"))
    }

    @Test
    fun aTapEndsTheSelectionAndReachesWhatIsAround() {
        val (window, view) = window()
        window.longPress(window.x(8), window.line())
        assertTrue(window.has("selectionEnd"))
        window.tap(window.x(2), window.line())
        assertFalse(window.has("selectionEnd"))
        assertFalse(window.has("caretHandle"), "a tap places no caret in text that only shows")
        window.tap(window.x(2), window.line())
        assertEquals(2, view.clicks, "the taps are the surrounding element's clicks")
    }

    @Test
    fun tabPassesItBy() {
        val (window, _) = window()
        window.focusNext()
        assertEquals("field", window.focusedKey())
        window.focusNext()
        assertEquals("field", window.focusedKey(), "Tab comes back to the field, not to the text")
    }

    @Test
    fun aScreenReaderReadsItAsText() {
        val view = object : View() {
            override fun render(): Element = div {
                readOnlyText("Order 4711") { textSize(Px(10f)) }
                div { onClick {}; readOnlyText("Track it") }
            }
        }
        val window = Window(host, view)
        window.draw(300f, 300f)
        val node = window.semantics().find("Order 4711")!!
        assertEquals(Role.Text, node.role)
        assertFalse(node.editable)
        assertNull(node.value)
        // Inside a button it is the button's label.
        assertEquals(Role.Button, window.semantics().find("Track it")!!.role)
    }

    private fun Window.focusedKey(): Any? = find { f -> f.id != null && isFocused(f.id!!) }.firstOrNull()?.key
}
