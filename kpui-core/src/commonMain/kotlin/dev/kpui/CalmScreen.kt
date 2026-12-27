package dev.kpui

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Knows when a screen may refresh less often: when for a while nothing but slow canvases has
 * moved ([Window.paceNanos]) and no finger is down. A host whose system does not find that out
 * by itself asks [frame] after each frame and tells its screen when the answer changed.
 */
internal class CalmScreen {
    /** How far apart the frames come while the screen may be calm, 0 while it must be fast. */
    var paceNanos = 0L
        private set

    private var slowNanos = 0L
    private var slowSinceNanos = 0L
    private var otherFrames = 0

    /** Takes in the frame of [frameNanos], after which frames come [paceNanos] apart. Whether [CalmScreen.paceNanos] changed. */
    fun frame(paceNanos: Long, frameNanos: Long, touched: Boolean): Boolean {
        if (touched) return stop()
        if (paceNanos == 0L) {
            // One frame for something else, a clock's next minute, is no movement: two are.
            if (++otherFrames < 2) return false
            return stop()
        }
        otherFrames = 0
        if (paceNanos != slowNanos) {
            slowNanos = paceNanos
            slowSinceNanos = frameNanos
        }
        if (this.paceNanos == slowNanos || frameNanos - slowSinceNanos < CALM_AFTER_NANOS) return false
        this.paceNanos = slowNanos
        return true
    }

    /** The screen must be fast at once: a finger came down, or the window went behind another. Whether it was calm. */
    fun stop(): Boolean {
        val wasCalm = paceNanos != 0L
        paceNanos = 0L
        slowNanos = 0L
        return wasCalm
    }
}

private const val CALM_AFTER_NANOS = 1_000_000_000L

// Slower than this, whatever else shows on the screen (a notification sliding in) would stutter.
private const val SLOWEST_CALM_RATE = 30f

/**
 * The slowest of the refresh rates [rates] that shows a picture that changes every [paceNanos]
 * evenly, each for the same number of refreshes. 0 when none does, or only the fastest.
 */
internal fun calmRefreshRate(paceNanos: Long, rates: FloatArray): Float {
    if (paceNanos <= 0L) return 0f
    var calm = 0f
    var fastest = 0f
    for (rate in rates) {
        if (rate > fastest) fastest = rate
        if (rate < SLOWEST_CALM_RATE - 0.5f || calm != 0f && rate >= calm) continue
        val refresh = 1_000_000_000.0 / rate
        val refreshes = (paceNanos / refresh).roundToLong()
        // Paces are whole milliseconds: 33 for thirty a second.
        if (refreshes >= 1 && abs(refreshes * refresh - paceNanos) <= WAKE_SLACK_NANOS) calm = rate
    }
    return if (calm < fastest) calm else 0f
}
