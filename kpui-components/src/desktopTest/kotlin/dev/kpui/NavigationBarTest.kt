package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bottom navigation bar: a few pages, one shown, switched by the items of the bar. */
class NavigationBarTest {
    private class Clock(val themes: Themes = Themes(light = Theme.light(), dark = Theme.dark())) : View() {
        var page by state("Alarms")
        var again by state(0)

        override fun render(): Element = surface(themes) {
            col()
            div { col(); flex1(); minH(0.px); center(); text("The $page page") }
            navigationBar(style = { id("bar") }) {
                for ((name, path) in PAGES) {
                    navigationItem(name, path, selected = name == page, style = { id(name) }) {
                        if (page == name) again++
                        page = name
                    }
                }
                navigationItem("Settings", DOT, selected = false, filled = true, enabled = false, style = { id("settings") }) {
                    page = "Settings"
                }
            }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Clock, width: Int = 390): HeadlessWindow {
        val window = HeadlessWindow(width, 600, clock = VirtualClock()) { view }
        host = window
        window.renderFrame()
        return window
    }

    @Test
    fun theItemsShareTheBarAtTheBottomWhateverTheirLabels() {
        val window = open(Clock())
        val alarms = window.boundsOf("Alarms")
        val world = window.boundsOf("World clock and more")
        val timer = window.boundsOf("Timer")
        // 390 wide, 8 at each end, four items: 93.5 each, which lands on whole pixels.
        assertEquals(alarms.width, world.width, 1f, "a long label gets no wider an item")
        assertEquals(alarms.width, timer.width, 1f)
        assertEquals((390f - 16f) / 4f, alarms.width, 0.5f)
        assertEquals(alarms.x + alarms.width, world.x, 0.01f)
        // 60 high at the bottom, the items inside its 4 pixels of padding and its border.
        assertEquals(600f - 4f, alarms.y + alarms.height, 0.01f)
        assertTrue(alarms.height in 50f..52f, "an item fills the bar's height: ${alarms.height}")
    }

    @Test
    fun aClickShowsThePageAndASecondOneIsToldToo() {
        val view = Clock()
        val window = open(view)
        assertTrue(window.shows("The Alarms page"))
        window.click("Timer")
        window.renderFrame()
        assertEquals("Timer", view.page)
        assertTrue(window.shows("The Timer page"))
        assertEquals(0, view.again)
        window.click("Timer")
        window.renderFrame()
        assertEquals(1, view.again, "the selected item still reports its taps")
        // The disabled item is not found by its id; it is the last quarter of the bar.
        window.click(390f - 8f - 40f, 600f - 30f)
        window.renderFrame()
        assertEquals("Timer", view.page, "a disabled item takes no clicks")
    }

    @Test
    fun theKeyboardReachesTheItemsAndEnterChooses() {
        val view = Clock()
        val window = open(view)
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        window.window.keyDown(Keys.Tab)
        window.renderFrame()
        window.window.keyDown(Keys.Enter)
        window.renderFrame()
        assertEquals("World clock and more", view.page)
    }

    @Test
    fun whileTheKeyboardIsUpTheBarStaysBehindItAndThePageGetsTheRoom() {
        val window = open(Clock())
        assertTrue(window.find { it.key == "Alarms" }.isNotEmpty())
        try {
            // The keyboard opens: 280 pixels at the bottom, over 20 of the system's own bar.
            SystemAppearance.safeArea = Edges(0f, 0f, 300f, 0f)
            SystemAppearance.keyboardHeight = 280f
            window.renderFrame()
            assertTrue(window.find { it.key == "Alarms" }.isEmpty(), "the bar does not ride on top of the keyboard")
            assertTrue(window.find { it.text == "Timer" }.isEmpty())
            val page = window.find { it.text == "The Alarms page" }.single().bounds
            assertEquals(150f, page.y + page.height / 2f, 1f, "the page fills what the keyboard leaves")
        } finally {
            SystemAppearance.safeArea = Edges.Zero
            SystemAppearance.keyboardHeight = 0f
        }
        window.renderFrame()
        assertEquals(600f - 4f, window.boundsOf("Alarms").let { it.y + it.height }, 0.01f, "and is back once it closes")
    }

    @Test
    fun aRuleGivesTheSelectedItemAnotherLook() {
        var selectedRule = 0
        var itemRule = 0
        val themes = Themes(
            light = Theme.light().styled {
                rule("navigationbar") { h(72.px) }
                rule("navigationitem") { itemRule++ }
                rule("navigationitem.selected") { selectedRule++ }
            },
            dark = Theme.dark(),
            mode = ThemeMode.Light,
        )
        val window = open(Clock(themes))
        assertEquals(4, itemRule)
        assertEquals(1, selectedRule)
        val alarms = window.boundsOf("Alarms")
        assertEquals(600f - 72f + 5f, alarms.y, 0.01f, "the rule's height, less the border and the padding")
    }

    private companion object {
        const val DOT = "M12 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8z"
        val PAGES = listOf(
            "Alarms" to "M12 7v5l3 2M12 4.5a8 8 0 1 1 0 16 8 8 0 0 1 0-16z",
            "World clock and more" to "M12 3.5a8.5 8.5 0 1 1 0 17 8.5 8.5 0 0 1 0-17zM3.5 12h17",
            "Timer" to "M7 3.5h10M7 20.5h10M8 3.5c0 5 8 5 8 17M16 3.5c0 5-8 5-8 17",
        )
    }
}
