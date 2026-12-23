package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.TestDisk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The terminal under the editors, with shells that only note what they get; real ones run in the desktop program's tests. */
class TerminalToolTest {
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private class FakeShell(val folder: String, val columns: Int, val rows: Int) : Shell {
        val prints = Channel<String>(Channel.UNLIMITED)
        val ends = CompletableDeferred<Int>()
        var got = ""
        var size = columns to rows
        var hungUp = false

        override suspend fun run(output: suspend (ByteArray) -> Unit): Int {
            for (text in prints) output(text.encodeToByteArray())
            return ends.await()
        }

        override fun send(bytes: ByteArray) {
            got += bytes.decodeToString()
        }

        override fun resize(columns: Int, rows: Int) {
            size = columns to rows
        }

        override fun hangUp() {
            hungUp = true
            end(129)
        }

        fun end(code: Int) {
            ends.complete(code)
            prints.close()
        }
    }

    private class FakeShells : Shells {
        val started = ArrayList<FakeShell>()
        var fails = false
        override val name = "fish"

        override suspend fun start(folder: String, columns: Int, rows: Int): Shell {
            check(!fails) { "Could not open a terminal" }
            return FakeShell(folder, columns, rows).also { started += it }
        }
    }

    private val shells = FakeShells()

    private fun open(): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(TestDisk("/work/kpui/App.kt" to "fun main() {}\n", "/work/kpui/src/Util.kt" to "val x = 1\n"), "/work/kpui")
        ide.mainMenu = true
        ide.shells = shells
        val window = HeadlessWindow(1000, 700, clock = clock) { ide }
        host = window
        pass(window)
        ide.open("/work/kpui/App.kt")
        pass(window)
        ide.activeEditor!!.code.focus.focus()
        pass(window)
        return ide to window
    }

    private fun pass(window: HeadlessWindow, millis: Long = 100) {
        clock.advance(millis)
        repeat(6) {
            window.renderFrame()
            clock.advance(1)
            Thread.sleep(2)
        }
        window.renderFrame()
    }

    private fun HeadlessWindow.key(key: String, vararg modifiers: String) {
        window.keyDown(key, Modifiers(control = "ctrl" in modifiers, shift = "shift" in modifiers, alt = "alt" in modifiers))
        pass(this)
    }

    @Test
    fun altF12ShowsATerminalAndHidesItAgain() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        window.key("f12", "alt")
        val shell = shells.started.single()
        assertEquals("/work/kpui", shell.folder)
        val tool = ide.terminals!!
        assertTrue(tool.isFocused)
        // It started at the size of its box, not at 80 by 24.
        assertTrue(shell.columns in 60..120 && shell.rows in 5..20 && shell.columns != 80, "${shell.columns}×${shell.rows}")
        assertEquals(tool.tabs.single().terminal.let { it.columns to it.rows }, shell.size)
        shell.prints.trySend("~/kpui> ")
        pass(window)
        assertTrue(window.shows("~/kpui>"))
        window.window.textInput("ls")
        window.key(Keys.Enter)
        assertEquals("ls\r", shell.got)

        // From the terminal the key goes back to the code; the shell goes on.
        window.key("f12", "alt")
        assertNull(ide.bottomTool)
        assertTrue(code.focus.isFocused)
        shell.prints.trySend("done\r\n")
        pass(window)
        assertEquals("~/kpui> done", tool.tabs.single().terminal.lineText(0))
        // And from the code it comes back to the same one.
        window.key("f12", "alt")
        assertTrue(tool.isFocused && window.shows("~/kpui> done"))
        assertEquals(1, shells.started.size)
        ide.bottomHeight = 400f
        pass(window)
        assertTrue(shell.size.second > shell.rows, "a larger box is a larger terminal")
    }

    @Test
    fun theShellGetsTheKeysThatTheEditorHasElsewhere() {
        val (ide, window) = open()
        window.key("f12", "alt")
        val shell = shells.started.single()
        for (key in listOf("c", "d", "r", "w", "e", "y")) window.key(key, "ctrl")
        assertEquals("\u0003\u0004\u0012\u0017\u0005\u0019", shell.got)
        assertFalse(ide.recentOpen)
        assertEquals("fun main() {}\n", ide.activeEditor!!.code.document.rope.toString())
        // These stay the IDE's.
        window.key("1", "alt")
        assertFalse(ide.projectToolOpen)
        window.key("a", "ctrl", "shift")
        assertTrue(ide.paletteOpen)
        window.key(Keys.Escape)
        assertTrue(ide.terminals!!.isFocused)
        assertEquals(6, shell.got.length)
    }

    @Test
    fun everyTabHasAShell() {
        val (ide, window) = open()
        window.key("f12", "alt")
        window.key("t", "ctrl", "shift")
        ide.openTerminal("/work/kpui/src")
        pass(window)
        val tool = ide.terminals!!
        assertEquals(listOf("fish", "fish (2)", "src"), tool.tabs.map { it.name })
        assertEquals(listOf("/work/kpui", "/work/kpui", "/work/kpui/src"), shells.started.map { it.folder })
        window.window.textInput("3")
        window.key(Keys.Tab, "ctrl")
        window.window.textInput("1")
        window.key(Keys.Tab, "ctrl", "shift")
        window.key(Keys.Tab, "ctrl", "shift")
        window.window.textInput("2")
        assertEquals(listOf("1", "2", "3"), shells.started.map { it.got })
        // One that is closed is hung up on; one whose shell ends goes by itself.
        window.key("f4", "ctrl")
        assertTrue(shells.started[1].hungUp)
        assertEquals(listOf("fish", "src"), tool.tabs.map { it.name })
        assertTrue(tool.isFocused)
        clock.advance(2000)
        Thread.sleep(1100)
        shells.started[2].end(1)
        pass(window)
        assertEquals(listOf("fish"), tool.tabs.map { it.name })
        shells.started[0].end(0)
        pass(window)
        assertTrue(tool.tabs.isEmpty())
        assertNull(ide.bottomTool)
        assertTrue(ide.activeEditor!!.code.focus.isFocused)
        assertEquals("App.kt", ide.activeEditor!!.fileName, "Ctrl+F4 closed no file")
        // The next time there is a new one.
        window.key("f12", "alt")
        assertEquals(4, shells.started.size)
    }

    @Test
    fun aShellThatDoesNotStartSaysWhy() {
        val (ide, window) = open()
        shells.fails = true
        window.key("f12", "alt")
        assertTrue(window.shows("Could not open a terminal"))
        shells.fails = false
        window.click("New terminal tab")
        pass(window)
        val shell = shells.started.single()
        shell.prints.trySend("env: '/no/fish': No such file or directory\r\n")
        shell.end(127)
        pass(window)
        assertTrue(window.shows("Ended with code 127"))
        assertEquals(2, ide.terminals!!.tabs.size)
        window.click("Close fish")
        window.click("Close fish (2)")
        pass(window)
        assertNull(ide.bottomTool)
    }

    @Test
    fun theProjectsShellsEndWithIt() {
        val (ide, window) = open()
        window.key("f12", "alt")
        window.key("t", "ctrl", "shift")
        window.key("f12", "alt")
        ide.release()
        assertTrue(shells.started.size == 2 && shells.started.all { it.hungUp })
    }

    @Test
    fun aFoldersMenuOpensATerminalThere() {
        val (_, window) = open()
        window.clickText("src")
        pass(window)
        val row = window.find { it.text == "src" }.first().center
        window.window.mouseDown(row.x, row.y, MouseButton.Right)
        window.window.mouseUp(row.x, row.y, MouseButton.Right)
        pass(window, 300)
        window.clickText("Open in terminal")
        pass(window, 300)
        assertEquals("/work/kpui/src", shells.started.single().folder)
    }

    @Test
    fun withoutShellsThereIsNoTerminal() {
        val ide = IdeView(TestDisk("/work/kpui/App.kt" to ""), "/work/kpui")
        val window = HeadlessWindow(1000, 700, clock = clock) { ide }
        host = window
        pass(window)
        assertFalse(window.shows(">_"))
        window.key("f12", "alt")
        assertNull(ide.bottomTool)
    }

    // Prints [text] in a terminal of its own and clicks [column] of its first line.
    private fun printAndClick(ide: IdeView, window: HeadlessWindow, text: String, column: Int) {
        ide.openTerminal()
        pass(window, 400)
        shells.started.last().prints.trySend(text)
        pass(window)
        val terminal = ide.terminals!!.let { it.tabs[it.active].terminal }
        val box = window.find { it.key == terminal }.single().bounds
        val x = box.x + 8f + (column + 0.5f) * (box.width - 16f) / terminal.columns
        val y = box.y + 4f + 0.5f * (box.height - 8f) / terminal.rows
        window.window.mouseMove(x, y)
        // Whether there is such a file is asked first.
        pass(window)
        window.window.mouseDown(x, y)
        window.window.mouseUp(x, y)
        pass(window)
    }

    @Test
    fun aClickOnAFileInTheOutputOpensItAtThePlace() {
        val (ide, window) = open()
        printAndClick(ide, window, "e: file:///work/kpui/src/Util.kt:1:5 Unresolved reference", 12)
        assertEquals("/work/kpui/src/Util.kt", ide.files.activePath)
        assertEquals(4, ide.activeEditor!!.code.document.primary.head)
        assertTrue(ide.activeEditor!!.code.focus.isFocused, "the keys go on in the code")
        // Back goes to where the jump started.
        assertTrue(ide.goBack())
        pass(window)
        assertEquals("/work/kpui/App.kt", ide.files.activePath)
        // A path from the project's folder, and a name alone, as in a stack trace.
        printAndClick(ide, window, "src/Util.kt:1:7: warning", 4)
        assertEquals("/work/kpui/src/Util.kt", ide.files.activePath)
        assertEquals(6, ide.activeEditor!!.code.document.primary.head)
        ide.open("/work/kpui/App.kt")
        printAndClick(ide, window, "at UtilKt.x(Util.kt:1)", 14)
        assertEquals("/work/kpui/src/Util.kt", ide.files.activePath)
    }

    @Test
    fun whatIsNoFileOpensNothing() {
        val (ide, window) = open()
        printAndClick(ide, window, "e: /work/kpui/src/Gone.kt:1:5 Unresolved reference", 12)
        assertEquals("/work/kpui/App.kt", ide.files.activePath)
        assertTrue(ide.terminals!!.isFocused)
        printAndClick(ide, window, "/work/kpui/src is a folder", 12)
        assertEquals("/work/kpui/App.kt", ide.files.activePath)
        assertFalse(ide.goToFileOpen)
    }

    @Test
    fun aNameThatSeveralFilesHaveAsksWhichOne() {
        val ide = IdeView(TestDisk("/w/App.kt" to "", "/w/a/Util.kt" to "", "/w/b/Util.kt" to ""), "/w")
        ide.shells = shells
        val window = HeadlessWindow(1000, 700, clock = clock) { ide }
        host = window
        pass(window)
        printAndClick(ide, window, "at UtilKt.x(Util.kt:1)", 14)
        assertTrue(ide.goToFileOpen)
        assertEquals(listOf("a/Util.kt", "b/Util.kt"), ide.fileMatches().map { it.file.relative }.sorted())
    }
}
