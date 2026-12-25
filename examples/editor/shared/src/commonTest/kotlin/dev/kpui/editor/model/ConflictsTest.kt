package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ConflictsTest {
    private val two = "a\n<<<<<<< HEAD\nmine 1\nmine 2\n=======\ntheirs\n>>>>>>> fix/total\nb\n<<<<<<< HEAD\n=======\nnew\n>>>>>>> fix/total\n"

    @Test
    fun readsWhatGitMarks() {
        val (first, second) = Conflict.allIn(two)
        assertEquals(listOf(1, 4, 7), listOf(first.fromLine, first.middleLine, first.toLine))
        assertEquals("HEAD" to "fix/total", first.mine to first.theirs)
        assertEquals("mine 1\nmine 2\n", first.keep(ConflictSide.Mine))
        assertEquals("theirs\n", first.keep(ConflictSide.Theirs))
        assertEquals("mine 1\nmine 2\ntheirs\n", first.keep(ConflictSide.Both))
        assertEquals("a\nb\n", two.removeRange(second.start, second.end).removeRange(first.start, first.end))
        assertEquals(
            listOf(null, null, ConflictSide.Mine, ConflictSide.Mine, null, ConflictSide.Theirs, null, null),
            (0..7).map { first.sideOf(it) },
        )
        // One side took the lines out.
        assertEquals(listOf("", "new\n"), listOf(ConflictSide.Mine, ConflictSide.Theirs).map { second.keep(it) })
        assertEquals(8 to 12, second.fromLine to second.toLine)
    }

    // There Git puts the other branch first, since it is what my commits are put on.
    @Test
    fun mineComesSecondInARebase() {
        val (first, second) = Conflict.allIn(two, isRebased = true)
        assertEquals("fix/total" to "HEAD", first.mine to first.theirs)
        assertEquals("theirs\n" to "mine 1\nmine 2\n", first.keep(ConflictSide.Mine) to first.keep(ConflictSide.Theirs))
        assertEquals("mine 1\nmine 2\ntheirs\n", first.keep(ConflictSide.Both), "both stay in the order of the text")
        assertEquals(listOf(ConflictSide.Theirs, ConflictSide.Theirs, ConflictSide.Mine), listOf(2, 3, 5).map { first.sideOf(it) })
        assertEquals("new\n" to "", second.keep(ConflictSide.Mine) to second.keep(ConflictSide.Theirs))
    }

    @Test
    fun knowsWhatBothChangedAndWindowsBreaks() {
        val one = Conflict.allIn("<<<<<<< ours\r\nx\r\n||||||| 1a2b3c4\r\nold\r\n=======\r\ny\r\n>>>>>>> theirs").single()
        assertEquals("x\r\n" to "y\r\n", one.keep(ConflictSide.Mine) to one.keep(ConflictSide.Theirs))
        assertEquals("ours" to "theirs", one.mine to one.theirs)
        assertEquals(listOf(null, ConflictSide.Mine, null, null, null, ConflictSide.Theirs, null), (0..6).map { one.sideOf(it) })
    }

    private fun before(text: String, base: String?, isRebased: Boolean = false): List<String?> =
        Conflict.before(text, Conflict.allIn(text, isRebased), base?.let { Rope.of(it) }).map { it?.toString() }

    @Test
    fun findsWhatStoodThereBefore() {
        // The first was changed on both sides, in the second nothing stood.
        assertEquals(listOf<String?>("old 1\nold 2\n", ""), before(two, "a\nold 1\nold 2\nb\n"))
        assertEquals(listOf<String?>("old 1\nold 2\n", ""), before(two, "a\nold 1\nold 2\nb\n", isRebased = true))
        // Lines above that only one of them has move it; what mine left out counts too.
        assertEquals(listOf<String?>("old\n", "gone\n"), before("new\nnew\n$two", "a\nold\nb\ngone\n"))
        assertEquals(listOf<String?>(null, null), before(two, null))
        assertEquals(emptyList(), before("a\n", "b\n"))
        assertEquals(listOf<String?>("", ""), before(two, ""), "the file was empty")
    }

    // Git leaves out of a conflict what both made the same of a line.
    @Test
    fun findsWhatOnlyAPartOfTheChangeStandsFor() {
        val text = "a\nsame\n<<<<<<< HEAD\nmine\n=======\ntheirs\n>>>>>>> x\nend\n"
        assertEquals(listOf<String?>("old\n"), before(text, "a\nold\nend\n"))
        // Mine changed two lines where theirs changed one of them.
        val wide = "a\n<<<<<<< HEAD\nB\nC\n=======\nB2\nc\n>>>>>>> x\nd\n"
        assertEquals(listOf<String?>("b\nc\n"), before(wide, "a\nb\nc\nd\n"))
        // The other way round, and at the end of a file without a last line break.
        assertEquals(listOf<String?>("b\nc"), before("a\n<<<<<<< HEAD\nb\nC\n=======\nB\nc\n>>>>>>> x", "a\nb\nc"))
    }

    // A conflict that is solved in the middle does not move the others.
    @Test
    fun findsItWhileOthersAreSolved() {
        val base = "1\n2\n3\n4\n5\n"
        fun conflict(line: Int) = "<<<<<<< HEAD\nmine $line\n=======\ntheirs $line\nand more\n>>>>>>> x\n"
        assertEquals(listOf<String?>("1\n", "3\n", "5\n"), before(conflict(1) + "2\n" + conflict(3) + "4\n" + conflict(5), base))
        assertEquals(listOf<String?>("1\n", "5\n"), before(conflict(1) + "2\nmine 3\ntheirs 3\nand more\n4\n" + conflict(5), base))
        assertEquals(listOf<String?>("1\n", "5\n"), before((conflict(1) + "2\n4\n" + conflict(5)).replace("\n", "\r\n"), base))
    }

    @Test
    fun takesWhatTheMarksSay() {
        val text = "<<<<<<< ours\r\nx\r\n||||||| 1a2b3c4\r\nold\r\n=======\r\ny\r\n>>>>>>> theirs\r\n"
        assertEquals(listOf<String?>("old\n"), before(text, null))
        assertEquals(listOf<String?>("old\n"), before(text, "something else\n"))
        assertEquals(listOf<String?>("old\n", null), before(text + two.substringBefore("b\n"), null))
    }

    @Test
    fun marksThatDoNotBelongTogetherAreText() {
        assertEquals(0, Conflict.allIn("Title\n=======\ntext <<<<<<< HEAD\n<<<<<<<< x\n").size)
        assertEquals(0, Conflict.allIn("<<<<<<< HEAD\na\n=======\nb\n").size)
        assertEquals(0, Conflict.allIn("<<<<<<< HEAD\na\n>>>>>>> x\n").size)
        // Begun twice: the second is whole.
        assertEquals(listOf(2), Conflict.allIn("<<<<<<< HEAD\na\n<<<<<<< HEAD\nb\n=======\nc\n>>>>>>> x\n").map { it.fromLine })
    }
}
