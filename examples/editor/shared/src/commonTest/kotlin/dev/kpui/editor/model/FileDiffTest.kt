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
    fun aPartOfTheChanges() {
        val new = old.replace("2\n", "").replace("4\n", "four\nfive\n").replace("7\n", "7\n7a\n").replace("9\n", "nine")
        val diff = FileDiff(old, new)
        assertEquals(listOf(1, 3, 7, 8), diff.changeStarts)
        assertEquals(new, diff.part(emptySet()))
        assertEquals(old, diff.part(diff.changeStarts.toSet()))
        assertEquals(old.replace("4\n", "four\nfive\n"), diff.part(setOf(1, 7, 8)))
        assertEquals(new.replace("four\nfive\n", "4\n"), diff.part(setOf(3)))
        assertEquals(old.replace("9\n", "nine"), diff.part(setOf(1, 3, 7)))
        // Each line knows its change.
        val lines = diff.rows(9).filterIsInstance<DiffRow.Line>().map { line -> (if (line.isRemoved) diff.old.line(line.old) else diff.new.line(line.new)) to diff.changeOf(line) }
        assertEquals(listOf("2" to 1, "4" to 3, "four" to 3, "five" to 3, "7a" to 7, "9" to 8, "nine" to 8), lines.filter { it.second >= 0 })
    }

    @Test
    fun aPartEndsItsLinesAsTheOldTextDoes() {
        val new = "A\nb\nC\n"
        assertEquals("A\r\nb\r\nc\r\n", FileDiff("a\r\nb\r\nc\r\n", new.replace("\n", "\r\n")).part(setOf(2)))
        // Git keeps plain breaks where the file on disk has those of Windows.
        assertEquals("a\nb\nC\n", FileDiff("a\nb\nc\n", new.replace("\n", "\r\n")).part(setOf(0)))
        assertEquals("a\r\nb", FileDiff("a", "a\r\nb").part(emptySet()))
        assertEquals(true, FileDiff("a\r\nb\r\n", "a\n").splits)
        assertEquals(false, FileDiff("a\r\nb\n", "a\n").splits, "no telling how a line should end")
        assertEquals(false, FileDiff("a\uFFFD\n", "a\n").splits, "another encoding would be lost")
    }

    @Test
    fun howLinesEndIsNotADifference() {
        assertEquals(emptyList(), shown(FileDiff("a\r\nb\r\n", "a\nb\n")))
        assertEquals(listOf(" a", "-b", "+c"), shown(FileDiff("a\r\nb\r\n", "a\r\nc\r\n")))
        assertEquals(listOf("-a", "+a"), shown(FileDiff("a", "a\n")), "a last line that was not ended")
    }
}
