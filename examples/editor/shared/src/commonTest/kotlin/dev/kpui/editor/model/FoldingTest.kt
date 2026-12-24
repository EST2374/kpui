package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Code folding on the model: what folds, how folded lines fall into rows, and carets and edits around folds. */
class FoldingTest {
    private val code = """
        |package demo
        |
        |import a.B
        |import a.C
        |
        |/**
        | * A box.
        | */
        |class Box(
        |    val size: Int,
        |) {
        |    fun grow(by: Int): Int {
        |        val text = "{ not a block"
        |        return size + by
        |    }
        |
        |    fun pick(flag: Boolean): Int {
        |        if (flag) {
        |            return 1
        |        } else {
        |            return 2
        |        }
        |    }
        |}
    """.trimMargin()

    private fun doc(text: String = code): Pair<Document, Highlighter> {
        val document = Document(Rope.of(text), clock = { 0L })
        return document to Highlighter(document.rope, KotlinTokenizer)
    }

    private fun Document.lineOf(piece: String): Int = rope.lineOf(rope.toString().indexOf(piece))

    private fun Document.region(h: Highlighter, piece: String): Fold = assertNotNull(Folding.regionAt(rope, h, lineOf(piece)), piece)

    private fun Document.shown(fold: Fold): String = rope.substring(fold.start, fold.end)

    @Test
    fun blocksCommentsAndImportsFold() {
        val (d, h) = doc()
        assertEquals("\n    fun grow(by: Int): Int {", d.shown(d.region(h, ") {")).lines().take(2).joinToString("\n"))
        assertEquals("\n    val size: Int,\n", d.shown(d.region(h, "class Box(")))
        assertTrue(d.shown(d.region(h, "fun grow")).endsWith("size + by\n    "))
        assertEquals("\n * A box.\n ", d.shown(d.region(h, "/**")))
        assertEquals("a.B\nimport a.C", d.shown(d.region(h, "import a.B")))
        // The string's bracket is no block; plain lines and the second import fold nothing.
        assertNull(Folding.regionAt(d.rope, h, d.lineOf("val text")))
        assertNull(Folding.regionAt(d.rope, h, d.lineOf("import a.C")))
        assertNull(Folding.regionAt(d.rope, h, d.lineOf("return 1")))
        assertEquals(-1, Folding.opensAt(d.rope, h, d.lineOf("package")))
    }

    @Test
    fun allFoldsAreThoseOfEachLine() {
        val more = code + "\nval a = listOf(\n    \"(\", // [\n    f(1, [2,\n        3]), ')',\n)\nfun g() { h(\n) }\n} ] )\nval b = arrayOf(\n"
        for (text in listOf(code, more, "", "{", "}\n{\n}", "a(\n[\n)\n]\n")) {
            val (d, h) = doc(text)
            val each = (0 until d.rope.lineCount).mapNotNull { Folding.regionAt(d.rope, h, it) }
            assertEquals(each, Folding.all(d.rope, h), text)
        }
    }

    @Test
    fun aroundTakesTheBlockOfTheLineOrTheOneTheCaretIsIn() {
        val (d, h) = doc()
        val text = d.rope.toString()
        assertEquals(d.region(h, "fun grow"), Folding.around(d.rope, h, text.indexOf("size + by")))
        assertEquals(d.region(h, "fun grow"), Folding.around(d.rope, h, text.indexOf("fun grow")))
        assertEquals(d.region(h, "/**"), Folding.around(d.rope, h, text.indexOf("A box")))
        assertNull(Folding.around(d.rope, h, text.indexOf("package")))
        // Every block, nested ones too, the comment and the imports.
        assertEquals(8, Folding.all(d.rope, h).size)
    }

    @Test
    fun foldedLinesShareTheRowOfTheirFold() {
        val (d, h) = doc()
        val lines = d.rope.lineCount
        assertTrue(d.fold(d.region(h, "fun grow")))
        assertEquals(lines - 3, d.rowCount)
        val row = d.rowOf(d.rope.toString().indexOf("fun grow"))
        assertEquals("    fun grow(by: Int): Int {...}", d.rowText(row))
        assertEquals(row, d.rowOf(d.rope.toString().indexOf("size + by")), "a hidden line shows in its fold's row")
        assertEquals(d.lineOf("fun grow"), d.lineAtRow(row))
        assertEquals(d.lineOf("    }\n\n    fun pick") + 1, d.lineAtRow(row + 1), "the next row is the blank line after the block")
        // Columns: the placeholder stands where the fold is, the closer after it.
        val fold = d.folds.single()
        assertEquals(28, d.rowColumn(fold.start))
        assertEquals(31, d.rowColumn(fold.end))
        assertEquals(fold.start, d.offsetAtRowColumn(row, 29))
        assertEquals(fold.end, d.offsetAtRowColumn(row, 30))
        assertEquals(fold, d.foldAtRowColumn(row, 29))
        assertNull(d.foldAtRowColumn(row, 27))
    }

    @Test
    fun foldsInARowFollowEachOther() {
        val (d, h) = doc()
        d.fold(d.region(h, "if (flag)"))
        d.fold(d.region(h, "} else {"))
        val row = d.rowOf(d.rope.toString().indexOf("if (flag)"))
        assertEquals("        if (flag) {...} else {...}", d.rowText(row))
        assertEquals(d.rope.lineCount - 4, d.rowCount)
        assertEquals("    }", d.rope.line(d.lineAtRow(row + 1)))
    }

    @Test
    fun caretsStepOverFoldsAndOpenThemWhenPutInside() {
        val (d, h) = doc()
        val fold = d.region(h, "fun grow")
        d.setCaret(d.rope.toString().indexOf("fun grow") + 4)
        d.fold(fold)
        d.move(Motion.Down)
        assertEquals(d.lineOf("    }\n\n    fun pick") + 1, d.rope.lineOf(d.primary.head), "down goes past the folded lines")
        d.move(Motion.Up)
        assertEquals(d.lineOf("fun grow"), d.rope.lineOf(d.primary.head))
        d.setCaret(fold.start)
        d.move(Motion.Right)
        assertEquals(fold.end, d.primary.head, "right jumps over the fold")
        d.move(Motion.Left)
        assertEquals(fold.start, d.primary.head)
        assertEquals(1, d.folds.size)
        d.setCaret(fold.start + 5)
        assertTrue(d.folds.isEmpty(), "a caret inside unfolds")
    }

    @Test
    fun foldingMovesCaretsOutAndUnfoldingFindsTheFold() {
        val (d, h) = doc()
        val fold = d.region(h, "fun grow")
        d.setCaret(d.rope.toString().indexOf("size + by"))
        d.fold(fold)
        assertEquals(fold.start, d.primary.head)
        assertFalse(d.unfoldAt(0))
        assertTrue(d.unfoldAt(fold.end))
        assertTrue(d.folds.isEmpty())
        d.fold(Folding.all(d.rope, h))
        assertEquals(6, d.rowCount, "package, blank, imports, blank, the comment and the class")
        assertTrue(d.unfoldAll())
        assertEquals(d.rope.lineCount, d.rowCount)
    }

    @Test
    fun editsMoveFoldsOrOpenThem() {
        val (d, h) = doc()
        val fold = d.region(h, "fun grow")
        d.fold(fold)
        d.setCaret(0)
        d.type("// hi\n")
        assertEquals(listOf(Fold(fold.start + 6, fold.end + 6)), d.folds)
        d.undo()
        assertEquals(listOf(fold), d.folds, "undo moves it back")
        d.redo()
        assertEquals(listOf(Fold(fold.start + 6, fold.end + 6)), d.folds)
        // Typing right after the opening bracket touches the fold.
        d.setCaret(d.folds.single().start)
        d.type(" ")
        assertTrue(d.folds.isEmpty())
    }
}
