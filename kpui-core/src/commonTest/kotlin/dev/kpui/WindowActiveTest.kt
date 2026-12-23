package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A window that is not the one the user works in ([Window.isWindowActive]): its focused field
 * shows no caret and asks for no frames to blink in, a terminal's cursor is the hollow box, and
 * a view that reads [windowActive] renders again.
 */
class WindowActiveTest {
    private val caret = Color(0xFF112233.toInt())
    private val millis = 1_000_000L

    private class Form(private val caret: Color, private val area: Boolean) : View() {
        var text by state("hello")
        var renders = 0
        var sawActive = true

        override fun render(): Element = div {
            renders++
            sawActive = windowActive()
            size(200.px, 200.px)
            if (area) textArea(text, { text = it }) { id("field"); w(100.px); h(60.px); caretColor(caret) }
            else textInput(text, { text = it }) { id("field"); w(100.px); caretColor(caret) }
        }
    }

    /** A view that does not ask whether its window is active. */
    private class Plain : View() {
        var renders = 0

        override fun render(): Element = div {
            renders++
            size(50.px, 50.px)
        }
    }

    private fun Window.caretShows(atMillis: Long, color: Color): Boolean {
        testNanos = atMillis * millis
        return draw(200f, 200f, 1f, testNanos).ops.filterIsInstance<DrawOp.Quad>().any { it.fill == color }
    }

    private fun theCaretRestsInAWindowBehind(area: Boolean) {
        val host = FakeHost()
        val view = Form(caret, area)
        val window = Window(host, view)
        // The caret starts to blink at the time of the click, by the window's clock.
        window.testNanos = 0L
        window.draw(200f, 200f, 1f, 0L)
        window.mouseDown(5f, 5f)
        window.mouseUp(5f, 5f)
        assertTrue(window.caretShows(100, caret), "focused, in front: the caret")
        assertTrue(host.laterFrames.isNotEmpty(), "and a frame to blink in")

        // Another window comes to the front, in the caret's dark half second.
        assertFalse(window.caretShows(600, caret))
        host.laterFrames.clear()
        host.frames = 0
        window.setWindowActive(false)
        assertTrue(host.frames > 0, "the field is painted again without its caret")
        for (at in longArrayOf(700, 1100, 1500, 9000)) assertFalse(window.caretShows(at, caret), "behind, at $at ms")
        assertEquals(emptyList(), host.laterFrames, "nothing wakes a window behind to blink")
        assertEquals("hello", view.text)
        assertTrue(window.focused != null, "the field keeps the focus")

        // Back in front the caret is lit at once, whatever half second it would be in, and blinks.
        window.setWindowActive(true)
        assertTrue(window.caretShows(9100, caret))
        assertTrue(window.caretShows(9600, caret))
        assertFalse(window.caretShows(9700, caret))
        assertTrue(host.laterFrames.isNotEmpty())
        // What is typed goes where the click put the caret before the window went behind.
        window.textInput("!")
        window.caretShows(9800, caret)
        assertEquals("h!ello", view.text)
    }

    @Test
    fun aFieldsCaretRestsInAWindowBehind() = theCaretRestsInAWindowBehind(area = false)

    @Test
    fun aTextAreasCaretRestsInAWindowBehind() = theCaretRestsInAWindowBehind(area = true)

    @Test
    fun aViewThatAsksRendersWhenItsWindowComesToTheFrontOrGoesBehind() {
        val host = FakeHost()
        val view = Form(caret, area = false)
        val window = Window(host, view)
        window.draw(200f, 200f, 1f, 0L)
        assertTrue(window.isWindowActive, "active until the host says otherwise")
        assertTrue(view.sawActive)
        val before = view.renders

        window.setWindowActive(false)
        window.draw(200f, 200f, 1f, 0L)
        assertFalse(window.isWindowActive)
        assertFalse(window.info.isActive)
        assertFalse(view.sawActive)
        assertEquals(before + 1, view.renders)

        // The same again changes nothing.
        window.setWindowActive(false)
        window.draw(200f, 200f, 1f, 0L)
        assertEquals(before + 1, view.renders)

        window.setWindowActive(true)
        window.draw(200f, 200f, 1f, 0L)
        assertTrue(view.sawActive)
        assertEquals(before + 2, view.renders)
    }

    @Test
    fun aViewThatDoesNotAskIsLeftAlone() {
        val host = FakeHost()
        val view = Plain()
        val window = Window(host, view)
        window.draw(200f, 200f, 1f, 0L)
        host.frames = 0
        window.setWindowActive(false)
        assertEquals(0, host.frames, "nothing focused, nobody asked: no frame")
        window.draw(200f, 200f, 1f, 0L)
        assertEquals(1, view.renders)
    }

    @Test
    fun aTerminalsCursorIsTheHollowBoxInAWindowBehind() {
        val host = FakeHost()
        val terminal = Terminal(80, 24, 100)
        val view = object : View() {
            override fun render(): Element = div {
                size(200.px, 200.px)
                terminalGrid(terminal) { w(85.px); h(170.px) }
            }
        }
        val window = Window(host, view)
        window.draw(200f, 200f, 1f, 0L)
        terminal.write("ab")
        val cursor = TerminalPalette.Dark.cursor
        fun cursorQuads(atMillis: Long) =
            window.draw(200f, 200f, 1f, atMillis * millis).ops.filterIsInstance<DrawOp.Quad>().count { it.fill == cursor }
        window.mouseDown(1f, 1f)
        window.mouseUp(1f, 1f)
        assertEquals(1, cursorQuads(1000), "focused, in front: a block")
        assertTrue(host.laterFrames.isNotEmpty())

        window.setWindowActive(false)
        host.laterFrames.clear()
        for (at in longArrayOf(1100, 1700, 2300)) assertEquals(4, cursorQuads(at), "behind, at $at ms: the hollow box, steady")
        assertEquals(emptyList(), host.laterFrames)

        window.setWindowActive(true)
        assertEquals(1, cursorQuads(2400))
        assertTrue(host.laterFrames.isNotEmpty())
    }
}
