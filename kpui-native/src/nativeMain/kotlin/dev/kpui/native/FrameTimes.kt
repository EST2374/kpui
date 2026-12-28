package dev.kpui.native

/**
 * The times a window was asked to draw at ([SdlWindow.requestFrameAfter]): the earliest, and the
 * one it asked for last if that is a later one.
 *
 * The window asks once for a time and takes a frame within two milliseconds of it for the one it
 * asked for. So a frame that came for something else just before that time asks for the next
 * time, while the first is still kept here: with only the earliest kept the next one was lost,
 * the frame at the first asked for nothing, since the window had asked already, and a drawing
 * that moves by itself stood still until something else brought a frame.
 */
internal class FrameTimes {
    /** The next time to draw at, `Long.MAX_VALUE` for none. */
    var next = Long.MAX_VALUE
        private set

    private var after = Long.MAX_VALUE

    /** Whether [at] is the earliest time now. */
    fun ask(at: Long): Boolean {
        if (at < next) {
            after = next
            next = at
            return true
        }
        // The last one asked for is the one the window still waits for.
        if (at > next) after = at
        return false
    }

    /** Whether a frame is due at [now]; the time after it is the next one then. */
    fun due(now: Long): Boolean {
        if (next > now) return false
        next = after
        after = Long.MAX_VALUE
        return true
    }
}
