package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Bookmark
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Tokenizer
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The gutter beside code that is scrolled sideways: line numbers, arrows and strips stay where they are. */
class GutterTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
    }

    private val code = "fun main() {\n    val names = listOf(${(1..60).joinToString { "\"name $it\"" }})\n    println(names)\n}\n" +
        "// ${"wide ".repeat(80)}\n".repeat(12)

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun open(theme: Theme = Theme.light()): Pair<HeadlessWindow, CodeView> {
        val view = CodeView()
        view.tokenizer = Tokenizer.forFile("Main.kt")
        view.document.setText(Rope.of(code))
        val window = HeadlessWindow(600, 300) { Themed(theme, view) }.also { host = it }
        window.renderFrame()
        return window to view
    }

    private fun HeadlessWindow.sideways(by: Float) {
        val list = boundsOf("code")
        window.scroll(list.x + 200f, list.y + 100f, by, 0f)
        renderFrame()
    }

    @Test
    fun theNumbersStayWhileTheCodeScrollsSideways() {
        val (window, _) = open()
        val number = window.find { it.text == "3" }.single().bounds
        val word = window.find { it.text?.contains("println") == true }.single().bounds
        window.sideways(37f)
        assertEquals(number, window.find { it.text == "3" }.single().bounds)
        assertEquals(word.x - 37f, window.find { it.text?.contains("println") == true }.single().bounds.x)
        window.sideways(-37f)
        assertEquals(number, window.find { it.text == "3" }.single().bounds)
        assertEquals(word, window.find { it.text?.contains("println") == true }.single().bounds)
    }

    @Test
    fun theArrowsWorkWhereTheyStay() {
        val (window, view) = open()
        window.sideways(250f)
        window.click("fold-0")
        window.renderFrame()
        assertEquals(1, view.document.folds.size)
    }

    @Test
    fun aPressOnANumberMeansTheStartOfItsLine() {
        val (window, view) = open()
        window.sideways(250f)
        val number = window.find { it.text == "2" }.single().bounds
        window.click(number.x + number.width - 12f, number.y + number.height / 2f)
        window.renderFrame()
        assertEquals(view.document.rope.lineStart(1), view.document.primary.head)
    }

    @Test
    fun shortLinesFurtherDownDoNotScrollTheCodeBack() {
        val (window, view) = open()
        view.document.setText(Rope.of("// ${"wide ".repeat(80)}\n" + "val x = 1\n".repeat(200)))
        view.refresh()
        window.renderFrame()
        window.sideways(700f)
        assertEquals(700f, view.scroll.scrollX)
        val list = window.boundsOf("code")
        val range = view.scroll.maxScrollX
        repeat(30) {
            window.window.scroll(list.x + 200f, list.y + 100f, 0f, 100f)
            if (it % 5 == 0) view.refresh()
            window.renderFrame()
        }
        assertEquals(700f, view.scroll.scrollX)
        assertEquals(range, view.scroll.maxScrollX, "the width does not creep")
        // Back at the left edge, what is no longer in view counts no more.
        window.sideways(-700f)
        view.document.setText(Rope.of("val x = 1\n".repeat(200)))
        view.refresh()
        window.renderFrame()
        window.renderFrame()
        assertEquals(0f, view.scroll.maxScrollX)
    }

    @Test
    fun codeScrolledUnderTheGutterDoesNotShowThroughIt() {
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            val (window, view) = open(theme)
            view.document.setBookmarks(listOf(Bookmark(2, "println(names)")))
            window.click(300f, window.boundsOf("code").y + view.lineHeight * 1.5f)
            window.renderFrame()
            val before = window.screenshotOf()
            window.sideways(250f)
            val after = window.screenshotOf()
            File("build/editor").mkdirs()
            window.screenshot(File("build/editor/gutter-$name.png"))
            val width = window.find { it.text == "2" }.single().bounds.let { it.x + it.width }.toInt()
            // The scrollbar lies along the foot.
            for (y in 0 until after.height - 16) for (x in 0 until width) assertEquals(before.getRGB(x, y), after.getRGB(x, y), "$name $x, $y")
            assertTrue((0 until after.height).any { y -> (width + 40 until after.width).any { x -> before.getRGB(x, y) != after.getRGB(x, y) } })
            // A line shorter than the list keeps its colour to the right edge: line 4 is only a brace.
            view.document.setCaret(view.document.rope.lineStart(3))
            view.refresh()
            window.renderFrame()
            val y = ((3 + 0.2f) * view.lineHeight + window.boundsOf("code").y).toInt()
            val line = window.screenshotOf()
            assertEquals(line.getRGB(width + 60, y), line.getRGB(line.width - 20, y), name)
            assertTrue(line.getRGB(line.width - 20, y) != after.getRGB(line.width - 20, y), name)
            window.dispose()
        }
        host = null
    }

    private fun HeadlessWindow.screenshotOf(): java.awt.image.BufferedImage {
        val file = File.createTempFile("gutter", ".png")
        screenshot(file)
        return javax.imageio.ImageIO.read(file).also { file.delete() }
    }
}
