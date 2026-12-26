package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * What the inside of a [Path] is filled with beyond one plain colour, for
 * [PaintScope.path]: a [gradient] that lies anywhere across it, and [clips] that keep parts of
 * it out of sight. [color] is what a renderer without gradients fills it with, which is the
 * gradient's middle unless told otherwise.
 *
 * A renderer keeps what it makes of a paint and of its clips, so one that is drawn again in the
 * next frame is best the same object.
 */
@ExperimentalKpuiApi
class PathPaint(val color: Color, val gradient: PathGradient? = null, val clips: List<PathClip> = emptyList()) {
    constructor(gradient: PathGradient, clips: List<PathClip> = emptyList()) : this(gradient.colorAt(0.5f), gradient, clips)
}

/**
 * Colours that run across a shape: along a line ([linear]) or outwards from a point ([radial]),
 * in the coordinates of the path they fill. Before the first stop and after the last their
 * colours go on.
 *
 * It is kept as a gradient of unit size, which runs from x = 0 to x = 1 or over a circle of
 * radius 1 around (0, 0), and the affine map from there to the path: ([a], [b]) is where its
 * x axis goes, ([c], [d]) its y axis and ([tx], [ty]) its origin. A gradient that is turned,
 * stretched or skewed along with its shape is the same gradient with another map ([mapped]).
 */
@ExperimentalKpuiApi
class PathGradient private constructor(
    val isRadial: Boolean,
    val stops: List<LinearGradient.Stop>,
    val a: Float,
    val b: Float,
    val c: Float,
    val d: Float,
    val tx: Float,
    val ty: Float,
) {
    init {
        require(stops.isNotEmpty()) { "A gradient needs a colour" }
    }

    /** Whether it has a length and a width to run over; one without is only its last colour. */
    val hasExtent: Boolean get() = abs(a * d - b * c) > 1e-6f

    /** This gradient after its shape went through x' = [a] x + [c] y + [tx], y' = [b] x + [d] y + [ty]. */
    fun mapped(a: Float, b: Float, c: Float, d: Float, tx: Float, ty: Float): PathGradient = PathGradient(
        isRadial, stops,
        a * this.a + c * this.b, b * this.a + d * this.b,
        a * this.c + c * this.d, b * this.c + d * this.d,
        a * this.tx + c * this.ty + tx, b * this.tx + d * this.ty + ty,
    )

    /**
     * The colour at [position], from 0 to 1 between the ends. Colours that fade out keep their
     * hue on the way, as with Skia and CSS (they are mixed premultiplied).
     */
    fun colorAt(position: Float): Color {
        if (!(position > stops[0].position)) return stops[0].color
        var k = 0
        while (k < stops.size - 1 && stops[k + 1].position <= position) k++
        val from = stops[k]
        if (k == stops.size - 1) return from.color
        val to = stops[k + 1]
        val share = (position - from.position) / (to.position - from.position)
        val a0 = ((from.color.argb ushr 24) and 0xFF) * (1f - share)
        val a1 = ((to.color.argb ushr 24) and 0xFF) * share
        val alpha = a0 + a1
        if (alpha <= 0f) return Color.Transparent
        var argb = (alpha + 0.5f).toInt() shl 24
        var shift = 16
        while (shift >= 0) {
            val mixed = (((from.color.argb ushr shift) and 0xFF) * a0 + ((to.color.argb ushr shift) and 0xFF) * a1) / alpha
            argb = argb or ((mixed + 0.5f).toInt() shl shift)
            shift -= 8
        }
        return Color(argb)
    }

    companion object {
        /** From ([x0], [y0]) to ([x1], [y1]), the same across that line on either side. */
        fun linear(x0: Float, y0: Float, x1: Float, y1: Float, stops: List<LinearGradient.Stop>): PathGradient =
            PathGradient(false, stops, x1 - x0, y1 - y0, y0 - y1, x1 - x0, x0, y0)

        /** Outwards from ([centerX], [centerY]) to a circle of [radius]. */
        fun radial(centerX: Float, centerY: Float, radius: Float, stops: List<LinearGradient.Stop>): PathGradient =
            PathGradient(true, stops, radius, 0f, 0f, radius, centerX, centerY)
    }
}

/**
 * A part of a [PathPaint]'s surroundings that shows: what lies inside any of [shapes], and what
 * lies outside any of [holes]. A paint with several clips shows only where all of them do. So
 * `PathClip(listOf(circle))` cuts a circle out, and `PathClip(holes = listOf(circle))` cuts a
 * circle away. The paths are in the coordinates of the path that is painted. One that is
 * [blurred][Path.blurred] cuts softly: where two such shapes, or holes, share a clip, what one
 * of them keeps back the other lets through by its own share.
 */
@ExperimentalKpuiApi
class PathClip(val shapes: List<Path> = emptyList(), val holes: List<Path> = emptyList()) {
    /** Cache slot for what a renderer makes of the clip, as [Path.platformPath] is for a path. */
    var platformClip: Any? = null

    /** Whether any of its paths is [blurred][Path.blurred], so that it lets some places through in part. */
    val isSoft: Boolean get() = shapes.any { it.blur > 0f } || holes.any { it.blur > 0f }
}

/** How the ends of a stroke that [strokeOutline] makes look. */
internal enum class StrokeEnd { Butt, Round, Square }

/** How the corners of a stroke that [strokeOutline] makes look. */
internal enum class StrokeCorner { Miter, Round, Bevel }

/**
 * A run of cubic curves: a start point, then three points per curve (two handles and the end),
 * as x and y one after the other.
 */
internal class Contour(val points: FloatArray, val closed: Boolean) {
    val curves: Int get() = (points.size - 2) / 6
}

/**
 * Adds the outline of a stroke of [width] along [contours] to [into], as shapes to be filled.
 *
 * The renderers' own strokes have round ends and corners. This one is for all others, and for
 * strokes that are more than one colour or that cut other shapes: what is a filled path needs
 * nothing more from a renderer.
 *
 * Each side is walked in turn, a half width to the left of the way there and then of the way
 * back, so everything the stroke covers is on the same side of the outline and a corner that
 * overlaps itself stays filled.
 */
internal fun strokeOutline(
    contours: List<Contour>,
    width: Float,
    end: StrokeEnd,
    corner: StrokeCorner,
    miterLimit: Float,
    into: Path,
) {
    if (width <= 0f) return
    val stroker = Stroker(width / 2f, end, corner, miterLimit, into)
    for (contour in contours) stroker.stroke(contour)
}

private class Stroker(
    private val half: Float,
    private val end: StrokeEnd,
    private val corner: StrokeCorner,
    private val miterLimit: Float,
    private val into: Path,
) {
    // The contour as straight pieces: its points, and which of them join two curves.
    private var xs = FloatArray(64)
    private var ys = FloatArray(64)
    private var joints = BooleanArray(64)
    private var count = 0
    private var started = false

    fun stroke(contour: Contour) {
        flatten(contour)
        if (count < 2) return
        val closed = contour.closed && count > 2
        started = false
        side(closed)
        if (closed) {
            into.close()
            started = false
        }
        reverse()
        side(closed)
        into.close()
    }

    private fun flatten(contour: Contour) {
        val p = contour.points
        count = 0
        put(p[0], p[1], true)
        // The angle at which a chord of the stroke's outer side strays from its arc by TOLERANCE.
        val turn = 2f * sqrt(2f * TOLERANCE / max(half, TOLERANCE))
        for (k in 0 until contour.curves) {
            val i = 6 * k
            val x0 = p[i]; val y0 = p[i + 1]; val x1 = p[i + 2]; val y1 = p[i + 3]
            val x2 = p[i + 4]; val y2 = p[i + 5]; val x3 = p[i + 6]; val y3 = p[i + 7]
            val bend = max(length(x0 - 2f * x1 + x2, y0 - 2f * y1 + y2), length(x1 - 2f * x2 + x3, y1 - 2f * y2 + y3))
            val angle = angle(x1 - x0, y1 - y0, x2 - x1, y2 - y1) + angle(x2 - x1, y2 - y1, x3 - x2, y3 - y2)
            // The handles of a straight line lie on it, give or take a rounding.
            val steps = if (bend < TOLERANCE && angle < 0.01f) 1 else
                max(sqrt(0.75f * bend / TOLERANCE), 2f * angle / turn).toInt().coerceIn(1, MAX_STEPS) + 1
            for (s in 1..steps) {
                if (s == steps) {
                    put(x3, y3, true)
                } else {
                    val t = s.toFloat() / steps
                    val u = 1f - t
                    val w0 = u * u * u; val w1 = 3f * u * u * t; val w2 = 3f * u * t * t; val w3 = t * t * t
                    put(w0 * x0 + w1 * x1 + w2 * x2 + w3 * x3, w0 * y0 + w1 * y1 + w2 * y2 + w3 * y3, false)
                }
            }
        }
        // A closed contour comes back to its first point, which is there already.
        if (contour.closed) while (count > 1 && near(xs[count - 1], ys[count - 1], xs[0], ys[0])) count--
    }

    private fun put(x: Float, y: Float, joint: Boolean) {
        if (count > 0 && near(xs[count - 1], ys[count - 1], x, y)) {
            if (joint) joints[count - 1] = true
            return
        }
        if (count == xs.size) {
            xs = xs.copyOf(count * 2)
            ys = ys.copyOf(count * 2)
            joints = joints.copyOf(count * 2)
        }
        xs[count] = x
        ys[count] = y
        joints[count] = joint
        count++
    }

    private fun near(x0: Float, y0: Float, x1: Float, y1: Float) = abs(x1 - x0) < SAME && abs(y1 - y0) < SAME

    private fun reverse() {
        var i = 0
        var j = count - 1
        while (i < j) {
            val x = xs[i]; xs[i] = xs[j]; xs[j] = x
            val y = ys[i]; ys[i] = ys[j]; ys[j] = y
            val c = joints[i]; joints[i] = joints[j]; joints[j] = c
            i++; j--
        }
    }

    private fun to(x: Float, y: Float) {
        if (started) into.lineTo(x, y) else into.moveTo(x, y)
        started = true
    }

    /** The side left of the way through the points; of an open run also its end. */
    private fun side(closed: Boolean) {
        val pieces = if (closed) count else count - 1
        for (i in 0 until pieces) {
            val x0 = xs[i]; val y0 = ys[i]
            val x1 = xs[(i + 1) % count]; val y1 = ys[(i + 1) % count]
            val l = length(x1 - x0, y1 - y0)
            val dx = (x1 - x0) / l
            val dy = (y1 - y0) / l
            if (i == 0 && !closed) to(x0 + dy * half, y0 - dx * half)
            if (i == pieces - 1 && !closed) {
                end(x1, y1, dx, dy)
                return
            }
            val next = (i + 1) % count
            val x2 = xs[(next + 1) % count]; val y2 = ys[(next + 1) % count]
            val m = length(x2 - x1, y2 - y1)
            corner(x1, y1, dx, dy, (x2 - x1) / m, (y2 - y1) / m, joints[next])
        }
    }

    private fun end(x: Float, y: Float, dx: Float, dy: Float) {
        val nx = dy * half
        val ny = -dx * half
        to(x + nx, y + ny)
        when (end) {
            StrokeEnd.Butt -> {}
            StrokeEnd.Square -> {
                to(x + nx + dx * half, y + ny + dy * half)
                to(x - nx + dx * half, y - ny + dy * half)
            }
            StrokeEnd.Round -> arc(x, y, nx, ny, PI_F)
        }
        to(x - nx, y - ny)
    }

    /** The left side around ([x], [y]), where direction ([dx], [dy]) becomes ([ex], [ey]). */
    private fun corner(x: Float, y: Float, dx: Float, dy: Float, ex: Float, ey: Float, joint: Boolean) {
        val nx = dy * half
        val ny = -dx * half
        val mx = ey * half
        val my = -ex * half
        val cross = dx * ey - dy * ex
        val dot = dx * ex + dy * ey
        if (!joint && dot > SMOOTH || dot > STRAIGHT) {
            // Within a curve: one point on the line that halves the angle, for both sides.
            val k = 1f / (1f + dot)
            to(x + (nx + mx) * k, y + (ny + my) * k)
            return
        }
        to(x + nx, y + ny)
        if (cross < 0f) {
            // The inner side of the corner: by way of the corner itself, so that short pieces
            // whose sides cross each other leave no gap.
            to(x, y)
        } else {
            when (corner) {
                StrokeCorner.Bevel -> {}
                StrokeCorner.Miter -> {
                    // The tip is as far out, in half widths, as one over the cosine of half the turn.
                    val cosine = sqrt(max(0f, (1f + dot) / 2f))
                    if (cosine * miterLimit >= 1f) to(x + (nx + mx) / (1f + dot), y + (ny + my) / (1f + dot))
                }
                StrokeCorner.Round -> arc(x, y, nx, ny, angle(dx, dy, ex, ey))
            }
        }
        to(x + mx, y + my)
    }

    /** Points on the circle around ([x], [y]) from ([nx], [ny]) clockwise by [sweep], without its ends. */
    private fun arc(x: Float, y: Float, nx: Float, ny: Float, sweep: Float) {
        val steps = (sweep / (2f * sqrt(2f * TOLERANCE / max(half, TOLERANCE)))).toInt().coerceIn(2, MAX_STEPS) + 1
        for (s in 1 until steps) {
            val angle = sweep * s / steps
            val cs = kotlin.math.cos(angle)
            val sn = kotlin.math.sin(angle)
            to(x + nx * cs - ny * sn, y + nx * sn + ny * cs)
        }
    }

    private fun length(x: Float, y: Float) = sqrt(x * x + y * y)

    /** How far one direction is from another, from 0 to half a turn; 0 where one has no length. */
    private fun angle(x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val cross = x0 * y1 - y0 * x1
        val dot = x0 * x1 + y0 * y1
        return if (cross == 0f && dot == 0f) 0f else abs(kotlin.math.atan2(cross, dot))
    }

    private companion object {
        /** How far the straight pieces may stray from a curve: too little to see on any display. */
        const val TOLERANCE = 0.02f
        const val SAME = 1e-4f
        const val MAX_STEPS = 256
        const val SMOOTH = 0.8f
        const val STRAIGHT = 0.99999f
        const val PI_F = 3.1415927f
    }
}
