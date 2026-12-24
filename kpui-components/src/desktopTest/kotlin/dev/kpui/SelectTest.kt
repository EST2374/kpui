package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The select: a field that opens a menu of options and shows the chosen one. */
class SelectTest {
    private class Language(start: String? = "German", val enabled: Boolean = true) : View() {
        var language by state(start)
        var open by state(false)
        var changes by state(0)

        override fun render(): Element = surface {
            col(); p(16.px); itemsStart()
            select(
                listOf("English", "German", "Italian"), language, open, onOpenChange = { open = it },
                placeholder = "Language", name = "Language", enabled = enabled,
                style = { id("language") },
            ) { language = it; changes++ }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Language): HeadlessWindow {
        val window = HeadlessWindow(400, 300, clock = VirtualClock()) { view }
        host = window
        window.renderFrame()
        return window
    }

    private fun HeadlessWindow.settle() {
        renderFrame()
        advance(500)
        renderFrame()
    }

    @Test
    fun aTapOpensTheMenuAndAnOptionIsChosen() {
        val view = Language()
        val window = open(view)
        assertTrue(window.shows("German"))
        assertFalse(window.shows("Italian"))
        window.click("language")
        window.settle()
        assertTrue(view.open)
        window.clickText("Italian")
        window.settle()
        assertEquals("Italian", view.language)
        assertFalse(view.open, "choosing closes the menu")
        assertFalse(window.shows("English"))
    }

    @Test
    fun aPlaceholderShowsUntilSomethingIsChosen() {
        val view = Language(start = null)
        val window = open(view)
        assertTrue(window.shows("Language"))
        window.click("language")
        window.settle()
        window.clickText("English")
        window.settle()
        assertEquals("English", view.language)
    }

    @Test
    fun nullCanBeAnOption() {
        val view = object : View() {
            var days by state<Int?>(null)
            var open by state(false)

            override fun render(): Element = surface {
                col(); p(16.px); itemsStart()
                select(
                    listOf(null, 1, 7), days, open, onOpenChange = { open = it }, placeholder = "Choose",
                    label = { if (it == null) "Never" else "After $it days" }, style = { id("days") },
                ) { days = it }
            }
        }
        val window = HeadlessWindow(400, 300, clock = VirtualClock()) { view }
        host = window
        assertTrue(window.shows("Never"))
        assertFalse(window.shows("Choose"))
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Down)
        assertEquals(1, view.days, "one below the chosen null")
        window.click("days")
        window.settle()
        window.clickText("Never")
        window.settle()
        assertEquals(null, view.days)
        assertTrue(window.shows("Never"))
    }

    @Test
    fun theMenuOpensOnTheChosenOption() {
        val view = Language()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        window.settle()
        assertTrue(view.open)
        // From German, not from English (which would give German), Down goes to Italian.
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        window.settle()
        assertEquals("Italian", view.language)
        assertFalse(view.open)
    }

    @Test
    fun upAndDownChangeTheChoiceWithoutOpening() {
        val view = Language()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertEquals("Italian", view.language)
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertEquals("Italian", view.language, "the last stays the last")
        window.window.keyDown(Keys.Up)
        window.renderFrame()
        window.window.keyDown(Keys.Up)
        window.renderFrame()
        assertEquals("English", view.language)
        assertFalse(view.open)
        window.window.keyDown(Keys.Down, Modifiers(alt = true))
        window.settle()
        assertTrue(view.open)
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertFalse(view.open)
    }

    @Test
    fun theFieldHasFocusAgainOnceItsMenuCloses() {
        val view = Language()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.window.keyDown(Keys.Down, Modifiers(alt = true))
        window.settle()
        assertTrue(view.open)
        window.window.keyDown(Keys.Escape)
        window.settle()
        assertFalse(view.open)
        // The menu opened on its chosen option, which took focus itself; the field gets it back.
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        assertEquals("Italian", view.language, "Down goes to the field again")
    }

    @Test
    fun aScreenReaderHearsTheNameTheChoiceAndWhetherItIsOpen() {
        val view = Language()
        val window = open(view)
        val field = window.window.semantics().nodes.single { it.role == Role.Button }
        assertEquals("Language, German", field.label)
        assertEquals(false, field.expanded)
        window.click("language")
        window.settle()
        val options = window.window.semantics().nodes.filter { it.role == Role.MenuItem }
        assertEquals(listOf("English" to false, "German" to true, "Italian" to false), options.map { it.label to (it.selected == true) })
    }

    @Test
    fun aDisabledSelectDoesNotOpen() {
        val view = Language(enabled = false)
        val window = open(view)
        window.clickText("German")
        window.settle()
        assertFalse(view.open)
        assertEquals(0, view.changes)
    }
}
