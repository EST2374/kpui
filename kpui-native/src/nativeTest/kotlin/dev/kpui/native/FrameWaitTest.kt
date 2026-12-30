package dev.kpui.native

import kotlin.test.Test
import kotlin.test.assertEquals

/** When a window's frames are drawn while the compositor asks for them, and while it does not. */
class FrameWaitTest {
    private class Compositor : FramePacing {
        override var waiting = false
        override fun close() {}
    }

    private val compositor = Compositor()
    private val wait = FrameWait(compositor)

    @Test
    fun aFrameWaitsUntilTheCompositorAsksForIt() {
        assertEquals(0L, wait.until, "the first one need not wait")
        wait.sending(1000)
        assertEquals(1200L, wait.until)
        compositor.waiting = false
        assertEquals(0L, wait.until)
    }

    @Test
    fun aWindowNobodySeesDrawsEverMoreRarely() {
        var now = 0L
        val pauses = List(9) {
            wait.sending(now)
            (wait.until - now).also { now = wait.until }
        }
        assertEquals(listOf<Long>(200, 400, 800, 1600, 3200, 6400, 12800, 12800, 12800), pauses)
        // Seen again: it is asked for the next one, and one forgotten question counts as the first.
        compositor.waiting = false
        assertEquals(0L, wait.until)
        wait.sending(now)
        assertEquals(now + 200, wait.until)
    }

    @Test
    fun aNewSizeIsDrawnWithoutTheLongPause() {
        wait.sending(0)
        repeat(6) { wait.sending(wait.until) }
        val sent = wait.until - 12800
        wait.seen()
        assertEquals(sent + 200, wait.until)
    }

    @Test
    fun aFrameThatWasLostIsDrawnAgainAtOnce() {
        wait.sending(1000)
        wait.lost()
        assertEquals(0L, wait.until)
    }

    @Test
    fun whereNobodyPacesNothingWaits() {
        val free = FrameWait(null)
        free.sending(1000)
        assertEquals(0L, free.until)
    }
}
