package dev.kpui

import kotlin.math.floor
import kotlin.math.hypot

/**
 * The path that a text layer's letters stand along instead of on a straight line: the [shape] of
 * one of the layer's masks. The text begins [first] after its start and, where it is set from the
 * right, ends [last] after its end.
 */
internal class LottieTextPath(
    val shape: LottieShapeProp,
    private val first: LottieProp?,
    private val last: LottieProp?,
    private val forced: LottieProp?,
    private val upright: LottieProp?,
    private val reversed: LottieProp?,
) {
    /** The path as it is at [frame], or `null` if there is nothing to stand on then. */
    fun at(frame: Float): Walk? {
        val data = shape.at(frame) ?: return null
        val walk = Walk(
            data, on(reversed, frame, false), on(upright, frame, true), on(forced, frame, false),
            first?.at(frame)?.get(0) ?: 0f, last?.at(frame)?.get(0) ?: 0f,
        )
        return if (walk.length > 0f) walk else null
    }

    private fun on(prop: LottieProp?, frame: Float, unset: Boolean): Boolean = prop?.let { it.at(frame)[0] != 0f } ?: unset

    /** The way along the path at one frame, measured once for all letters. */
    class Walk(
        data: LottieShapeData, reversed: Boolean,
        /** Whether the letters turn with the path. */
        private val turning: Boolean,
        /** Whether the letters are spread over all of the path, from [first] to [last]. */
        val forced: Boolean,
        val first: Float, val last: Float,
    ) {
        private val curves: Int
        private val closed = data.closed
        // The four points of each curve, and how far it is to each of its steps.
        private val points: FloatArray
        private val reach: FloatArray

        /** How long the path is. */
        val length: Float

        init {
            val n = data.vertices.size / 2
            curves = if (n < 2) 0 else if (closed) n else n - 1
            points = FloatArray(8 * curves)
            for (c in 0 until curves) for (axis in 0..1) {
                // Backwards, a closed path begins at the same vertex.
                val at = if (reversed) curves - 1 - c else c
                val a = 2 * at + axis
                val b = 2 * ((at + 1) % n) + axis
                val from = data.vertices[a]
                val to = data.vertices[b]
                val out = from + data.outTangents[a]
                val into = to + data.inTangents[b]
                points[8 * c + axis] = if (reversed) to else from
                points[8 * c + 2 + axis] = if (reversed) into else out
                points[8 * c + 4 + axis] = if (reversed) out else into
                points[8 * c + 6 + axis] = if (reversed) from else to
            }
            reach = FloatArray(curves * STEPS + 1)
            for (s in 1..curves * STEPS) {
                val c = (s - 1) / STEPS
                val t = ((s - 1) % STEPS).toFloat() / STEPS
                val u = t + 1f / STEPS
                reach[s] = reach[s - 1] + hypot(along(c, 0, u) - along(c, 0, t), along(c, 1, u) - along(c, 1, t))
            }
            length = reach.last()
        }

        /**
         * What puts the origin on the path, [distance] from its start, with the path to its right:
         * a closed path goes round, an open one goes on straight beyond its ends.
         */
        fun matrix(distance: Float): Matrix2D {
            val way = if (closed) distance - floor(distance / length) * length else distance.coerceIn(0f, length)
            var low = 0
            var high = reach.size - 1
            while (high - low > 1) {
                val middle = (low + high) / 2
                if (reach[middle] <= way) low = middle else high = middle
            }
            val span = reach[high] - reach[low]
            val c = low / STEPS
            val step = (low % STEPS).toFloat() / STEPS
            val into = way - reach[low]
            var t = step + if (span > 0f) into / span / STEPS else 0f
            // Within a step a curve is walked at a changing pace, near an end without a handle above all.
            repeat(3) {
                val pace = hypot(slope(c, 0, t), slope(c, 1, t))
                val gone = hypot(along(c, 0, t) - along(c, 0, step), along(c, 1, t) - along(c, 1, step))
                if (pace > FLAT) t = (t + (into - gone) / pace).coerceIn(step, step + 1f / STEPS)
            }
            var dx = slope(c, 0, t)
            var dy = slope(c, 1, t)
            if (hypot(dx, dy) <= FLAT) {
                // At the end of a curve without a handle: the way to its next step.
                dx = along(c, 0, step + 1f / STEPS) - along(c, 0, step)
                dy = along(c, 1, step + 1f / STEPS) - along(c, 1, step)
            }
            val size = hypot(dx, dy)
            if (size > 0f) { dx /= size; dy /= size } else { dx = 1f; dy = 0f }
            val beyond = if (closed) 0f else distance - way
            val x = along(c, 0, t) + dx * beyond
            val y = along(c, 1, t) + dy * beyond
            return if (turning) Matrix2D(dx, dy, -dy, dx, x, y) else Matrix2D.translate(x, y)
        }

        private fun along(curve: Int, axis: Int, t: Float): Float {
            val at = 8 * curve + axis
            val u = 1f - t
            return u * u * u * points[at] + 3f * u * u * t * points[at + 2] + 3f * u * t * t * points[at + 4] + t * t * t * points[at + 6]
        }

        private fun slope(curve: Int, axis: Int, t: Float): Float {
            val at = 8 * curve + axis
            val u = 1f - t
            return 3f * u * u * (points[at + 2] - points[at]) + 6f * u * t * (points[at + 4] - points[at + 2]) +
                3f * t * t * (points[at + 6] - points[at + 4])
        }
    }

    private companion object {
        const val STEPS = 24
        const val FLAT = 1e-3f
    }
}
