package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The matches of Find in Files edited in the tool window. Pictures go to `build/editor/`. */
class PlacesEditorTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @BeforeTest
    fun checkStaleReads() {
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

    private val app = "/work/kpui/src/App.kt"
    private val util = "/work/kpui/src/Util.kt"
    private val notes = "/work/kpui/notes.txt"

    private val fs = MemoryFs(
        app to "package demo\n\n/** Says hello. */\nfun main() {\n    val name = \"World\"\n    println(greeting(name))\n}\n",
        util to "package demo\n\n// Everything about greeting\nfun greeting(name: String): String {\n    return \"Hello, \$name\"\n}\n\nfun other() = 1\nfun more() = 2\nfun last() = 3\nval all = greeting(\"all\")\n",
        notes to "First\r\nA greeting is short\r\nLast\r\n",
    )

    private fun text(path: String): String = runBlocking { fs.read(path) }

    private fun open(ide: IdeView, theme: Theme = Theme.light(), width: Int = 1000): HeadlessWindow {
        val window = HeadlessWindow(width, 700, scale = 2f, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        return window
    }

    private fun settle(window: HeadlessWindow, until: () -> Boolean = { true }) {
        var times = 0
        while (times < 6 || !until() && times < 500) {
            window.advance(10)
            window.renderFrame()
            Thread.sleep(2)
            times++
        }
        assertTrue(until())
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        renderFrame()
    }

    private val ctrl = Modifiers(control = true)

    // Finds "greeting" and goes on to edit what was found.
    private fun edit(ide: IdeView, window: HeadlessWindow): CodeView {
        ide.openFindInFiles()
        settle(window)
        for (c in "greeting") window.window.textInput("$c")
        settle(window) { ide.findResult != null && !ide.finding }
        window.click("findEdits")
        settle(window) { ide.findPlaces?.places != null }
        return ide.findPlaces!!.code
    }

    private fun CodeView.caret(before: String) {
        val at = document.rope.toString().indexOf(before)
        assertTrue(at >= 0, before)
        document.setCaret(at)
        refresh()
    }

    @Test
    fun whatIsTypedIsSavedInItsFile() {
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        val code = edit(ide, window)
        window.screenshot(File(File("build/editor").apply { mkdirs() }, "find-edit-in-place.png"))
        assertEquals(
            "notes.txt\nFirst\nA greeting is short\nLast\nsrc/App.kt\nfun main() {\n    val name = \"World\"\n    println(greeting(name))\n}\n" +
                "src/Util.kt\npackage demo\n\n// Everything about greeting\nfun greeting(name: String): String {\n    return \"Hello, \$name\"\n}\n" +
                "⋯\nfun more() = 2\nfun last() = 3\nval all = greeting(\"all\")",
            code.document.rope.toString(),
        )
        assertTrue(code.isFocused, "the text has the focus at once")
        code.caret("greeting is")
        window.window.textInput("nice ")
        code.caret("last()")
        window.window.textInput("very")
        settle(window) { "nice" in text(notes) && "verylast" in text(util) }
        assertEquals("First\r\nA nice greeting is short\r\nLast\r\n", text(notes))
        assertTrue("fun verylast() = 3\n" in text(util))
        // No tab came for them.
        assertEquals(emptyList(), ide.files.paths)
        window.key("z", ctrl)
        settle(window) { "verylast" !in text(util) }
        // The list comes back, and the editors that were only there for the text go.
        window.click("findEdits")
        settle(window) { ide.editorOf(util) == null && ide.editorOf(notes) == null }
        assertNull(ide.findPlaces)
        assertEquals("First\r\nA nice greeting is short\r\nLast\r\n", text(notes))
    }

    @Test
    fun severalCaretsRenameInAllFiles() {
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        val code = edit(ide, window)
        code.caret("greeting is")
        code.document.selectRanges(Regex("greeting").findAll(code.document.rope.toString()).map { it.range }.toList())
        code.refresh()
        for (c in "salute") window.window.textInput("$c")
        settle(window) { listOf(app, util, notes).all { "salute" in text(it) } }
        for (path in listOf(app, util, notes)) assertTrue("greeting" !in text(path), path)
        // The commands go where the focus is.
        window.key("l", Modifiers(control = true, alt = true))
        assertTrue(window.shows("This needs the whole file, which Ctrl+B opens"))
        window.key("d", ctrl)
        assertTrue("A salute is short\nA salute is short" in code.document.rope.toString())
    }

    @Test
    fun anOpenFileAndItsPlaceAreTheSameText() {
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        ide.open(util)
        settle(window) { ide.editorOf(util)?.loading == false }
        val file = ide.editorOf(util)!!.code
        file.document.setCaret(0)
        file.refresh()
        val code = edit(ide, window)
        code.caret("last()")
        window.window.textInput("a")
        window.window.textInput("b")
        window.renderFrame()
        assertTrue("fun ablast() = 3" in file.document.rope.toString())
        // What was typed without a pause is one step there too.
        file.document.undo()
        file.refresh()
        assertTrue("fun last() = 3" in code.document.rope.toString())
        // Typing in the file shows in the place, whose line numbers go along.
        file.document.setCaret(0)
        file.document.type("// new\n")
        file.document.setCaret(file.document.rope.toString().indexOf("more()"))
        file.document.type("much")
        file.refresh()
        settle(window)
        val rope = code.document.rope
        assertTrue("fun muchmore() = 2" in rope.toString())
        assertEquals(9, code.excerpts!!.sourceLine(rope.lineOf(rope.toString().indexOf("muchmore"))))
        // Going to the file from its place: Ctrl+B, or a click on its name.
        code.caret("much")
        code.focus.focus()
        window.renderFrame()
        ide.open(app)
        settle(window)
        code.focus.focus()
        window.renderFrame()
        window.key("b", ctrl)
        settle(window)
        assertEquals(util, ide.files.activePath)
        assertEquals(file.document.rope.toString().indexOf("muchmore"), file.document.primary.head)
    }

    @Test
    fun anotherProgramsChangeComesIn() {
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide)
        val code = edit(ide, window)
        // The file is another one by the time its editor reads it.
        runBlocking { fs.write(notes, "Zero\r\nFirst\r\nA greeting is short\r\nEnd\r\n") }
        code.caret("greeting is")
        window.window.textInput("x")
        settle(window) { "End" in code.document.rope.toString() }
        assertTrue("First\nA greeting is short\nEnd" in code.document.rope.toString())
        assertNotNull(ide.editorOf(notes))
        code.caret("greeting is")
        window.window.textInput("y")
        settle(window) { "y" in text(notes) }
        assertEquals("Zero\r\nFirst\r\nA ygreeting is short\r\nEnd\r\n", text(notes))
    }

    @Test
    fun aNarrowWindowShowsItInTheDark() {
        val ide = IdeView(fs, "/work/kpui")
        val window = open(ide, Theme.dark(), width = 760)
        edit(ide, window)
        window.screenshot(File(File("build/editor").apply { mkdirs() }, "find-edit-in-place-dark.png"))
    }
}
