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

    @Test
    fun marksThatDoNotBelongTogetherAreText() {
        assertEquals(0, Conflict.allIn("Title\n=======\ntext <<<<<<< HEAD\n<<<<<<<< x\n").size)
        assertEquals(0, Conflict.allIn("<<<<<<< HEAD\na\n=======\nb\n").size)
        assertEquals(0, Conflict.allIn("<<<<<<< HEAD\na\n>>>>>>> x\n").size)
        // Begun twice: the second is whole.
        assertEquals(listOf(2), Conflict.allIn("<<<<<<< HEAD\na\n<<<<<<< HEAD\nb\n=======\nc\n>>>>>>> x\n").map { it.fromLine })
    }
}
