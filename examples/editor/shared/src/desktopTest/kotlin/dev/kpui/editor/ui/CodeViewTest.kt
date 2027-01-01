package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The viewer of stage E0 with Skia's text: what it shows, that a large file stays cheap, and
 * pictures of it in `build/editor/` (light, dark and at a phone's width) to look at.
 */
class CodeViewTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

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

    private fun open(editor: EditorView, width: Int = 900, height: Int = 600, theme: Theme = Theme.light()): HeadlessWindow =
        HeadlessWindow(width, height) { Themed(theme, editor) }.also { host = it }

    @Test
    fun showsTheFileWithLineNumbers() {
        val editor = EditorView()
        editor.show("Sample.kt", SampleCode.kotlin)
        val window = open(editor)
        window.renderFrame()
        assertTrue(window.shows("Sample.kt"))
        assertTrue(window.shows("${SampleCode.kotlin.lines().size} lines"))
        assertTrue(window.shows("1"))
        assertTrue(window.shows("package "))
        assertTrue(window.shows("Notebook"))
    }

    @Test
    fun aHundredThousandLinesOpenFastAndScrollToTheEnd() {
        val text = SampleCode.lines(100_000)
        val editor = EditorView()
        val window = open(editor)
        window.renderFrame()
        // Warm up the text system, so that the time below is the editor's and not Skia's start.
        editor.show("Warm.kt", SampleCode.kotlin)
        window.renderFrame()

        val started = System.nanoTime()
        editor.show("Large.kt", text)
        window.renderFrame()
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue(window.shows("100000 lines"))
        // The acceptance of E0 is under a second on a phone; a desktop JVM takes a fraction.
        assertTrue(millis < 1_000, "opening took $millis ms")
        // Only the lines in view and a few around them are elements.
        val rows = window.find { it.text == "20" }
        assertEquals(1, rows.size)
        assertFalse(window.shows("5000"))

        // Scroll the whole way down: the last line comes into view.
        val list = window.boundsOf("code")
        repeat(10) { window.window.scroll(list.x + 200f, list.y + 100f, 0f, 1_000_000f); window.renderFrame() }
        assertTrue(window.shows("100000"))
        assertTrue(window.find { it.text == "1" }.isEmpty(), "the first line is no element any more")

        // Another file starts at its top.
        editor.show("Other.kt", SampleCode.kotlin)
        window.renderFrame()
        assertEquals(1, window.find { it.text == "1" }.size)
    }

    @Test
    fun longLinesScrollSideways() {
        val editor = EditorView()
        editor.show("Sample.kt", SampleCode.kotlin)
        val window = open(editor, width = 390, height = 400)
        window.renderFrame()
        // Line 6 is a comment, one text, that goes on past the right edge.
        fun line6() = window.find { it.text?.contains("last;") == true }.single().bounds
        val before = line6()
        assertTrue(before.right > 390f, "line 6 ends at ${before.right}")
        val list = window.boundsOf("code")
        window.window.scroll(list.x + 200f, list.y + 100f, 400f, 0f)
        window.renderFrame()
        val after = line6()
        // A text starts on a whole pixel and is as wide as its characters: up to half a pixel over.
        assertTrue(after.right <= 390.5f, "scrolled sideways, line 6 ends at ${after.right}")
        assertEquals(before.right - after.right, before.x - after.x)
    }

    @Test
    fun aTokenSplitIntoPiecesKeepsItsText() {
        val editor = EditorView()
        editor.show("Tabs.kt", "\tval x = \"a\tb\" // c")
        val window = open(editor)
        window.renderFrame()
        // The tab at the start is a piece of four spaces, the tab inside the string goes to the
        // next stop: `    val x = "a` is 14 columns, so two spaces follow.
        assertTrue(window.shows("    "))
        assertTrue(window.shows("\"a  b\" "))
        assertTrue(window.shows("// c"))
    }

    @Test
    fun aFileThatCannotBeReadShowsWhy() {
        val editor = EditorView(object : dev.kpui.editor.model.ProjectFs {
            override suspend fun list(path: String) = emptyList<dev.kpui.editor.model.FsEntry>()
            override suspend fun read(path: String): String = throw IllegalStateException("No such file: $path")
            override suspend fun write(path: String, text: String) {}
        })
        val clock = VirtualClock()
        val window = HeadlessWindow(600, 400, clock = clock) { Themed(Theme.light(), editor) }.also { host = it }
        editor.open("/nowhere/Missing.kt")
        // The file is read on another thread: wait for it, as long as a slow machine needs.
        repeat(200) {
            if (!window.shows("No such file: /nowhere/Missing.kt")) {
                clock.advance(10)
                window.renderFrame()
                Thread.sleep(2)
            }
        }
        assertTrue(window.shows("Missing.kt"))
        assertTrue(window.shows("No such file: /nowhere/Missing.kt"))
    }

    @Test
    fun theOpenButtonAsksForAFileAndShowsItUnderItsDisplayName() {
        // As on Android: the path is an opaque URI, the name comes from the file system.
        val fs = object : dev.kpui.editor.model.ProjectFs {
            override suspend fun list(path: String) = emptyList<dev.kpui.editor.model.FsEntry>()
            override suspend fun read(path: String): String = "fun main() {}"
            override suspend fun write(path: String, text: String) {}
            override suspend fun displayName(path: String) = "Main.kt"
        }
        val editor = EditorView(fs)
        var asked = 0
        editor.onOpenFile = { asked++; editor.open("content://docs/document/primary%3AMain.kt") }
        val clock = VirtualClock()
        val window = HeadlessWindow(390, 600, clock = clock) { Themed(Theme.light(), editor) }.also { host = it }
        window.renderFrame()
        assertTrue(window.shows("No file open"))
        window.clickText("Open a file")
        // Read off the UI thread, which takes as long as it takes on a busy machine.
        window.awaitUntil { shows("1 line") }
        assertEquals(1, asked)
        assertTrue(window.shows("Main.kt"))
        assertTrue(window.shows("1 line"))
        assertFalse(window.shows("No file open"))
        // The bar keeps an Open button for the next file.
        window.clickText("Open")
        assertEquals(2, asked)
        window.screenshot(File(File("build/editor").apply { mkdirs() }, "editor-open-phone.png"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme, size) in listOf(
            Triple("editor-light", Theme.light(), 900 to 1000),
            Triple("editor-dark", Theme.dark(), 900 to 1000),
            Triple("editor-phone", Theme.dark(), 390 to 800),
        )) {
            val editor = EditorView()
            editor.show("Sample.kt", SampleCode.kotlin)
            val window = HeadlessWindow(size.first, size.second, scale = 2f) { Themed(theme, editor) }
            window.screenshot(File(out, "$name.png"))
            window.dispose()
        }
        assertTrue(File(out, "editor-dark.png").length() > 0)
    }
}
