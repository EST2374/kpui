package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WrapTest {
    private fun document(text: String, width: Int): Document = Document(Rope.of(text)).also { it.wrapWidth = width }

    private fun rows(doc: Document): List<String> = (0 until doc.rowCount).map { doc.rowText(it) }

    @Test
    fun longLinesBreakBehindSpaces() {
        assertEquals(listOf("one two ", "three ", "four", "five"), rows(document("one two three four\nfive", 8)))
        // A word longer than a row breaks where the row ends.
        assertEquals(listOf("a ", "abcdefgh", "ij k"), rows(document("a abcdefghij k", 8)))
        assertEquals(listOf("", "a", ""), rows(document("\na\n", 8)))
        // Spaces at the end need no row of their own.
        assertEquals(listOf("abcdefgh   "), rows(document("abcdefgh   ", 8)))
        assertEquals(listOf("日本語で", "す"), rows(document("日本語です", 8)))
        assertEquals(listOf("abc 日本", "語"), rows(document("abc 日本語", 8)))
        assertEquals(listOf("😀😀", "😀"), rows(document("😀😀😀", 5)))
    }

    @Test
    fun aLineGoesOnAsFarInAsItBegins() {
        assertEquals(listOf("  one ", "  two ", "  three"), rows(document("  one two three", 7)))
        assertEquals(listOf("- one two ", "  three"), rows(document("- one two three", 10)))
        assertEquals(listOf("12. one ", "    two"), rows(document("12. one two", 9)))
        // No more than half of the width.
        assertEquals(listOf("        ab ", "     cd"), rows(document("        ab cd", 10)))
    }

    @Test
    fun placesAreInTheirRows() {
        val doc = document("one two three four\nfive", 8)
        assertEquals(listOf(0, 0, 0, 1), (0..3).map { doc.lineAtRow(it) })
        assertEquals(listOf(0, 0, 1, 1, 2, 3), listOf(0, 7, 8, 13, 14, 19).map { doc.rowOf(it) })
        assertEquals(0, doc.rowColumn(8))
        assertEquals(8, doc.rowColumn(0, 8))
        assertEquals(listOf(true, false, false, true), (0..3).map { doc.beginsLine(it) })
        assertEquals(listOf(true, true, false, false), (0..3).map { doc.goesOn(it) })
        // Behind the end of a row the caret stays in it.
        assertEquals(7, doc.offsetAtRowColumn(0, 50))
        assertEquals(18, doc.offsetAtRowColumn(2, 50))
    }

    @Test
    fun theKeysGoByRows() {
        val doc = document("one two three four\nfive", 8)
        doc.setCaret(2)
        doc.move(Motion.Down)
        assertEquals(10, doc.primary.head)
        doc.move(Motion.Down)
        assertEquals(16, doc.primary.head)
        doc.move(Motion.Down)
        assertEquals(21, doc.primary.head)
        doc.move(Motion.Up)
        assertEquals(16, doc.primary.head)
        // Home and End take the row first, then the line.
        doc.setCaret(10)
        doc.move(Motion.LineEnd)
        assertEquals(13, doc.primary.head)
        doc.move(Motion.LineEnd)
        assertEquals(18, doc.primary.head)
        doc.setCaret(10)
        doc.move(Motion.LineStart)
        assertEquals(8, doc.primary.head)
        doc.move(Motion.LineStart)
        assertEquals(0, doc.primary.head)
        // A new line comes behind the whole line.
        doc.setCaret(2)
        doc.startNewLine()
        assertEquals("one two three four\n\nfive", doc.rope.toString())
    }

    @Test
    fun theSettingsSayWhichFiles() {
        val settings = EditorSettings()
        assertTrue(settings.wraps("README.md") && settings.wraps("notes.TXT"))
        assertTrue(!settings.wraps("Tea.kt") && !settings.wraps("txt"))
        val other = settings.copy(wrapText = false, wrapCode = true)
        assertEquals(other, EditorSettings.decode(other.encode()))
        assertTrue(!other.wraps("README.md") && other.wraps("Tea.kt"))
    }

    // An emoji is two characters and a column each: the caret stays before the letter it is at.
    @Test
    fun aSignOfTwoCharactersIsTwoColumns() {
        val doc = Document(Rope.of("a😀bc"))
        assertEquals(3, doc.columnOf(3))
        assertEquals(3, doc.offsetAtColumn(0, 3))
        assertEquals(4, doc.offsetAtColumn(0, 4))
    }

    @Test
    fun foldsAndBrokenLinesTogether() {
        val text = "fun f() {\n    a()\n} // and so on\nend"
        val doc = Document(Rope.of(text))
        doc.fold(Fold(text.indexOf("{") + 1, text.indexOf("}")))
        assertEquals(listOf("fun f() {...} // and so on", "end"), rows(doc))
        doc.wrapWidth = 14
        assertEquals(listOf("fun f() {...} ", "// and so on", "end"), rows(doc))
        assertEquals(listOf(0, 2, 3), (0..2).map { doc.lineAtRow(it) })
        assertEquals(listOf(2, 2, 3), (0..2).map { doc.lastLineAtRow(it) })
        assertEquals(1, doc.rowOf(text.indexOf("so")))
        assertEquals(listOf(true, false, true), (0..2).map { doc.beginsLine(it) })
        assertEquals(text.indexOf("{") + 1, doc.foldAtRowColumn(0, 10)?.start)
        // The row breaks before what is folded away, or behind it, never within.
        for (width in 1..30) {
            doc.wrapWidth = width
            assertEquals("fun f() {...} // and so onend".filter { it != ' ' }, rows(doc).joinToString("").filter { it != ' ' }, "$width")
        }
    }

    // Against a document that works everything out anew after each edit.
    @Test
    fun whatIsCountedAgainAfterAnEditIsRight() {
        val random = Random(5)
        val pieces = listOf("a", "word ", " ", "\n", "\t", "日", "😀", "- ", "\r\n", "longer than most ", "    ", "{", "}")
        repeat(60) { round ->
            val doc = document((0 until random.nextInt(60)).joinToString("") { pieces.random(random) }, random.nextInt(1, 24))
            repeat(12) {
                val at = random.nextInt(doc.rope.length + 1)
                val until = random.nextInt(at, minOf(doc.rope.length, at + 9) + 1)
                when (random.nextInt(8)) {
                    0 -> doc.undo()
                    1 -> doc.redo()
                    2 -> (at until until).let { if (doc.rope.lineOf(at) < doc.rope.lineOf(until)) doc.fold(Fold(at, until)) }
                    else -> doc.replaceRanges(listOf(at until until), listOf((0 until random.nextInt(6)).joinToString("") { pieces.random(random) }))
                }
                val fresh = document(doc.rope.toString(), doc.wrapWidth)
                fresh.fold(doc.folds)
                assertEquals(rows(fresh), rows(doc), "round $round")
                var at0 = 0
                for (row in 0 until doc.rowCount) {
                    val start = doc.rowStart(row)
                    assertEquals(row, doc.rowOf(start), "the row of its start")
                    assertTrue(row == 0 || start > at0)
                    at0 = start
                }
                // Each place that shows has a column that leads back to it.
                for (offset in 0..doc.rope.length) {
                    if (doc.folds.any { offset > it.start && offset < it.end }) continue
                    if (offset > 0 && offset < doc.rope.length && (doc.rope[offset].isLowSurrogate() || doc.rope[offset] == '\n' && doc.rope[offset - 1] == '\r')) continue
                    assertEquals(offset, doc.offsetAtRowColumn(doc.rowOf(offset), doc.rowColumn(offset)), "offset $offset of ${doc.rope}")
                }
            }
        }
    }
}
