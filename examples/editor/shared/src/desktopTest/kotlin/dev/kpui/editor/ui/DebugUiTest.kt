package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.RunTarget
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.TestDisk
import dev.kpui.editor.model.debug.DebugCommands
import dev.kpui.editor.model.debug.DebugState
import dev.kpui.editor.model.debug.SocketLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException
import org.junit.Assume.assumeTrue
import kotlin.io.path.createTempDirectory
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
    private var ide: IdeView? = null
    private val shells = PlainShells()
    private val source = File("src/desktopTest/kotlin/dev/kpui/editor/model/debug/Debuggee.kt").readText()
    private val path = "/work/src/Debuggee.kt"
    private val files = TestDisk(path to source, "/work/src/Other.kt" to "package other\n\nfun other() = 1\n", "/work/notes.md" to "Notes\n")

    @AfterTest
    fun reset() {
        host?.dispose()
        shells.close()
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

        /** Whether a program goes on after its shell has ended, as one that Gradle started or that has much to put away. */
        var isOutlived = false
        override val name = "sh"

        // Never the machine's own: a phone may be attached to it.
        private val tools = createTempDirectory("tools").toFile()
        val calls = File(tools, "calls")

        /** What `adb` does, by its arguments in `$*`. */
        fun adb(script: String) {
            File(tools, "adb").apply { writeText("#!/bin/sh\necho \"$*\" >> $calls\n$script\n"); setExecutable(true) }
        }

        init {
            adb("")
        }

        fun close() {
            started.forEach { it.end(); it.process.destroyForcibly().waitFor() }
            tools.deleteRecursively()
        }

        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            val builder = ProcessBuilder("sh", "-c", (if (checkNotNull(command).startsWith("java")) "exec " else "") + command).redirectErrorStream(true)
            builder.environment()["CLASSPATH"] = System.getProperty("java.class.path")
            builder.environment()["PATH"] = "$tools:" + System.getProperty("java.home") + "/bin:" + System.getenv("PATH")
            return PlainShell(command, builder.start(), isOutlived).also { started += it }
        }
    }

    private class PlainShell(val command: String, val process: Process, val isOutlived: Boolean) : Shell {
        @Volatile
        var printed = ""

        override suspend fun run(output: suspend (ByteArray) -> Unit): Int {
            val buffer = ByteArray(8192)
            while (true) {
                val count = try {
                    runInterruptible(Dispatchers.IO) { process.inputStream.read(buffer) }
                } catch (closed: IOException) {
                    // [Process.destroy] closes it at once, while the program is still about to end.
                    -1
                }
                if (count < 0) break
                printed += String(buffer, 0, count)
                output(buffer.copyOf(count))
            }
            return if (isOutlived) 129 else runInterruptible(Dispatchers.IO) { process.waitFor() }
        }

        override fun send(bytes: ByteArray) {}
        override fun resize(columns: Int, rows: Int) {}
        override fun hangUp() {
            if (isOutlived) runCatching { process.inputStream.close() } else end()
        }

        /** Ends the program too where it is a child of the shell: on Windows `exec` does not put it in the shell's place. */
        fun end() {
            val children = process.descendants().toList()
            process.destroy()
            children.forEach { it.destroy() }
        }
    }

    private val target = RunTarget("Debuggee", "java dev.kpui.editor.model.debug.Debuggee", "/work", path)

    private fun line(name: String): Int = source.lines().indexOfFirst { it.endsWith("// $name") }.also { assertTrue(it >= 0, name) }

    private fun open(theme: Theme = Theme.light()): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(files, "/work")
        this.ide = ide
        ide.mainMenu = true
        ide.shells = shells
        ide.links = SocketLinks
        val window = HeadlessWindow(1200, 900, clock = VirtualClock()) { Themed(theme, ide) }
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
        assertTrue(done(), "it never came: ${state()}")
        repeat(3) { pass() }
    }

    // What a program of its own was doing when it did not do what was waited for: a log of CI has nothing else to go by.
    private fun state(): String {
        val ide = ide
        val tool = ide?.debug
        val programs = shells.started.joinToString { "${if (it.process.isAlive) "runs" else "ended with ${it.process.exitValue()}"} after printing “${it.printed}”" }
        return "the debugger is ${tool?.state}, held at ${tool?.frames?.firstOrNull()?.function}, in front is ${ide?.bottomTool}, programs: $programs"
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
        assertEquals(listOf(line("first")), ide.session().breakpoints[path]!!.map { it.mark.line })
    }

    @Test
    fun startedAgainItWaitsForAProgramThatOutlivesItsShell() {
        shells.isOutlived = true
        val (ide, window) = open()
        ide.activeEditor!!.code.toggleBreakpoint(line("first"))
        ide.debug(target.copy(command = "${target.command} forever"))
        window.until { ide.debug?.isHeld == true }
        // Pressed twice, since nothing happens at once.
        window.key("f9", "shift")
        repeat(20) { window.pass() }
        assertEquals(1, shells.started.size, "two of them cannot wait at the same port: ${state()}")
        window.key("f9", "shift")
        repeat(20) { window.pass() }
        assertTrue(shells.started.single().process.isAlive)
        window.until { window.find { it.text?.startsWith("Waiting until Debuggee has ended") == true }.isNotEmpty() }
        shells.started[0].end()
        window.until { shells.started.size == 2 && ide.debug!!.isHeld }
        assertFalse(shells.started[0].process.isAlive)
        assertTrue(shells.started[1].process.isAlive)
        repeat(20) { window.pass() }
        assertEquals(2, shells.started.size)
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

    private fun rightClick(window: HeadlessWindow, id: String) {
        val at = window.boundsOf(id).let { Point(it.x + it.width / 2f, it.y + it.height / 2f) }
        window.window.mouseDown(at.x, at.y, MouseButton.Right)
        window.window.mouseUp(at.x, at.y, MouseButton.Right)
        window.pass()
    }

    @Test
    fun aRightClickOnTheDotAsksWhenToStop() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        val line = line("in loop")
        ide.caretTo(line)
        window.pass()
        rightClick(window, "stop-$line")
        assertTrue(window.shows("Breakpoint at line ${line + 1}"))
        window.window.textInput("i ==")
        window.pass()
        window.key(Keys.Enter)
        // What cannot be read is not taken.
        assertTrue(window.shows("Something is missing at the end"))
        assertEquals(emptyList(), code.document.breakpoints)
        window.window.textInput(" 2")
        window.pass()
        window.key(Keys.Enter)
        window.advance(400)
        assertFalse(window.shows("Breakpoint at line ${line + 1}"))
        assertEquals(mapOf(line to "i == 2"), code.document.breakpointConditions)
        assertEquals("i == 2", ide.session().breakpoints[path]!!.single().condition)

        ide.debug(target)
        window.until { ide.isHeldAt("in loop") }
        assertEquals("total = 1   i = 2", code.held!!.values[line])
        assertFalse(window.shows("cannot be checked"))

        // From the keys, for the line of the caret; Remove takes it away.
        window.key("f8", "ctrl", "shift")
        window.click("breakpointRemove")
        window.pass()
        assertEquals(emptyList(), code.document.breakpoints)
    }

    @Test
    fun evaluatesAndChangesInTheWindow() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        code.toggleBreakpoint(line("in loop"))
        ide.debug(target)
        window.until { ide.isHeldAt("in loop") }
        val tool = ide.debug!!
        val row = code.document.rope.lineStart(line("in loop")) + "            total += ".length
        code.document.select(row - 9, row - 4)
        window.key("f8", "alt")
        // What is selected is there already.
        window.window.textInput(" * 10 + i")
        window.pass()
        window.key(Keys.Enter)
        window.until { window.shows("total * 10 + i") }
        window.click("Ask again at each stop")
        window.pass()

        window.window.textInput("total = 40")
        window.pass()
        window.key(Keys.Enter)
        window.until { tool.variables.any { it.name == "total" && it.text == "40" } }
        assertEquals("total = 40   i = 0", code.held!!.values[line("in loop")])

        window.window.textInput("total / 0")
        window.pass()
        window.key(Keys.Enter)
        window.until { window.shows("Division by zero") }

        // The one that is kept is asked again, the others are gone.
        window.key("f9")
        window.until { code.held?.values?.get(line("in loop")) == "total = 40   i = 1" && window.shows("401") }
        assertFalse(window.shows("Division by zero"))
    }

    // A program that lets a debugger in at the port at any time.
    private fun runForever(): Pair<Int, Process> {
        val port = java.net.ServerSocket(0).use { it.localPort }
        val java = File(System.getProperty("java.home"), "bin/java").path
        return port to ProcessBuilder(java, DebugCommands.optionFor(port), "-cp", System.getProperty("java.class.path"), "dev.kpui.editor.model.debug.Debuggee", "forever")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }

    @Test
    fun attachesToAnAppOnAPhone() {
        // On Windows the editor has no terminal to ask adb in, and a script is no program that stands in for adb.
        assumeTrue(File.separatorChar == '/')
        val (port, process) = runForever()
        try {
            while (runCatching { java.net.Socket("127.0.0.1", port).close() }.isFailure) Thread.sleep(50)
            // Only looked at, so the JVM waits for the next one, which takes it a moment.
            Thread.sleep(500)
            shells.adb(
                """
                case "$*" in
                  devices) printf 'List of devices attached\nR5C\tdevice\n' ;;
                  "-s R5C jdwp") printf '120\n121\n'; exec sleep 20 ;;
                  "-s R5C shell ps"*) printf 'PID NAME\n120 com.example.tea\n121 com.example.gone\n' ;;
                  "-s R5C forward tcp:0 jdwp:120") echo $port ;;
                  *) exit 1 ;;
                esac
                """.trimIndent(),
            )
            val (ide, window) = open(Theme.dark())
            ide.activeEditor!!.code.toggleBreakpoint(line("forever"))
            ide.attachDebugger()
            window.until { window.shows("com.example.tea") }
            save(window, "debug-attach-dark")
            window.clickText("com.example.gone")
            window.until { window.shows("com.example.gone does not run any more, or another debugger is attached to it") }
            window.clickText("com.example.tea")
            window.until { ide.isHeldAt("forever") }
            assertEquals(setOf(line("forever")), ide.activeEditor!!.code.boundBreakpoints)
            ide.debug!!.leave()
            window.until { "-s R5C forward --remove tcp:$port" in shells.calls.readLines() }
            assertTrue(process.isAlive)
        } finally {
            process.destroyForcibly().waitFor()
        }
    }

    @Test
    fun attachingToTheNextLetsTheFirstGo() {
        val (port, process) = runForever()
        val (nextPort, next) = runForever()
        try {
            val (ide, window) = open()
            ide.activeEditor!!.code.toggleBreakpoint(line("forever"))
            for (each in listOf(port, nextPort)) {
                ide.attachDebugger()
                window.until { window.shows("Attach to a program") }
                window.click("attachPort")
                window.key("a", "ctrl")
                window.window.textInput("$each")
                window.pass()
                window.until {
                    if (window.shows("Attach to a program") && (ide.debug?.name != "the program at port $each" || window.shows("No program"))) window.key(Keys.Enter)
                    ide.debug?.name == "the program at port $each" && ide.isHeldAt("forever")
                }
                assertEquals(setOf(line("forever")), ide.activeEditor!!.code.boundBreakpoints)
            }
            // The first lets a debugger in again, so it is not held by the old one.
            window.until { runBlocking { SocketLinks.connect(port)?.also { it.close() } } != null }
            assertTrue(ide.isHeldAt("forever"))
            assertTrue(process.isAlive && next.isAlive)
        } finally {
            process.destroyForcibly().waitFor()
            next.destroyForcibly().waitFor()
        }
    }

    @Test
    fun attachesToAProgramThatRunsAndLetsItGo() {
        val (port, process) = runForever()
        try {
            val (ide, window) = open()
            ide.activeEditor!!.code.toggleBreakpoint(line("forever"))
            window.key("f5", "ctrl", "alt")
            window.until { window.shows("No app to debug") }
            window.key("a", "ctrl")
            window.window.textInput("1")
            window.pass()
            window.key(Keys.Enter)
            // Nobody has that port.
            window.until { window.shows("No program lets a debugger in at port 1") }
            save(window, "debug-attach-light")
            window.key("a", "ctrl")
            window.window.textInput("$port")
            window.pass()
            window.key(Keys.Enter)
            // The JVM may only be starting.
            window.until {
                if (ide.debug?.state == null && window.shows("Attach to a program")) window.key(Keys.Enter)
                ide.isHeldAt("forever")
            }
            assertFalse(window.shows("Attach to a program"))
            window.click("Let the program go")
            window.until { ide.debug!!.state == null }
            assertNull(ide.activeEditor!!.code.held)
            assertTrue(process.isAlive)
            assertTrue(shells.started.none { "Debuggee" in it.command })
        } finally {
            process.destroyForcibly().waitFor()
        }
    }

    @Test
    fun stopsAtExceptionsFromTheButton() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        code.toggleBreakpoint(line("cups after"))
        ide.debug(target)
        window.until { ide.isHeldAt("cups after") }
        val tool = ide.debug!!
        window.click("Stop at every exception")
        window.pass()
        assertTrue(tool.stopsAtExceptions)
        window.key("f9")
        window.until { ide.isHeldAt("thrown") }
        assertTrue(window.shows("IllegalStateException: no tea"))
        assertEquals("exception", tool.variables.first().name)
    }

    @Test
    fun theCardKnowsWhatBelongsToAVariable() {
        val (ide, window) = open()
        val code = ide.activeEditor!!.code
        code.toggleBreakpoint(line("cups"))
        ide.debug(target)
        window.until { ide.isHeldAt("cups") }
        fun documentation(of: String, on: String) {
            val at = source.indexOf(of) + of.indexOf(on)
            code.document.select(at, at)
            code.showHoverAtCaret()
        }
        documentation("cup.label + cup", "label")
        window.until { window.shows("cup.label = \"a cup of Tea\"") }
        // A function is not called for it.
        documentation("cup.Spoon()", "Spoon")
        repeat(20) { window.pass() }
        assertFalse(window.shows("cup.Spoon = "))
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
            window.clickText("point")
            window.key(Keys.Right)
            window.until { window.shows("x") }
            save(window, "debug-$name")
            for (question in listOf("point.z", "many.size + point.y")) {
                ide.debug!!.evaluate(question)
                window.until { window.shows(question) }
                repeat(10) { window.pass() }
            }
            // The upper one, which was asked last.
            window.click(window.find { it.key == "Ask again at each stop" }.first())
            code.document.setBreakpoint(line("values") - 1, "half > 0.25")
            code.refresh()
            window.pass()
            save(window, "debug-evaluate-$name")
            code.editBreakpoint(line("values") - 1)
            save(window, "debug-condition-$name")
            window.click("breakpointCancel")
            window.click("Stop at every exception")
            window.advance(400)
            window.key("f9")
            window.until { ide.isHeldAt("slow") }
            window.key("f9")
            window.until { ide.isHeldAt("thrown") }
            save(window, "debug-exception-$name")
            ide.debug!!.leave()
            window.dispose()
            shells.started.forEach { it.end(); it.process.destroyForcibly().waitFor() }
        }
        host = null
    }
}
