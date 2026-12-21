package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Folding
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Code folding through a window: the keys, the gutter's arrows and the placeholder, as someone
 * who works in IntelliJ would use them, with a picture in `build/editor/`.
 */
class FoldingUiTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun open(theme: Theme = Theme.light(), scale: Float = 1f): Pair<EditorView, HeadlessWindow> {
        val editor = EditorView()
        editor.show("Sample.kt", SampleCode.kotlin)
        val window = HeadlessWindow(900, 800, scale = scale) { Themed(theme, editor) }.also { host = it }
        window.renderFrame()
        val code = window.boundsOf("code")
        window.click(code.x + 200f, code.y + 5f)
        return editor to window
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        renderFrame()
    }

    private val ctrl = Modifiers(control = true)
    private val ctrlShift = Modifiers(control = true, shift = true)

    private fun EditorView.caretAt(piece: String) {
        val at = code.document.rope.toString().indexOf(piece)
        code.document.setCaret(at)
        code.refresh()
    }

    @Test
    fun ctrlMinusFoldsTheBlockAndCtrlPlusOpensIt() {
        val (editor, window) = open()
        editor.caretAt("notes[note.id] = note")
        window.key("-", ctrl)
        val doc = editor.code.document
        assertEquals(1, doc.folds.size)
        assertFalse(window.shows("notes[note.id] = note"), "the body is folded away")
        assertTrue(window.shows(Folding.PLACEHOLDER))
        assertEquals(doc.rope.lineCount - 4, doc.rowCount)
        // The caret went to the fold's start; down steps over the folded lines.
        assertEquals(doc.folds.single().start, doc.primary.head)
        window.key(Keys.Down)
        assertTrue(doc.rope.line(doc.rope.lineOf(doc.primary.head)).isBlank(), "on the blank line after the block")
        window.key(Keys.Up)
        window.key("=", ctrl)
        assertTrue(doc.folds.isEmpty())
        assertTrue(window.shows("notes[note.id] = note"))
    }

    @Test
    fun theGutterArrowFoldsAndThePlaceholderOpens() {
        val (editor, window) = open()
        val doc = editor.code.document
        val line = doc.rope.lineOf(doc.rope.toString().indexOf("fun add("))
        window.click("fold-$line")
        assertEquals(1, doc.folds.size)
        assertFalse(window.shows("notes[note.id] = note"))
        // The window reads a row as one line of text: the placeholder is found by its place in it.
        val row = window.find { it.text?.contains("{${Folding.PLACEHOLDER}}") == true }.single()
        val text = row.text!!
        val advance = row.bounds.width / text.length
        window.click(row.bounds.x + advance * (text.indexOf(Folding.PLACEHOLDER) + 1.5f), row.bounds.y + row.bounds.height / 2)
        assertTrue(doc.folds.isEmpty())
        assertTrue(window.shows("notes[note.id] = note"))
    }

    @Test
    fun ctrlShiftMinusFoldsEverythingAndCtrlShiftPlusOpensIt() {
        val (editor, window) = open()
        val doc = editor.code.document
        window.key("-", ctrlShift)
        assertTrue(doc.rowCount < 15, "${doc.rowCount} rows")
        assertFalse(window.shows("LinkedHashMap"))
        window.key("=", ctrlShift)
        assertEquals(doc.rope.lineCount, doc.rowCount)
        assertTrue(window.shows("LinkedHashMap"))
    }

    @Test
    fun typingInsideAFoldIsNotPossibleWithoutOpeningIt() {
        val (editor, window) = open()
        val doc = editor.code.document
        editor.caretAt("return note\n")
        window.key("-", ctrl)
        val fold = doc.folds.single()
        // Typing at the fold's start touches it: it opens, as in IntelliJ.
        window.window.textInput(" ")
        window.renderFrame()
        assertTrue(doc.folds.isEmpty())
        assertEquals(' ', doc.rope[fold.start])
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("editor-folding-light" to Theme.light(), "editor-folding-dark" to Theme.dark())) {
            val (editor, window) = open(theme, scale = 2f)
            val doc = editor.code.document
            for (piece in listOf("/**", "data class Note(", "fun add(")) {
                val line = doc.rope.lineOf(doc.rope.toString().indexOf(piece))
                window.click("fold-$line")
            }
            editor.caretAt("fun apply")
            window.renderFrame()
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "editor-folding-dark.png").length() > 0)
    }
}
