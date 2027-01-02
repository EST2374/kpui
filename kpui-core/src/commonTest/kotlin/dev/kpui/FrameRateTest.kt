package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** [Window.maxFrameRate]: which frames a host has to hold back, and for how long. */
@OptIn(ExperimentalKpuiApi::class)
class FrameRateTest {
    private class Page : View() {
        override fun render(): Element = div {
            size(200.px, 200.px)
            onKeyDown { }
            onTextInput { }
            onMouseDown { }
        }
    }

    private val window = Window(FakeHost(), Page()).also {
        it.testNanos = 0L
        it.draw(200f, 200f)
    }

    private fun at(millis: Long) {
        window.testNanos = millis * MILLI
    }

    private fun drawAt(millis: Long) {
        at(millis)
        window.draw(200f, 200f)
    }

    private fun waitAt(millis: Long): Long {
        at(millis)
        return window.frameWaitNanos()
    }

    @Test
    fun withoutALimitNothingWaits() {
        drawAt(100)
        assertEquals(0L, waitAt(100))
        assertEquals(0L, waitAt(101))
    }

    @Test
    fun framesThatFollowWaitForTheirStep() {
        window.maxFrameRate = 25f
        drawAt(100)
        assertEquals(STEP, waitAt(100))
        assertEquals(STEP - 3 * MILLI, waitAt(103))
        assertEquals(1L * MILLI, waitAt(139))
        assertEquals(0L, waitAt(140))
        assertEquals(0L, waitAt(141))
    }

    @Test
    fun aFrameThatIsALittleLateKeepsTheSteps() {
        window.maxFrameRate = 25f
        drawAt(100)
        // A timer fired two milliseconds after its time: the frame after it is not two later too.
        drawAt(142)
        assertEquals(0L, waitAt(180))
        drawAt(181)
        assertEquals(39L * MILLI, waitAt(181))
        assertEquals(0L, waitAt(220))
    }

    @Test
    fun afterAPauseTheFirstFrameComesAtOnce() {
        window.maxFrameRate = 25f
        drawAt(100)
        assertEquals(0L, waitAt(500))
        drawAt(500)
        // And the steps start with it, not with where the old ones would be.
        assertEquals(STEP, waitAt(500))
        drawAt(547)
        assertEquals(33L * MILLI, waitAt(547))
    }

    @Test
    fun whatTheUserDoesShowsAtOnce() {
        window.maxFrameRate = 25f
        drawAt(100)
        window.mouseDown(10f, 10f)
        window.mouseUp(10f, 10f)
        drawAt(100)

        assertTrue(waitAt(105) > 0L)
        window.keyDown("a")
        assertEquals(0L, waitAt(105), "a key")
        drawAt(105)
        assertEquals(STEP, waitAt(105), "the steps go on from the key's frame")

        window.textInput("a")
        assertEquals(0L, waitAt(106), "typed text")
        drawAt(106)

        window.mouseDown(10f, 10f)
        assertEquals(0L, waitAt(107), "a pressed button")
        drawAt(107)
        window.mouseUp(10f, 10f)
        assertEquals(0L, waitAt(108), "a button let go")
        drawAt(108)

        window.touchDown(1, 10f, 10f, 109)
        assertEquals(0L, waitAt(109), "a finger")
        drawAt(109)
    }

    @Test
    fun movementDoesNotEndTheWait() {
        window.maxFrameRate = 25f
        drawAt(100)
        window.mouseMove(20f, 20f)
        window.scroll(20f, 20f, 0f, 30f)
        // A key that is held repeats about as often as the frames come anyway.
        window.keyDown("a", isRepeat = true)
        assertEquals(STEP - 5 * MILLI, waitAt(105))
    }

    @Test
    fun framesOfTheHostsOwnDoNotPushTheNextAway() {
        window.maxFrameRate = 25f
        drawAt(100)
        // A window that is being resized is drawn for every size, whatever the rate.
        for (millis in 104L..136L step 4) drawAt(millis)
        assertEquals(STEP, waitAt(136))
        assertEquals(0L, waitAt(176))
    }

    @Test
    fun theWaitIsNeverLongerThanAStep() {
        window.maxFrameRate = 5f
        drawAt(100)
        assertEquals(200L * MILLI, waitAt(100))
        window.maxFrameRate = 25f
        assertEquals(STEP, waitAt(100))
        window.maxFrameRate = 0f
        assertEquals(0L, waitAt(100))
    }

    @Test
    fun thirtyASecond() {
        window.maxFrameRate = 30f
        drawAt(0)
        var frames = 0
        // A host that draws whenever it may, looking every millisecond.
        for (millis in 1L..1_000L) {
            if (waitAt(millis) == 0L) {
                drawAt(millis)
                frames++
            }
        }
        assertEquals(30, frames)
    }

    @Test
    fun aNegativeRateIsRefused() {
        assertFailsWith<IllegalArgumentException> { window.maxFrameRate = -1f }
    }

    private companion object {
        const val MILLI = 1_000_000L

        // Of 25 frames a second.
        const val STEP = 40L * MILLI
    }
}
