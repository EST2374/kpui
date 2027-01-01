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

/** Extract Variable in the IDE: from the keys and the right click, for one place or for all. */
class ExtractUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    private val tea = """
        |package tea
        |
        |fun brew(kitchen: Kitchen) {
        |    val water = kitchen.kettle.boil(4)
        |    pour(kitchen.kettle.size + 1)
        |    if (kitchen.kettle.isEmpty) {
        |        refill()
        |    }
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

    private fun save(window: HeadlessWindow, name: String) = File("build/editor").apply { mkdirs() }.resolve("$name.png").writeBytes(window.renderPng())

    private fun HeadlessWindow.type(text: String) {
        window.textInput(text)
        settle(this)
    }

    private val keys = Modifiers(control = true, alt = true)

    @Test
    fun theKeysAskWhichExpressionAndWhere() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open("/work/tea/Tea.kt", theme)
            val code = ide.activeEditor!!.code
            val doc = code.document
            window.click("code")
            doc.setCaret(tea.indexOf("kettle.boil") + 2)
            window.key("v", keys)
            settle(window, 300)
            assertEquals(listOf("kitchen.kettle", "kitchen.kettle.boil(4)"), code.pickerRows())
            save(window, "extract-$name")
            window.key(Keys.Enter)
            settle(window, 300)
            assertEquals(listOf("Replace this one only", "Replace all 3"), code.pickerRows())
            window.key(Keys.Down)
            window.key(Keys.Enter)
            settle(window, 300)
            assertFalse(code.pickerOpen)
            // What is typed names it everywhere.
            window.type("pot")
            settle(window)
            val made = tea.replace("    val water", "    val kettle = kitchen.kettle\n    val water").replace("= kitchen.kettle.", "= kettle.").replace("(kitchen.kettle.", "(kettle.")
            val named = made.replace("val kettle", "val pot").replace("= kettle.", "= pot.").replace("(kettle.", "(pot.")
            assertEquals(named, doc.rope.toString())
            assertEquals(4, doc.selections.size)
            save(window, "extracted-$name")
            window.key(Keys.Escape)
            assertEquals(1, doc.selections.size)
            while (doc.rope.toString() != made) doc.undo()
            doc.undo()
            assertEquals(tea, doc.rope.toString(), "one step takes it all back")
            window.dispose()
        }
    }

    @Test
    fun theSelectedExpressionFromTheRightClick() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        val from = tea.indexOf("kitchen.kettle.size + 1")
        doc.select(from, from + "kitchen.kettle.size + 1".length)
        code.refresh()
        settle(window)
        val row = window.find { it.text?.contains("size") == true && window.boundsOf("code").contains(it.bounds.center) }.first()
        window.window.mouseDown(row.bounds.center.x, row.bounds.center.y, MouseButton.Right)
        window.window.mouseUp(row.bounds.center.x, row.bounds.center.y, MouseButton.Right)
        settle(window, 300)
        window.clickText("Extract variable…")
        settle(window, 300)
        assertEquals(tea.replace("    pour(kitchen.kettle.size + 1)", "    val value = kitchen.kettle.size + 1\n    pour(value)"), doc.rope.toString())
    }

    @Test
    fun itSaysWhyThereIsNoPlace() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        doc.setCaret(1)
        code.extractVariable()
        settle(window)
        assertTrue(window.shows("No expression here"))
        doc.select(tea.indexOf("kettle.boil"), tea.indexOf("(4)"))
        code.extractVariable()
        settle(window)
        assertTrue(window.shows("Select a whole expression"))
        ide.open("/work/tea/notes.txt")
        settle(window)
        ide.activeEditor!!.code.extractVariable()
        settle(window)
        assertTrue(window.shows("Extract variable does not know this language"))
    }
}
