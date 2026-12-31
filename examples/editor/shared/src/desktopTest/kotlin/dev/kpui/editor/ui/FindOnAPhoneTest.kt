package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.SearchQuery
import dev.kpui.editor.model.TestDisk
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Find in Files on a phone: over the whole screen, and a tap opens a match. */
class FindOnAPhoneTest {
    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/work/shop"
    private val cart = "$root/src/Cart.kt"
    private val item = "$root/src/Item.kt"
    private val clock = VirtualClock()
    private val disk = TestDisk(
        cart to "class Cart(val items: List<Item>) {\n    fun total(): Int = items.sumOf { it.price }\n}\n",
        item to "class Item(val name: String, val price: Int)\n",
        "$root/src/Shop.kt" to "class Shop {\n    fun cheapest(cart: Cart): Item? = cart.items.filter { it.name.isNotBlank() }.minByOrNull { it.price }\n}\n",
    )
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private fun open(theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(disk, root)
        val window = HeadlessWindow(412, 892, scale = scale, clock = clock) { Themed(theme, ide) }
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

    private fun HeadlessWindow.has(key: String) = find { it.key == key }.isNotEmpty()

    private fun HeadlessWindow.save(name: String) {
        renderFrame()
        screenshot(File(File("build/editor").apply { mkdirs() }, "$name.png"))
    }

    private fun found(ide: IdeView, window: HeadlessWindow, text: String) {
        ide.findInFiles(SearchQuery(text))
        until(window, "the matches") { ide.findResult?.query?.text == text && !ide.finding }
    }

    @Test
    fun aTapOnAMatchOpensItsFileThere() {
        val (ide, window) = open()
        window.window.dispatch(FindInFilesAction)
        window.renderFrame()
        assertFalse(window.has("Commands"), "the search has the whole screen")
        found(ide, window, "price")
        assertTrue(window.shows("3 matches in 3 files"))
        window.clickText("Item.kt")
        window.renderFrame()
        assertEquals(BottomTool.Find, ide.bottomTool, "a tap on a file folds it")
        window.clickText("Item.kt")
        window.renderFrame()
        window.click(window.find { it.text?.endsWith("val price: Int)") == true }.single())
        until(window, "the file") { ide.files.activePath == item && ide.activeEditor?.loading == false }
        assertNull(ide.bottomTool)
        assertTrue(window.has("Commands"))
        val doc = ide.activeEditor!!.code.document
        until(window, "the place") { doc.textOf(doc.primary) == "price" }
        // Asked for again it is as it was.
        window.window.dispatch(FindInFilesAction)
        until(window, "the matches again") { window.shows("3 matches in 3 files") }
        window.click("closeFind")
        window.renderFrame()
        assertTrue(window.has("Commands"))
    }

    /** A finger that begins to scroll on a match presses it as well. */
    @Test
    fun scrollingOnAMatchDoesNotOpenIt() {
        val (ide, window) = open()
        ide.openFindInFiles()
        found(ide, window, "price")
        val row = window.find { it.text?.endsWith("val price: Int)") == true }.single().bounds
        val x = row.x + 20f
        val y = row.y + row.height / 2
        window.window.touchDown(0, x, y, 0)
        window.renderFrame()
        for (step in 1..5) window.window.touchMove(0, x, y - step * 12f, step * 16L)
        window.window.touchUp(0, x, y - 60f, 100)
        window.renderFrame()
        assertEquals(BottomTool.Find, ide.bottomTool)
        assertEquals(cart, ide.files.activePath)
        window.window.touchDown(0, x, y, 2000)
        window.window.touchUp(0, x, y, 2060)
        until(window, "the file") { ide.files.activePath == item }
        assertNull(ide.bottomTool)
    }

    @Test
    fun aMatchFarOutInALongLineShows() {
        val (ide, window) = open()
        ide.openFindInFiles()
        found(ide, window, "minBy")
        val row = window.find { it.text?.contains("minBy") == true && it.text?.startsWith("…") == true }.single()
        assertTrue(row.text!!.indexOf("minBy") <= 13, "${row.text}")
    }

    @Test
    fun goToFileLeadsToTheSearchInTheFiles() {
        val (ide, window) = open()
        window.click("Go to file")
        window.settle()
        window.window.textInput("cheapest")
        window.renderFrame()
        window.clickText("Find “cheapest” in files")
        until(window, "the matches") { ide.findResult?.count == 1 && !ide.finding }
        assertEquals(BottomTool.Find, ide.bottomTool)
        assertFalse(ide.goToFileOpen)
    }

    @Test
    fun replacesAndEditsInPlace() {
        val (ide, window) = open()
        window.window.dispatch(ReplaceInFilesAction)
        found(ide, window, "price")
        ide.replaceWith = "cost"
        window.renderFrame()
        window.click("replaceAll")
        until(window, "the new name") { window.shows("Replaced 3 matches in 3 files") }
        found(ide, window, "cost")
        window.click("findEdits")
        until(window, "the places") { ide.findPlaces != null }
        assertNotNull(ide.findPlaces?.places)
    }

    @Test
    fun looksRight() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open(theme, scale = 2f)
            window.click("Go to file")
            window.settle()
            window.window.textInput("pri")
            window.save("find-phone-go-to-file-$name")
            window.clickText("Find “pri” in files")
            until(window, "the matches") { ide.findResult != null && !ide.finding }
            window.save("find-phone-$name")
            ide.openReplaceInFiles()
            found(ide, window, "price")
            ide.replaceWith = "cost"
            window.save("find-phone-replace-$name")
            ide.toggleFindEdits()
            until(window, "the places") { ide.findPlaces != null }
            window.save("find-phone-edits-$name")
            window.dispose()
        }
        host = null
    }
}
