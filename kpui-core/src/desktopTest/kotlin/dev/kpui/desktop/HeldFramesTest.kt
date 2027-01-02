package dev.kpui.desktop

import kotlin.test.Test
import kotlin.test.assertEquals

class HeldFramesTest {
    private var now = 0L

    // When the next frame may start, as a window with a highest rate says it.
    private var due = 0L
    private var drawn = 0
    private val timers = ArrayList<Pair<Long, () -> Unit>>()
    private val frames = HeldFrames(
        wait = { (due - now).coerceAtLeast(0L) },
        draw = {
            drawn++
            due = now + STEP
        },
        later = { millis, then -> timers += (now + millis) to then },
    )

    private fun advanceTo(time: Long) {
        while (true) {
            val next = timers.filter { it.first <= time }.minByOrNull { it.first } ?: break
            timers -= next
            now = next.first
            next.second()
        }
        now = time
    }

    @Test
    fun aFrameAfterAPauseIsNotHeld() {
        now = 1_000
        frames.request()
        assertEquals(1, drawn)
        assertEquals(0, timers.size)
    }

    @Test
    fun framesThatFollowWaitForTheirStep() {
        frames.request()
        // What an animation asks for at the end of its frame, and whatever else asks meanwhile.
        frames.request()
        now = 5
        frames.request()
        assertEquals(1, drawn)
        assertEquals(1, timers.size, "one timer for all of them")
        advanceTo(STEP - 1)
        assertEquals(1, drawn)
        advanceTo(STEP)
        assertEquals(2, drawn)
    }

    @Test
    fun inputEndsTheWait() {
        frames.request()
        frames.request()
        now = 10
        // A key came: the window waits for nothing any more.
        due = 0
        frames.request()
        assertEquals(2, drawn)
        // The timer of the frame that was held finds it drawn, and asks for none of its own.
        advanceTo(STEP)
        assertEquals(2, drawn)
        // The next one waits from the frame of the key.
        frames.request()
        assertEquals(2, drawn)
        advanceTo(10 + STEP)
        assertEquals(3, drawn)
    }

    @Test
    fun aTimerThatFiresEarlyWaitsForTheRest() {
        frames.request()
        frames.request()
        // The step grew while the timer ran, as when the rate is lowered.
        due = STEP + 7
        advanceTo(STEP)
        assertEquals(1, drawn)
        advanceTo(STEP + 7)
        assertEquals(2, drawn)
    }

    private companion object {
        const val STEP = 33L
    }
}
