package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.MemoryHistory
import dev.kpui.editor.model.RecordedFs
import dev.kpui.editor.model.StateEnd
import dev.kpui.editor.model.TestDisk
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The texts that files had before, in the tool window under the editors. */
class HistoryUiTest {
    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/shop"
    private val cart = "$root/src/Cart.kt"
    private val notes = "$root/notes/todo.md"
    private val clock = VirtualClock()
    private var time = 1_800_000_000_000L
    private val history = LocalHistory(MemoryHistory { time }) { time }
    private val disk = TestDisk(cart to "class Cart {\n    val items = 1\n}\n", notes to "- ship it\n", "$root/src/Item.kt" to "class Item\n")
    private val files = RecordedFs(disk, history)
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun open(theme: Theme = Theme.light(), phone: Boolean = false, scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(files, root)
        ide.mainMenu = !phone
        val window = HeadlessWindow(if (phone) 412 else 1200, if (phone) 892 else 760, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        window.renderFrame()
        ide.open(cart)
        until(window, "the file") { ide.activeEditor?.loading == false }
        return ide to window
    }

    private fun pass(window: HeadlessWindow, millis: Long) {
        Thread.sleep(5)
        clock.advance(millis)
        window.renderFrame()
    }

    private fun until(window: HeadlessWindow, what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            pass(window, 50)
        }
        window.renderFrame()
    }

    // Two changes, an hour and five minutes ago.
    private fun changeTwice() = runBlocking {
        time -= 65 * 60_000
        files.write(cart, "class Cart {\n    val items = 2\n}\n")
        time += 60 * 60_000
        files.write(cart, "class Cart {\n    val items = 2\n\n    fun total() = 0\n}\n")
        time += 5 * 60_000
    }

    @Test
    fun bringsBackWhatAFileHadBefore() {
        changeTwice()
        val (ide, window) = open()
        window.window.dispatch(EarlierTexts)
        val tool = ide.past!!
        until(window, "the texts") { tool.states?.size == 2 }
        assertEquals(BottomTool.History, ide.bottomTool)
        assertTrue(window.shows("5 minutes ago") && window.shows("1 hour ago"))
        // The keys go through them; the comparison lies over the editors.
        window.window.keyDown(Keys.Down)
        window.renderFrame()
        window.window.keyDown(Keys.Down)
        until(window, "the comparison") { window.shows("+3") && window.shows("−1") }
        assertEquals(1, tool.selected)
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertNull(tool.selected)
        window.clickText("1 hour ago")
        until(window, "the comparison again") { window.shows("+3") }
        window.click("bringBack")
        val document = ide.activeEditor!!.code.document
        until(window, "the text") { document.rope.toString() == "class Cart {\n    val items = 1\n}\n" && tool.selected == null }
        // It is a change like any other.
        document.undo()
        assertTrue("fun total()" in document.rope.toString())
        // A file that is opened shows, and not under a comparison.
        tool.select(0)
        ide.open("$root/src/Item.kt")
        window.renderFrame()
        assertNull(tool.selected)
        window.click("closeBottom")
        assertNull(ide.bottomTool)
    }

    @Test
    fun bringsBackADeletedFile() {
        val (ide, window) = open()
        runBlocking { files.delete("$root/notes") }
        time += 3 * 60_000
        window.window.dispatch(DeletedFiles)
        val tool = ide.past!!
        until(window, "the files") { tool.deleted?.size == 1 }
        assertTrue(window.shows("todo.md") && window.shows("3 minutes ago"))
        window.clickText("todo.md")
        until(window, "its texts") { window.shows("before it was deleted") }
        window.clickText("before it was deleted")
        until(window, "what is gone") { window.shows("−1") }
        window.click("bringBack")
        until(window, "the file") { disk.contents[notes] == "- ship it\n" && ide.files.activePath == notes }
        // It is there again, so nothing is left to bring back.
        until(window, "its state") { tool.selected == null }
        window.click("deletedFiles")
        until(window, "none") { window.shows("None in the last thirty days.") }
    }

    @Test
    fun keepsWhatAnotherProgramWroteOver() {
        val (ide, window) = open()
        val editor = ide.activeEditor!!
        disk.writeElsewhere(cart, "class Cart\n")
        ide.followDisk()
        until(window, "the other text") { editor.code.document.rope.toString() == "class Cart\n" }
        ide.openHistory(cart)
        until(window, "what was here") { ide.past!!.states?.size == 1 && window.shows("before another program changed it") }
        assertEquals(StateEnd.Replaced, ide.past!!.states!!.end(0))
        // A file without any says so.
        ide.openHistory("$root/src/Item.kt")
        until(window, "nothing") { ide.past!!.states?.size == 0 }
        assertTrue(window.shows("Nothing yet. Here is what the file had before each change, for thirty days."))
    }

    @Test
    fun rendersPictures() {
        val out = File("build/editor").apply { mkdirs() }
        changeTwice()
        runBlocking { files.delete(notes) }
        time += 60_000
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) for (phone in listOf(false, true)) {
            host?.dispose()
            val (ide, window) = open(theme, phone, scale = 2f)
            val prefix = if (phone) "history-phone" else "history"
            ide.openHistory(cart)
            until(window, "the texts") { ide.past!!.states != null }
            if (phone) window.screenshot(File(out, "$prefix-list-$name.png"))
            ide.past!!.select(1)
            until(window, "the comparison") { window.shows("+3") }
            pass(window, 600)
            window.screenshot(File(out, "$prefix-$name.png"))
            ide.openHistory(null)
            until(window, "the deleted files") { window.shows("todo.md") }
            pass(window, 600)
            if (phone) window.screenshot(File(out, "$prefix-deleted-$name.png"))
        }
    }
}
