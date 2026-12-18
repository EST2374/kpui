package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A view with one grid at the top left, 10 by 10 cells of the fake text system (8.4 by 17 px). */
private class GridView(val terminal: Terminal) : View() {
    override fun render(): Element = div {
        size(200.px, 200.px)
        terminalGrid(terminal) { w(85.px); h(170.px) }
    }
}

class TerminalGridTest {
    private val esc = "\u001b"
    private val cellWidth = 8.4f
    private val cellHeight = 17f

    private class Setup(val window: Window, val host: FakeHost, val terminal: Terminal, val sent: StringBuilder)

    private fun setup(scrollback: Int = 100): Setup {
        val host = FakeHost()
        val terminal = Terminal(80, 24, scrollback)
        val sent = StringBuilder()
        terminal.onSend = { sent.append(it.decodeToString()) }
        val window = Window(host, GridView(terminal))
        window.draw(200f, 200f, 1f, 0L)
        return Setup(window, host, terminal, sent)
    }

    private fun Setup.draw(): Scene = window.draw(200f, 200f, 1f, 0L)

    private fun Scene.texts(): List<DrawOp.Text> = ops.filterIsInstance<DrawOp.Text>()

    private fun Scene.textsShown(): List<String> = texts().map { it.layout.text }

    private fun Setup.focus() {
        window.mouseDown(1f, 1f)
        window.mouseUp(1f, 1f)
        draw()
    }

    // The middle of a cell, in the window.
    private fun x(column: Int) = column * cellWidth + cellWidth / 2f
    private fun y(row: Int) = row * cellHeight + cellHeight / 2f

    @Test
    fun theTerminalTakesTheSizeOfTheBox() {
        val host = FakeHost()
        val terminal = Terminal()
        var told = ""
        terminal.onResize = { c, r -> told = "$c×$r" }
        Window(host, GridView(terminal)).draw(200f, 200f, 1f, 0L)
        assertEquals(10, terminal.columns)
        assertEquals(10, terminal.rows)
        assertEquals("10×10", told)
    }

    @Test
    fun textIsDrawnInItsCells() {
        val s = setup()
        s.terminal.write("ab$esc[31mcd$esc[0m  ef")
        val texts = s.draw().texts()
        assertEquals(listOf("ab", "cd", "ef"), texts.map { it.layout.text })
        assertEquals(0f, texts[0].x)
        assertEquals(17f, texts[1].x, "the third column starts at 2 × 8.4 px, on a whole pixel")
        assertEquals(50f, texts[2].x)
    }

    @Test
    fun backgroundsAreBoxesOverTheirCells() {
        val s = setup()
        s.terminal.write("x$esc[44m  $esc[0my")
        val blue = TerminalPalette.Dark.ansi[4]
        val box = s.draw().ops.filterIsInstance<DrawOp.Quad>().single { it.fill == blue }.bounds
        assertEquals(8f, box.x)
        assertEquals(25f, box.right)
        assertEquals(0f, box.y)
        assertEquals(17f, box.height)
    }

    @Test
    fun aWriteDrawsTheGridAgain() {
        val s = setup()
        val frames = s.host.frames
        s.terminal.write("hi")
        assertTrue(s.host.frames > frames)
        assertTrue("hi" in s.draw().textsShown())
        s.terminal.write("\r\nthere")
        assertEquals(listOf("hi", "there"), s.draw().textsShown())
    }

    @Test
    fun keysAndTypingGoToTheProgram() {
        val s = setup()
        s.focus()
        s.window.textInput("x")
        s.window.keyDown(Keys.Enter)
        s.window.keyDown(Keys.Up)
        s.window.keyDown("c", Modifiers(control = true))
        assertEquals("x\r$esc[A\u0003", s.sent.toString())
    }

    @Test
    fun altWithALetterIsSentOnce() {
        val s = setup()
        s.focus()
        s.window.keyDown("b", Modifiers(alt = true))
        // A desktop host types the letter too.
        s.window.textInput("b")
        s.window.textInput("c")
        assertEquals("${esc}bc", s.sent.toString())
    }

    @Test
    fun theFocusedCursorIsABlock() {
        val s = setup()
        s.terminal.write("ab")
        val cursor = TerminalPalette.Dark.cursor
        val hollow = s.draw().ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == cursor }
        assertEquals(4, hollow.size, "without the focus, a hollow box")
        s.focus()
        val block = s.draw().ops.filterIsInstance<DrawOp.Quad>().single { it.fill == cursor }.bounds
        assertEquals(17f, block.x)
        assertEquals(8f, block.width)
        s.terminal.write("$esc[?25l")
        assertTrue(s.draw().ops.filterIsInstance<DrawOp.Quad>().none { it.fill == cursor }, "the program hid it")
    }

    @Test
    fun theWheelScrollsThroughTheScrollback() {
        val s = setup()
        for (i in 1..25) s.terminal.write("$i\r\n")
        assertTrue("25" in s.draw().textsShown())
        s.window.scroll(x(1), y(1), 0f, -3 * cellHeight)
        val back = s.draw().textsShown()
        assertTrue("14" in back && "23" in back, "three lines back: $back")
        assertFalse("24" in back)
        // Output while scrolled back leaves the lines where they are.
        s.terminal.write("26\r\n")
        assertEquals(back, s.draw().textsShown())
        s.focus()
        s.window.textInput("q")
        assertTrue("26" in s.draw().textsShown(), "typing goes back to the end")
    }

    @Test
    fun aDragSelectsAndControlShiftCCopies() {
        val s = setup()
        s.terminal.write("hello world")
        s.focus()
        s.window.mouseDown(x(0), y(0))
        s.window.mouseMove(x(4), y(0))
        s.window.mouseUp(x(4), y(0))
        val selection = TerminalPalette.Dark.selection
        val box = s.draw().ops.filterIsInstance<DrawOp.Quad>().single { it.fill == selection }.bounds
        assertEquals(0f, box.x)
        assertEquals(42f, box.right)
        s.window.keyDown("c", Modifiers(control = true, shift = true))
        assertEquals("hello", s.host.clipboardText)
        assertEquals("", s.sent.toString(), "copying sends nothing")
    }

    @Test
    fun aSelectionAcrossLinesJoinsWrappedOnes() {
        val s = setup()
        s.terminal.write("0123456789abc\r\nnext")
        s.focus()
        s.window.mouseDown(x(5), y(0))
        s.window.mouseMove(x(3), y(2))
        s.window.mouseUp(x(3), y(2))
        s.window.keyDown("c", Modifiers(control = true, shift = true))
        assertEquals("56789abc\nnext", s.host.clipboardText)
    }

    @Test
    fun aDoubleClickSelectsAWordAndATripleClickALine() {
        val s = setup()
        s.terminal.write("ls ~/a/b x")
        s.window.mouseDown(x(5), y(0), clickCount = 2)
        s.window.mouseUp(x(5), y(0), clickCount = 2)
        s.window.keyDown("c", Modifiers(control = true, shift = true))
        assertEquals("~/a/b", s.host.clipboardText)
        s.window.mouseDown(x(5), y(0), clickCount = 3)
        s.window.mouseUp(x(5), y(0), clickCount = 3)
        s.window.keyDown("c", Modifiers(control = true, shift = true))
        assertEquals("ls ~/a/b x", s.host.clipboardText)
    }

    @Test
    fun controlShiftVPastes() {
        val s = setup()
        s.focus()
        s.host.clipboardText = "one\ntwo"
        s.window.keyDown("v", Modifiers(control = true, shift = true))
        assertEquals("one\rtwo", s.sent.toString())
    }

    @Test
    fun aProgramThatAskedGetsTheMouse() {
        val s = setup()
        s.terminal.write("$esc[?1002h$esc[?1006h")
        s.window.mouseDown(x(2), y(1))
        s.window.mouseMove(x(3), y(1))
        s.window.mouseUp(x(3), y(1))
        assertEquals("$esc[<0;3;2M$esc[<32;4;2M$esc[<0;4;2m", s.sent.toString())
        val selection = TerminalPalette.Dark.selection
        assertTrue(s.draw().ops.filterIsInstance<DrawOp.Quad>().none { it.fill == selection })
        s.sent.clear()
        s.window.scroll(x(0), y(0), 0f, cellHeight)
        assertEquals("$esc[<65;1;1M", s.sent.toString())
    }

    @Test
    fun theWheelOnTheAlternateScreenSendsArrows() {
        val s = setup()
        s.terminal.write("$esc[?1049h")
        s.window.scroll(x(0), y(0), 0f, -2 * cellHeight)
        assertEquals("$esc[A$esc[A", s.sent.toString())
    }

}
