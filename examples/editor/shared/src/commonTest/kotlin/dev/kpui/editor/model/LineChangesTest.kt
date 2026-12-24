package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LineChangesTest {
    private fun shown(old: String, new: String): String = lineChanges(old, new).joinToString(" ") {
        val kind = if (it.isAdded) "+" else if (it.isRemoved) "-" else "~"
        "$kind${it.fromLine}-${it.toLine}:${it.old}"
    }.replace("\r", "<").replace("\n", "|")

    @Test
    fun linesAreNewChangedOrGone() {
        assertEquals("", shown("a\nb\n", "a\nb\n"))
        assertEquals("+1-3:", shown("a\nb\n", "a\nx\ny\nb\n"))
        assertEquals("~1-2:b|", shown("a\nb\nc\n", "a\nB\nc\n"))
        assertEquals("-1-1:b|c|", shown("a\nb\nc\nd\n", "a\nd\n"))
        assertEquals("+0-1: ~2-4:b| -5-5:d|", shown("a\nb\nc\nd\n", "x\na\nB\nB2\nc\n"))
        assertEquals("+0-1:", shown("", "a\n"))
        assertEquals("-0-0:a|", shown("a\n", ""))
        assertEquals("~1-2:b", shown("a\nb", "a\nB"), "a last line without a break")
    }

    @Test
    fun otherLineBreaksAreNoChange() {
        assertEquals("", shown("a\nb\n", "a\r\nb\r\n"))
        assertEquals("", shown("a\r\nb\r\n", "a\nb\n"))
        assertEquals("~1-2:b<|", shown("a\nb\n", "a\r\nB\r\n"), "what goes back has the file's own breaks")
    }

    @Test
    fun puttingAllBackGivesTheOldText() {
        val random = Random(3)
        fun text(): String = buildString {
            repeat(random.nextInt(14)) { append("abc"[random.nextInt(3)]).append(if (random.nextInt(9) == 0) "" else "\n") }
        }
        repeat(5_000) {
            val old = text()
            val new = text()
            val changes = lineChanges(old, new)
            assertEquals(old, applyEdits(Rope.of(new), changes.map { Edit(it.start, it.end, it.old) }).toString())
            val rope = Rope.of(new)
            for (change in changes) {
                assertEquals(rope.lineOf(change.start), change.fromLine)
                val toLine = if (change.isRemoved) change.fromLine else rope.lineOf(change.end - 1) + 1
                assertEquals(toLine, change.toLine, "$change in $new")
            }
        }
    }
}
