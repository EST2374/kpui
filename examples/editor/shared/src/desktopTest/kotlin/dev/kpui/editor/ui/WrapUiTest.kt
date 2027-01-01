package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import dev.kpui.editor.model.Motion
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Long lines that go on below: as they show, under the mouse, in the menu and in the settings. */
class WrapUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    private val long = "A kettle that boils too long loses the air in its water, and the tea tastes flat; so it is filled anew for every pot, which nobody likes to do."
    private val notes = "# Tea\n\n$long\n\n- $long\n  - $long\n\n" + (1..60).joinToString("\n") { "Line $it" } + "\n"
    private val code = "fun brew() {\n    pour(\"$long\")\n}\n"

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

    private fun open(path: String, theme: Theme = Theme.light(), width: Int = 900, height: Int = 520): Pair<IdeView, HeadlessWindow> {
        val files = MemoryFs("/work/tea/notes.txt" to notes, "/work/tea/Tea.kt" to code)
        val ide = IdeView(files, "/work/tea", emptyList())
        val window = HeadlessWindow(width, height, clock = clock) { Themed(theme, ide) }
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

    private fun save(window: HeadlessWindow, name: String) = File("build/editor").apply { mkdirs() }.resolve("$name.png").writeBytes(window.renderPng())

    @Test
    fun textWrapsAndCodeDoesNot() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open("/work/tea/notes.txt", theme)
            val view = ide.activeEditor!!.code
            val doc = view.document
            assertTrue(doc.wrapWidth in 60..90, "${doc.wrapWidth}")
            assertTrue(doc.rowCount > doc.rope.lineCount + 2)
            assertEquals(0f, view.scroll.maxScrollX)
            window.click("code")
            doc.select(notes.indexOf("kettle", 200) - 4, notes.indexOf("tastes", 200) + 6)
            view.refresh()
            settle(window)
            save(window, "wrap-$name")
            window.dispose()
        }
        val (ide, _) = open("/work/tea/Tea.kt")
        assertEquals(0, ide.activeEditor!!.code.document.wrapWidth)
        assertTrue(ide.activeEditor!!.code.scroll.maxScrollX > 0f)
    }

    @Test
    fun aClickMeetsTheLetterUnderIt() {
        val (ide, window) = open("/work/tea/notes.txt")
        val view = ide.activeEditor!!.code
        val doc = view.document
        val area = window.boundsOf("code")
        window.click("code")
        for (row in 2..8) {
            for (column in listOf(4, 20, 41)) {
                val at = doc.offsetAtRowColumn(row, column)
                doc.setCaret(at)
                view.refresh()
                settle(window, 20)
                val caret = window.window.imeCursorRect!!
                doc.setCaret(0)
                window.window.mouseDown(caret.x + 1f, caret.center.y)
                window.window.mouseUp(caret.x + 1f, caret.center.y)
                assertEquals(at, doc.primary.head, "row $row, column $column")
                assertTrue(caret.y >= area.y + row * view.lineHeight - 1f && caret.y < area.y + (row + 1) * view.lineHeight)
            }
        }
    }

    @Test
    fun anotherWidthKeepsTheTopInView() {
        val (ide, window) = open("/work/tea/notes.txt")
        val view = ide.activeEditor!!.code
        val doc = view.document
        view.scroll.scrollToY(doc.rowOf(notes.indexOf("Line 20")) * view.lineHeight)
        settle(window)
        val before = doc.wrapWidth
        window.resize(700, 520)
        settle(window)
        assertTrue(doc.wrapWidth < before)
        assertEquals(doc.rowOf(notes.indexOf("Line 20")) * view.lineHeight, view.scroll.scrollY)
    }

    @Test
    fun theMenuAndTheSettingsTurnItOnAndOff() {
        val (ide, window) = open("/work/tea/Tea.kt", width = 700)
        val view = ide.activeEditor!!.code
        val doc = view.document
        window.click("code")
        view.scroll.scrollTo(200f, 0f)
        window.window.dispatch(EditAction(EditCommand.SoftWrap))
        settle(window)
        assertTrue(doc.wrapWidth > 0)
        assertEquals(0f, view.scroll.scrollX)
        assertEquals(0f, view.scroll.maxScrollX)
        assertTrue(doc.rowText(2).startsWith("    ") && doc.rowText(2)[4] != ' ', "as far in as the line begins")
        save(window, "wrap-code")
        // The number of the line is there once.
        assertEquals(1, window.find { it.text == "2" }.size)
        // Another setting does not take it back.
        ide.changeSettings(ide.settings.zoom(1))
        settle(window)
        assertTrue(view.softWrap)
        window.window.dispatch(EditAction(EditCommand.SoftWrap))
        settle(window)
        assertEquals(0, doc.wrapWidth)
        ide.changeSettings(ide.settings.copy(wrapCode = true))
        settle(window)
        assertTrue(doc.wrapWidth > 0)
        doc.setCaret(code.indexOf("too long"))
        doc.move(Motion.LineEnd)
        assertFalse(doc.primary.head == code.indexOf("\n", 20))
        ide.changeSettings(ide.settings.copy(wrapCode = false))
        settle(window)
        assertFalse(view.softWrap)
    }
}
