package dev.kpui.examples.apps.maps

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** Which way a phone points, from what its motion sensors say about how it is held. */
object Compass {
    /**
     * The compass direction the phone points to, in degrees clockwise from north, or `null`
     * where it points straight up or down.
     *
     * [matrix] turns the phone's axes (x to the right of the screen, y to its top, z out of it)
     * into the world's (east, north, up), three rows of three, as Android's
     * `getRotationMatrixFromVector` writes it. [quarterTurns] says how far the picture is turned
     * on the screen, in the steps of Android's `Display.getRotation`: with 1, the phone's right
     * edge is the top of what is read.
     *
     * A phone that lies flat points where the top of its screen does; one held upright, as if
     * to take a picture, points where its back does. Held in the hand it is somewhere between
     * the two, so both count: their sum never turns around on the way from one to the other.
     */
    fun heading(matrix: FloatArray, quarterTurns: Int = 0): Float? {
        val x = when (quarterTurns and 3) {
            1 -> 1f
            3 -> -1f
            else -> 0f
        }
        val y = when (quarterTurns and 3) {
            0 -> 1f
            2 -> -1f
            else -> 0f
        }
        val east = matrix[0] * x + matrix[1] * y - matrix[2]
        val north = matrix[3] * x + matrix[4] * y - matrix[5]
        if (hypot(east, north) < LEAST) return null
        return ((atan2(east, north) * 180.0 / PI + 360.0) % 360.0).toFloat()
    }

    /** How far it is from [from] to [to], the shorter way round: from -180 up to 180 degrees, clockwise positive. */
    fun turn(from: Float, to: Float): Float = ((to - from) % 360f + 540f) % 360f - 180f

    // How much of the phone's direction has to lie along the ground for it to be one.
    private const val LEAST = 0.2f
}

/**
 * Makes a hand's direction of a sensor's: the readings of a compass tremble, and a phone sways
 * with every step. [add] takes a reading and says a direction only when the phone has turned:
 * the readings are averaged over [SMOOTH_MILLIS], and what they come to counts once it is
 * [STEP] degrees away from the direction said last. Once a turn is over and the phone is held
 * still, the direction it ended at is said too, however near it is. So a phone that lies or is
 * carried straight ahead says nothing, and the map drawn by it is not drawn again.
 */
internal class HeadingFilter {
    // The average, as a direction on the unit circle: 359 and 1 meet at 0 and not at 180.
    private var east = 0.0
    private var north = 0.0
    private var last = 0L
    private var said: Float? = null

    // Where the average has been, but for [STILL] degrees, and since when.
    private var still = 0f
    private var stillSince = 0L

    /** A reading of [degrees] at [atMillis]; the phone's new direction, or `null` while it is still the one said last. */
    fun add(degrees: Float, atMillis: Long): Float? {
        val angle = degrees * PI / 180.0
        val known = said
        val since = atMillis - last
        last = atMillis
        // The first reading, or the first after a break, is all there is to go by.
        val weight = if (known == null || since !in 0..FORGET_MILLIS) 1.0 else 1.0 - exp(-since.toDouble() / SMOOTH_MILLIS)
        east += (sin(angle) - east) * weight
        north += (cos(angle) - north) * weight
        val average = ((atan2(east, north) * 180.0 / PI + 360.0) % 360.0).toFloat()
        if (known == null || abs(Compass.turn(still, average)) > STILL) {
            still = average
            stillSince = atMillis
        }
        if (known != null) {
            val off = abs(Compass.turn(known, average))
            if (off < STEP && (off < 2 * STILL || atMillis - stillSince < STILL_MILLIS)) return null
        }
        said = average
        return average
    }

    /** Forgets every reading: the next one is the first. */
    fun reset() {
        said = null
    }

    companion object {
        /** Over how long the readings are averaged. */
        const val SMOOTH_MILLIS = 250L

        /** How far the phone has to turn for it to say another direction, in degrees. */
        const val STEP = 6f

        private const val STILL = 1f
        private const val STILL_MILLIS = 400L
        private const val FORGET_MILLIS = 2_000L
    }
}
