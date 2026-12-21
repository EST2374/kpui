package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.KotlinTokenizer
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Tokens
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What IntelliJ marks without being asked: the other appearances of the name at the caret and
 * the guides of indentation, with pictures of both in `build/editor/`.
 */
class UsageMarksTest {
    private val code = """
        |fun total(items: List<Int>): Int {
        |    var sum = 0
        |    for (item in items) {
        |        sum += item
        |
        |    }
        |    // sum stays "sum" in strings and comments
        |    return sum
        |}
    """.trimMargin()

    private val rope = Rope.of(code)
    private val highlighter = Highlighter(rope, KotlinTokenizer)

    private fun nameAt(piece: String, index: Int = 0): String? {
        val offset = code.indexOf(piece) + index
        return nameAt(rope, highlighter, offset, rope.lineOf(offset))
    }

    @Test
    fun theNameAtTheCaretIsTheIdentifierItIsInOrAfter() {
        assertEquals("sum", nameAt("var sum", 5))
        assertEquals("sum", nameAt("var sum", 7), "right after the name")
        assertEquals("items", nameAt("items:", 0))
        assertEquals("total", nameAt("total"), "a function's name")
        assertNull(nameAt("var sum", 1), "in a keyword")
        assertNull(nameAt("stays"), "in a comment")
        assertNull(nameAt("\"sum\"", 2), "in a string")
    }

    @Test
    fun onlyNamesCountAsUses() {
        val tokens = Tokens()
        fun uses(line: Int): List<Int>? = usesIn(highlighter.tokens(line, tokens), tokens, "sum")?.toList()
        assertEquals(listOf(8, 11), uses(3))
        assertNull(uses(6), "the comment's sum and the string's are text")
        assertEquals(listOf(11, 14), uses(7))
        assertNull(uses(2), "neither `items` nor `item` is `sum`")
    }

    @Test
    fun guidesFollowTheIndentationAndGoOnThroughBlankLines() {
        fun guides(line: Int): List<Int> =
            guideColumns(indentColumns(rope, line, rope.line(line), 4), 4).toList()
        assertEquals(emptyList(), guides(0))
        assertEquals(listOf(0), guides(1))
        assertEquals(listOf(0, 4), guides(3))
        // The blank line inside the loop: as deep as the loop's body, since a bracket closes it.
        assertEquals(listOf(0, 4), guides(4))
        assertEquals(listOf(0), guides(5))
        assertEquals(emptyList(), guides(8))
        assertContentEquals(intArrayOf(0, 2, 4), guideColumns(6, 2))
        assertContentEquals(intArrayOf(), guideColumns(1, 2))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("editor-usages-light" to Theme.light(), "editor-usages-dark" to Theme.dark())) {
            val editor = EditorView()
            editor.show("Sample.kt", SampleCode.kotlin)
            val window = HeadlessWindow(900, 700, scale = 2f) { Themed(theme, editor) }
            window.renderFrame()
            val box = window.boundsOf("code")
            window.click(box.x + 200f, box.y + 5f)
            // The caret in `note`, which appears again and again in the lines below.
            val doc = editor.code.document
            val at = doc.rope.toString().indexOf("val note =") + "val no".length
            doc.select(at, at)
            editor.code.refresh()
            window.renderFrame()
            window.screenshot(File(out, "$name.png"))
            window.dispose()
        }
        assertTrue(File(out, "editor-usages-dark.png").length() > 0)
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }
}
