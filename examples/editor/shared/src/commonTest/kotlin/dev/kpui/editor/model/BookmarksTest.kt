package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class BookmarksTest {
    private fun document(text: String, vararg marked: Int) = Document(text).also { doc -> marked.forEach(doc::toggleBookmark) }

    // What the marked lines say.
    private fun Document.marked(): List<String> = bookmarks.map { rope.line(it) }

    @Test
    fun aLineIsMarkedAndUnmarked() {
        val doc = document("a\nb\nc", 2, 0)
        assertEquals(listOf(0, 2), doc.bookmarks)
        doc.toggleBookmark(2)
        doc.toggleBookmark(7)
        assertEquals(listOf(0), doc.bookmarks)
        doc.setText(Rope.of("other"))
        assertEquals(emptyList(), doc.bookmarks)
    }

    @Test
    fun marksGoAlongWithTheirLines() {
        val doc = document("one\n    two\nthree", 1)
        doc.setCaret(0)
        doc.type("\n")
        assertEquals(listOf("    two"), doc.marked())
        // Enter before what the line says takes it down, Enter behind it does not.
        doc.setCaret(doc.rope.toString().indexOf("two"))
        doc.type("\n")
        assertEquals("two", doc.marked().single().trim())
        doc.setCaret(doc.rope.toString().indexOf("two") + 3)
        doc.type("\n")
        assertEquals("two", doc.marked().single().trim())
        repeat(3) { doc.undo() }
        assertEquals(listOf(1), doc.bookmarks)
        assertEquals(listOf("    two"), doc.marked())
    }

    @Test
    fun aMovedLineKeepsItsMark() {
        val doc = document("item1\nitem2\nitem3\n", 0)
        doc.setCaret(0)
        doc.moveLines(up = false)
        assertEquals("item2\nitem1\nitem3\n", doc.rope.toString())
        assertEquals(listOf("item1"), doc.marked())
        // The two texts begin and end alike inside the lines.
        doc.undo()
        assertEquals(listOf("item1"), doc.marked())
        doc.redo()
        assertEquals(listOf("item1"), doc.marked())
        // The one that made room keeps its own as well.
        val other = document("a\nb\n", 1)
        other.setCaret(0)
        other.moveLines(up = false)
        assertEquals(listOf("b"), other.marked())
    }

    @Test
    fun aDeletedLineLosesItsMark() {
        val doc = document("a\nb\nc", 1, 2)
        doc.setCaret(2)
        doc.deleteLines()
        assertEquals(listOf("c"), doc.marked())
        doc.setCaret(2)
        doc.deleteLines()
        assertEquals(emptyList(), doc.bookmarks)
    }

    @Test
    fun aLineWrittenAnewStaysMarked() {
        val doc = document("first\nsecond\nthird", 1)
        doc.select(6, 12)
        doc.type("x")
        assertEquals(listOf("x"), doc.marked())
        // Another program or a formatter writes whole lines.
        val changed = document("a\nb = 1\nc\nd", 1, 3)
        changed.applyLineEdits("new\na\nb = 2\nc\n  d")
        assertEquals(listOf("b = 2", "  d"), changed.marked())
        // Three lines became one: the marks are not left behind it.
        val shorter = document("a\nb\nc\nd\ne", 1, 2, 4)
        shorter.applyLineEdits("a\nx\ne")
        assertEquals(listOf("x", "e"), shorter.marked())
    }

    private fun Document.applyLineEdits(new: String) = takeOver(lineEdits(rope.toString(), new))

    @Test
    fun aClosedFilesMarksFindTheirLines() {
        val rope = Rope.of("new\n\n  val a = 1\n}\n  val b = 2\n}\n")
        val marks = listOf(Bookmark(0, "val a = 1"), Bookmark(4, "}"), Bookmark(1, ""), Bookmark(40, "gone"))
        assertEquals(listOf(1, 2, 3, 6), linesOf(marks, rope))
        assertEquals(Bookmark(2, "val a = 1"), bookmarkAt(rope, 2))
        assertEquals("a b", bookmarkAt(Rope.of("\ta\tb"), 0).text)
        assertEquals(listOf(0), linesOf(listOf(Bookmark(3, "x")), Rope.of("")))
    }

    @Test
    fun aMarkWhoseLineSaysSomethingElseGoesToTheNearestThatSaysTheSame() {
        val rope = Rope.of("a\nb\na\nc\nd\na\nc")
        assertEquals(listOf(5), linesOf(listOf(Bookmark(4, "a")), rope))
        assertEquals(listOf(3), linesOf(listOf(Bookmark(4, "c")), rope))
        // As near above as below: the one above.
        assertEquals(listOf(0), linesOf(listOf(Bookmark(1, "a")), rope))
        assertEquals(listOf(1), linesOf(listOf(Bookmark(40, "b")), rope))
        assertEquals(listOf(3), linesOf(listOf(Bookmark(3, "gone")), rope))
        // Several at once, two of them for the same line.
        assertEquals(listOf(0, 1, 3, 4, 5), linesOf(listOf(Bookmark(1, "a"), Bookmark(4, "a"), Bookmark(6, "b"), Bookmark(2, "c"), Bookmark(4, "c"), Bookmark(4, "d")), rope))
    }
}
