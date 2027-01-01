package dev.kpui.native

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FrameTimesTest {
    @Test
    fun aTimeAskedForWhileAnEarlierOneWaitsIsKept() {
        // As a laptop's log had it: a drawing asks for 79778, the minute brings a frame at 79774
        // that takes until 79783 and asks for 79813, and the frame at 79778 asks for nothing.
        val times = FrameTimes()
        assertTrue(times.ask(79778))
        assertFalse(times.ask(79813))
        assertFalse(times.due(79777))
        assertTrue(times.due(79789))
        assertEquals(79813, times.next)
        assertFalse(times.due(79795))
        assertTrue(times.due(79813))
        assertEquals(Long.MAX_VALUE, times.next)
        assertFalse(times.due(Long.MAX_VALUE - 1))
    }

    @Test
    fun anEarlierTimeComesFirstAndTheOneBeforeItAfter() {
        val times = FrameTimes()
        times.ask(500)
        assertTrue(times.ask(100))
        assertEquals(100, times.next)
        assertTrue(times.due(100))
        assertEquals(500, times.next)
    }

    @Test
    fun ofTheLaterTimesTheOneAskedForLastIsKept() {
        // The window took a frame for the one it had asked for each time, or it had not asked again.
        val times = FrameTimes()
        times.ask(100)
        times.ask(300)
        times.ask(500)
        assertTrue(times.due(100))
        assertEquals(500, times.next)
    }

    @Test
    fun theSameTimeTwiceIsOneFrame() {
        val times = FrameTimes()
        times.ask(100)
        assertFalse(times.ask(100))
        assertTrue(times.due(100))
        assertEquals(Long.MAX_VALUE, times.next)
    }
}
