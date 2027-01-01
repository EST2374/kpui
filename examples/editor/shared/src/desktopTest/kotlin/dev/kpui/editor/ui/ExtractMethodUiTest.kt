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

/** Extract Method in the IDE: from the keys and the menus, with a name in two places and the types that nobody knows. */
class ExtractMethodUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    private val tea = """
        |package tea
        |
        |class Kitchen(private val shelf: Shelf) {
        |    fun brew(cups: Int): Int {
        |        val pot = shelf.pot()
        |        val spoon = somewhere.spoon
        |        var water = 0
        |        for (cup in 1..cups) {
        |            water += pot.size
        |            spoon.stir()
        |        }
        |        return water + pot.size
        |    }
        |}
        |
    """.trimMargin()

    private val loop = "        for (cup in 1..cups) {\n            water += pot.size\n            spoon.stir()\n        }\n"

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

    private fun open(path: String, theme: Theme = Theme.light()): Pair<IdeView, HeadlessWindow> {
        val files = MemoryFs("/work/tea/Tea.kt" to tea, "/work/tea/Shelf.kt" to "package tea\n\nclass Pot(val size: Int)\n\nclass Shelf {\n    fun pot(): Pot = Pot(4)\n}\n", "/work/tea/notes.txt" to "water\n")
        val ide = IdeView(files, "/work/tea", emptyList())
        val window = HeadlessWindow(900, 620, clock = clock) { Themed(theme, ide) }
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

    // The project's files are read on other threads.
    private fun waitFor(window: HeadlessWindow, done: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!done()) {
            assertTrue(System.nanoTime() < until, "it did not come")
            Thread.sleep(5)
            settle(window, 20)
        }
        settle(window, 300)
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun save(window: HeadlessWindow, name: String) = File("build/editor").apply { mkdirs() }.resolve("$name.png").writeBytes(window.renderPng())

    private val keys = Modifiers(control = true, alt = true)

    private fun result(name: String, spoon: String) = tea.replace(loop, "        water = $name(cups, water, pot, spoon)\n").removeSuffix("}\n") +
        "\n    private fun $name(cups: Int, water: Int, pot: Pot, spoon: $spoon): Int {\n        var water = water\n$loop        return water\n    }\n}\n"

    @Test
    fun theNameIsTypedInBothPlacesAndTabGoesOnToTheType() {
        for ((theme, look) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (ide, window) = open("/work/tea/Tea.kt", look)
            val code = ide.activeEditor!!.code
            val doc = code.document
            window.click("code")
            val from = tea.indexOf(loop)
            doc.select(from, from + loop.length)
            window.key("m", keys)
            waitFor(window) { doc.rope.toString() != tea }
            assertEquals(result("getWater", "Any"), doc.rope.toString(), "the project knows the pot, and nobody the spoon")
            assertEquals(2, doc.selections.size)
            save(window, "extract-method-$theme")
            window.type("fill")
            assertEquals(result("fill", "Any"), doc.rope.toString())
            window.key(Keys.Tab)
            assertEquals("Any", doc.rope.substring(doc.primary.start, doc.primary.end))
            assertEquals(1, doc.selections.size)
            window.type("Spoon")
            window.key(Keys.Escape)
            save(window, "extract-method-type-$theme")
            window.key(Keys.Tab)
            assertEquals(result("fill", "Spoon"), doc.rope.toString().replace("Spoon    ", "Spoon"))
            window.dispose()
        }
    }

    @Test
    fun enterEndsTheNameAndTheCaretStandsBehindTheCall() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val doc = ide.activeEditor!!.code.document
        window.click("code")
        val from = tea.indexOf("        return water + ")
        doc.select(tea.indexOf("water + "), tea.indexOf("water + ") + "water + pot.size".length)
        window.key("m", keys)
        waitFor(window) { doc.rope.toString() != tea }
        window.type("all")
        window.key(Keys.Enter)
        assertEquals(1, doc.selections.size)
        assertTrue(doc.rope.toString().startsWith("        return all(water, pot)\n", from), doc.rope.toString())
        assertEquals(from + "        return all(water, pot)".length, doc.primary.head)
        assertTrue("    private fun all(water: Int, pot: Pot) = water + pot.size\n" in doc.rope.toString())
        // Enter is itself again.
        window.key(Keys.Enter)
        assertTrue("return all(water, pot)\n        \n" in doc.rope.toString())
    }

    @Test
    fun oneStepTakesItBackAndEscapeLeavesOneCaret() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val doc = ide.activeEditor!!.code.document
        window.click("code")
        val from = tea.indexOf(loop)
        doc.select(from, from + loop.length)
        window.key("m", keys)
        waitFor(window) { doc.rope.toString() != tea }
        window.key(Keys.Escape)
        assertEquals(1, doc.selections.size)
        assertFalse(ide.activeEditor!!.code.inTemplate)
        doc.undo()
        assertEquals(tea, doc.rope.toString())
    }

    @Test
    fun withoutASelectionItAsksWhichExpression() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        window.click("code")
        doc.setCaret(tea.indexOf("size\n    }") + 2)
        window.key("m", keys)
        settle(window, 300)
        assertEquals(listOf("pot.size", "water + pot.size"), code.pickerRows())
        window.key(Keys.Down)
        window.key(Keys.Enter)
        waitFor(window) { doc.rope.toString() != tea }
        assertTrue("        return getSize(water, pot)\n" in doc.rope.toString())
        assertTrue("    private fun getSize(water: Int, pot: Pot) = water + pot.size\n" in doc.rope.toString())
    }

    @Test
    fun itSaysWhyThereIsNoMethod() {
        val (ide, window) = open("/work/tea/Tea.kt")
        val code = ide.activeEditor!!.code
        val doc = code.document
        doc.setCaret(1)
        code.extractMethod()
        settle(window)
        assertTrue(window.shows("No expression here"))
        doc.select(tea.indexOf("water += "), tea.indexOf("        return"))
        code.extractMethod()
        settle(window)
        assertTrue(window.shows("Select whole statements or a whole expression"))
        ide.open("/work/tea/notes.txt")
        settle(window)
        ide.activeEditor!!.code.extractMethod()
        settle(window)
        assertTrue(window.shows("Extract method does not know this language"))
    }
}
