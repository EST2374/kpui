package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.MemoryFs
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** F11 and the list of bookmarks. Pictures go to `build/editor/`. */
class BookmarksUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val out = File("build/editor").apply { mkdirs() }
    private val cart = "/work/p/src/Cart.kt"
    private val main = "/work/p/src/Main.kt"
    private val fs = MemoryFs(
        cart to "package shop\n\nclass Cart {\n    val items = ArrayList<String>()\n\n    fun add(item: String) {\n        items.add(item)\n    }\n\n    fun total(): Int = items.size\n}\n",
        main to "package shop\n\nfun main() {\n    val cart = Cart()\n    cart.add(\"tea\")\n    println(cart.total())\n}\n",
    )

    @BeforeTest
    fun setUp() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun open(ide: IdeView, width: Int = 1000, height: Int = 560, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        host?.dispose()
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        return window
    }

    private fun settle(window: HeadlessWindow, millis: Long = 300) {
        repeat((millis / 10).toInt()) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun key(window: HeadlessWindow, key: String, shift: Boolean = false) {
        window.window.keyDown(key, Modifiers(shift = shift))
        settle(window)
    }

    private fun IdeView.marked(): List<String> = bookmarks().map { "${it.path.substringAfterLast('/')}:${it.mark.line + 1} ${it.mark.text}" }

    private fun mark(ide: IdeView, window: HeadlessWindow, path: String, line: Int) {
        ide.open(path)
        settle(window)
        window.click("code")
        ide.activeEditor!!.code.goToLine(line - 1, 0)
        settle(window)
        key(window, "f11")
    }

    @Test
    fun f11MarksTheLineAndTheListGoesThere() {
        val ide = IdeView(fs, "/work/p", emptyList())
        val window = open(ide)
        mark(ide, window, cart, 10)
        mark(ide, window, main, 5)
        assertEquals(listOf("Cart.kt:10 fun total(): Int = items.size", "Main.kt:5 cart.add(\"tea\")"), ide.marked())

        // A closed file keeps its marks.
        ide.open(cart)
        settle(window)
        ide.close(ide.files.active)
        settle(window)
        window.click("code")
        key(window, "f11", shift = true)
        assertTrue(ide.bookmarksOpen && window.shows("fun total(): Int = items.size") && window.shows("Main.kt:5"))
        for (c in "total") window.window.textInput(c.toString())
        settle(window)
        assertFalse(window.shows("Main.kt:5"))
        key(window, Keys.Enter)
        assertFalse(ide.bookmarksOpen)
        assertEquals(cart, ide.files.activePath)
        val doc = ide.activeEditor!!.code.document
        assertEquals(9, doc.rope.lineOf(doc.primary.head))
        assertEquals(listOf(9), doc.bookmarks)
        assertTrue(ide.goBack())
        assertEquals(main, ide.files.activePath)
    }

    @Test
    fun aMarkIsTakenAwayInTheListInTheMenuAndWithTheKey() {
        val ide = IdeView(fs, "/work/p", emptyList())
        val window = open(ide)
        mark(ide, window, cart, 3)
        mark(ide, window, cart, 4)
        mark(ide, window, main, 5)
        mark(ide, window, main, 6)
        key(window, "f11")
        assertEquals(3, ide.marked().size)
        key(window, "f11", shift = true)
        key(window, Keys.Down)
        key(window, Keys.Delete)
        assertEquals(listOf("Cart.kt:4 val items = ArrayList<String>()", "Main.kt:5 cart.add(\"tea\")"), ide.marked())
        assertTrue(ide.bookmarksOpen)
        // The next one has the focus now.
        key(window, Keys.Delete)
        assertEquals(listOf("Main.kt:5 cart.add(\"tea\")"), ide.marked())
        key(window, Keys.Escape)
        val code = ide.activeEditor!!.code
        code.goToLine(4, 0)
        settle(window)
        val press = window.find { it.text?.contains("cart.add") == true }.first().bounds.center
        window.window.mouseDown(press.x, press.y, MouseButton.Right)
        window.window.mouseUp(press.x, press.y, MouseButton.Right)
        settle(window)
        window.clickText("Remove bookmark")
        settle(window)
        assertEquals(emptyList(), ide.marked())
        key(window, "f11", shift = true)
        assertTrue(window.shows("No line is marked yet. F11 marks the line of the caret"))
    }

    @Test
    fun marksOutliveARestartAndFollowTheirFile() {
        val ide = IdeView(fs, "/work/p", emptyList())
        var window = open(ide)
        mark(ide, window, cart, 10)
        mark(ide, window, main, 5)
        ide.close(ide.files.paths.indexOf(cart))
        settle(window)
        val session = IdeSession.decode(ide.session().encode())!!

        val again = IdeView(fs, "/work/p", emptyList())
        window = open(again)
        again.restore(session)
        // Before the files are read as well.
        assertEquals(ide.marked(), again.marked())
        settle(window)
        assertEquals(ide.marked(), again.marked())
        // The closed file changed meanwhile: its line is found by what it says.
        kotlinx.coroutines.runBlocking { fs.write(cart, "// new\n\n" + fs.read(cart)) }
        again.goTo(again.bookmarks().first())
        settle(window)
        val doc = again.activeEditor!!.code.document
        assertEquals(listOf(11), doc.bookmarks)
        assertEquals(11, doc.rope.lineOf(doc.primary.head))
    }

    @Test
    fun pictures() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val ide = IdeView(fs, "/work/p", emptyList())
            val window = open(ide, theme = theme, scale = 2f)
            mark(ide, window, cart, 4)
            mark(ide, window, cart, 10)
            mark(ide, window, main, 5)
            ide.open(cart)
            settle(window)
            window.screenshot(File(out, "ide-bookmarks-gutter-$name.png"))
            ide.openBookmarks()
            settle(window)
            window.screenshot(File(out, "ide-bookmarks-$name.png"))
        }
        val ide = IdeView(fs, "/work/p", emptyList())
        val window = open(ide, 390, 700, scale = 2f)
        mark(ide, window, cart, 4)
        mark(ide, window, main, 5)
        ide.openBookmarks()
        settle(window)
        window.screenshot(File(out, "ide-bookmarks-phone.png"))
    }
}
