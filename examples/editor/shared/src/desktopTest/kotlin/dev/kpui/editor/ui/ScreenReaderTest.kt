package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a screen reader is told about the IDE (stage E4): the project tree, the tabs and the code. */
class ScreenReaderTest {
    private val clock = VirtualClock()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(ide: IdeView): HeadlessWindow {
        val window = HeadlessWindow(1000, 640, clock = clock) { ide }
        host = window
        settle(window)
        return window
    }

    // Lets the coroutines run: listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow) {
        repeat(8) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.code(): SemanticsNode = window.semantics().nodes.single { it.role == Role.TextField }

    @Test
    fun theTreeTheTabsAndTheCodeAreWhatTheyAre() {
        val ide = IdeView(MemoryFs(
            "/work/kpui/src/main/App.kt" to "fun main() {\n    println(\"Hello\")\n}\n",
            "/work/kpui/README.md" to "# kpui\n",
        ), "/work/kpui")
        val window = open(ide)
        ide.toggle("/work/kpui/src")
        ide.open("/work/kpui/src/main/App.kt")
        ide.open("/work/kpui/README.md")
        ide.activate(0)
        settle(window)
        val dump = window.window.semantics().dump()
        assertTrue(
            """
            Tree
              TreeItem "src" expanded level=1
              TreeItem "main" collapsed level=2
              TreeItem "README.md" level=1
            """.trimIndent() in dump,
            dump,
        )
        assertTrue("TabList\n  Tab \"App.kt\" selected\n  Button \"Close App.kt\"\n  Tab \"README.md\"\n  Button \"Close README.md\"\n" in dump, dump)
        // The code is a text field named after its file, not a button of line numbers.
        val code = window.code()
        assertEquals("App.kt", code.label)
        assertEquals("fun main() {\n    println(\"Hello\")\n}\n", code.value)
        assertEquals(4, code.text!!.lineCount)
        assertTrue(code.editable)
    }

    @Test
    fun aScreenReaderFollowsTheCaretMovesItAndEditsTheLines() {
        val ide = IdeView(MemoryFs("/p/A.kt" to "val a = 1\nval bb = 2\n"), "/p")
        val window = open(ide)
        ide.open("/p/A.kt")
        settle(window)
        window.window.click("code")
        val editor = ide.activeEditor!!
        editor.code.document.setCaret(14)
        editor.code.refresh()
        settle(window)
        var code = window.code()
        assertTrue(code.focused)
        assertEquals(14, code.text!!.selectionFocus, "the caret, as an offset into the lines given")
        assertEquals(1, code.text!!.lineOf(14))
        // Each character has its place: "b" of the second line is one character right of "v".
        val text = code.text!!
        val width = text.caretX(11) - text.caretX(10)
        assertTrue(width > 0f)
        assertEquals(text.lineBounds(0).y + editor.code.lineHeight, text.lineBounds(1).y)

        assertTrue(window.window.setTextSelectionFromAccessibility(code.id, 10, 13))
        settle(window)
        assertEquals(10, editor.code.document.primary.anchor)
        assertEquals(13, editor.code.document.primary.head)

        assertTrue(window.window.setTextFromAccessibility(code.id, "val a = 1\nval c = 3\n"))
        settle(window)
        assertEquals("val a = 1\nval c = 3\n", editor.code.document.rope.toString())
        editor.code.document.undo()
        assertEquals("val a = 1\nval bb = 2\n", editor.code.document.rope.toString(), "one step for undo")
    }

    @Test
    fun aLongFileGivesTheLinesInViewWithTheCaretsLine() {
        val text = (1..2000).joinToString("\n") { "line $it" }
        val ide = IdeView(MemoryFs("/p/Long.kt" to text), "/p")
        val window = open(ide)
        ide.open("/p/Long.kt")
        settle(window)
        val editor = ide.activeEditor!!
        val offset = text.indexOf("line 1500")
        editor.code.document.setCaret(offset)
        editor.code.refresh(reveal = true)
        settle(window)
        val code = window.code()
        val lines = code.value!!.split('\n')
        assertTrue(lines.size in 20..60, "about a screen of lines, not 2000: ${lines.size}")
        assertTrue("line 1500" in lines)
        val caret = code.text!!.selectionFocus
        assertEquals("line 1500", lines[code.text!!.lineOf(caret)])
        // Selecting where the screen reader was given the line selects it in the document.
        val start = code.value!!.indexOf("line 1500")
        assertTrue(window.window.setTextSelectionFromAccessibility(code.id, start, start + 4))
        settle(window)
        assertEquals("line", editor.code.document.textOf(editor.code.document.primary))
        assertEquals(offset, editor.code.document.primary.start)
    }
}
