package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Back and Forward, recent files and Go to Line's input, on the model alone. */
class NavigationTest {
    @Test
    fun backAndForwardWalkThroughTheJumps() {
        val history = NavigationHistory()
        assertNull(history.back(Place("a", 0)))
        history.jumped(Place("a", 10), Place("b"))
        history.jumped(Place("b", 5), Place("b"))
        // Where the caret is now takes the place of the entry Back leaves.
        assertEquals(Place("b", 5), history.back(Place("b", 80)))
        assertEquals(Place("a", 10), history.back(Place("b", 5)))
        assertFalse(history.canGoBack)
        assertEquals(Place("b", 5), history.forward(Place("a", 12)))
        assertEquals(Place("b", 80), history.forward(Place("b", 5)))
        assertNull(history.forward(Place("b", 80)))
        assertEquals(Place("b", 5), history.back(Place("b", 80)))
        assertEquals(Place("a", 12), history.back(Place("b", 5)), "the caret moved on in a before going forward")
    }

    @Test
    fun aJumpAfterGoingBackDropsWhatLayAhead() {
        val history = NavigationHistory()
        history.jumped(Place("a", 1), Place("b"))
        history.jumped(Place("b", 2), Place("c"))
        history.back(Place("c", 3))
        history.jumped(Place("b", 4), Place("d"))
        assertFalse(history.canGoForward)
        assertEquals(Place("b", 4), history.back(Place("d", 0)))
        assertEquals(Place("a", 1), history.back(Place("b", 4)))
    }

    @Test
    fun forgettingAFileTakesItsPlacesOut() {
        val history = NavigationHistory()
        history.jumped(Place("a", 1), Place("b"))
        history.jumped(Place("b", 2), Place("c"))
        history.forget("b")
        assertEquals(Place("a", 1), history.back(Place("c", 0)))
        assertTrue(history.canGoForward)
    }

    @Test
    fun recentFilesKeepTheLatestFirst() {
        val recent = RecentFiles(limit = 3)
        for (path in listOf("a", "b", "c", "a", "d")) recent.touch(path)
        assertEquals(listOf("d", "a", "c"), recent.paths)
    }

    @Test
    fun goToLineReadsALineAndAColumn() {
        assertEquals(12 to 1, parseLineColumn("12"))
        assertEquals(12 to 5, parseLineColumn(" 12:5 "))
        assertEquals(3 to 1, parseLineColumn("3:"))
        assertNull(parseLineColumn(""))
        assertNull(parseLineColumn("x"))
        assertNull(parseLineColumn("0"))
        assertNull(parseLineColumn("1:2:3"))
    }
}
