package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.PtyShell
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.lsp.LspPosition
import dev.kpui.editor.model.lsp.positionOf
import dev.kpui.editor.ui.BottomTool
import dev.kpui.editor.ui.IdeView
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The IDE with a real shell in its terminal, and pictures of it in `build/terminal/`. */
class TerminalWindowTest {
    private val clock = VirtualClock()
    private val folder: File = Files.createTempDirectory("kpui-terminal").toRealPath().toFile()
    private var ide: IdeView? = null
    private var host: HeadlessWindow? = null

    @AfterTest
    fun cleanUp() {
        ide?.release()
        host?.dispose()
        folder.deleteRecursively()
    }

    // The same prompt on every machine, whatever its user likes.
    private object Plain : Shells {
        override val name = "sh"
        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            val shell = if (command != null) PtyShell.command(folder, "/bin/sh", command)
            else PtyShell.command(folder, "/bin/sh").dropLast(1) + listOf("PS1=~/demo> ", "ENV=", "/bin/sh")
            return PtyShell(LinuxPty(shell, columns, rows))
        }
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "Waited in vain for $what: ${ide?.terminals?.tabs?.map { it.terminal.screenText }}" }
            clock.advance(16)
            window.renderFrame()
            Thread.sleep(3)
        }
        window.renderFrame()
    }

    @Test
    fun aRealShellInTheWindow() {
        if (!LinuxShells.available) return
        val app = File(folder, "App.kt").apply { writeText("fun main() {\n    println(\"Hello\")\n}\n") }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val shown = IdeView(NioProjectFs, folder.path).also { ide = it }
            shown.mainMenu = true
            shown.shells = Plain
            val window = HeadlessWindow(1100, 700, scale = 2f, clock = clock) { Themed(theme, shown) }.also { host = it }
            shown.open(app.path)
            shown.showTerminal()
            fun screen() = shown.terminals?.tabs?.firstOrNull()?.terminal?.screenText.orEmpty()
            until(window, "the prompt") { "demo>" in screen() }
            window.window.textInput("ls -1 --color=always; stty size")
            window.window.keyDown(Keys.Enter)
            val terminal = shown.terminals!!.tabs.first().terminal
            until(window, "the size") { "${terminal.rows} ${terminal.columns}" in screen() }
            assertTrue("App.kt" in screen())
            // What it does to a file shows in the editor by itself.
            window.window.textInput("printf '// $name\\n' >> App.kt; printf '\\033[32mok\\033[0m \\033[1;34mbold\\033[0m \\033[31merror\\033[0m\\n'")
            window.window.keyDown(Keys.Enter)
            until(window, "the file") { "// $name" in shown.activeEditor!!.code.document.rope.toString() }
            until(window, "the prompt") { "ok bold error" in screen() }
            shown.openTerminal()
            until(window, "the second prompt") { "demo>" in shown.terminals!!.tabs[1].terminal.screenText }
            shown.terminals!!.activate(0)
            until(window, "the first tab") { window.shows("App.kt") }
            repeat(20) { clock.advance(16); window.renderFrame() }
            window.screenshot(File("build/terminal", "terminal-$name.png").apply { parentFile.mkdirs() })
            // A file named in the output is underlined under the pointer, and a click goes there.
            window.window.textInput("clear; echo 'e: App.kt:2:5 Unresolved reference: printn'")
            window.window.keyDown(Keys.Enter)
            until(window, "the message") { screen().startsWith("e: App.kt") }
            val box = window.find { it.key == terminal }.single().bounds
            val x = box.x + 8f + 5.5f * (box.width - 16f) / terminal.columns
            val y = box.y + 4f + 0.5f * (box.height - 8f) / terminal.rows
            window.window.mouseMove(x, y)
            // It looks first whether there is such a file.
            repeat(60) { clock.advance(16); window.renderFrame(); Thread.sleep(3) }
            window.screenshot(File("build/terminal", "terminal-link-$name.png"))
            window.window.mouseDown(x, y)
            window.window.mouseUp(x, y)
            assertEquals(LspPosition(1, 4), shown.activeEditor!!.code.document.let { it.rope.positionOf(it.primary.head) })
            assertTrue(shown.activeEditor!!.code.focus.isFocused)
            shown.showTerminal()
            window.window.textInput("exit")
            window.window.keyDown(Keys.Enter)
            until(window, "the first shell's end") { shown.terminals!!.tabs.size == 1 }
            assertEquals(BottomTool.Terminal, shown.bottomTool)
            shown.release()
            ide = null
            window.dispose()
            host = null
        }
    }

    @Test
    fun aRealProgramIsRunFromItsFile() {
        if (!LinuxShells.available) return
        val script = File(folder, "greet me.sh").apply { writeText("#!/bin/sh\nprintf 'Who? '\nread name\necho \"Hello, \$name\"\nsleep 100 & wait\n") }
        val shown = IdeView(NioProjectFs, folder.path).also { ide = it }
        shown.shells = LinuxShells
        val window = HeadlessWindow(1100, 700, clock = clock) { Themed(Theme.light(), shown) }.also { host = it }
        shown.open(script.path)
        until(window, "the file") { shown.activeEditor?.loading == false }
        shown.runAtCaret()
        until(window, "the program") { shown.terminals?.tabs?.isNotEmpty() == true }
        val tool = shown.terminals!!
        val tab = tool.tabs.single()
        assertEquals("/bin/sh 'greet me.sh'", tab.target!!.command)
        // It asks at the terminal, as in the shell.
        tool.activate(0)
        until(window, "its question") { tool.isFocused && "Who?" in tab.terminal.screenText }
        window.window.textInput("kpui")
        window.window.keyDown(Keys.Enter)
        until(window, "the answer") { "Hello, kpui" in tab.terminal.screenText }
        assertTrue(tool.isRunning(tab))
        tool.stop()
        until(window, "the end") { "Stopped" in tab.terminal.screenText }
        assertTrue(!tool.isRunning(tab))
    }
}
