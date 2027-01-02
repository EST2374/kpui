package dev.kpui.desktop

/**
 * Holds the frames a window asks for back to its highest rate ([dev.kpui.Window.maxFrameRate]):
 * [wait] says how many milliseconds the next one still has to wait, [draw] asks the surface for
 * it, and [later] calls back after a time. It knows no Swing and no clock, for the tests; all of
 * it runs on the event thread.
 */
internal class HeldFrames(
    private val wait: () -> Long,
    private val draw: () -> Unit,
    private val later: (millis: Long, then: () -> Unit) -> Unit,
) {
    // The frames let through, so that a timer started before one of them knows it is void.
    private var passed = 0
    private var holding = false

    /** The window needs a frame. */
    fun request() {
        val millis = wait()
        if (millis <= 0L) {
            // One that was held is this frame too: a key or a click ended its wait.
            holding = false
            passed++
            draw()
            return
        }
        if (holding) return
        holding = true
        val mine = passed
        later(millis) {
            if (holding && mine == passed) {
                holding = false
                // Asks again: a timer can fire a moment before its time.
                request()
            }
        }
    }
}
