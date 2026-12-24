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

/** The same grid, where words that start with `/` open. */
private class LinkedGridView(val terminal: Terminal) : View() {
    val opened = ArrayList<String>()
    var asked = 0
    var known by state(true)

    override fun render(): Element = div {
        size(200.px, 200.px)
        val shown = known
        terminalGrid(terminal) {
            w(85.px); h(170.px)
            links { line ->
                asked++
                if (!shown) emptyList()
                else Regex("/\\S+").findAll(line).map { TerminalLink(it.range.first, it.range.last + 1) { opened += it.value } }.toList()
            }
        }
    }
}

/** A grid whose box is as wide as [columns] cells. */
private class NarrowingGridView(val terminal: Terminal) : View() {
    var columns by state(10)

    override fun render(): Element = div {
        size(200.px, 200.px)
        terminalGrid(terminal) { w((columns * 8.4f + 1f).px); h(170.px) }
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
    fun theCursorBlinksWhileItRestsAndTheGridHasFocus() {
        val s = setup()
        s.terminal.write("ab")
        val cursor = TerminalPalette.Dark.cursor
        val millis = 1_000_000L
        fun lit(atMillis: Long) =
            s.window.draw(200f, 200f, 1f, atMillis * millis).ops.filterIsInstance<DrawOp.Quad>().any { it.fill == cursor }
        // Without the focus the hollow box stays.
        assertTrue(lit(0) && lit(600) && lit(1200))
        s.window.mouseDown(1f, 1f)
        s.window.mouseUp(1f, 1f)
        // Lit for half a second and a little, dark as long, lit again.
        assertTrue(lit(2000))
        assertTrue(lit(2500))
        assertFalse(lit(2600))
        assertFalse(lit(3000))
        assertTrue(lit(3100))
        // Output that moves the cursor, or changes its line, lights it at once and starts over.
        assertFalse(lit(3700))
        s.terminal.write("c")
        assertTrue(lit(3750))
        assertTrue(lit(4200))
        assertFalse(lit(4300))
        // A program that asks for a steady cursor gets one.
        s.terminal.write("$esc[2 q")
        assertTrue(lit(4400) && lit(4900) && lit(5500))
    }

    @Test
    fun aGridCanKeepItsCursorSteady() {
        val host = FakeHost()
        val terminal = Terminal(80, 24)
        val window = Window(host, object : View() {
            override fun render(): Element = div {
                size(200.px, 200.px)
                terminalGrid(terminal) { w(85.px); h(170.px); cursorBlink(false) }
            }
        })
        window.draw(200f, 200f, 1f, 0L)
        window.mouseDown(1f, 1f)
        window.mouseUp(1f, 1f)
        val cursor = TerminalPalette.Dark.cursor
        for (at in listOf(0L, 600L, 1200L, 1800L)) {
            val scene = window.draw(200f, 200f, 1f, at * 1_000_000L)
            assertTrue(scene.ops.filterIsInstance<DrawOp.Quad>().any { it.fill == cursor }, "at $at ms")
        }
    }

    private fun Scene.boxes(fill: Fill): List<Rect> = ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == fill }.map { it.bounds }

    // Whether the boxes cover every pixel from ([x0], [y0]) up to, not including, ([x1], [y1]).
    private fun List<Rect>.cover(x0: Int, y0: Int, x1: Int, y1: Int): Boolean {
        for (y in y0 until y1) for (x in x0 until x1) {
            if (none { x >= it.x && x + 1 <= it.right && y >= it.y && y + 1 <= it.bottom }) return false
        }
        return true
    }

    @Test
    fun lineDrawingCharactersAreBoxesNotGlyphs() {
        val s = setup()
        s.terminal.write("a─b$esc[31m│$esc[0m")
        val scene = s.draw()
        assertEquals(listOf("a b"), scene.textsShown(), "the text has a gap where the line is")
        // The second cell is from 8 to 17 px, the line in the middle of its 17 px.
        assertEquals(listOf(Rect(8f, 8f, 9f, 1f)), scene.boxes(TerminalPalette.Dark.foreground))
        // The fourth cell is from 25 to 34 px.
        assertEquals(listOf(Rect(29f, 0f, 1f, 17f)), scene.boxes(TerminalPalette.Dark.ansi[1]), "in the cell's colour")
    }

    @Test
    fun aFrameIsClosedAcrossCellsAndRows() {
        val s = setup()
        s.terminal.write("┌─┬┐\r\n├─┼┤\r\n└─┴┘")
        val lines = s.draw().boxes(TerminalPalette.Dark.foreground)
        // Cells start at 0, 8, 17 and 25 px and are 8 or 9 px wide; rows are 17 px.
        val left = 3
        val middle = 17 + 3
        val right = 25 + 4
        for (row in 0..2) {
            val y = row * 17 + 8
            assertTrue(lines.cover(left, y, right + 1, y + 1), "row $row from the left edge to the right one")
        }
        for (x in listOf(left, middle, right)) assertTrue(lines.cover(x, 8, x + 1, 2 * 17 + 9), "the line at $x from top to bottom")
        assertFalse(lines.cover(left, 7, left + 1, 8), "nothing above the corner")
        assertFalse(lines.cover(0, 8, left, 9), "nothing left of it")
        assertTrue(s.draw().textsShown().isEmpty())
    }

    @Test
    fun blocksFillTheirCellsWithoutAGapBetweenRows() {
        val s = setup()
        s.terminal.write("██\r\n█▄\r\n▒")
        val scene = s.draw()
        val blocks = scene.boxes(TerminalPalette.Dark.foreground)
        assertTrue(blocks.cover(0, 0, 17, 17) && blocks.cover(0, 17, 8, 34))
        assertTrue(blocks.cover(8, 26, 17, 34), "the lower half of the second row")
        assertFalse(blocks.cover(8, 25, 17, 26))
        // A shade is the cell filled with the colour let through by half.
        val half = Color((TerminalPalette.Dark.foreground.argb and 0x00FFFFFF) or (0x80 shl 24))
        assertEquals(listOf(Rect(0f, 34f, 8f, 17f)), scene.boxes(half))
    }

    @Test
    fun aLineUnderTheBlockCursorIsDrawnInTheBackgroundsColour() {
        val s = setup()
        s.terminal.write("│─\r")
        s.focus()
        val scene = s.draw()
        assertEquals(listOf(Rect(0f, 0f, 8f, 17f)), scene.boxes(TerminalPalette.Dark.cursor))
        // The grid's own background has that colour too.
        assertEquals(listOf(Rect(3f, 0f, 1f, 17f)), scene.boxes(TerminalPalette.Dark.background).filter { it.width < 85f })
        assertTrue(scene.textsShown().isEmpty(), "no glyph for it")
        val order = scene.ops.filterIsInstance<DrawOp.Quad>().map { it.fill }
        assertTrue(order.indexOf(TerminalPalette.Dark.cursor) < order.lastIndexOf(TerminalPalette.Dark.background))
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
    fun aNarrowerBoxWrapsTheLinesAnewAndDropsTheSelection() {
        val terminal = Terminal()
        val view = NarrowingGridView(terminal)
        val window = Window(FakeHost(), view)
        window.draw(200f, 200f, 1f, 0L)
        terminal.write("hello world")
        window.mouseDown(x(0), y(0))
        window.mouseMove(x(4), y(0))
        window.mouseUp(x(4), y(0))
        val selection = TerminalPalette.Dark.selection
        fun Scene.selected() = ops.filterIsInstance<DrawOp.Quad>().any { it.fill == selection }
        assertTrue(window.draw(200f, 200f, 1f, 0L).selected())
        view.columns = 5
        val narrow = window.draw(200f, 200f, 1f, 0L)
        assertEquals(5, terminal.columns)
        assertEquals("hello\n worl\nd", terminal.screenText.trimEnd())
        assertFalse(narrow.selected(), "its lines' numbers were of the lines before")
        assertTrue("hello" in narrow.textsShown() && "d" in narrow.textsShown(), "drawn anew: ${narrow.textsShown()}")
        view.columns = 10
        window.draw(200f, 200f, 1f, 0L)
        assertEquals("hello worl\nd", terminal.screenText.trimEnd())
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


    private class Linked(val window: Window, val host: FakeHost, val terminal: Terminal, val view: LinkedGridView, val sent: StringBuilder)

    private fun linked(): Linked {
        val host = FakeHost()
        val terminal = Terminal(10, 10, 100)
        val sent = StringBuilder()
        terminal.onSend = { sent.append(it.decodeToString()) }
        val view = LinkedGridView(terminal)
        val window = Window(host, view)
        window.draw(200f, 200f, 1f, 0L)
        return Linked(window, host, terminal, view, sent)
    }

    // The underlines, as column, row and width in cells.
    private fun Linked.underlines(): List<Triple<Int, Int, Int>> =
        window.draw(200f, 200f, 1f, 0L).ops.filterIsInstance<DrawOp.Quad>()
            .filter { it.fill == TerminalPalette.Dark.foreground && it.bounds.height <= 2f }
            .map { Triple((it.bounds.x / cellWidth + 0.5f).toInt(), (it.bounds.y / cellHeight).toInt(), (it.bounds.width / cellWidth + 0.5f).toInt()) }

    private fun Linked.click(column: Int, row: Int, modifiers: Modifiers = Modifiers.None) {
        window.mouseMove(x(column), y(row), modifiers)
        window.mouseDown(x(column), y(row), modifiers = modifiers)
        window.mouseUp(x(column), y(row), modifiers = modifiers)
    }

    @Test
    fun aLinkIsUnderlinedUnderThePointerAndAClickOpensIt() {
        val s = linked()
        s.terminal.write("at /a.kt x")
        assertEquals(emptyList(), s.underlines())
        s.window.mouseMove(x(4), y(0))
        assertEquals(listOf(Triple(3, 0, 5)), s.underlines())
        assertEquals(Cursor.Pointer, s.host.lastCursor)
        s.click(4, 0)
        assertEquals(listOf("/a.kt"), s.view.opened)
        // Beside it nothing opens, and the pointer is the grid's own again.
        s.window.mouseMove(x(9), y(0))
        assertEquals(emptyList(), s.underlines())
        assertEquals(Cursor.Default, s.host.lastCursor)
        s.click(9, 0)
        assertEquals(1, s.view.opened.size)
        s.window.mouseMove(x(4), y(0))
        s.window.mouseExit()
        assertEquals(emptyList(), s.underlines())
    }

    @Test
    fun aLinkGoesOnWhereTheLineIsWrapped() {
        val s = linked()
        s.terminal.write("see /abcdefghijklmnopq z")
        s.window.mouseMove(x(1), y(1))
        assertEquals(listOf(Triple(4, 0, 6), Triple(0, 1, 10), Triple(0, 2, 2)), s.underlines())
        s.click(1, 2)
        assertEquals(listOf("/abcdefghijklmnopq"), s.view.opened)
    }

    @Test
    fun wideCharactersBeforeALinkCountTwoCells() {
        val s = linked()
        s.terminal.write("漢字 /漢.c")
        s.window.mouseMove(x(7), y(0))
        assertEquals(listOf(Triple(5, 0, 5)), s.underlines())
        s.click(9, 0)
        assertEquals(listOf("/漢.c"), s.view.opened)
    }

    @Test
    fun draggingOverALinkSelectsItsText() {
        val s = linked()
        s.terminal.write("at /a.kt x")
        s.window.mouseMove(x(3), y(0))
        s.window.mouseDown(x(3), y(0))
        // A hand that shakes: still a click, but not once it went on.
        s.window.mouseMove(x(3) + 1f, y(0))
        s.window.mouseMove(x(7), y(0))
        s.window.mouseUp(x(7), y(0))
        assertEquals(emptyList(), s.view.opened)
        s.window.mouseDown(x(3), y(0))
        s.window.mouseMove(x(3) + 1f, y(0))
        s.window.mouseUp(x(3) + 1f, y(0))
        assertEquals(listOf("/a.kt"), s.view.opened)
    }

    @Test
    fun aProgramWithTheMouseGetsTheClickUnlessShiftIsHeld() {
        val s = linked()
        s.terminal.write("at /a.kt x$esc[?1000h$esc[?1006h")
        s.window.mouseMove(x(4), y(0))
        assertEquals(emptyList(), s.underlines())
        s.click(4, 0)
        assertEquals(emptyList(), s.view.opened)
        assertTrue(s.sent.isNotEmpty())
        s.click(4, 0, Modifiers(shift = true))
        assertEquals(listOf("/a.kt"), s.view.opened)
    }

    @Test
    fun theLinkUnderAPointerThatRestsFollowsTheOutput() {
        val s = linked()
        s.terminal.write("/one\r\n")
        s.window.mouseMove(x(1), y(0))
        assertEquals(1, s.underlines().size)
        val asked = s.view.asked
        s.underlines()
        assertEquals(asked, s.view.asked, "a frame that changed nothing does not look again")
        // Twelve lines more: another one is under the pointer now.
        s.terminal.write("plain\r\n".repeat(12))
        assertEquals(emptyList(), s.underlines())
        s.click(1, 0)
        assertEquals(emptyList(), s.view.opened)
    }

    @Test
    fun aViewThatRendersAgainIsAskedAgain() {
        val s = linked()
        s.view.known = false
        s.terminal.write("/one")
        s.window.mouseMove(x(1), y(0))
        assertEquals(emptyList(), s.underlines())
        s.view.known = true
        assertEquals(1, s.underlines().size)
        s.click(1, 0)
        assertEquals(listOf("/one"), s.view.opened)
    }
}
