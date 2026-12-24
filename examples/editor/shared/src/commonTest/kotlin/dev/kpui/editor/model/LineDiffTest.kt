package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What another program changed in a file, as edits of whole lines. */
class LineDiffTest {
    private fun shown(old: String, new: String, limit: Int = 1000): String {
        val edits = lineEdits(old, new, limit)
        assertEquals(new, applyEdits(Rope.of(old), edits).toString())
        return edits.joinToString(" ") { "${old.substring(it.start, it.end)}>${it.text}" }.replace("\n", "|")
    }

    @Test
    fun onlyTheLinesThatDifferAreEdited() {
        assertEquals("", shown("a\nb\n", "a\nb\n"))
        assertEquals("b|>B|", shown("a\nb\nc\n", "a\nB\nc\n"))
        assertEquals(">x| c|>", shown("a\nb\nc\nd\n", "a\nx\nb\nd\n"))
        assertEquals(">a|", shown("", "a\n"))
        assertEquals("a|>", shown("a\n", ""))
        assertEquals("b>b|", shown("a\nb", "a\nb\n"), "the last line got its break")
        assertEquals("a|>a\r|", shown("a\nb\r\n", "a\r\nb\r\n"))
    }

    @Test
    fun farTooManyChangesAreOneEdit() {
        assertEquals("a|b|c|d|>w|b|y|z|", shown("a\nb\nc\nd\n", "w\nb\ny\nz\n", limit = 2))
        val old = (0 until 40_000).joinToString("") { "old $it\n" }
        val new = (0 until 40_000).joinToString("") { "new $it\n" }
        assertEquals(1, lineEdits(old, new).size)
    }

    @Test
    fun anyTextBecomesAnyOther() {
        val random = Random(7)
        fun text(): String = buildString {
            repeat(random.nextInt(14)) { append("abc"[random.nextInt(3)]).append(if (random.nextInt(9) == 0) "" else "\n") }
        }
        repeat(20_000) {
            val old = text()
            val new = text()
            val edits = lineEdits(old, new)
            assertEquals(new, applyEdits(Rope.of(old), edits).toString(), "$old -> $new")
            assertTrue(edits.zipWithNext().all { (a, b) -> a.end < b.start }, "sorted, with kept lines between: $edits")
        }
    }
}
