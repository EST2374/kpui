package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class FileDiffTest {
    // As a patch: "-" gone, "+" new, " " the same, "@" lines left out.
    private fun shown(diff: FileDiff, around: Int = 1, opened: Set<Int> = emptySet()): List<String> = diff.rows(around, opened).map { row ->
        when (row) {
            is DiffRow.Gap -> "@${row.new}+${row.count}"
            is DiffRow.Line -> if (row.isRemoved) "-" + diff.old.line(row.old) else (if (row.isAdded) "+" else " ") + diff.new.line(row.new)
        }
    }

    private val old = (1..9).joinToString("") { "$it\n" }

    @Test
    fun showsWhatDiffersAndSomeLinesAround() {
        val diff = FileDiff(old, old.replace("4\n", "four\nfive\n").replace("9\n", ""))
        assertEquals(listOf("@0+2", " 3", "-4", "+four", "+five", " 5", "@6+2", " 8", "-9"), shown(diff))
        assertEquals(2 to 2, diff.added to diff.removed)
        assertEquals(listOf(" 5", " 6", " 7", " 8"), shown(diff, opened = setOf(6)).filter { it[0] == ' ' }.drop(1))
        // Each line keeps its number in both.
        assertEquals(DiffRow.Line(7, 8), diff.rows(1)[7])
        // A single line is not left out.
        assertEquals(listOf(" 1", " 2", " 3", "-4"), shown(diff, around = 2).take(4))
    }

    @Test
    fun aNewAndAGoneFile() {
        assertEquals(listOf("+a", "+b"), shown(FileDiff("", "a\nb")))
        assertEquals(listOf("-a", "-b"), shown(FileDiff("a\nb\n", "")))
        assertEquals(emptyList(), shown(FileDiff("", "")))
    }

    @Test
    fun howLinesEndIsNotADifference() {
        assertEquals(emptyList(), shown(FileDiff("a\r\nb\r\n", "a\nb\n")))
        assertEquals(listOf(" a", "-b", "+c"), shown(FileDiff("a\r\nb\r\n", "a\r\nc\r\n")))
        assertEquals(listOf("-a", "+a"), shown(FileDiff("a", "a\n")), "a last line that was not ended")
    }
}
