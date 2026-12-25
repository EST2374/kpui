package dev.kpui.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnseenWindowTest {
    private val window = UnseenWindow()

    @Test
    fun oneLongFrameIsNotEnough() {
        window.shown(now = 900, took = 800)
        assertFalse(window.isUnseen)
        // A quick one after it, and the next long one counts as the first again.
        window.shown(now = 920, took = 7)
        window.shown(now = 1_900, took = 950)
        assertFalse(window.isUnseen)
        window.shown(now = 2_900, took = 950)
        assertTrue(window.isUnseen)
    }

    @Test
    fun framesNobodySeesAreFew() {
        unseenSince(2_000)
        assertEquals(UnseenWindow.FRAME_MILLIS, window.wait(2_000))
        assertEquals(50, window.wait(2_200))
        assertEquals(0, window.wait(9_000))
        window.drawn(2_250)
        assertEquals(200, window.wait(2_300))
    }

    @Test
    fun itTriesTheScreenLessAndLessOften() {
        var now = 2_000L
        unseenSince(now)
        for (pause in listOf(2_000L, 4_000L, 8_000L, 16_000L, 16_000L)) {
            assertFalse(window.triesScreen(now + pause - 1))
            now += pause
            assertTrue(window.triesScreen(now))
            now += 1_000
            window.shown(now, took = 1_000)
            assertTrue(window.isUnseen)
        }
        // The screen answers: seen again, and the pauses start anew.
        window.shown(now + 16_010, took = 10)
        assertFalse(window.isUnseen)
        unseenSince(60_000)
        assertTrue(window.triesScreen(62_000))
    }

    @Test
    fun inputSaysThatItIsSeen() {
        unseenSince(2_000)
        window.seen()
        assertFalse(window.isUnseen)
        window.shown(now = 3_500, took = 1_000)
        assertFalse(window.isUnseen)
    }

    private fun unseenSince(now: Long) {
        window.shown(now - 1_000, took = 1_000)
        window.shown(now, took = 1_000)
        assertTrue(window.isUnseen)
    }
}
