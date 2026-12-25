package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.RunTarget
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.TestDisk
import dev.kpui.editor.model.debug.DebugState
import dev.kpui.editor.model.debug.SocketLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The debugger as one uses it in the IDE, with a real JVM that runs the program of JvmDebuggerTest. */
class DebugUiTest {
    private var host: HeadlessWindow? = null
    private val shells = PlainShells()
    private val source = File("src/desktopTest/kotlin/dev/kpui/editor/model/debug/Debuggee.kt").readText()
    private val path = "/work/src/Debuggee.kt"
    private val files = TestDisk(path to source, "/work/src/Other.kt" to "package other\n\nfun other() = 1\n", "/work/notes.md" to "Notes\n")

    @AfterTest
    fun reset() {
        host?.dispose()
        shells.started.forEach { it.process.destroyForcibly().waitFor() }
    }

    private class Themed(val look: Theme, val view: View) : View() {
        override fun render(): Element = themed(look) {
            col(); sizeFull()
            child(view)
        }
    }

    /** Runs commands without a terminal, which the debugger does not need. */
    private class PlainShells : Shells {
        val started = ArrayList<PlainShell>()
        override val name = "sh"

        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            val builder = ProcessBuilder("sh", "-c", "exec " + checkNotNull(command)).redirectErrorStream(true)
            builder.environment()["CLASSPATH"] = System.getProperty("java.class.path")
            builder.environment()["PATH"] = System.getProperty("java.home") + "/bin:" + System.getenv("PATH")
            return PlainShell(command, builder.start()).also { started += it }
        }
    }

    private class PlainShell(val command: String, val process: Process) : Shell {
        override suspend fun run(output: suspend (ByteArray) -> Unit): Int {
            val buffer = ByteArray(8192)
            while (true) {
                val count = runInterruptible(Dispatchers.IO) { process.inputStream.read(buffer) }
                if (count < 0) break
                output(buffer.copyOf(count))
            }
            return runInterruptible(Dispatchers.IO) { process.waitFor() }
        }

        override fun send(bytes: ByteArray) {}
        override fun resize(columns: Int, rows: Int) {}
        override fun hangUp() = process.destroy()
    }

    private val target = RunTarget("Debuggee", "java dev.kpui.editor.model.debug.Debuggee", "/work", path)

    private fun line(name: String): Int = source.lines().indexOfFirst { it.endsWith("// $name") }.also { assertTrue(it >= 0, name) }

    private fun open(theme: Theme = Theme.light()): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(files, "/work")
        ide.mainMenu = true
        ide.shells = shells
        ide.links = SocketLinks
        val window = HeadlessWindow(1200, 860, clock = VirtualClock()) { Themed(theme, ide) }
        host = window
        ide.open(path)
        window.until { ide.activeEditor?.loading == false }
        ide.activeEditor!!.code.focus.focus()
        window.pass()
        return ide to window
    }

    private fun HeadlessWindow.pass() {
        repeat(3) {
            renderFrame()
            Thread.sleep(3)
        }
        advance(20)
    }

    // For what the program does, in its own time.
    private fun HeadlessWindow.until(done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (!done() && System.nanoTime() < end) pass()
        assertTrue(done(), "it never came")
        repeat(3) { pass() }
    }

    private fun HeadlessWindow.key(key: String, vararg modifiers: String) {
        window.keyDown(key, Modifiers(control = "ctrl" in modifiers, shift = "shift" in modifiers, alt = "alt" in modifiers))
        pass()
    }

    private fun IdeView.caretTo(line: Int) = activeEditor!!.code.document.run { select(rope.lineStart(line), rope.lineStart(line)) }

    private fun IdeView.isHeldAt(name: String): Boolean = debug?.isHeld == true && debug!!.variables.isNotEmpty() && activeEditor?.code?.held?.let { it.line == line(name) && it.values.isNotEmpty() } == true

    private fun save(window: HeadlessWindow, name: String) {
        window.advance(400)
        File("build/editor").mkdirs()
        File("build/editor/$name.png").writeBytes(window.renderPng())
    }

    @Test
    fun aProgramStopsAndGoesOnByTheKeys() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        ide.caretTo(line("in loop"))
        window.key("f8", "ctrl")
        assertEquals(listOf(line("in loop")), code.document.breakpoints)
        // Without a program that is held the keys do nothing.
        window.key("f8")
        window.key("f9")
        assertNull(ide.debug)

        ide.debug(target)
        window.until { ide.isHeldAt("in loop") }
        assertEquals(BottomTool.Debug, ide.bottomTool)
        val tool = ide.debug!!
        assertEquals("several", tool.frames.first().function)
        assertEquals(listOf("total", "count", "i"), listOf("total", "count", "i").filter { name -> tool.variables.any { it.name == name } })
        assertEquals("total = 0   i = 0", code.held!!.values[line("in loop")])
        assertEquals(setOf(line("in loop")), code.boundBreakpoints)
        assertTrue(code.focus.isFocused)

        window.key("f9")
        window.until { code.held?.values?.get(line("in loop")) == "total = 0   i = 1" }
        window.key("f9")
        window.until { code.held?.values?.get(line("in loop")) == "total = 1   i = 2" }

        // Run to the caret stops there once, though it has no breakpoint.
        ide.caretTo(line("after twice"))
        window.key("f9", "alt")
        window.until { tool.isHeld && code.held?.line == line("after twice") }
        assertEquals(listOf(line("in loop")), code.document.breakpoints)
        window.key("f8")
        window.until { tool.isHeld && code.held?.line == line("sequence") }

        // The key that leads back to the line.
        ide.open("/work/notes.md")
        window.until { ide.files.activePath == "/work/notes.md" }
        window.key("f10", "alt")
        assertEquals(path, ide.files.activePath)

        window.key("f9")
        window.until { tool.state == null }
        assertNull(code.held)
        assertNull(code.boundBreakpoints)
        assertFalse(shells.started.single().process.isAlive)
    }

    @Test
    fun aCallOnTheLeftShowsItsLineAndItsVariables() {
        val (ide, window) = open()
        ide.activeEditor!!.code.toggleBreakpoint(line("in add"))
        ide.debug(target)
        window.until { ide.isHeldAt("in add") }
        val tool = ide.debug!!
        assertEquals(listOf("add", "main"), tool.frames.take(2).map { it.function })
        tool.select(tool.frames[1])
        window.until { ide.activeEditor!!.code.held?.line == line("before add") && tool.variables.any { it.name == "args" } }

        // Out of it, then into the next: the step goes on from where the program really is.
        window.key("f8", "shift")
        window.until { tool.isHeld && tool.frames.first().function == "main" }
        // Stopped from the window's own button, though it is held.
        window.click("Stop")
        window.until { tool.state == null && !shells.started.single().process.isAlive }
        assertNull(ide.activeEditor!!.code.held)
    }

    @Test
    fun theCallsOfLibrariesAreFolded() {
        val (ide, window) = open()
        ide.activeEditor!!.code.toggleBreakpoint(line("sequence"))
        ide.debug(target)
        window.until { ide.isHeldAt("sequence") }
        val tool = ide.debug!!
        // First at the line, and then in the lambda on it, which Kotlin's library calls.
        window.key("f9")
        window.until { tool.isHeld && "lambda" in tool.frames.first().function }
        val inLibraries = tool.frames.count { !it.isOwn && it.index < tool.frames.first { own -> own.function == "main" }.index }
        assertTrue(inLibraries >= 3, tool.frames.joinToString { "${it.function} ${it.inClass}" })
        window.until { window.shows("$inLibraries calls in libraries") }
        assertFalse(window.shows("TransformingSequence"))
        window.clickText("$inLibraries calls in libraries")
        window.key(Keys.Right)
        window.until { window.shows("TransformingSequence") }
        // Its call is selected no more, but the variables stay those of the lambda until another is.
        assertEquals(0, tool.frame!!.index)
    }

    @Test
    fun startedAgainWhileItIsHeldItEndsFirst() {
        val (ide, window) = open()
        ide.activeEditor!!.code.toggleBreakpoint(line("first"))
        ide.debug(target)
        window.until { ide.debug?.isHeld == true }
        window.key("f9", "shift")
        window.until { shells.started.size == 2 && ide.debug!!.isHeld }
        assertFalse(shells.started[0].process.isAlive)
        assertTrue("-agentlib:jdwp" in shells.started[1].command)
        // What was run is kept as it was, so that Run does not wait for a debugger.
        assertEquals(target, ide.session().runs.single())
        assertEquals(listOf(line("first")), ide.session().breakpoints[path]!!.map { it.line })
    }

    @Test
    fun aClickOnANumberSetsABreakpointWhereThereIsCode() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        window.click("stop-3")
        window.pass()
        // The comment and the head of the object do nothing; the class under them has a constructor.
        assertEquals(listOf(source.lines().indexOfFirst { "private class Point" in it }), code.document.breakpoints)
        ide.clearBreakpoints()
        assertEquals(emptyList(), code.document.breakpoints)
        ide.caretTo(line("in add"))
        code.edit(EditCommand.ToggleBreakpoint)
        window.pass()
        val id = "stop-${line("in add")}"
        window.click(id)
        window.pass()
        assertEquals(emptyList(), code.document.breakpoints)

        // A file of another kind has numbers only.
        ide.open("/work/notes.md")
        window.until { ide.activeEditor?.loading == false }
        ide.activeEditor!!.code.toggleBreakpoint(0)
        assertEquals(emptyList(), ide.activeEditor!!.code.document.breakpoints)
    }

    @Test
    fun picturesOfTheDebugger() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open(theme)
            val code = ide.activeEditor!!.code
            code.toggleBreakpoint(line("values"))
            code.toggleBreakpoint(line("slow"))
            ide.debug(target)
            window.until { ide.isHeldAt("values") }
            assertEquals(DebugState.Paused, ide.debug!!.state)
            window.clickText("tea")
            window.key(Keys.Right)
            window.until { window.shows("minutes") }
            save(window, "debug-$name")
            ide.debug!!.leave()
            window.dispose()
            shells.started.forEach { it.process.destroyForcibly().waitFor() }
        }
        host = null
    }
}
