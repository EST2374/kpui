package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RopeTest {
    @Test
    fun emptyRopeHasOneLine() {
        val rope = Rope.Empty
        assertEquals(0, rope.length)
        assertEquals(1, rope.lineCount)
        assertEquals("", rope.line(0))
        assertEquals(0, rope.lineOf(0))
    }

    @Test
    fun linesOfAShortText() {
        val rope = Rope.of("one\ntwo\r\n\nfour")
        assertEquals(4, rope.lineCount)
        assertEquals(listOf("one", "two", "", "four"), (0 until rope.lineCount).map(rope::line))
        assertEquals(4, rope.lineStart(1))
        assertEquals(7, rope.lineEnd(1))
        assertEquals(0, rope.lineOf(3))
        assertEquals(1, rope.lineOf(4))
        assertEquals(2, rope.lineOf(9))
        assertEquals(3, rope.lineOf(rope.length))
    }

    @Test
    fun aTrailingBreakEndsWithAnEmptyLine() {
        val rope = Rope.of("a\n")
        assertEquals(2, rope.lineCount)
        assertEquals("", rope.line(1))
        assertEquals(1, rope.lineOf(2))
    }

    @Test
    fun largeTextSpansManyLeavesAndStaysShallow() {
        val text = (0 until 100_000).joinToString("\n") { "line $it" }
        val rope = Rope.of(text)
        assertEquals(100_000, rope.lineCount)
        assertEquals("line 0", rope.line(0))
        assertEquals("line 54321", rope.line(54321))
        assertEquals("line 99999", rope.line(99_999))
        assertEquals(54321, rope.lineOf(rope.lineStart(54321) + 3))
        assertEquals(text, rope.toString())
        assertTrue(rope.depth <= 12, "depth ${rope.depth}")
    }

    @Test
    fun editsMatchTheSameEditsOnAString() {
        val random = Random(7)
        var expected = (0 until 3_000).joinToString("\n") { "row $it" }
        var rope = Rope.of(expected)
        repeat(2_000) {
            if (random.nextBoolean() || expected.isEmpty()) {
                val at = random.nextInt(expected.length + 1)
                val piece = if (random.nextInt(4) == 0) "\nnew\n" else "x".repeat(random.nextInt(1, 40))
                expected = expected.substring(0, at) + piece + expected.substring(at)
                rope = rope.insert(at, piece)
            } else {
                val start = random.nextInt(expected.length)
                val end = minOf(expected.length, start + random.nextInt(1, 200))
                expected = expected.removeRange(start, end)
                rope = rope.delete(start, end)
            }
        }
        assertEquals(expected, rope.toString())
        val lines = expected.split('\n')
        assertEquals(lines.size, rope.lineCount)
        for (line in lines.indices step 37) assertEquals(lines[line], rope.line(line))
        // AVL joins keep the tree logarithmic however the edits fell.
        assertTrue(rope.depth <= 24, "depth ${rope.depth}")
    }

    @Test
    fun anEditLeavesTheOldRopeAsItWas() {
        val before = Rope.of("hello world")
        val after = before.insert(5, ",").delete(0, 1)
        assertEquals("hello world", before.toString())
        assertEquals("ello, world", after.toString())
        assertEquals("lo, w", after.substring(2, 7))
        assertEquals('w', after[6])
    }
}
