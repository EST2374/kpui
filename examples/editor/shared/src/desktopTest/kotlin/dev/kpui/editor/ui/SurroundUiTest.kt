package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Surround With in the IDE: from the keys, the right click and through the gaps. */
class SurroundUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    private val tea = """
        |package tea
        |
        |fun brew(cups: List<Cup>) {
        |    val water = kettle.boil(cups.size)
        |    for (cup in cups) {
        |        cup.fill(water)
        |        cup.steep(minutes = 4)
        |    }
        |    serve(cups)
        |}
        |
    """.trimMargin()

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

    private fun open(path: String, theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 900, height: Int = 520): Pair<IdeView, HeadlessWindow> {
        val files = MemoryFs("/work/tea/Tea.kt" to tea, "/work/tea/notes.txt" to "water\n")
        val ide = IdeView(files, "/work/tea", emptyList())
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open(path)
        settle(window)
        return ide to window
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun settle(window: HeadlessWindow, millis: Long = 80) {
        repeat((millis / 10).toInt()) {
            clock.advance(10)
            window.renderFrame()
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun HeadlessWindow.type(text: String) {
        window.textInput(text)
        settle(this)
    }

    private val keys = Modifiers(control = true, alt = true)

    @Test
    fun theKeysPutATryAroundTheLoopTheCaretIsIn() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        doc.toggleBookmark(5)
        window.click("code")
        doc.setCaret(tea.indexOf("for (cup"))
        window.key("t", keys)
        settle(window)
        assertTrue(window.shows("Surround with") && window.shows("try / catch"))
        assertEquals(4 to 7, doc.rope.lineOf(doc.primary.start) to doc.rope.lineOf(doc.primary.end), "the whole loop is meant, and shown so")
        code.pickRow(code.pickerRows().indexOf("try / catch"))
        settle(window, 300)
        val tried = tea.replace(
            "    for (cup in cups) {\n        cup.fill(water)\n        cup.steep(minutes = 4)\n    }\n",
            "    try {\n        for (cup in cups) {\n            cup.fill(water)\n            cup.steep(minutes = 4)\n        }\n    } catch (e: Exception) {\n        \n    }\n",
        )
        assertEquals(tried, doc.rope.toString())
        assertEquals("Exception", doc.textOf(doc.primary))
        assertEquals(listOf(6), doc.bookmarks, "a bookmark stays with its line")
        window.type("IOException")
        window.key(Keys.Tab)
        window.type("log(e)")
        settle(window)
        assertTrue("    } catch (e: IOException) {\n        log(e)\n    }\n    serve(cups)\n" in doc.rope.toString(), doc.rope.toString())
        assertFalse(code.inTemplate)
        while (doc.rope.toString() != tried) doc.undo()
        doc.undo()
        assertEquals(tea, doc.rope.toString(), "one step takes it all back")
    }

    @Test
    fun theSelectedLinesFromTheRightClick() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        // From inside the first line to inside the second.
        doc.select(tea.indexOf("water)"), tea.indexOf("(minutes"))
        code.refresh()
        settle(window)
        val row = window.find { it.text?.contains("cup.fill") == true && window.boundsOf("code").contains(it.bounds.center) }.first()
        val at = Point(row.bounds.x + row.bounds.width - 6f, row.bounds.center.y)
        window.window.mouseDown(at.x, at.y, MouseButton.Right)
        window.window.mouseUp(at.x, at.y, MouseButton.Right)
        settle(window, 300)
        assertTrue(window.shows("Ctrl+Alt+T"))
        window.clickText("Surround with…")
        settle(window, 300)
        window.key(Keys.Enter)
        settle(window, 300)
        window.type("cup.isClean")
        settle(window)
        assertEquals(
            tea.replace("        cup.fill(water)\n        cup.steep(minutes = 4)\n", "        if (cup.isClean) {\n            cup.fill(water)\n            cup.steep(minutes = 4)\n        }\n"),
            doc.rope.toString(),
        )
        assertTrue(code.inTemplate)
    }

    @Test
    fun whereThereIsNothingToSurround() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        code.document.setCaret(tea.indexOf("\n\n") + 1)
        code.showSurroundWith()
        settle(window)
        assertFalse(code.pickerOpen)
        assertTrue(window.shows("No code here to surround"))
        ide.open("/work/tea/notes.txt")
        settle(window)
        ide.activeEditor!!.code.showSurroundWith()
        settle(window)
        assertFalse(ide.activeEditor!!.code.pickerOpen)
        assertEquals("water\n", ide.activeEditor!!.code.document.rope.toString())
    }

    @Test
    fun theKeysTakeTheLoopAwayAgain() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        doc.toggleBookmark(5)
        window.click("code")
        doc.setCaret(tea.indexOf("steep"))
        window.key(Keys.Delete, Modifiers(control = true, shift = true))
        settle(window, 300)
        assertEquals(tea, doc.rope.toString())
        assertEquals(listOf("Unwrap for (cup in cups)"), code.pickerRows())
        window.key(Keys.Enter)
        settle(window, 300)
        val bare = tea.replace("    for (cup in cups) {\n        cup.fill(water)\n        cup.steep(minutes = 4)\n    }\n", "    cup.fill(water)\n    cup.steep(minutes = 4)\n")
        assertEquals(bare, doc.rope.toString())
        assertEquals(bare.indexOf("steep"), doc.primary.head, "the caret stays with its word")
        assertEquals(listOf(4), doc.bookmarks)
        doc.undo()
        assertEquals(tea, doc.rope.toString(), "one step takes it all back")
        doc.setCaret(tea.indexOf("serve"))
        window.key(Keys.Delete, Modifiers(control = true, shift = true))
        settle(window)
        assertFalse(code.pickerOpen)
        assertTrue(window.shows("Nothing to unwrap here"))
        assertEquals(tea, doc.rope.toString())
    }

    @Test
    fun theRightClickOffersItOnlyWhereThereIsSomething() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        for ((place, isThere) in listOf("cup.fill" to true, "serve" to false)) {
            code.document.setCaret(tea.indexOf(place))
            code.refresh()
            settle(window)
            val row = window.find { it.text?.contains(place) == true && window.boundsOf("code").contains(it.bounds.center) }.first()
            window.window.mouseDown(row.bounds.x + row.bounds.width - 6f, row.bounds.center.y, MouseButton.Right)
            window.window.mouseUp(row.bounds.x + row.bounds.width - 6f, row.bounds.center.y, MouseButton.Right)
            settle(window, 300)
            assertTrue(window.shows("Surround with…"))
            assertEquals(isThere, window.shows("Unwrap or remove…"), place)
            window.key(Keys.Escape)
            settle(window, 300)
        }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open("/work/tea/Tea.kt", theme, scale = 2f)
            val code = ide.activeEditor!!.code
            code.document.setCaret(tea.indexOf("for (cup"))
            code.showSurroundWith()
            settle(window, 400)
            window.screenshot(File(out, "surround-$name.png"))
            code.pickRow(code.pickerRows().indexOf("try / catch"))
            settle(window, 400)
            window.screenshot(File(out, "surround-after-$name.png"))
            code.document.setCaret(code.document.rope.toString().indexOf("cup.fill"))
            code.showUnwrap()
            settle(window, 400)
            window.screenshot(File(out, "unwrap-$name.png"))
            window.dispose()
        }
        host = null
    }
}
