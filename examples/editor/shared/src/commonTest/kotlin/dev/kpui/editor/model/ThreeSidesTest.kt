package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThreeSidesTest {
    private fun lay(text: String, base: String?, mine: String, theirs: String, isRebased: Boolean = false): ThreeSides {
        val conflicts = Conflict.allIn(text, isRebased)
        return ThreeSides.of(text, conflicts, Conflict.before(text, conflicts, base?.let { Rope.of(it) }), Rope.of(mine), Rope.of(theirs))
    }

    private fun Rope.at(line: Int): String = if (line < 0) "~" else line(line)

    private fun ThreeSides.shown(): List<String> = List(size) { row ->
        val block = blockAt(row)
        val sign = if (block == null) " " else if (block.conflict >= 0) "${block.conflict}" else if (block.mine && block.theirs) "=" else if (block.mine) "<" else ">"
        "$sign ${mine.at(mineAt(row))}|${result.at(resultAt(row))}|${theirs.at(theirsAt(row))}"
    }

    @Test
    fun laysTheSidesBesideWhatTheMergeHas() {
        val base = "a\nold\nb\nc\nd\n"
        val mine = "a\nmine 1\nmine 2\nb\nC\nd\n"
        val theirs = "new\na\ntheirs\nb\nc\nd\n"
        val text = "new\na\n<<<<<<< HEAD\nmine 1\nmine 2\n=======\ntheirs\n>>>>>>> x\nb\nC\nd\n"
        val sides = lay(text, base, mine, theirs)
        assertEquals(listOf("< ~|new|new", "  a|a|a", "0 mine 1|old|theirs", "0 mine 2|~|~", "  b|b|b", "> C|C|c", "  d|d|d"), sides.shown())
        assertEquals(listOf(0 to 1, 2 to 4, 5 to 6), sides.blocks.map { it.firstRow to it.toRow })
        assertNull(sides.blockAt(1))
        // Nobody knows what stood there: the middle is empty.
        assertEquals(listOf("0 mine 1|~|theirs", "0 mine 2|~|~"), lay(text, null, mine, theirs).shown().slice(2..3))
        // Solved, the middle has what was kept, and only the other side is other than that.
        val solved = lay("new\na\nmine 1\nmine 2\nb\nC\nd\n", base, mine, theirs)
        assertEquals(listOf("> mine 1|mine 1|theirs", "> mine 2|mine 2|~"), solved.shown().slice(2..3))
        assertEquals(listOf("= mine 1|both|theirs", "= mine 2|~|~"), lay("new\na\nboth\nb\nC\nd\n", base, mine, theirs).shown().slice(2..3))
    }

    @Test
    fun conflictsWithoutLinesOnOneSideAndAtTheEnds() {
        // Both put something at the start, one took the end out; Windows' line breaks in the file alone.
        val text = "<<<<<<< HEAD\r\nm\r\n=======\r\nt\r\n>>>>>>> x\r\na\r\n<<<<<<< HEAD\r\n=======\r\nend 2\r\n>>>>>>> x\r\n"
        assertEquals(listOf("0 m|~|t", "  a|a|a", "1 ~|end|end 2"), lay(text, "a\nend\n", "m\na\n", "t\na\nend 2\n").shown())
        assertEquals(listOf("0 t|~|m", "  a|a|a", "1 end 2|end|~"), lay(text, "a\nend\n", "t\na\nend 2\n", "m\na\n", isRebased = true).shown())
        // The last line without a break of its own.
        assertEquals(listOf("  a|a|a", "0 m|b|t"), lay("a\n<<<<<<< HEAD\nm\n=======\nt\n>>>>>>> x\n", "a\nb", "a\nm", "a\nt").shown())
        assertEquals(emptyList(), lay("", "", "", "").shown())
        assertEquals(listOf("  a|a|a"), lay("a", "a", "a", "a").shown())
    }

    // What one side put in beside a line that the other changed is a place of its own.
    @Test
    fun changesThatOnlyTouchStayApart() {
        assertEquals(listOf("  a|a|a", "> b|b|B", "< C|c|c"), lay("a\nb\nc\n", null, "a\nb\nC\n", "a\nB\nc\n").shown())
        assertEquals(listOf("= m|~|t", "  a|a|a"), lay("a\n", null, "m\na\n", "t\na\n").shown())
    }

    // Each side's lines all come, once and in their order, whatever was changed.
    @Test
    fun losesNoLine() {
        val random = Random(7)
        fun changed(lines: List<String>, name: String) = lines.flatMap { line ->
            when (random.nextInt(8)) {
                0 -> listOf("$line $name")
                1 -> emptyList()
                2 -> listOf("$name ${random.nextInt(3)}", line)
                else -> listOf(line)
            }
        }
        repeat(400) {
            val base = List(random.nextInt(14)) { "${random.nextInt(5)}" }
            val (mine, theirs, now) = listOf("m", "t", "r").map { changed(base, it) }
            // A few conflicts somewhere in it, of lines that are on the sides or not.
            val text = now.joinToString("") { if (random.nextInt(6) == 0) "<<<<<<< HEAD\n$it\n=======\n$it t\n>>>>>>> x\n" else "$it\n" }
            val sides = lay(text, base.joinToString("") { "$it\n" }, mine.joinToString("") { "$it\n" }, theirs.joinToString("") { "$it\n" })
            fun all(of: (Int) -> Int) = (0 until sides.size).map(of).filter { it >= 0 }
            assertEquals(mine.indices.toList(), all(sides::mineAt), text)
            assertEquals(theirs.indices.toList(), all(sides::theirsAt), text)
            assertEquals((0 until sides.result.lineCount - 1).toList(), all(sides::resultAt), text)
            // Outside of the blocks all three are the same.
            for (row in 0 until sides.size) if (sides.blockAt(row) == null) {
                assertEquals(1, setOf(sides.mine.at(sides.mineAt(row)), sides.result.at(sides.resultAt(row)), sides.theirs.at(sides.theirsAt(row))).size, text)
            }
            val numbers = sides.blocks.map { it.conflict }.filter { it >= 0 }
            assertEquals(numbers.distinct().sorted(), numbers)
            assertTrue(sides.blocks.zipWithNext().all { (one, next) -> one.toRow <= next.firstRow })
        }
    }
}
