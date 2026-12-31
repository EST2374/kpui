package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The navigation rail and the navigation drawer, given the same pages as the bar at the bottom. */
class NavigationRailTest {
    private enum class Form { Bar, Rail, Drawer }

    private class Mail(val form: Form, val themes: Themes = Themes(), val rtl: Boolean = false) : View() {
        var page by state("Inbox")
        var expanded by state(false)
        var open by state(false)
        var written by state(0)

        private fun Div.pages() {
            navigationHeading("Mail", style = { id("heading-mail") })
            navigationItem("Inbox", INBOX, selected = page == "Inbox", badge = 24, style = { id("inbox") }) { page = "Inbox" }
            navigationItem("Sent", SENT, selected = page == "Sent", badge = 0, style = { id("sent") }) { page = "Sent" }
            navigationItem("Chats", INBOX, selected = false, enabled = false, style = { id("chats") }) { page = "Chats" }
            navigationHeading("Labels", style = { id("heading-labels") })
            navigationItem("A label with a very long name", STAR, selected = page == "Long", style = { id("long") }) { page = "Long" }
        }

        override fun render(): Element = surface(themes) {
            if (rtl) textDirection(TextDirection.Rtl)
            if (form == Form.Bar) col() else row()
            if (form == Form.Rail) {
                navigationRail(expanded, onExpandedChange = { expanded = it }, header = {
                    navigationAction("Write", PEN, style = { id("write") }) { written++ }
                }, style = { id("rail") }) { pages() }
            }
            div {
                id("page"); col(); flex1(); minW(0.px); minH(0.px); center(); gap(8.px)
                text("The $page page")
                button("Beside") { id("beside") }
            }
            if (form == Form.Bar) navigationBar(style = { id("bar") }) { pages() }
            navigationDrawer(open, onClose = { open = false }, style = { id("drawer") }) { pages() }
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
        SystemAppearance.fontScale = FontScale.Unscaled
        SystemAppearance.safeArea = Edges.Zero
    }

    private fun open(view: Mail, width: Int = 800, height: Int = 560): HeadlessWindow =
        HeadlessWindow(width, height, scale = 2f, clock = VirtualClock()) { view }.also { host = it; it.renderFrame() }

    private fun HeadlessWindow.picture(name: String) = screenshot(File("build/navigation/$name.png").also { it.parentFile.mkdirs() })

    @Test
    fun narrowItHasShortItemsAndExpandedALineEach() {
        val view = Mail(Form.Rail)
        val window = open(view)
        assertEquals(80f, window.boundsOf("rail").width)
        assertEquals(560f, window.boundsOf("rail").height)
        assertEquals(80f + (720f - window.find { it.text == "The Inbox page" }.single().bounds.width) / 2f, window.find { it.text == "The Inbox page" }.single().bounds.x, 1f, "the page has the rest")
        assertFalse(window.shows("Mail"), "no heading fits")
        assertEquals(window.boundsOf("write").let { it.y + it.height } + 8f + 4f, window.boundsOf("inbox").y, 0.5f, "and the first group has no line above it")
        val icon = window.boundsOf("inbox")
        val narrow = window.find { it.text == "Inbox" }.single().bounds
        assertEquals(icon.x + icon.width / 2f, narrow.x + narrow.width / 2f, 1f, "the label is centred under the icon")

        window.click("navigation-menu")
        window.advance(100)
        val half = window.boundsOf("rail").width
        assertTrue(half > 80f && half < 240f, "it glides: $half")
        window.settle()
        assertTrue(view.expanded)
        assertEquals(240f, window.boundsOf("rail").width)
        assertTrue(window.shows("Mail") && window.shows("Labels") && window.shows("Write") && window.shows("24"))
        assertEquals(1, window.find { it.text == "Inbox" }.size)
        assertTrue(window.boundsOf("inbox").height < icon.height)

        window.click("sent")
        window.renderFrame()
        assertEquals("Sent", view.page)
        window.click("write")
        assertEquals(1, view.written)
        window.click("navigation-menu")
        window.settle()
        assertEquals(80f, window.boundsOf("rail").width)
    }

    @Test
    fun theArrowsStayAmongTheItemsAndTabGoesOn() {
        val view = Mail(Form.Rail)
        val window = open(view)
        fun key(key: String) { window.window.keyDown(key); window.renderFrame() }
        // The menu, the action, the first item.
        repeat(3) { key(Keys.Tab) }
        key(Keys.Up)
        key(Keys.Down)
        key(Keys.Enter)
        assertEquals("Sent", view.page)
        // Past the item that is off, and no further than the last.
        repeat(3) { key(Keys.Down) }
        key(Keys.Enter)
        assertEquals("Long", view.page)
        key(Keys.Home)
        key(Keys.Enter)
        assertEquals("Inbox", view.page)
        key(Keys.End)
        key(Keys.Enter)
        assertEquals("Long", view.page)
    }

    @Test
    fun theDrawerHasTheSamePagesAndClosesWhenOneIsChosen() {
        val view = Mail(Form.Drawer)
        val window = open(view, width = 390, height = 700)
        view.open = true
        window.settle()
        assertTrue(window.shows("Mail") && window.shows("24"))
        window.picture("drawer")
        window.click("sent")
        assertEquals("Sent", view.page)
        assertFalse(view.open)
        window.settle()
        assertFalse(window.shows("Labels"))
    }

    @Test
    fun theBarTakesTheSamePagesWithoutTheHeadings() {
        val window = open(Mail(Form.Bar), width = 390, height = 700)
        assertFalse(window.shows("Mail"))
        assertTrue(window.shows("24"), "the number is on the icon")
        assertFalse(window.shows("0"))
        val items = listOf("inbox", "sent", "long").map { window.boundsOf(it).width }
        assertEquals(items[0], items[2], 1f)
        window.picture("bar")
    }

    @Test
    fun fromRightToLeftItIsAtTheRightAndMirrored() {
        val view = Mail(Form.Rail, rtl = true)
        view.expanded = true
        val window = open(view)
        assertEquals(560f, window.boundsOf("rail").x)
        val item = window.boundsOf("inbox")
        val number = window.find { it.text == "24" }.single().bounds
        val label = window.find { it.text == "Inbox" }.single().bounds
        assertTrue(number.x < label.x && number.x - item.x < 20f, "the number is at the end of the line, which is at the left")
        window.picture("rail-rtl")
        view.open = true
        window.settle()
        window.picture("drawer-rtl")
    }

    @Test
    fun largeTextAndALowWindowLoseNothing() {
        SystemAppearance.fontScale = FontScale { it * 1.6f }
        val view = Mail(Form.Rail)
        val window = open(view, height = 300)
        val inbox = window.boundsOf("inbox")
        val label = window.find { it.text == "Inbox" }.single().bounds
        assertTrue(label.y + label.height <= inbox.y + inbox.height, "the label is in its item")
        window.picture("rail-large-text")
        // The last page is scrolled to by the keyboard.
        repeat(3) { window.window.keyDown(Keys.Tab); window.renderFrame() }
        window.window.keyDown(Keys.End)
        window.settle()
        val last = window.boundsOf("long")
        assertTrue(last.y + last.height <= 300f, "it is scrolled into view: $last")
    }

    @Test
    fun aScreenReaderHearsTabsWithTheirNumbers() {
        val window = open(Mail(Form.Rail))
        val nodes = window.window.semantics().nodes
        val inbox = nodes.single { it.role == Role.Tab && it.selected == true }
        assertEquals("Inbox, 24", inbox.label)
        assertTrue(nodes.any { it.role == Role.Tab && it.label == "Sent" })
        assertTrue(nodes.any { it.role == Role.TabList })
        assertTrue(nodes.any { it.role == Role.Button && it.label == "Write" }, "the action has its name without showing it")
        assertTrue(nodes.any { it.label == "Expand navigation" && it.expanded == false })
    }

    /** For looking at: both forms, light and dark, in the look of the library. */
    @Test
    fun pictures() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (expanded in listOf(false, true)) {
            val view = Mail(Form.Rail, Themes(mode = mode))
            view.expanded = expanded
            val window = open(view)
            window.picture("rail-${if (expanded) "expanded" else "narrow"}-${mode.name.lowercase()}")
            window.dispose()
        }
        host = null
    }

    private companion object {
        const val INBOX = "M4 13v6h16v-6l-3-8H7zM4 13h5a3 3 0 0 0 6 0h5"
        const val SENT = "M20 4 3 11l7 3 3 7zM20 4l-10 10"
        const val STAR = "m12 4 2.5 5.2 5.5.7-4 3.9 1 5.7-5-2.8-5 2.8 1-5.7-4-3.9 5.5-.7z"
        const val PEN = "M4 20h4L19 9l-4-4L4 16zM13 7l4 4"
    }
}
