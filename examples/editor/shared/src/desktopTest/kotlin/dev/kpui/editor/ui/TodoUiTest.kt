package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.TestDisk
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is marked with TODO in the project, in the tool window under the editors. */
class TodoUiTest {
    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/shop"
    private val cart = "$root/src/Cart.kt"
    private val clock = VirtualClock()
    private val disk = TestDisk(
        cart to "class Cart {\n    // TODO: count each item once\n    val items = 1\n\n    fun total(): Int = TODO(\"needs prices\")\n}\n",
        "$root/src/Item.kt" to "class Item // FIXME has no price\n",
        "$root/src/Shop.kt" to "class Shop\n",
        "$root/web/index.html" to "<body>\n  <!-- TODO a picture of the shop -->\n</body>\n",
    )
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun open(theme: Theme = Theme.light(), phone: Boolean = false, scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(disk, root)
        ide.mainMenu = !phone
        val window = HeadlessWindow(if (phone) 412 else 1200, if (phone) 892 else 760, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        window.renderFrame()
        ide.open(cart)
        until(window, "the file") { ide.activeEditor?.loading == false }
        return ide to window
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            Thread.sleep(5)
            clock.advance(50)
            window.renderFrame()
        }
        window.renderFrame()
    }

    private fun HeadlessWindow.key(key: String) {
        window.keyDown(key)
        renderFrame()
    }

    @Test
    fun listsWhatIsToBeDoneAndGoesThere() {
        val (ide, window) = open()
        window.window.dispatch(ShowTodos)
        val tool = ide.todos!!
        until(window, "the list") { tool.found != null }
        assertEquals(BottomTool.Todos, ide.bottomTool)
        assertEquals(4, tool.count)
        assertTrue(window.shows("4 in 3 files") && window.shows("FIXME has no price"))
        // The first file, its two, the next file and its one.
        repeat(5) { window.key(Keys.Down) }
        window.key(Keys.Enter)
        until(window, "the other file") { ide.selected == "$root/src/Item.kt" && ide.activeEditor?.loading == false }
        val doc = ide.activeEditor!!.code.document
        until(window, "the place") { doc.textOf(doc.primary) == "FIXME" }
        // Back leads to where the caret was, and the list is still there.
        window.window.dispatch(NavigateBack)
        until(window, "the file before") { ide.selected == cart }
        window.click("closeBottom")
        assertNull(ide.bottomTool)
        window.window.dispatch(ShowTodos)
        window.renderFrame()
        assertEquals(BottomTool.Todos, ide.bottomTool)
        window.window.dispatch(ShowTodos)
        window.renderFrame()
        assertNull(ide.bottomTool)
    }

    @Test
    fun theListFollowsTheFiles() {
        val (ide, window) = open()
        ide.toggleTodos()
        val tool = ide.todos!!
        until(window, "the list") { tool.count == 4 }
        // What is typed is there once it is saved.
        val doc = ide.activeEditor!!.code.document
        doc.replaceRanges(listOf(doc.rope.length until doc.rope.length), listOf("// TODO sell it\n"))
        ide.activeEditor!!.save()
        tool.follow("$root/src")
        until(window, "the new one") { tool.count == 5 }
        assertTrue(window.shows("TODO sell it"))
        runBlocking { disk.write("$root/src/Item.kt", "class Item\n") }
        tool.follow("$root/src")
        until(window, "one less") { tool.count == 4 }
        assertEquals(listOf("src/Cart.kt", "web/index.html"), tool.found!!.map { it.file.relative })
    }

    @Test
    fun onAPhoneATapOpensThePlace() {
        val (ide, window) = open(Theme.dark(), phone = true, scale = 2f)
        window.window.dispatch(ShowTodos)
        until(window, "the list") { ide.todos?.found != null }
        window.save("todo-phone-dark")
        window.clickText("FIXME has no price")
        until(window, "the file") { ide.selected == "$root/src/Item.kt" && ide.activeEditor?.loading == false }
        assertNull(ide.bottomTool)
    }

    @Test
    fun looksRight() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open(theme, scale = 2f)
            ide.toggleTodos()
            until(window, "the list") { ide.todos?.found != null }
            window.key(Keys.Down)
            window.key(Keys.Down)
            window.save("todo-$name")
            window.dispose()
        }
        host = null
    }

    private fun HeadlessWindow.save(name: String) {
        File("build/editor").apply { mkdirs() }.resolve("$name.png").writeBytes(renderPng())
    }
}
