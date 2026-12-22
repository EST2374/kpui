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

/** The popups over the code at the window's edges, at phone width, and what they do to the focus. */
class PopupsUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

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

    private val long = "package a\n\n" + (1..60).joinToString("") { "// line $it\n" } + "class Long {\n    var first: String = \"\"\n    \n}\n"

    private fun project() = MemoryFs(
        "/work/p/src/Long.kt" to long,
        "/work/p/src/Short.kt" to "package a\n\nclass Short {\n    var first: String = \"\"\n    \n}\n",
    )

    private fun open(path: String, width: Int = 1000, height: Int = 560, theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(project(), "/work/p", emptyList())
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
            Thread.sleep(2)
        }
    }

    // The caret on the blank line of the class body, by a click and the keys.
    private fun toBody(ide: IdeView, window: HeadlessWindow): CodeView {
        val code = ide.activeEditor!!.code
        window.click("code")
        window.window.keyDown(Keys.End, Modifiers(control = true))
        window.window.keyDown(Keys.Up, Modifiers.None)
        window.window.keyDown(Keys.Up, Modifiers.None)
        window.window.keyDown(Keys.End, Modifiers.None)
        settle(window)
        assertEquals("    ", code.document.rope.line(code.document.rope.lineOf(code.document.primary.head)))
        return code
    }

    private fun type(window: HeadlessWindow, text: String) {
        for (c in text) {
            window.window.textInput(c.toString())
            settle(window, 20)
        }
    }

    // The row on screen that shows [text].
    private fun rowOf(window: HeadlessWindow, text: String): Rect = window.find { it.text?.contains(text) == true }.single().bounds

    @Test
    fun aNoteThatClosesLeavesTheFocusInTheCode() {
        val (ide, window) = open("/work/p/src/Short.kt")
        val code = ide.activeEditor!!.code
        window.click("code")
        window.window.keyDown(Keys.Home, Modifiers(control = true))
        settle(window)
        // Outside any class Generate has nothing: a note says so, and Escape takes it away.
        window.window.keyDown("insert", Modifiers(alt = true))
        settle(window)
        assertTrue(window.shows("No class here"))
        window.window.keyDown(Keys.Escape, Modifiers.None)
        settle(window)
        assertFalse(window.shows("No class here"))
        // The card was the code's first child but one, and the document's number is 1: closing
        // it once took the focus away, and nothing typed afterwards arrived.
        type(window, "// typed")
        assertTrue(code.document.rope.toString().startsWith("// typedpackage a"), code.document.rope.toString())
        // A note has been read once typing goes on.
        window.window.keyDown("insert", Modifiers(alt = true))
        settle(window)
        assertTrue(window.shows("No class here"))
        type(window, "!")
        settle(window)
        assertFalse(window.shows("No class here"))
        assertTrue(code.document.rope.toString().startsWith("// typed!package a"))
    }

    @Test
    fun aListOnTheLastRowGoesAboveItNotOverIt() {
        // 14 rows fit; the caret's row is the last one in view.
        val (ide, window) = open("/work/p/src/Long.kt", height = 360)
        val code = toBody(ide, window)
        type(window, "val second = fi")
        settle(window, 100)
        assertTrue(code.completionOpen, "first is proposed")
        val row = rowOf(window, "val second = fi")
        val list = window.boundsOf("completion")
        assertTrue(list.y + list.height <= row.y + 4f, "the list $list ends above the row $row")
        // Generate's menu, likewise.
        window.window.keyDown(Keys.Escape, Modifiers.None)
        window.window.keyDown("insert", Modifiers(alt = true))
        settle(window, 200)
        assertTrue(code.pickerOpen)
        val menu = window.boundsOf("generate")
        assertTrue(menu.y + menu.height <= row.y + 4f, "the menu $menu ends above the row $row")
        window.screenshot(File("build/editor").apply { mkdirs() }.resolve("ide-popup-last-row.png"))
    }

    @Test
    fun atPhoneWidthTheListStaysInTheWindow() {
        val (ide, window) = open("/work/p/src/Short.kt", width = 400, height = 760, theme = Theme.dark())
        val code = toBody(ide, window)
        type(window, "val someLongNameThatReachesTheRightEdge = 1; val t = Loc")
        settle(window, 100)
        assertEquals("LocalDate", code.completionChoice)
        val list = window.boundsOf("completion")
        assertTrue(list.x >= 0f && list.x + list.width <= 400f, "the list $list is inside the window")
        window.screenshot(File("build/editor").apply { mkdirs() }.resolve("ide-popup-phone.png"))
    }

    @Test
    fun aPopupMovesWithItsRowWhenAnImportArrivesAbove() {
        // A file too short to scroll: the import pushes the text down, and the menu goes with it.
        val (ide, window) = open("/work/p/src/Short.kt")
        val code = toBody(ide, window)
        type(window, "val f = File(\"x\")")
        if (code.completionOpen) window.window.keyDown(Keys.Escape, Modifiers.None)
        window.window.keyDown("insert", Modifiers(alt = true))
        settle(window, 100)
        assertTrue(code.pickerOpen)
        val rowBefore = rowOf(window, "val f = File").y
        val menuBefore = window.boundsOf("generate").y
        settle(window, 600)
        assertTrue(code.document.rope.toString().startsWith("package a\n\nimport java.io.File\n\nclass Short"), code.document.rope.toString())
        val moved = rowOf(window, "val f = File").y - rowBefore
        assertTrue(moved > 0f, "the text went down by the import and its blank line")
        assertEquals(menuBefore + moved, window.boundsOf("generate").y, "and the menu with it")
    }
}
