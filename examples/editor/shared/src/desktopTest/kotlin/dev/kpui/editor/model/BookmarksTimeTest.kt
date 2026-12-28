package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/** With the desktop's tests, as [HeaderLinesTimeTest] is: what is told here is how long the JVM takes. */
class BookmarksTimeTest {
    @Test
    fun marksOfAFileThatWasWrittenAnewAreFoundAtOnce() {
        val rope = Rope.of((0 until 40_000).joinToString("\n") { "line $it" })
        // None is where it was: half of them are far away, half are gone.
        val marks = (0 until 400).map { Bookmark(it * 97, if (it % 2 == 0) "line ${39_999 - it * 97}" else "gone $it") }
        val lines: List<Int>
        val took = measureTime { lines = linesOf(marks, rope) }
        assertEquals(400, lines.size)
        assertEquals(97, lines[0])
        assertTrue(39_999 in lines)
        assertTrue(took < 5.seconds, "took $took")
    }
}
