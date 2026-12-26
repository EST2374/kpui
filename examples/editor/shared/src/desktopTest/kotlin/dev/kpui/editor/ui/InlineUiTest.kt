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

/** Inline Variable in the IDE: from the keys and the right click, for one place or for all. */
class InlineUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    private val tea = """
        |package tea
        |
        |fun brew(kitchen: Kitchen) {
        |    val kettle = kitchen.kettle
        |    val water = kettle.boil(4)
        |    pour(water, kettle.size)
        |    if (water.isHot) serve(kettle)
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

    private val keys = Modifiers(control = true, alt = true)

    @Test
    fun theKeysPutTheValueInItsPlaces() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        window.click("code")
        // In the declaration nothing needs to be asked.
        doc.setCaret(tea.indexOf("kettle ="))
        window.key("n", keys)
        assertFalse(code.pickerOpen)
        val all = tea.replace("    val kettle = kitchen.kettle\n", "").replace("= kettle", "= kitchen.kettle").replace(", kettle", ", kitchen.kettle").replace("(kettle", "(kitchen.kettle")
        assertEquals(all, doc.rope.toString())
        doc.undo()
        assertEquals(tea, doc.rope.toString(), "one step takes it all back")
        doc.setCaret(tea.indexOf("kettle.size"))
        window.key("n", keys)
        assertEquals(listOf("This one only", "All 3, and remove the variable"), code.pickerRows())
        window.key(Keys.Enter)
        assertEquals(tea.replace("kettle.size", "kitchen.kettle.size"), doc.rope.toString())
    }

    @Test
    fun aCallThatWouldBeMadeTwiceIsSaidFirst() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open("/work/tea/Tea.kt", theme)
            val code = ide.activeEditor!!.code
            val doc = code.document
            window.click("code")
            doc.setCaret(tea.indexOf("water,") + 2)
            window.key("n", keys)
            settle(window, 300)
            assertTrue(window.shows("Each place works out water again"))
            save(window, "inline-$name")
            window.key(Keys.Escape)
            doc.setCaret(tea.indexOf("water ="))
            window.key("n", keys)
            assertEquals(listOf("All 2, and remove the variable"), code.pickerRows())
            assertEquals(tea, doc.rope.toString())
            window.key(Keys.Enter)
            assertEquals(tea.replace("    val water = kettle.boil(4)\n", "").replace("(water", "(kettle.boil(4)"), doc.rope.toString())
            window.dispose()
        }
    }

    @Test
    fun fromTheRightClickAndWhyNot() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        doc.setCaret(tea.indexOf("kitchen.kettle") + 2)
        code.inlineVariable()
        settle(window)
        assertTrue(window.shows("No local variable here"))
        doc.setCaret(tea.indexOf("kettle ="))
        code.refresh()
        settle(window)
        val row = window.find { it.text == "    val kettle = kitchen.kettle" }.first()
        val x = row.bounds.x + row.bounds.width * 0.4f
        window.window.mouseDown(x, row.bounds.center.y, MouseButton.Right)
        window.window.mouseUp(x, row.bounds.center.y, MouseButton.Right)
        settle(window, 300)
        window.clickText("Inline variable")
        settle(window, 300)
        assertFalse("val kettle" in doc.rope.toString())
        ide.open("/work/tea/notes.txt")
        settle(window)
        ide.activeEditor!!.code.inlineVariable()
        settle(window)
        assertTrue(window.shows("Inline variable does not know this language"))
    }
}
