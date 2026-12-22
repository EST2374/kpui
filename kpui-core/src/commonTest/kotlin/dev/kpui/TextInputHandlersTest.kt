package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A caller's `onKeyDown` and `onFocusChange` on a [TextInput] are kept beside the field's own
 * handling, never in place of it.
 */
class TextInputHandlersTest {
    private class Page : View() {
        var query by state("abc")
        var name by state("old")
        val log = ArrayList<String>()

        /** The keys the caller's handler takes for itself; all others it passes on. */
        var taken = setOf(Keys.Down)

        override fun render(): Element = div {
            col(); p(Px(40f)); gap(Px(10f))
            onKeyDown { event -> log.add("around ${event.key}"); event.propagate() }
            textInput(query, { query = it }) {
                id("query"); w(Px(120f)); h(Px(20f)); textSize(Px(10f))
                onSubmit { log.add("submit") }
                onKeyDown { event -> if (event.key in taken) log.add("caller ${event.key}") else event.propagate() }
            }
            textInput(name, { name = it }) {
                id("name"); w(Px(120f)); h(Px(20f)); textSize(Px(10f))
                selectAllOnFocus()
                onFocusChange { log.add("name $it") }
            }
        }
    }

    private val host = FakeHost()

    private fun window(): Pair<Window, Page> {
        val view = Page()
        val window = Window(host, view)
        window.testNanos = 0L
        window.draw(300f, 300f)
        return window to view
    }

    private fun Window.redraw() = draw(300f, 300f)

    @Test
    fun aCallersKeyHandlerLeavesTheFieldItsKeys() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        assertEquals("query", window.focused?.key)
        // What the editor's Find in Files met: with a handler for Down, Backspace and the
        // arrows did nothing in the field.
        window.keyDown(Keys.Backspace)
        window.redraw()
        assertEquals("ab", page.query)
        window.keyDown(Keys.Left)
        window.textInput("-")
        window.redraw()
        assertEquals("a-b", page.query)
        window.keyDown(Keys.Home)
        window.keyDown(Keys.Delete)
        window.redraw()
        assertEquals("-b", page.query)
        window.keyDown("a", Modifiers(control = true))
        window.textInput("x")
        window.redraw()
        assertEquals("x", page.query)
        window.keyDown(Keys.Enter)
        assertTrue("submit" in page.log, "Enter still submits")
    }

    @Test
    fun aKeyTheCallerTakesIsNotTheFieldsAndGoesNoFurther() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        page.log.clear()
        assertTrue(window.keyDown(Keys.Down))
        assertEquals(listOf("caller down"), page.log, "neither the field nor the elements around it")
        page.taken = setOf(Keys.Backspace, Keys.Enter)
        window.redraw()
        page.log.clear()
        window.keyDown(Keys.Backspace)
        window.keyDown(Keys.Enter)
        window.redraw()
        assertEquals("abc", page.query, "the caller took Backspace from the field")
        assertEquals(listOf("caller backspace", "caller enter"), page.log, "and Enter before it submitted")
    }

    @Test
    fun aKeyThatNeitherUsesGoesOnToTheElementsAround() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        page.taken = emptySet()
        window.redraw()
        page.log.clear()
        // A single line has no use for Down, nor for F5.
        window.keyDown(Keys.Down)
        window.keyDown("f5")
        assertEquals(listOf("around down", "around f5"), page.log)
        // What the field used did not go on.
        window.keyDown(Keys.Backspace)
        assertEquals(2, page.log.size)
    }

    @Test
    fun aCallersFocusHandlerIsCalledAfterTheFieldsOwn() {
        val (window, page) = window()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Tab)
        assertEquals("name", window.focused?.key)
        assertEquals(listOf("name true"), page.log.filter { it.startsWith("name") })
        // The field did its part: it selected its text, which a handler in its place would
        // have kept it from.
        window.textInput("new")
        window.redraw()
        assertEquals("new", page.name)
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        assertEquals(listOf("name true", "name false"), page.log.filter { it.startsWith("name") })
    }
}
