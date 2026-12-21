package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The badge: a count or a dot that says something new is waiting. */
class BadgeTest {
    private class Inbox(start: Int) : View() {
        var unread by state(start)

        override fun render(): Element = surface {
            row(); p(16.px); gap(8.px); itemsCenter()
            div {
                id("tab"); size(24.px); bg(Color.Black); onClick {}
                badge(unread, label = "$unread unread") { id("count"); absolute(); top((-4).px); right((-6).px) }
            }
            badge(style = { id("dot"); onClick {} })
        }
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(view: Inbox): HeadlessWindow {
        val window = HeadlessWindow(200, 100) { view }
        host = window
        window.renderFrame()
        return window
    }

    @Test
    fun aCountShowsUpToItsMaximumAndNothingAtZero() {
        val view = Inbox(3)
        val window = open(view)
        assertTrue(window.shows("3"))
        view.unread = 120
        window.renderFrame()
        assertTrue(window.shows("99+"))
        view.unread = 0
        window.renderFrame()
        assertFalse(window.shows("0"))
        assertTrue(window.find { it.id?.key == "count" }.isEmpty(), "nothing at zero")
    }

    @Test
    fun aBadgeSitsOnTheCornerItIsGivenAndADotIsSmall() {
        val window = open(Inbox(7))
        val tab = window.boundsOf("tab")
        val count = window.boundsOf("count")
        assertEquals(tab.right + 6f, count.right, 0.5f)
        assertEquals(tab.y - 4f, count.y, 0.5f)
        assertEquals(16f, count.height, 0.5f)
        val dot = window.boundsOf("dot")
        assertEquals(8f, dot.width, 0.5f)
        assertEquals(8f, dot.height, 0.5f)
    }

    @Test
    fun aScreenReaderHearsWhatIsNew() {
        val window = open(Inbox(3))
        val labels = window.window.semantics().nodes.map { it.label }
        assertTrue("3 unread" in labels, "a label of what it is on: $labels")
    }
}
