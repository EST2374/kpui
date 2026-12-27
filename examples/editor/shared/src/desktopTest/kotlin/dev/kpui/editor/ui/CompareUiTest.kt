package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.TestDisk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two texts that somebody puts beside each other, over the editors. */
class CompareUiTest {
    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/shop"
    private val cart = "$root/Cart.kt"
    private val clock = VirtualClock()
    private val disk = TestDisk(
        cart to "class Cart {\n    val items = 1\n    val name = \"cart\"\n}\n",
        "$root/Item.kt" to "class Item {\n    val items = 1\n}\n",
        "$root/old/Cart.kt" to "class Cart {\n    val items = 0\n    val name = \"cart\"\n}\n",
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
        until(window, "the file") { ide.activeEditor?.loading == false && window.shows("Item.kt") || phone && ide.activeEditor?.loading == false }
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

    @Test
    fun theClipboardIsComparedWithTheFileOrWhatIsSelected() {
        val (ide, window) = open()
        // As a program on Windows leaves it.
        window.window.clipboardText = "class Cart {\r\n    val items = 2\r\n    val name = \"cart\"\r\n}\r\n"
        window.window.dispatch(CompareWithClipboard)
        until(window, "the comparison") { ide.comparison?.diff != null }
        assertEquals("Clipboard → Cart.kt", ide.comparison!!.title)
        assertTrue(window.shows("+1") && window.shows("−1") && window.shows("Clipboard → Cart.kt"))
        window.window.keyDown(Keys.Escape)
        window.renderFrame()
        assertNull(ide.comparison)
        assertTrue(ide.activeEditor!!.isFocused)
        // What is selected alone.
        val doc = ide.activeEditor!!.code.document
        val line = doc.rope.toString().indexOf("    val items")
        doc.select(line, doc.rope.lineEnd(1))
        window.window.clipboardText = "    val items = 1"
        window.window.dispatch(CompareWithClipboard)
        until(window, "that they are the same") { window.shows("The text is the same") }
        // Another file makes room for itself.
        ide.open("$root/Item.kt")
        window.renderFrame()
        assertNull(ide.comparison)
    }

    @Test
    fun nothingIsComparedWithAnEmptyClipboard() {
        val (ide, window) = open()
        window.window.clipboardText = ""
        window.window.dispatch(CompareWithClipboard)
        window.renderFrame()
        assertNull(ide.comparison)
    }

    @Test
    fun aFileOfTheTreeIsComparedWithTheOneInFront() {
        val (ide, window) = open(Theme.dark(), scale = 2f)
        val row = window.find { it.text == "Item.kt" }.first().bounds.center
        window.window.mouseDown(row.x, row.y, MouseButton.Right)
        window.window.mouseUp(row.x, row.y, MouseButton.Right)
        window.renderFrame()
        window.clickText("Compare with Cart.kt")
        until(window, "the comparison") { ide.comparison?.diff != null }
        assertEquals("Item.kt → Cart.kt", ide.comparison!!.title)
        File("build/editor").apply { mkdirs() }.resolve("compare-dark.png").writeBytes(window.renderPng())
        window.click("closeComparison")
        assertNull(ide.comparison)
        // Where the names are the same the folders are named, and what is typed counts.
        val doc = ide.activeEditor!!.code.document
        doc.replaceRanges(listOf(0 until 0), listOf("// typed\n"))
        ide.compareFiles("$root/old/Cart.kt", cart)
        until(window, "the comparison") { ide.comparison?.diff?.added == 2 }
        assertEquals("old/Cart.kt → Cart.kt", ide.comparison!!.title)
    }

    @Test
    fun onAPhoneItFillsTheScreen() {
        val (ide, window) = open(phone = true, scale = 2f)
        window.window.clipboardText = "class Cart {\n}\n"
        window.window.dispatch(CompareWithClipboard)
        until(window, "the comparison") { ide.comparison?.diff != null }
        assertNotNull(window.boundsOf("ownComparison"))
        File("build/editor").apply { mkdirs() }.resolve("compare-phone-light.png").writeBytes(window.renderPng())
        window.click("closeComparison")
        assertNull(ide.comparison)
    }
}
