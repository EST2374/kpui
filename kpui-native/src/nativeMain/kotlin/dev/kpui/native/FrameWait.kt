package dev.kpui.native

/**
 * When a window may draw the next frame it wants: once the compositor asked for one after the
 * last ([pacing]), at once where nobody says.
 *
 * A compositor asks nothing of a window that cannot be seen: on another workspace, below a
 * full-screen window, or while the screen is off. What moves there is not drawn then, which costs
 * no power and, since the driver would wait for the compositor too, keeps the loop going for all
 * else the program does. Hyprland sometimes forgets to ask, though, so a frame is sent all the
 * same after a while. While that goes unanswered too, the next ones wait ever longer.
 */
internal class FrameWait(private val pacing: FramePacing?) {
    private var sentAt = 0L
    private var unanswered = 0

    /** Until when a wanted frame has to wait, in [nowMillis]; 0 if it need not. */
    val until: Long get() = if (pacing?.waiting == true) sentAt + (FIRST_MILLIS shl unanswered) else 0L

    /** Call it before a frame is drawn. */
    fun sending(now: Long) {
        val pacing = pacing ?: return
        unanswered = if (pacing.waiting) minOf(unanswered + 1, MOST_DOUBLINGS) else 0
        pacing.waiting = true
        sentAt = now
    }

    /** The frame that was drawn never got to the compositor. */
    fun lost() { pacing?.waiting = false }

    /** The window may be seen again, or has another size: the next frame need not wait long. */
    fun seen() { unanswered = 0 }

    fun close() { pacing?.close() }

    internal companion object {
        /** Longer than any screen's frame, short enough not to look stuck. */
        const val FIRST_MILLIS = 200L

        /** So that an unseen window that wants frames all the time draws one in 13 seconds. */
        const val MOST_DOUBLINGS = 6
    }
}
