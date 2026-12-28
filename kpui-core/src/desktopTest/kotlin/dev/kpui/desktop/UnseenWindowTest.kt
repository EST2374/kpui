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
        // The frame that waited is still in the way of the next one for a second.
        assertEquals(UnseenWindow.CLEAR_MILLIS, window.wait(2_000))
        assertEquals(50, window.wait(3_200))
        assertEquals(0, window.wait(9_000))
        window.drawn(3_250)
        assertEquals(UnseenWindow.FRAME_MILLIS, window.wait(3_250))
        assertEquals(200, window.wait(3_300))
    }

    @Test
    fun aQuickFrameAloneDoesNotSayThatTheWindowIsSeen() {
        unseenSince(2_000)
        assertFalse(window.triesScreen(3_999))
        assertTrue(window.triesScreen(4_000))
        window.shown(now = 4_010, took = 5)
        assertTrue(window.isUnseen)
        // The one after it tells, and it comes before Xwayland lets the first go.
        assertEquals(UnseenWindow.ASK_MILLIS, window.wait(4_010))
        assertTrue(window.triesScreen(4_860))
        window.shown(now = 5_010, took = 150)
        assertTrue(window.isUnseen)
        assertFalse(window.triesScreen(9_009))
        window.shown(now = 9_020, took = 5)
        window.shown(now = 9_880, took = 5)
        assertFalse(window.isUnseen)
    }

    @Test
    fun twoFramesFarApartTellNothing() {
        unseenSince(2_000)
        window.shown(now = 4_010, took = 5)
        // Nothing was drawn for a while: the first is long gone, seen or not.
        window.shown(now = 9_000, took = 5)
        assertTrue(window.isUnseen)
        window.shown(now = 9_855, took = 5)
        assertFalse(window.isUnseen)
    }

    @Test
    fun inputSaysThatItIsSeen() {
        unseenSince(2_000)
        window.seen()
        assertFalse(window.isUnseen)
        window.shown(now = 3_500, took = 1_000)
        assertFalse(window.isUnseen)
    }

    // As measured under Hyprland: two frames waited, and then every try held the program up for three more.
    @Test
    fun aProgramNobodySeesIsHardlyHeldUp() {
        val screen = Screen(isSeen = false)
        screen.run(until = 60_000)
        assertTrue(screen.window.isUnseen)
        assertTrue(screen.waits.count { it >= 500 } <= 2, "${screen.waits}")
        assertTrue(screen.waits.sum() < 3_500, "${screen.waits}")
        // The pauses between the tries grow, so there are few.
        assertTrue(screen.waits.size <= 12, "${screen.waits}")
    }

    @Test
    fun aWindowThatIsShownAgainIsFoundOut() {
        val screen = Screen(isSeen = false)
        screen.run(until = 30_000)
        screen.isSeen = true
        val before = screen.frames
        screen.run(until = 30_000 + UnseenWindow.LONGEST_PAUSE + 2_000)
        assertFalse(screen.window.isUnseen)
        screen.run(until = 50_000)
        assertTrue(screen.frames - before > 500, "${screen.frames - before} frames")
    }

    private fun unseenSince(now: Long) {
        window.shown(now - 1_000, took = 1_000)
        window.shown(now, took = 1_000)
        assertTrue(window.isUnseen)
    }

    // A program that always has something new to draw, under Xwayland: a frame waits until the one
    // before it is shown, which takes a step of the screen, or a second where nobody looks. One that
    // does not wait for the screen still waits for one before it that does.
    private inner class Screen(var isSeen: Boolean) {
        var now = 0L
        var frames = 0
        val waits = ArrayList<Long>()
        private var gone = 0L

        // What the event thread has to do, by its time.
        private val events = java.util.PriorityQueue<Event>(compareBy({ it.at }, { it.number }))
        private var number = 0

        // Skiko draws a frame some time after it was asked for, and then what was asked for meanwhile in one.
        private var asked = false
        private val requests = FrameRequests(
            now = { now },
            render = {
                if (!asked) {
                    asked = true
                    at(8) {
                        asked = false
                        draw(waiting = true)
                    }
                }
            },
            renderNow = { draw(waiting = false) },
            later = { millis, then -> at(millis, then) },
        )

        val window get() = requests.window

        private fun at(millis: Long, does: () -> Unit) {
            events += Event(now + millis, number++, does)
        }

        private fun draw(waiting: Boolean) {
            frames++
            if (waiting) requests.drawn()
            val drawn = now
            now = maxOf(now, gone)
            if (now > drawn) waits += now - drawn
            now += 1
            if (waiting) {
                gone = now + if (isSeen) 16 else 1_000
                at(0) { requests.shown(now - drawn) }
            }
        }

        private fun change() {
            requests.request()
            at(5) { change() }
        }

        fun run(until: Long) {
            if (events.isEmpty()) change()
            while (now < until) {
                val event = events.poll()
                now = maxOf(now, event.at)
                event.does()
            }
        }
    }

    private class Event(val at: Long, val number: Int, val does: () -> Unit)
}
