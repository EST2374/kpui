package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.debug.DesktopLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A Python program debugged in the IDE as one does it, from the caret on; left out where debugpy is not installed. */
class OtherDebuggersUiTest {
    private val root = createTempDirectory("shop").toFile().canonicalFile
    private var host: HeadlessWindow? = null
    private val started = ArrayList<Process>()

    @AfterTest
    fun reset() {
        host?.dispose()
        for (each in started) {
            each.descendants().forEach { it.destroyForcibly() }
            each.destroyForcibly().waitFor()
        }
        root.deleteRecursively()
    }

    private class Themed(val look: Theme, val view: View) : View() {
        override fun render(): Element = themed(look) {
            col(); sizeFull()
            child(view)
        }
    }

    /** Runs commands without a terminal, which the debugger does not need. */
    private inner class PlainShells : Shells {
        override val name = "sh"

        override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
            val process = ProcessBuilder("sh", "-c", checkNotNull(command)).directory(File(folder)).redirectErrorStream(true).start()
            started += process
            return object : Shell {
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
                        output(buffer.copyOf(count))
                    }
                    return runInterruptible(Dispatchers.IO) { process.waitFor() }
                }

                override fun send(bytes: ByteArray) {}
                override fun resize(columns: Int, rows: Int) {}
                override fun hangUp() = process.destroy()
            }
        }
    }

    private fun HeadlessWindow.until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (!done()) {
            assertTrue(System.nanoTime() < end, "waited in vain: $what")
            renderFrame()
            advance(5)
            Thread.sleep(3)
        }
        repeat(3) { renderFrame(); advance(5) }
    }

    private val source = """
        import json


        class Item:
            def __init__(self, name, price):
                self.name = name
                self.price = price


        def total(items, discount=0):
            out = 0
            for item in items:
                out += item.price - discount
            return out


        cart = [Item("tea", 3), Item("cup", 9)]
        print(json.dumps({"total": total(cart, discount=1)}))
    """.trimIndent() + "\n"

    @Test
    fun aPythonProgramIsDebuggedFromTheCaret() {
        if (try { ProcessBuilder("python3", "-c", "import debugpy").start().waitFor() } catch (missing: java.io.IOException) { 1 } != 0) return
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val file = File(root, "shop.py").apply { writeText(source) }
            val ide = IdeView(NioProjectFs, root.invariantSeparatorsPath)
            ide.mainMenu = true
            ide.shells = PlainShells()
            ide.links = DesktopLinks
            val window = HeadlessWindow(1200, 800, scale = 2f, clock = VirtualClock()) { Themed(theme, ide) }
            host = window
            ide.open(file.invariantSeparatorsPath)
            window.until("the file") { ide.activeEditor?.loading == false }
            val code = ide.activeEditor!!.code
            val add = source.lines().indexOfFirst { "out +=" in it }
            code.document.run { select(rope.lineStart(add), rope.lineStart(add)) }
            code.toggleBreakpoint(add)
            assertEquals(listOf(add), code.document.breakpoints)
            // There is no `main` to put an arrow at: it runs all the same.
            ide.debugAtCaret()
            window.until("the breakpoint") { ide.debug?.isHeld == true && code.held?.values?.isNotEmpty() == true }
            val tool = ide.debug!!
            assertEquals(add, code.held!!.line)
            assertEquals(setOf(add), code.boundBreakpoints)
            assertEquals("out = 0", code.held!!.values[add - 2])
            assertTrue("discount = 1" in code.held!!.values.getValue(add))
            assertEquals(listOf("total", "<module>"), tool.frames.map { it.function })
            tool.evaluate("item.price * 2")
            window.until("the value") { window.shows("item.price * 2") && window.shows("6") }
            window.clickText("items")
            window.window.keyDown(Keys.Right, Modifiers.None)
            window.until("what is in it") { window.find { it.text == "Item" }.size == 3 }
            window.advance(400)
            File("build/editor").mkdirs()
            window.screenshot(File("build/editor/debug-python-$name.png"))
            // The call above, outside of functions, does not take the names in the function for its own.
            tool.select(tool.frames[1])
            window.until("the module") { code.held?.line == source.lines().indexOfFirst { "json.dumps" in it } && code.held!!.values.isNotEmpty() }
            assertTrue(code.held!!.values.keys.all { it > add + 1 }, code.held!!.values.toString())
            code.toggleBreakpoint(add)
            window.until("the breakpoint to go") { tool.bound.orEmpty().values.all { it.isEmpty() } }
            tool.resume()
            window.until("the end") { tool.state == null }
            assertEquals(null, code.held)
            window.dispose()
            host = null
        }
    }
}
