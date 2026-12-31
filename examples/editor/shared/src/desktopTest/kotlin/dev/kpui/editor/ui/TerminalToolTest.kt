package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.TestDisk
import java.io.File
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

    private class FakeShell(val folder: String, val columns: Int, val rows: Int, val command: String?) : Shell {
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

        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            check(!fails) { "Could not open a terminal" }
            return FakeShell(folder, columns, rows, command).also { started += it }
        }
    }

    private val shells = FakeShells()
    private val files = TestDisk("/work/kpui/App.kt" to "fun main() {}\n", "/work/kpui/src/Util.kt" to "val x = 1\n")

    private fun open(): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(files, "/work/kpui")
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

    // For what has a name only for a screen reader, as the arrows do.
    private fun HeadlessWindow.says(name: String): Boolean = window.semantics().find(name) != null

    // For what another thread does.
    private fun until(window: HeadlessWindow, done: () -> Boolean) {
        repeat(500) {
            if (done()) return
            pass(window)
        }
        assertTrue(done(), "it never came")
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
        assertTrue(window.find { it.key == "Terminal (Alt+F12)" }.isEmpty(), "no button in the stripe")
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
    fun aClickOnAWebAddressOpensTheBrowser() {
        val asked = ArrayList<String>()
        val ide = IdeView(files, "/work/kpui")
        ide.shells = shells
        ide.onOpenUrl = { asked += it }
        val window = HeadlessWindow(1000, 700, clock = clock) { ide }
        host = window
        pass(window)
        printAndClick(ide, window, "Local: http://localhost:5173/", 12)
        assertEquals(listOf("http://localhost:5173/"), asked)
        // Beside it is nothing to open.
        printAndClick(ide, window, "Local: http://localhost:5173/", 3)
        assertEquals(1, asked.size)
        // An address that ends like a file of the project is an address, and the file in the line a file.
        printAndClick(ide, window, "http://localhost/src/Util.kt from src/Util.kt", 24)
        assertEquals("http://localhost/src/Util.kt", asked.last())
        assertNull(ide.files.activePath)
        printAndClick(ide, window, "http://localhost/src/Util.kt from src/Util.kt", 38)
        assertEquals("/work/kpui/src/Util.kt", ide.files.activePath)
        assertEquals(2, asked.size)
    }

    @Test
    fun withoutABrowserAWebAddressIsText() {
        val (ide, window) = open()
        printAndClick(ide, window, "http://localhost/src/Util.kt", 24)
        assertEquals("/work/kpui/App.kt", ide.files.activePath)
        assertTrue(ide.terminals!!.isFocused)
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

    private fun TerminalTool.Tab.text(): String = terminal.screenText.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }.joinToString("\n")

    @Test
    fun theArrowBesideMainRunsTheProgram() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        assertFalse(ide.terminals != null)
        window.window.textInput("// ")
        window.key("z", "ctrl")
        val before = code.document.primary
        window.click("run-0")
        pass(window)
        val shell = shells.started.single()
        assertEquals("/work/kpui", shell.folder)
        assertTrue(shell.command!!.startsWith("out=\$(mktemp -d)") && "kotlinc App.kt" in shell.command, shell.command)
        val tool = ide.terminals!!
        assertEquals(listOf("App.kt"), tool.tabs.map { it.name })
        assertTrue(tool.isRunning(tool.tabs.single()))
        // One goes on writing while it runs, and the arrow does not move the caret.
        assertTrue(code.focus.isFocused)
        assertEquals(before, code.document.primary)
        shell.prints.trySend("Hello")
        shell.end(0)
        pass(window)
        assertEquals("Hello\nProcess finished with exit code 0", tool.tabs.single().text())
        assertFalse(tool.isRunning(tool.tabs.single()))

        // Again, in the same tab, with nothing of what was there before.
        window.key("f10", "shift")
        assertEquals(2, shells.started.size)
        assertEquals(shell.command, shells.started[1].command)
        assertEquals("", tool.tabs.single().text())
        shells.started[1].end(2)
        pass(window)
        assertEquals("Process finished with exit code 2", tool.tabs.single().text())
        // The key for the terminal goes to a shell from here: nothing can be typed at an end.
        window.key("f12", "alt")
        assertEquals(listOf("App.kt", "fish"), tool.tabs.map { it.name })
        assertNull(shells.started[2].command)
        assertTrue(tool.isFocused)
    }

    @Test
    fun aProgramIsStoppedAndRunAgain() {
        val (ide, window) = open()
        window.key("f10", "ctrl", "shift")
        val first = shells.started.single()
        val tool = ide.terminals!!
        window.key("f2", "ctrl")
        assertTrue(first.hungUp)
        assertEquals("Stopped", tool.tabs.single().text())
        assertNull(tool.stoppable)
        window.key("f10", "shift")
        val second = shells.started[1]
        assertFalse(second.hungUp)
        // Run while it runs: the old one ends, and the new one waits for that.
        window.key("f10", "shift")
        assertTrue(second.hungUp)
        assertEquals(3, shells.started.size)
        assertTrue(tool.isRunning(tool.tabs.single()))
        assertFalse(shells.started[2].hungUp)
        tool.close()
        pass(window)
        assertTrue(shells.started[2].hungUp)
        assertNull(ide.bottomTool)
    }

    @Test
    fun whatIsTypedIsSavedBeforeItRuns() {
        val (ide, window) = open()
        val disk = files
        window.window.textInput("// new\n")
        window.key("f10", "ctrl", "shift")
        // It is written on another thread, and only then the program starts.
        until(window) { shells.started.isNotEmpty() }
        assertEquals("// new\nfun main() {}\n", disk.contents["/work/kpui/App.kt"])
        assertEquals(1, shells.started.size)
        // A file without anything to run says so.
        ide.open("/work/kpui/src/Util.kt")
        pass(window)
        window.key("f10", "ctrl", "shift")
        assertTrue(window.shows("Nothing to run here: no main function and no test"))
        assertEquals(1, shells.started.size)
        // The key for what ran last still runs that, from any file.
        window.key("f10", "shift")
        assertEquals(2, shells.started.size)
    }

    @Test
    fun withoutShellsThereAreNoArrows() {
        val ide = IdeView(TestDisk("/work/kpui/App.kt" to "fun main() {}\n"), "/work/kpui")
        ide.mainMenu = true
        val window = HeadlessWindow(1000, 700, clock = clock) { ide }
        host = window
        pass(window)
        ide.open("/work/kpui/App.kt")
        pass(window)
        assertTrue(window.shows("1"))
        assertFalse(window.shows("Run"))
    }

    private val cart = """
        package shop

        class CartTest {
            @Test
            fun adds() {
                assertEquals(6, cart.total)
            }

            @Test
            fun empties() {
                cart.clear()
            }
        }
    """.trimIndent()

    // Gradle's file about the two tests of [cart].
    private fun report(failed: Boolean) = "<testsuite><testcase name=\"adds()\" classname=\"shop.CartTest\" time=\"0.02\">" +
        (if (failed) "<failure message=\"expected:&lt;6&gt; but was:&lt;5&gt;\">java.lang.AssertionError: expected:&lt;6&gt; but was:&lt;5&gt;\n\tat org.junit.Assert.fail(Assert.java:89)\n\tat shop.Cart.check(Cart.kt:2)\n\tat shop.CartTest.adds(CartTest.kt:6)\n</failure>" else "") +
        "</testcase><testcase name=\"empties()\" classname=\"shop.CartTest\" time=\"0.001\"/></testsuite>"

    private val cartPath = "/work/shop/src/test/kotlin/CartTest.kt"
    private val reportPath = "/work/shop/build/test-results/test/TEST-shop.CartTest.xml"

    private fun shop() = TestDisk(
        cartPath to cart, "/work/shop/src/main/kotlin/Cart.kt" to "package shop\nclass Cart\n",
        "/work/shop/build.gradle.kts" to "", "/work/shop/settings.gradle.kts" to "", "/work/shop/gradlew" to "",
    )

    private fun openShop(disk: TestDisk, path: String = cartPath): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(disk, "/work/shop")
        ide.mainMenu = true
        ide.shells = shells
        ide.bottomHeight = 300f
        val window = HeadlessWindow(1300, 780, clock = clock) { ide }
        host = window
        pass(window)
        ide.open(path)
        pass(window)
        return ide to window
    }

    @Test
    fun howTheTestsEndedShowsBesideTheOutput() {
        val disk = shop()
        // From a run long ago.
        disk.contents[reportPath] = report(failed = false)
        val (ide, window) = openShop(disk)
        window.click("run-2")
        until(window) { shells.started.size == 1 }
        assertTrue(window.shows("Running tests…"))
        shells.started[0].prints.trySend("CartTest > adds FAILED")
        disk.contents[reportPath] = report(failed = true)
        shells.started[0].end(1)
        until(window) { ide.terminals!!.tabs.single().tests!!.results != null }
        pass(window)
        val pane = ide.terminals!!.tabs.single().tests!!
        assertTrue(window.shows("1 failed, 1 passed") && window.shows("adds") && window.shows("empties"))
        // The failure stands where the output was, without the test library's part of it.
        assertEquals("adds", pane.chosen?.method)
        assertTrue(window.shows("java.lang.AssertionError: expected:<6> but was:<5>"))
        assertFalse(window.shows("CartTest > adds FAILED") || window.shows("    at org.junit.Assert.fail(Assert.java:89)"))

        // A call leads into the code, also into another file.
        window.clickText("    at shop.Cart.check(Cart.kt:2)")
        pass(window)
        assertEquals("/work/shop/src/main/kotlin/Cart.kt", ide.activePath())
        window.clickText("    at shop.CartTest.adds(CartTest.kt:6)")
        pass(window)
        assertEquals(cartPath, ide.activePath())
        val code = ide.activeEditor!!.code
        assertEquals(5, code.document.rope.lineOf(code.document.primary.head))
        // The arrows say it as well.
        assertTrue(window.says("Run adds, failed last time") && window.says("Run empties, passed last time") && window.says("Run CartTest, failed last time"))

        // The output is one click away.
        window.clickText("Output")
        pass(window)
        assertNull(pane.chosen)
        assertTrue(window.shows("CartTest > adds FAILED"))

        // A test that passed has nothing to say: Enter goes to it.
        window.clickText("empties")
        window.key(Keys.Enter)
        assertEquals(9, code.document.rope.lineOf(code.document.primary.head))
        assertTrue(code.focus.isFocused)

        // Only what failed runs again, in a tab of its own.
        window.click("runFailed")
        until(window) { shells.started.size == 2 }
        assertEquals("./gradlew :cleanTest :test --tests shop.CartTest.adds", shells.started[1].command)
        assertEquals(listOf("CartTest", "CartTest (failed)"), ide.terminals!!.tabs.map { it.name })
        disk.contents[reportPath] = report(failed = false)
        shells.started[1].end(0)
        until(window) { window.shows("2 passed") }
        assertTrue(window.says("Run adds, passed last time"))
        assertNull(ide.terminals!!.tabs[1].tests!!.chosen)
    }

    @Test
    fun theListGrowsWhileTheTestsRun() {
        val disk = shop()
        val (ide, window) = openShop(disk)
        window.click("run-2")
        until(window) { shells.started.size == 1 }
        val shell = shells.started[0]
        val pane = ide.terminals!!.tabs.single().tests!!
        shell.prints.trySend("> :test > Executing test shop.CartTest\r\n> :test > 3 tests completed\r\n")
        until(window) { window.shows("3 passed") }
        assertTrue(window.shows("Running…"))
        shell.prints.trySend("CartTest > adds() FAILED\r\n    java.lang.AssertionError at CartTest.kt:6\r\n\r\n> :test > 4 tests completed, 1 failed\r\n")
        until(window) { window.shows("1 failed, 3 passed") }
        // The output stays in view until someone wants to know; and nothing runs again before the end.
        assertNull(pane.chosen)
        assertTrue(window.shows("CartTest > adds() FAILED"))
        assertFalse(window.shows("Rerun failed"))
        window.clickText("adds")
        pass(window)
        assertTrue(window.shows("java.lang.AssertionError at CartTest.kt:6"))
        window.key(Keys.Enter)
        val code = ide.activeEditor!!.code
        assertEquals(5, code.document.rope.lineOf(code.document.primary.head))

        // At the end the same test is still chosen, and all is known about it.
        disk.contents[reportPath] = report(failed = true).replace("<testsuite>", "<testsuite><testcase name=\"a()\" classname=\"shop.CartTest\"><failure>first</failure></testcase>")
        shell.end(1)
        until(window) { pane.results != null }
        pass(window)
        assertEquals("adds", pane.chosen?.method)
        assertTrue(window.shows("2 failed, 1 passed") && window.shows("Rerun failed"))
        assertTrue(window.shows("java.lang.AssertionError: expected:<6> but was:<5>"))
    }

    @Test
    fun whatARunSaidStaysWhenItIsStopped() {
        val (ide, window) = openShop(shop())
        window.click("run-2")
        until(window) { shells.started.size == 1 }
        shells.started[0].prints.trySend("CartTest > adds() FAILED\r\n> :test > 7 tests completed, 1 failed\r\n")
        until(window) { window.shows("1 failed, 6 passed") }
        ide.terminals!!.stop()
        until(window) { ide.terminals!!.tabs.single().tests!!.results != null }
        pass(window)
        assertTrue(window.shows("1 failed, 6 passed") && !window.shows("Running…"))
        assertTrue(window.says("Run adds, failed last time"))
    }

    @Test
    fun mavensClassesShowOneAfterTheOther() {
        val path = "/work/shop/src/test/java/shop/CartTest.java"
        val disk = TestDisk(path to "package shop;\nclass CartTest {\n    @Test\n    void adds() {}\n}\n", "/work/shop/pom.xml" to "")
        val (ide, window) = openShop(disk, path)
        window.click("run-1")
        until(window) { shells.started.size == 1 }
        val shell = shells.started[0]
        fun file(name: String) = "/work/shop/target/surefire-reports/TEST-shop.$name.xml"
        fun ended(name: String) = "[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.1 s -- in shop.$name\r\n"
        disk.contents[file("CartTest")] = "<testsuite><testcase name=\"adds\" classname=\"shop.CartTest\" time=\"0.1\"/></testsuite>"
        shell.prints.trySend(ended("CartTest"))
        until(window) { window.shows("1 passed") && window.shows("adds") }
        disk.contents[file("ItemTest")] = "<testsuite><testcase name=\"costs\" classname=\"shop.ItemTest\" time=\"0.1\"/></testsuite>"
        shell.prints.trySend(ended("ItemTest"))
        until(window) { window.shows("2 passed") && window.shows("ItemTest") }
        // Of several classes those that are well are closed; one that is opened stays so.
        assertFalse(window.shows("costs"))
        window.clickText("ItemTest")
        window.key(Keys.Right)
        assertTrue(window.shows("costs") && window.shows("Running…"))
        shell.end(0)
        until(window) { ide.terminals!!.tabs.single().tests!!.results != null }
        pass(window)
        assertTrue(window.shows("costs") && window.shows("2 passed"))
    }

    @Test
    fun theCommandCanBeChangedAndIsRemembered() {
        val script = "/work/kpui/greet.sh"
        files.contents[script] = "#!/bin/sh\necho $1\n"
        val (ide, window) = open()
        ide.open(script)
        pass(window)
        ide.activeEditor!!.code.focus.focus()
        pass(window)
        window.key("f10", "alt", "shift")
        until(window) { window.shows("Run greet.sh") }
        window.key(Keys.End)
        window.window.textInput(" kpui")
        window.key(Keys.Enter)
        until(window) { shells.started.size == 1 }
        assertEquals("/bin/sh greet.sh kpui", shells.started[0].command)
        assertFalse(window.shows("Run greet.sh"))
        shells.started[0].end(0)
        // The arrow takes it from now on, and so does the editor when it is opened again.
        window.click("run-0")
        until(window) { shells.started.size == 2 }
        assertEquals("/bin/sh greet.sh kpui", shells.started[1].command)
        shells.started[1].end(0)
        val session = dev.kpui.editor.model.IdeSession.decode(ide.session().encode())!!
        ide.release()
        window.dispose()

        val again = IdeView(files, "/work/kpui")
        again.mainMenu = true
        again.shells = shells
        val second = HeadlessWindow(1000, 700, clock = clock) { again }
        host = second
        again.restore(session)
        pass(second)
        again.activeEditor!!.code.focus.focus()
        pass(second)
        second.key("f10", "shift")
        until(second) { shells.started.size == 3 }
        assertEquals("/bin/sh greet.sh kpui", shells.started[2].command)
        // Reset takes the editor's own again.
        second.key("f10", "alt", "shift")
        until(second) { second.shows("Reset") }
        second.click("runReset")
        pass(second)
        second.click("runEdited")
        until(second) { shells.started.size == 4 }
        assertEquals("/bin/sh greet.sh", shells.started[3].command)
        assertEquals(1, again.runs.size)
    }

    @Test
    fun aBuildThatFailsHasNoResults() {
        val disk = shop()
        disk.contents[reportPath] = report(failed = true)
        val (ide, window) = openShop(disk)
        window.click("run-4")
        until(window) { shells.started.size == 1 }
        shells.started[0].prints.trySend("e: Unresolved reference 'cart'.")
        shells.started[0].end(1)
        until(window) { ide.terminals!!.tabs.single().tests!!.results != null }
        pass(window)
        assertTrue(window.shows("No test ran") && window.shows("e: Unresolved reference 'cart'."))
        assertEquals(emptyList(), ide.terminals!!.tabs.single().tests!!.results)
        assertTrue(window.says("Run adds"))
        // A program has no list of tests beside it.
        assertNull(dev.kpui.editor.model.RunTarget("a", "a", "/").tests)
    }

    private fun IdeView.activePath(): String? = files.activePath

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        val test = """
            package shop

            import kotlin.test.Test
            import kotlin.test.assertEquals

            class CartTest {
                private val cart = Cart()

                @Test
                fun addsUpWhatIsInIt() {
                    cart.add(Item("Tea", 3), 2)
                    assertEquals(6, cart.total)
                }

                @Test
                fun `an empty cart costs nothing`() {
                    assertEquals(0, cart.total)
                }
            }

            fun main() {
                println(Cart().total)
            }
        """.trimIndent()
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            host?.dispose()
            shells.started.clear()
            val path = "/work/shop/src/test/kotlin/CartTest.kt"
            val disk = TestDisk(path to test, "/work/shop/build.gradle.kts" to "", "/work/shop/settings.gradle.kts" to "", "/work/shop/gradlew" to "")
            val ide = IdeView(disk, "/work/shop")
            ide.mainMenu = true
            ide.shells = shells
            val window = HeadlessWindow(1000, 780, scale = 2f, clock = clock) { Themed(theme, ide) }
            host = window
            pass(window)
            ide.open(path)
            pass(window)
            window.click("run-5")
            until(window) { shells.started.size == 1 }
            val shell = shells.started.single()
            assertEquals("./gradlew :cleanTest :test --tests shop.CartTest", shell.command)
            shell.prints.trySend(
                "\u001b[1m> Task :test\u001b[0m\r\n\r\nCartTest > an empty cart costs nothing \u001b[31mFAILED\u001b[0m\r\n" +
                    "    java.lang.AssertionError at CartTest.kt:17\r\n\r\n2 tests completed, 1 failed\r\n",
            )
            shell.prints.trySend("\u001b[1m> :test > 143 tests completed, 1 failed, 2 skipped\u001b[0m\r\n")
            until(window) { window.shows("1 failed, 140 passed, 2 skipped") }
            pass(window, 400)
            window.screenshot(File(out, "run-live-$name.png"))
            disk.contents[reportPath] = "<testsuite><testcase name=\"addsUpWhatIsInIt\" classname=\"shop.CartTest\" time=\"0.021\"/>" +
                "<testcase name=\"an empty cart costs nothing\" classname=\"shop.CartTest\" time=\"0.004\"><failure>java.lang.AssertionError: expected:&lt;0&gt; but was:&lt;6&gt;\n" +
                "\tat org.junit.Assert.fail(Assert.java:89)\n\tat shop.CartTest.an empty cart costs nothing(CartTest.kt:17)\n</failure></testcase></testsuite>"
            shell.end(1)
            until(window) { ide.terminals!!.tabs.single().tests!!.results != null }
            window.click("run-20")
            pass(window)
            shells.started[1].prints.trySend("\u001b[1m> Task :run\u001b[0m\r\n")
            pass(window)
            window.click(ide.terminals!!.tabs.first())
            pass(window, 400)
            window.screenshot(File(out, "run-$name.png"))
            ide.editRun()
            until(window) { window.shows("Reset") }
            pass(window, 400)
            window.screenshot(File(out, "run-command-$name.png"))
        }
    }
}
