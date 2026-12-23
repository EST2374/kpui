package dev.kpui.examples.keyboard

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The space bar's caret in a field that gets to its arrow keys later than the keyboard sends them. */
class CaretKeysTest {
    /** An app's field: a key waits until the app [works] it off; one it has no room for moves the focus. */
    private class BusyField(val text: String, var caret: Int, val reports: Boolean = true) : CaretKeys.Field {
        val keys = CaretKeys(this)
        val sent = ArrayList<EditKey>()
        private val waiting = ArrayDeque<EditKey>()
        var focused = true

        override fun before(length: Int) = text.substring((caret - length).coerceAtLeast(0), caret)
        override fun after(length: Int) = text.substring(caret, (caret + length).coerceAtMost(text.length))
        override fun press(key: EditKey) {
            sent += key
            waiting += key
        }

        /** The app gets to the keys sent so far, and to those its reports bring, at [now]. */
        fun works(now: Long = 0) {
            while (waiting.isNotEmpty()) {
                val was = caret
                val line = text.lastIndexOf('\n', caret - 1) + 1
                val end = text.indexOf('\n', caret).let { if (it < 0) text.length else it }
                when (waiting.removeFirst()) {
                    EditKey.Left -> if (caret == 0) focused = false else caret -= if (text[caret - 1].isLowSurrogate()) 2 else 1
                    EditKey.Right -> if (caret == text.length) focused = false else caret += if (text[caret].isHighSurrogate()) 2 else 1
                    EditKey.Up -> if (caret == 0) focused = false else if (line == 0) caret = 0 else {
                        val above = text.lastIndexOf('\n', line - 2) + 1
                        caret = minOf(above + caret - line, line - 1)
                    }
                    EditKey.Down -> if (caret == text.length) focused = false else if (end == text.length) caret = end else {
                        val below = text.indexOf('\n', end + 1).let { if (it < 0) text.length else it }
                        caret = minOf(end + 1 + caret - line, below)
                    }
                    else -> Unit
                }
                if (reports) keys.moved(caret - was, now)
            }
        }
    }

    @Test
    fun aQuickDragPastTheFirstOrLastLineStaysInTheField() {
        val up = BusyField("one\ntwo\nthree", 5)
        // Three moves of the finger before the app got to the first arrow.
        repeat(3) { up.keys.lines(-2, 0) }
        up.works()
        assertTrue(up.focused, "sent ${up.sent}")
        assertEquals(0, up.caret)

        val down = BusyField("one\ntwo\nthree", 5)
        repeat(3) { down.keys.lines(2, 0) }
        down.works()
        assertTrue(down.focused, "sent ${down.sent}")
        assertEquals(down.text.length, down.caret)
    }

    @Test
    fun everyLineAskedForIsGone() {
        val field = BusyField("a\nb\nc\nd\ne", 0)
        field.keys.lines(3, 0)
        assertEquals(1, field.sent.size, "the others wait for the field")
        field.works()
        assertEquals(6, field.caret)
        // Back again before the app got to it: the two together are one line down.
        field.keys.lines(1, 0)
        field.keys.lines(1, 0)
        field.keys.lines(-1, 0)
        field.works()
        assertEquals(8, field.caret)
    }

    @Test
    fun aQuickSlideStopsAtTheTextsEnds() {
        val field = BusyField("a 👍 b", 3 + 1)
        repeat(4) { field.keys.columns(2, 0) }
        field.works()
        assertTrue(field.focused, "sent ${field.sent}")
        assertEquals(field.text.length, field.caret)
        repeat(4) { field.keys.columns(-2, 0) }
        field.works()
        assertTrue(field.focused, "sent ${field.sent}")
        assertEquals(0, field.caret)
        // At the end what was too much is forgotten: the way back begins at once.
        field.keys.columns(1, 0)
        field.works()
        assertEquals(1, field.caret)
    }

    @Test
    fun aFieldThatNeverReportsIsNotWaitedForForever() {
        val field = BusyField("a\nb\nc\nd\ne", 0, reports = false)
        field.keys.lines(1, 0)
        field.works()
        field.keys.lines(1, 100)
        assertEquals(1, field.sent.size, "still waiting")
        field.keys.lines(1, 700)
        field.works()
        field.keys.lines(1, 750)
        field.works()
        assertEquals(8, field.caret, "sent ${field.sent}")
    }

    @Test
    fun whatIsTypedNextEndsTheMove() {
        val field = BusyField("a\nb\nc\nd\ne", 0)
        field.keys.lines(3, 0)
        field.keys.stop()
        field.works()
        assertEquals(2, field.caret)
        assertFalse(field.sent.size > 1, "sent ${field.sent}")
    }
}
