package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A field that opens with its text selected, [TextInput.selectAllOnFocus]; 6 px a character. */
class SelectAllOnFocusTest {
    private class Page : View() {
        var name by state("old name")
        var plain by state("plain")
        var line by state("12:5")
        var asking by state(false)
        val nameField = FocusHandle()

        override fun render(): Element = div {
            col(); p(Px(40f)); gap(Px(10f))
            textInput(name, { name = it }) { id("name"); w(Px(120f)); h(Px(20f)); textSize(Px(10f)); selectAllOnFocus(); trackFocus(nameField) }
            textInput(plain, { plain = it }) { id("plain"); w(Px(120f)); h(Px(20f)); textSize(Px(10f)) }
            div {
                id("ask"); w(Px(60f)); h(Px(20f)); focusable()
                onClick { asking = true }
                // What "go to line" is: a popover whose field holds where the caret is.
                popover(open = asking, onClose = { asking = false }) {
                    textInput(line, { line = it }) { id("line"); w(Px(120f)); h(Px(20f)); textSize(Px(10f)); selectAllOnFocus() }
                }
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

    private fun Window.redraw() = draw(300f, 300f)

    private fun Window.after(millis: Long) {
        time += millis
        testNanos = time * 1_000_000L
        draw(300f, 300f)
    }

    // The name field's text starts at x 40, on the line at y 50.
    private fun x(offset: Int) = 40f + offset * 6f

    @Test
    fun tabIntoTheFieldSelectsItsTextSoThatTypingReplacesIt() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        assertEquals("name", window.focused?.key)
        host.clipboardText = null
        window.keyDown("c", Modifiers(control = true))
        assertEquals("old name", host.clipboardText, "all of it is selected")
        window.textInput("n")
        window.redraw()
        window.textInput("ew")
        assertEquals("new", page.name)
    }

    @Test
    fun aFieldWithoutItKeepsItsCaretAtTheEnd() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Tab)
        assertEquals("plain", window.focused?.key)
        window.textInput("!")
        assertEquals("plain!", page.plain)
    }

    @Test
    fun aPressPutsTheCaretWhereItPressed() {
        val (window, page) = window()
        window.click(x(3), 50f)
        assertEquals("name", window.focused?.key)
        window.textInput("-")
        assertEquals("old- name", page.name)
    }

    @Test
    fun aFingersTapPutsTheCaretWhereItTappedAndALongPressKeepsItsWord() {
        val (window, page) = window()
        window.touchDown(0, x(3), 50f, time)
        window.after(50)
        window.touchUp(0, x(3), 50f, time)
        window.after(400)
        assertEquals("name", window.focused?.key)
        window.textInput("-")
        window.redraw()
        assertEquals("old- name", page.name)
        // Somewhere else, then a long press on "name": the word, not everything.
        window.keyDown(Keys.Tab)
        window.redraw()
        assertEquals("plain", window.focused?.key)
        window.touchDown(0, x(7), 50f, time)
        window.after(500)
        window.touchUp(0, x(7), 50f, time)
        window.after(16)
        assertEquals("name", window.focused?.key)
        window.textInput("word")
        assertEquals("old- word", page.name)
    }

    @Test
    fun everyTimeFocusComesBackTheTextIsSelectedAgain() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.End)
        window.textInput("s")
        window.redraw()
        assertEquals("old names", page.name, "End put the caret behind the text")
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        assertEquals("name", window.focused?.key)
        window.textInput("x")
        assertEquals("x", page.name)
    }

    @Test
    fun aFieldInAPopoverThatOpensIsSelected() {
        val (window, page) = window()
        window.click("ask")
        window.redraw()
        assertTrue(window.hasOpenPopover)
        assertEquals("line", window.focused?.key, "the popover's first field has the focus")
        window.textInput("3")
        window.redraw()
        window.textInput("0")
        assertEquals("30", page.line, "typing replaced what was there")
    }

    @Test
    fun textGivenInTheHandlerThatFocusesTheFieldIsSelectedWhole() {
        val (window, page) = window()
        // The field shows already; a handler fills it and gives it the focus, as a command
        // does that asks for a new name.
        page.name = "a much longer name"
        page.nameField.focus()
        window.redraw()
        host.clipboardText = null
        window.keyDown("c", Modifiers(control = true))
        assertEquals("a much longer name", host.clipboardText, "not only as much as the old text was long")
        // Once the caret moved, text from outside leaves it alone.
        window.keyDown(Keys.Home)
        page.name = "other"
        window.redraw()
        window.textInput(">")
        assertEquals(">other", page.name)
    }
}
