package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class LineAuthorsTest {
    // The base has a line for each letter, each with a commit of its name; what the lines of now have.
    private fun authors(base: String, now: String): String {
        val lines = base.removeSuffix("\n").split('\n').map { GitCommit(it) }
        return LineAuthors(base, lines).of(lineChanges(base, now), now.count { it == '\n' } + 1).joinToString("") { it?.id ?: "-" }
    }

    @Test
    fun aLineKeepsItsCommitWhereverItGoes() {
        assertEquals("abcd-", authors("a\nb\nc\nd\n", "a\nb\nc\nd\n"))
        assertEquals("a--cd-", authors("a\nb\nc\nd\n", "a\nB\nnew\nc\nd\n"))
        assertEquals("ad-", authors("a\nb\nc\nd\n", "a\nd\n"))
        assertEquals("--abcd-", authors("a\nb\nc\nd\n", "x\ny\na\nb\nc\nd\n"))
        assertEquals("bc--", authors("a\nb\nc\nd\n", "b\nc\nD\n"))
        assertEquals("a-c--", authors("a\nb\nc\nd\n", "a\n1\nc\n2\n"))
    }

    @Test
    fun theLastLineMayHaveNoBreak() {
        assertEquals("abc", authors("a\nb\nc", "a\nb\nc"))
        assertEquals("a-c", authors("a\nb\nc", "a\nB\nc"))
        assertEquals("ab", authors("a\nb\nc", "a\nb\n").take(2))
        assertEquals("-", authors("a\nb\n", ""))
    }

    @Test
    fun windowsBreaksAreTheSameLines() {
        assertEquals("a-c-", authors("a\nb\nc\n", "a\r\nB\r\nc\r\n"))
    }

    @Test
    fun theDayIsTheAuthorsOwn() {
        assertEquals("1970-01-01", GitProgram.dayOf(0, "+0000"))
        assertEquals("1969-12-31", GitProgram.dayOf(0, "-0130"))
        assertEquals("2024-02-29", GitProgram.dayOf(1_709_164_800, "+0000"))
        assertEquals("2024-03-01", GitProgram.dayOf(1_709_249_400, "+0200"))
        assertEquals("2026-12-31", GitProgram.dayOf(1_798_761_599, "+0000"))
        assertEquals("2027-01-01", GitProgram.dayOf(1_798_761_599, "+0100"))
        assertEquals("2000-12-31", GitProgram.dayOf(978_220_800, ""))
    }
}
