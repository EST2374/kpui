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

/** The lines that begin a class and a function stay at the top while the code scrolls. */
class StickyUiTest {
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

    private val shop = "package shop\n\nclass Shop {\n    fun first() {\n" + "        println(\"tea\")\n".repeat(40) +
        "    }\n\n    fun second(\n        name: String,\n    ) {\n" + "        println(\"coffee\")\n".repeat(40) + "    }\n}\n" + "// end\n".repeat(60)

    private fun open(theme: Theme = Theme.light(), text: String = shop, name: String = "Shop.kt", height: Int = 600): Pair<EditorView, HeadlessWindow> {
        val editor = EditorView()
        editor.code.stickyLines = true
        editor.show(name, text)
        val window = HeadlessWindow(900, height, clock = clock) { Themed(theme, editor) }.also { host = it; it.renderFrame() }
        return editor to window
    }

    private fun HeadlessWindow.scrollTo(editor: EditorView, row: Float) {
        editor.code.scroll.scrollToY(row * editor.code.lineHeight)
        renderFrame()
    }

    private fun HeadlessWindow.boundsOfOrNull(id: String) = runCatching { boundsOf(id) }.getOrNull()

    private fun waitFor(window: HeadlessWindow, what: String, condition: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            assertTrue(System.nanoTime() < until, "waited for $what")
            Thread.sleep(2)
            clock.advance(10)
            window.renderFrame()
        }
    }

    private fun save(window: HeadlessWindow, name: String) = File("build/editor").apply { mkdirs() }.resolve("$name.png").writeBytes(window.renderPng())

    private fun HeadlessWindow.stay(): Boolean = boundsOfOrNull("sticky-lines") != null

    @Test
    fun theLinesOfTheBlocksInViewStayAtTheTop() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (editor, window) = open(theme)
            assertFalse(window.stay())
            window.scrollTo(editor, 10.5f)
            waitFor(window, "the lines") { window.stay() }
            assertEquals(2 * editor.code.lineHeight + 1f, window.boundsOf("sticky-lines").height, 1.5f)
            assertTrue(window.has("sticky-2") && window.has("sticky-3"))
            // On to the next function: its parameters stand on lines of their own.
            window.scrollTo(editor, 60.5f)
            waitFor(window, "the other function") { window.has("sticky-46") }
            assertTrue(window.has("sticky-2") && !window.has("sticky-3"))
            save(window, "sticky-$name")
            window.scrollTo(editor, 100f)
            waitFor(window, "nothing") { !window.stay() }
            window.scrollTo(editor, 0f)
            clock.advance(10)
            window.renderFrame()
            assertFalse(window.stay())
            window.dispose()
        }
    }

    private fun HeadlessWindow.has(id: String) = boundsOfOrNull(id) != null

    @Test
    fun aClickGoesToTheLineAndTheWheelScrolls() {
        val (editor, window) = open()
        val code = window.boundsOf("code")
        window.click(code.x + 200f, code.y + 4f)
        window.scrollTo(editor, 60f)
        waitFor(window, "the lines") { window.has("sticky-46") }
        val box = window.boundsOf("sticky-46")
        val before = editor.code.scroll.scrollY
        window.window.scroll(box.x + 200f, box.y + 5f, 0f, 40f)
        window.renderFrame()
        assertEquals(before + 40f, editor.code.scroll.scrollY)
        window.click("sticky-46")
        window.renderFrame()
        val document = editor.code.document
        assertEquals(46, document.rope.lineOf(document.primary.head))
        // It shows below the line of its class, not under it.
        waitFor(window, "the class alone") { window.has("sticky-2") && !window.has("sticky-46") }
        assertEquals(45f * editor.code.lineHeight, editor.code.scroll.scrollY, 1f)
    }

    @Test
    fun theCaretIsNeverUnderThem() {
        val (editor, window) = open()
        window.scrollTo(editor, 60f)
        waitFor(window, "the lines") { window.has("sticky-46") }
        val code = window.boundsOf("code")
        window.click(code.x + 200f, code.y + 5 * editor.code.lineHeight + 4f)
        val document = editor.code.document
        assertEquals(65, document.rope.lineOf(document.primary.head))
        repeat(12) {
            window.window.keyDown(Keys.Up)
            clock.advance(10)
            window.renderFrame()
            window.renderFrame()
            val row = document.rope.lineOf(document.primary.head)
            val covered = window.boundsOfOrNull("sticky-lines")?.height ?: 0f
            assertTrue(row * editor.code.lineHeight - editor.code.scroll.scrollY >= covered - 1.5f, "line $row")
        }
    }

    @Test
    fun typingKeepsThemRight() {
        val (editor, window) = open()
        window.scrollTo(editor, 60f)
        waitFor(window, "the lines") { window.has("sticky-46") }
        // Lines added above move what stays, once it was read again.
        editor.code.document.apply { setCaret(0); type("\n\n") }
        editor.code.refresh()
        window.scrollTo(editor, 62f)
        waitFor(window, "the new places") { window.has("sticky-48") }
        assertTrue(window.has("sticky-4"))
    }

    @Test
    fun aLowWindowKeepsRoomForTheCode() {
        val (editor, window) = open(height = 190)
        window.scrollTo(editor, 60f)
        waitFor(window, "the class") { window.has("sticky-2") }
        assertFalse(window.has("sticky-46"))
        editor.code.stickyLines = false
        window.renderFrame()
        window.renderFrame()
        assertFalse(window.stay())
    }
}
