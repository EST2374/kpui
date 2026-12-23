package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [Div.onFileDrop]: files dragged out of another program and let go over an element. */
class FileDropTest {
    private class Desk : View() {
        val log = ArrayList<String>()
        var paneTakes by state(true)
        var passesOn by state(false)
        var disabled by state(false)
        var dialog by state(false)

        override fun render(): Element = div {
            id("desk"); size(200.px, 100.px)
            onFileDrop { log.add("desk ${it.paths} at ${it.position.x},${it.position.y}") }
            div {
                id("pane"); size(80.px, 40.px)
                enabled(!disabled)
                if (paneTakes) onFileDrop {
                    log.add("pane ${it.paths} at ${it.localPosition.x},${it.localPosition.y}")
                    if (passesOn) it.propagate()
                }
            }
            div { id("beside"); absolute(); left(120.px); top(60.px); size(40.px, 20.px); onClick { log.add("click") } }
            if (dialog) popover(open = true, onClose = { dialog = false }, modal = true) {
                div { id("sheet"); size(60.px, 30.px) }
            }
        }
    }

    private fun desk(): Pair<Window, Desk> {
        val view = Desk()
        val window = Window(FakeHost(), view)
        window.draw(200f, 100f)
        return window to view
    }

    @Test
    fun theInnermostElementThatAsksTakesTheFiles() {
        val (window, view) = desk()
        assertTrue(window.acceptsFiles(10f, 10f))
        assertTrue(window.dropFiles(10f, 30f, listOf("/home/me/Notes", "/home/me/a.txt")))
        assertEquals(listOf("pane [/home/me/Notes, /home/me/a.txt] at 10.0,30.0"), view.log)
        view.log.clear()
        assertTrue(window.dropFiles("beside", "/home/me/b.txt"), "an element that does not ask for files leaves them to the one around it")
        assertEquals(listOf("desk [/home/me/b.txt] at 140.0,70.0"), view.log)
    }

    @Test
    fun aHandlerThatPropagatesLetsTheOnesAroundItHearToo() {
        val (window, view) = desk()
        view.passesOn = true
        window.draw(200f, 100f)
        window.dropFiles("pane", "/a")
        assertEquals(listOf("pane [/a] at 40.0,20.0", "desk [/a] at 40.0,20.0"), view.log)
    }

    @Test
    fun nothingTakesFilesWhereNoElementAsksOrTheElementIsDisabled() {
        val (window, view) = desk()
        assertFalse(window.dropFiles(10f, 10f, emptyList()), "nothing was dropped")
        view.disabled = true
        window.draw(200f, 100f)
        assertFalse(window.acceptsFiles(10f, 10f))
        window.dropFiles(10f, 10f, listOf("/a"))
        assertEquals(emptyList(), view.log, "a disabled element takes nothing and hands nothing on, as with a click")
        assertFalse(window.acceptsFiles(500f, 500f), "outside of everything")
        assertFalse(window.dropFiles(500f, 500f, listOf("/a")))
    }

    @Test
    fun aModalPopoverKeepsDropsFromWhatIsBehindIt() {
        val (window, view) = desk()
        view.dialog = true
        window.draw(200f, 100f)
        window.draw(200f, 100f)
        assertFalse(window.acceptsFiles(150f, 90f), "the desk is behind the dialog")
        assertFalse(window.dropFiles(150f, 90f, listOf("/a")))
        assertEquals(emptyList(), view.log)
    }

    @Test
    fun thePointerIsWhereTheFilesWereLetGo() {
        val view = object : View() {
            var over by state(false)
            override fun render(): Element = div {
                id("target"); size(50.px)
                onHover { over = it }
                onFileDrop { }
            }
        }
        val window = Window(FakeHost(), view)
        window.draw(100f, 100f)
        // The other program had the pointer while it dragged: no move reached the window.
        window.dropFiles("target", "/a")
        assertTrue(view.over)
    }
}
