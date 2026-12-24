package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [Div.onCloseRequest]: a window that is asked to close asks its views first. */
class CloseRequestTest {
    private class Document : View() {
        val log = ArrayList<String>()
        var unsaved by state(false)
        var asking by state(false)
        var listens by state(true)

        override fun render(): Element = div {
            size(200.px, 100.px)
            if (listens) onCloseRequest {
                log.add("page")
                if (unsaved) { asking = true; it.keepOpen() }
            }
            text("Text")
            if (asking) div {
                id("question")
                onCloseRequest { log.add("question"); it.keepOpen() }
                div { id("discard"); size(40.px, 20.px); onClick { event -> unsaved = false; asking = false; event.window.close() } }
            }
        }
    }

    @Test
    fun aWindowWithoutListenersOrWithNothingToAskMayClose() {
        val view = Document()
        val host = FakeHost()
        val window = Window(host, view)
        window.draw(200f, 100f)
        assertTrue(window.closeRequested())
        assertEquals(listOf("page"), view.log, "it heard of it and let the window go")
        view.listens = false
        window.draw(200f, 100f)
        assertTrue(window.closeRequested())
        assertEquals(0, host.closes, "the host closes what it asked about itself")
    }

    @Test
    fun aHandlerKeepsTheWindowOpenAndClosesItLater() {
        val view = Document()
        val host = FakeHost()
        val window = Window(host, view)
        view.unsaved = true
        window.draw(200f, 100f)
        assertFalse(window.closeRequested())
        assertTrue(view.asking)
        window.draw(200f, 100f)
        view.log.clear()
        // Asked again while the question is up: the one painted last answers, the page is not asked.
        assertFalse(window.closeRequested())
        assertEquals(listOf("question"), view.log)
        window.click("discard")
        assertEquals(1, host.closes, "closed without asking again")
        window.draw(200f, 100f)
        assertTrue(window.closeRequested())
    }

    @Test
    fun aWindowThatIsGoneAsksNobody() {
        val view = Document()
        val host = FakeHost()
        val window = Window(host, view)
        view.unsaved = true
        window.draw(200f, 100f)
        window.dispose()
        assertTrue(window.closeRequested())
        assertEquals(emptyList(), view.log)
        window.close()
        assertEquals(0, host.closes)
    }
}
