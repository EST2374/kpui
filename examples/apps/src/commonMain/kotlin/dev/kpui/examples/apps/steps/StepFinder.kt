package dev.kpui.examples.apps.steps

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Finds steps in what a phone's accelerometer says, wherever the phone is carried.
 *
 * For phones whose own step counter leaves steps out: the Galaxy S24's told 33 and 26 of 100 steps
 * on two walks and was silent for half a minute in between. Each step pushes the phone once, which
 * is a peak in the strength of the acceleration, whichever way the phone is turned. A single peak
 * is a phone that was picked up, so peaks count only once [SURE_AFTER] of them came one after the
 * other as evenly as walking does; the first ones are counted then too. Who stops at a door and
 * walks on is believed after [SURE_AGAIN_AFTER].
 *
 * It keeps a few numbers, allocates nothing and wants about 50 samples a second.
 */
class StepFinder {
    // Gravity and the slow turning of the phone, then what is left without its shaking.
    private var slow = 0f
    private var once = 0f
    private var smooth = 0f
    private var before = 0L

    // The way from one peak to the next: up to a high, down to a low, by at least the least swing.
    private var rising = true
    private var high = 0f
    private var highAt = 0L
    private var low = 0f

    // The peaks in a row: how many, the last one's time, the time between them, how high they are.
    private var row = 0
    private var rowBegan = 0L
    private var lastPeak = 0L
    private var pace = 0f
    private var swing = 0f
    private var uneven = 0
    private var quick = 0

    // How many peaks make this row a walk, and when the last walk's last step was, 0 for none.
    private var enough = SURE_AFTER
    private var walked = 0L

    /** When the steps that [add] returned last began, in the time of its samples. */
    var from: Long = 0L
        private set

    /** When the last step that [add] returned was made. */
    var to: Long = 0L
        private set

    /** Whether the samples are a walk at the moment. */
    val walking: Boolean get() = row >= enough

    /**
     * Takes the acceleration at [at], in milliseconds that only go up, along the phone's three axes
     * in m/s², and returns how many steps are sure with it: mostly none, one a step on a walk, and
     * the first ones at once when a walk has begun.
     */
    fun add(at: Long, x: Float, y: Float, z: Float): Int {
        val strength = sqrt(x * x + y * y + z * z)
        val passed = at - before
        if (before == 0L || passed > LONGEST_PAUSE || passed < 0L) {
            // Nothing is known of the time between: begin anew.
            reset()
            before = at
            slow = strength
            return 0
        }
        before = at
        if (passed == 0L) return 0
        slow += (strength - slow) * (passed / (SLOW_MILLIS + passed))
        val share = passed / (SMOOTH_MILLIS + passed)
        once += (strength - slow - once) * share
        smooth += (once - smooth) * share
        if (row > 0 && at - lastPeak > SLOWEST) row = 0

        val least = maxOf(LEAST_SWING, if (row > 1) swing * SWING_SHARE else 0f)
        if (rising) {
            if (smooth > high) {
                high = smooth
                highAt = at
            } else if (high - smooth >= least) {
                rising = false
                val found = if (high - low >= least) peak(highAt, high - low) else 0
                low = smooth
                return found
            }
        } else if (smooth < low) {
            low = smooth
        } else if (smooth - low >= least) {
            rising = true
            high = smooth
            highAt = at
        }
        return 0
    }

    /** Forgets the walk it is in: the samples stop here. */
    fun reset() {
        before = 0L
        once = 0f
        smooth = 0f
        rising = true
        high = 0f
        low = 0f
        row = 0
        walked = 0L
    }

    private fun peak(at: Long, size: Float): Int {
        val gap = (at - lastPeak).toFloat()
        // The heel's second push, or the arm's: one step has two peaks then.
        if (row > 0 && gap < FASTEST) {
            // Two of them are no step any more but a hand or a road that shakes.
            if (++quick > 1) row = 0
            return 0
        }
        quick = 0
        if (row == 0) return begin(at, size)
        if (row == 1) {
            pace = gap
        } else if (abs(gap - pace) > pace * UNEVEN) {
            // A corner or a door, on a walk; before there is one, it was no walk.
            uneven++
            if (!walking || uneven > 2) return begin(at, size)
        } else {
            uneven = 0
            pace += (gap - pace) * 0.25f
        }
        swing += (size - swing) * 0.25f
        // Who runs lands hard; what is that quick and light is a hand or a road that shakes.
        if (pace < RUNNING && swing < RUNNING_SWING) return begin(at, size)
        val previous = lastPeak
        lastPeak = at
        row++
        if (row < enough) return 0
        to = at
        walked = at
        if (row > enough) {
            from = previous
            return 1
        }
        from = rowBegan
        return enough
    }

    private fun begin(at: Long, size: Float): Int {
        row = 1
        rowBegan = at
        lastPeak = at
        swing = size
        uneven = 0
        quick = 0
        enough = if (walked != 0L && at - walked < WALKS_ON) SURE_AGAIN_AFTER else SURE_AFTER
        return 0
    }

    companion object {
        /** How many even steps make a walk. */
        const val SURE_AFTER = 6

        /** How many do within [WALKS_ON] of the last walk. */
        const val SURE_AGAIN_AFTER = 4

        private const val WALKS_ON = 20_000L

        private const val SLOW_MILLIS = 1_000f
        private const val SMOOTH_MILLIS = 50f
        private const val LONGEST_PAUSE = 500L

        // Milliseconds from step to step: running, and strolling through a room.
        private const val FASTEST = 260f
        private const val SLOWEST = 1_600L
        private const val RUNNING = 340f
        private const val UNEVEN = 0.45f

        // The least a step pushes a phone, in m/s² after the smoothing.
        private const val LEAST_SWING = 0.6f
        private const val RUNNING_SWING = 2.5f
        private const val SWING_SHARE = 0.35f
    }
}
