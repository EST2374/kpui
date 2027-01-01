package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The search field: a text field with a glass, a button that clears it, Escape and Enter. */
class SearchFieldTest {
    private class Apps(val enabled: Boolean = true) : View() {
        var query by state("")
        var submitted by state(0)
        var escapes by state(0)

        override fun render(): Element = surface {
            col(); p(16.px)
            onKeyDown { event -> if (event.key == Keys.Escape) escapes++ else event.propagate() }
            searchField(
                query, placeholder = "Search apps", onSubmit = { submitted++ }, enabled = enabled,
                field = { id("query") }, style = { w(240.px) },
            ) { query = it }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Apps): HeadlessWindow {
        val window = HeadlessWindow(320, 120) { view }
        host = window
        window.renderFrame()
        return window
    }

    private fun HeadlessWindow.type(text: String) {
        window.textInput(text)
        renderFrame()
    }

    @Test
    fun theButtonIsInTheMiddleOfAFieldOfAnyHeight() {
        for (height in listOf(36, 48, 64)) {
            val window = HeadlessWindow(320, 120) {
                object : View() {
                    override fun render(): Element = surface {
                        col(); p(16.px)
                        searchField("mail", field = { id("query"); h(height.px) }, style = { w(240.px) }) {}
                    }
                }
            }
            window.renderFrame()
            assertEquals(window.boundsOf("query").center.y, window.boundsOf("clear").center.y, "$height px high")
            if (height == 64) window.screenshot(java.io.File("build/samples/search-field-high.png"))
            window.dispose()
        }
    }

    @Test
    fun typingSearchesAndTheButtonClearsWithTheFocusStayingInTheField() {
        val view = Apps()
        val window = open(view)
        assertTrue(window.shows("Search apps"))
        window.click("query")
        window.renderFrame()
        window.type("mail")
        assertEquals("mail", view.query)
        window.click("clear")
        window.renderFrame()
        assertEquals("", view.query)
        window.type("m")
        assertEquals("m", view.query, "the field still has the focus")
    }

    @Test
    fun escapeClearsAndThenGoesToWhatIsAroundIt() {
        val view = Apps()
        val window = open(view)
        window.click("query")
        window.renderFrame()
        window.type("ma")
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertEquals("", view.query)
        assertEquals(0, view.escapes)
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertEquals(1, view.escapes)
    }

    @Test
    fun enterSubmits() {
        val view = Apps()
        val window = open(view)
        window.click("query")
        window.renderFrame()
        window.type("x")
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        assertEquals(1, view.submitted)
    }

    @Test
    fun theTextStartsAfterTheGlassAndTheFieldFillsTheWidthGiven() {
        val window = open(Apps())
        val field = window.boundsOf("query")
        assertEquals(240f, field.width, 0.5f)
        val placeholder = window.find { it.text == "Search apps" }.single().bounds
        assertTrue(placeholder.x - field.x >= 30f, "after the glass: ${placeholder.x - field.x}")
    }
}
