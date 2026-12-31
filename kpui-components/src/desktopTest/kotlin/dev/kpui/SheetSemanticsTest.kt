package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Where a screen reader finds what is in a sheet that slid in. */
class SheetSemanticsTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private class Page : View() {
        var open by state(false)
        override fun render() = surface {
            sheet(open, onClose = { open = false }) {
                div { id("first"); h(60.px); onClick { }; label("First") }
                div { id("second"); h(60.px); onClick { }; label("Second") }
            }
        }
    }

    @Test
    fun itsItemsAreReadWhereTheyCameToRest() {
        val page = Page()
        val window = HeadlessWindow(300, 500, clock = VirtualClock()) { page }
        host = window
        window.renderFrame()
        // A screen reader that is on asks in every frame of the way in.
        window.window.onSemanticsChanged = { }
        page.open = true
        repeat(60) {
            window.advance(16)
            window.renderFrame()
        }
        window.settle()
        assertInPlace(window)
        // Pulled down a little and let go, it springs back, and so does what is read.
        window.drag("first", 0f, 25f, millis = 600, holdMillis = 200)
        repeat(60) {
            window.advance(16)
            window.renderFrame()
        }
        window.settle()
        assertInPlace(window)
    }

    private fun assertInPlace(window: HeadlessWindow) {
        for ((id, label) in listOf("first" to "First", "second" to "Second")) {
            val node = window.semantics().nodes.single { it.label == label }
            assertEquals(window.boundsOf(id), node.bounds, label)
            assertEquals(node.bounds, node.visibleBounds, label)
        }
    }
}
