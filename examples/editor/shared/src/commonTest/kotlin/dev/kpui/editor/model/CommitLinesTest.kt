package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** The lines between the commits of a log. */
class CommitLinesTest {
    // "a: b c" is the commit a after b and c.
    private fun lines(vararg commits: String, goesOn: Boolean = false): List<CommitLines> =
        CommitLines.of(commits.map { line -> GitCommit(line.substringBefore(':'), line.substringAfter(':').trim().split(' ').filter { it.isNotEmpty() }) }, goesOn)

    // Upper lines, the commit's column, lower lines.
    private fun shown(rows: List<CommitLines>): List<String> = rows.map { row ->
        fun said(all: List<CommitLines.Line>) = all.joinToString(" ") { "${it.from}${it.to}" }
        "${said(row.upper)}|${row.column}|${said(row.lower)}"
    }

    @Test
    fun leadFromEachCommitToTheOneBefore() {
        val rows = lines("c: b", "b: a", "a:")
        assertEquals(listOf("|0|00", "00|0|00", "00|0|"), shown(rows))
        assertEquals(setOf(0), rows.map { it.color }.toSet())
    }

    @Test
    fun partAtAMergeAndMeetWhereTheBranchBegan() {
        val rows = lines("m: a t", "t: s", "a: b", "s: b", "b: z", "z:")
        assertEquals(listOf("|0|00 01", "00 11|1|00 11", "00 11|0|11 00", "00 11|1|00 11", "00 10|0|00", "00|0|"), shown(rows))
        assertEquals(listOf(0, 1, 0, 1, 0, 0), rows.map { it.color })
        assertEquals(listOf(2, 2, 2, 2, 2, 1), rows.map { it.width })
    }

    @Test
    fun giveAFreeColumnToTheNextBranch() {
        // Two branches one after the other, and a third one beside the second.
        val rows = lines("x: b", "a: b", "b: c", "y: d", "z: d", "c: d", "d:")
        assertEquals(listOf(0, 1, 0, 1, 2, 0, 0), rows.map { it.column })
        assertEquals(5, rows.take(5).map { it.color }.toSet().size + 1, "b goes on with the color of x")
        assertEquals("00 10 20|0|", shown(rows).last())
    }

    @Test
    fun knowACommitThatAMergeLeadsToAlready() {
        // Both merges brought t.
        val rows = lines("m: n t", "n: a t", "t: a", "a:")
        assertEquals(listOf("|0|00 01", "00 11|0|11 00 01", "00 11|1|00 11", "00 10|0|"), shown(rows))
    }

    @Test
    fun endWhereTheOtherCommitIsNotShown() {
        assertEquals(listOf("|0|", "|0|"), shown(lines("b: x", "a: y")))
        assertEquals(listOf("|0|00", "00|1|00 11"), shown(lines("b: x", "a: y", goesOn = true)))
        // A parent above its child, by a clock that was wrong.
        assertEquals(listOf("|0|", "|0|"), shown(lines("a:", "b: a")))
        assertEquals(emptyList(), lines())
    }
}
