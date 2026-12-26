package dev.kpui.examples.apps.gallery

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** What a finger draws with in the editor. */
enum class Brush(val label: String) {
    Pen("Pen"),

    /** Wide and see-through, for lines of text. */
    Marker("Marker"),

    /** Hides what is under it in large squares: a name, a number plate. */
    Mosaic("Mosaic"),

    /** Takes away the strokes it touches, each as a whole. */
    Eraser("Eraser"),
}

/**
 * One line drawn on a photo: through [points], x and y in turn as fractions of the turned
 * picture's width and height, [width] wide as a fraction of its longest side. In fractions the
 * same stroke fits the preview and the full picture. The points belong to the picture before it
 * was straightened and lean with it.
 */
class Stroke(val brush: Brush, val color: Int, val width: Float, val points: FloatArray) {
    /** This stroke with every point where [to] says. */
    private inline fun moved(to: (Float, Float) -> Pair<Float, Float>): Stroke {
        val out = FloatArray(points.size)
        for (i in points.indices step 2) {
            val (x, y) = to(points[i], points[i + 1])
            out[i] = x
            out[i + 1] = y
        }
        return Stroke(brush, color, width, out)
    }

    internal fun turnedClockwise(): Stroke = moved { x, y -> 1f - y to x }

    internal fun mirrored(): Stroke = moved { x, y -> 1f - x to y }

    /** Whether its end came back to its beginning, for a finger that draws a circle. */
    internal val isClosed: Boolean by lazy {
        val n = points.size
        var way = 0f
        for (i in 2 until n step 2) way += hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1])
        n >= 12 && hypot(points[n - 2] - points[0], points[n - 1] - points[1]) <= way * 0.2f
    }

    // What it can surround, so that most of a photo needs no second look.
    private val bounds by lazy {
        floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE).also {
            for (i in points.indices step 2) {
                it[0] = min(it[0], points[i])
                it[1] = min(it[1], points[i + 1])
                it[2] = max(it[2], points[i])
                it[3] = max(it[3], points[i + 1])
            }
        }
    }

    /** Whether it goes around ([x], [y]), its end joined to its beginning. */
    internal fun surrounds(x: Float, y: Float): Boolean {
        if (x < bounds[0] || y < bounds[1] || x > bounds[2] || y > bounds[3]) return false
        var around = 0
        var j = points.size - 2
        for (i in points.indices step 2) {
            val y0 = points[j + 1]
            val y1 = points[i + 1]
            if ((y0 <= y) != (y1 <= y) && x < points[j] + (y - y0) / (y1 - y0) * (points[i] - points[j])) around += if (y1 > y0) 1 else -1
            j = i
        }
        return around != 0
    }

    /** Whether a finger that went from ([x0], [y0]) to ([x1], [y1]) on a [w] × [h] picture came within [reach] of it, all in pixels. */
    internal fun touches(x0: Float, y0: Float, x1: Float, y1: Float, w: Float, h: Float, reach: Float): Boolean {
        val near = reach + width * max(w, h) / 2f
        // The finger's way in steps short enough to jump over no stroke.
        val steps = max(1, ceil(hypot(x1 - x0, y1 - y0) / max(near, 1f)).toInt())
        for (step in 0..steps) {
            val x = x0 + (x1 - x0) * step / steps
            val y = y0 + (y1 - y0) * step / steps
            for (i in 0 until max(2, points.size - 2) step 2) {
                val j = min(i + 2, points.size - 2)
                if (distance(x, y, points[i] * w, points[i + 1] * h, points[j] * w, points[j + 1] * h) <= near) return true
            }
        }
        return false
    }

    override fun equals(other: Any?): Boolean =
        other is Stroke && brush == other.brush && color == other.color && width == other.width && points.contentEquals(other.points)

    override fun hashCode(): Int = points.contentHashCode() * 31 + color
}

/**
 * Words or an emoji on a photo, over every stroke: its middle at ([x], [y]) in fractions of the
 * turned picture as [Stroke]'s points are, a line of it [size] high as a fraction of the longest
 * side, turned by [angle] degrees clockwise. With [filled] the words stand on a field of [color].
 */
data class Label(
    val text: String,
    val color: Int = 0xFFFFFFFF.toInt(),
    val filled: Boolean = false,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.08f,
    val angle: Float = 0f,
) {
    /** What it looks like, whatever its place: labels with the same one share their picture. */
    internal val look: LabelLook get() = LabelLook(text, color, filled)

    internal fun turnedClockwise(): Label = copy(x = 1f - y, y = x, angle = upTo180(angle + 90f))

    /** On the other side, leaning the other way; the words stay readable. */
    internal fun mirrored(): Label = copy(x = 1f - x, angle = -angle)
}

/** The words of a [Label], their colour, and whether they stand on a field of it. */
data class LabelLook(val text: String, val color: Int, val filled: Boolean) {
    val lines: Int get() = text.count { it == '\n' } + 1

    /** The colour of the letters: on a field one that can be read on it. */
    val ink: Int
        get() = when {
            !filled -> color
            (color shr 16 and 0xFF) * 0.2126f + (color shr 8 and 0xFF) * 0.7152f + (color and 0xFF) * 0.0722f > 140f -> 0xFF000000.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
}

/** [degrees] as an angle from −180 to 180. */
internal fun upTo180(degrees: Float): Float {
    val d = degrees % 360f
    return if (d > 180f) d - 360f else if (d <= -180f) d + 360f else d
}

/**
 * Where a point of the turned [w] × [h] picture is once that was straightened by [tilt] degrees:
 * turned around its middle and [scale] times as far from it. Strokes and labels go there with it.
 */
internal class Leaning(private val w: Float, private val h: Float, tilt: Float) {
    private val c = cos(tilt * PI / 180).toFloat()
    private val s = sin(tilt * PI / 180).toFloat()

    /** How much larger the picture became, so that its corners stay filled. */
    val scale: Float = max((w * c + h * abs(s)) / w, (w * abs(s) + h * c) / h)

    fun x(px: Float, py: Float): Float = w / 2f + ((px - w / 2f) * c - (py - h / 2f) * s) * scale
    fun y(px: Float, py: Float): Float = h / 2f + ((px - w / 2f) * s + (py - h / 2f) * c) * scale

    /** The other way around: where in the turned picture what is seen at a point belongs. */
    fun backX(px: Float, py: Float): Float = w / 2f + ((px - w / 2f) * c + (py - h / 2f) * s) / scale
    fun backY(px: Float, py: Float): Float = h / 2f + (-(px - w / 2f) * s + (py - h / 2f) * c) / scale
}

/** How far (px, py) is from the line from (x0, y0) to (x1, y1). */
internal fun distance(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
    val dx = x1 - x0
    val dy = y1 - y0
    val long = dx * dx + dy * dy
    val at = if (long == 0f) 0f else (((px - x0) * dx + (py - y0) * dy) / long).coerceIn(0f, 1f)
    val ex = px - (x0 + dx * at)
    val ey = py - (y0 + dy * at)
    return sqrt(ex * ex + ey * ey)
}

/**
 * Draws strokes into a picture's pixels: [out] shows the [w] × [h] turned and straightened
 * picture from ([left], [top]) on, all of it or the part a crop keeps.
 */
internal class MarkPainter(
    private val out: Pixels,
    private val left: Int,
    private val top: Int,
    w: Int,
    h: Int,
    private val tilt: Float,
) {
    private val fullW = w.toFloat()
    private val fullH = h.toFloat()
    private val longest = max(w, h)
    private val leaning = Leaning(fullW, fullH, tilt)

    fun stroke(stroke: Stroke) {
        if (stroke.points.size < 2 || stroke.brush == Brush.Eraser) return
        val radius = max(0.5f, stroke.width * longest * leaning.scale / 2f)
        val count = stroke.points.size / 2
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        for (i in 0 until count) {
            val px = stroke.points[i * 2] * fullW
            val py = stroke.points[i * 2 + 1] * fullH
            xs[i] = leaning.x(px, py) - left
            ys[i] = leaning.y(px, py) - top
        }
        // What of the picture the stroke can reach.
        val x0 = max(0, floor(xs.min() - radius - 1f).toInt())
        val y0 = max(0, floor(ys.min() - radius - 1f).toInt())
        val x1 = min(out.width - 1, ceil(xs.max() + radius + 1f).toInt())
        val y1 = min(out.height - 1, ceil(ys.max() + radius + 1f).toInt())
        if (x0 > x1 || y0 > y1) return
        val across = x1 - x0 + 1
        // How much of each pixel it covers, once for the whole stroke: a see-through one does
        // not get darker where it crosses itself or where two of its pieces meet.
        val cover = ByteArray(across * (y1 - y0 + 1))
        for (i in 0 until max(1, count - 1)) {
            val j = min(i + 1, count - 1)
            val fromY = max(y0, floor(min(ys[i], ys[j]) - radius - 1f).toInt())
            val toY = min(y1, ceil(max(ys[i], ys[j]) + radius + 1f).toInt())
            val fromX = max(x0, floor(min(xs[i], xs[j]) - radius - 1f).toInt())
            val toX = min(x1, ceil(max(xs[i], xs[j]) + radius + 1f).toInt())
            for (y in fromY..toY) for (x in fromX..toX) {
                val at = (y - y0) * across + x - x0
                val before = cover[at].toInt() and 0xFF
                if (before == 255) continue
                val d = distance(x + 0.5f, y + 0.5f, xs[i], ys[i], xs[j], ys[j])
                val now = ((radius + 0.5f - d).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                if (now > before) cover[at] = now.toByte()
            }
        }
        if (stroke.brush == Brush.Mosaic) mosaic(cover, x0, y0, x1, y1) else ink(cover, x0, y0, x1, y1, stroke)
    }

    private fun ink(cover: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int, stroke: Stroke) {
        val share = if (stroke.brush == Brush.Marker) MARKER_ALPHA else 1f
        val across = x1 - x0 + 1
        for (y in y0..y1) for (x in x0..x1) {
            val covered = cover[(y - y0) * across + x - x0].toInt() and 0xFF
            if (covered != 0) out.argb[y * out.width + x] = over(out.argb[y * out.width + x], stroke.color, (covered * share + 0.5f).toInt())
        }
    }

    // Squares that lie the same in the preview and in the saved picture: counted from the whole
    // picture's corner, whatever the crop shows of it.
    private fun mosaic(cover: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int) {
        val side = max(2, longest / MOSAIC_SQUARES)
        val across = x1 - x0 + 1
        for (cellY in (y0 + top) / side..(y1 + top) / side) for (cellX in (x0 + left) / side..(x1 + left) / side) {
            val fromX = max(0, cellX * side - left)
            val toX = min(out.width - 1, (cellX + 1) * side - left - 1)
            val fromY = max(0, cellY * side - top)
            val toY = min(out.height - 1, (cellY + 1) * side - top - 1)
            var r = 0L
            var g = 0L
            var b = 0L
            for (y in fromY..toY) for (x in fromX..toX) {
                val c = out.argb[y * out.width + x]
                r += c shr 16 and 0xFF
                g += c shr 8 and 0xFF
                b += c and 0xFF
            }
            val n = (toX - fromX + 1) * (toY - fromY + 1)
            if (n <= 0) continue
            val mean = 0xFF000000.toInt() or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            for (y in max(fromY, y0)..min(toY, y1)) for (x in max(fromX, x0)..min(toX, x1)) {
                val covered = cover[(y - y0) * across + x - x0].toInt() and 0xFF
                if (covered != 0) out.argb[y * out.width + x] = over(out.argb[y * out.width + x], mean, covered)
            }
        }
    }

    /** Lays [picture], [label]'s look, over the photo at its place, its size and its angle. */
    fun label(label: Label, picture: Pixels) {
        val px = label.x * fullW
        val py = label.y * fullH
        val midX = leaning.x(px, py) - left
        val midY = leaning.y(px, py) - top
        val high = label.size * longest * leaning.scale * label.look.lines
        val scale = high / picture.height
        val wide = picture.width * scale
        val radians = (label.angle + tilt) * PI / 180
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        val reachX = (abs(c) * wide + abs(s) * high) / 2f + 1f
        val reachY = (abs(s) * wide + abs(c) * high) / 2f + 1f
        for (y in max(0, floor(midY - reachY).toInt())..min(out.height - 1, ceil(midY + reachY).toInt())) {
            for (x in max(0, floor(midX - reachX).toInt())..min(out.width - 1, ceil(midX + reachX).toInt())) {
                val dx = x + 0.5f - midX
                val dy = y + 0.5f - midY
                val sx = (dx * c + dy * s + wide / 2f) / scale - 0.5f
                val sy = (-dx * s + dy * c + high / 2f) / scale - 0.5f
                if (sx <= -1f || sy <= -1f || sx >= picture.width || sy >= picture.height) continue
                blend(y * out.width + x, picture, sx, sy)
            }
        }
    }

    // Between the four pixels around ([sx], [sy]) of [p]; what lies beyond its edge is clear.
    private fun blend(at: Int, p: Pixels, sx: Float, sy: Float) {
        val x0 = floor(sx).toInt()
        val y0 = floor(sy).toInt()
        val fx = sx - x0
        val fy = sy - y0
        var a = 0f
        var r = 0f
        var g = 0f
        var b = 0f
        for (dy in 0..1) for (dx in 0..1) {
            val x = x0 + dx
            val y = y0 + dy
            if (x < 0 || y < 0 || x >= p.width || y >= p.height) continue
            val c = p.argb[y * p.width + x]
            // By its own opacity: a clear pixel's colour is nobody's.
            val share = (if (dx == 0) 1f - fx else fx) * (if (dy == 0) 1f - fy else fy) * (c ushr 24)
            a += share
            r += share * (c shr 16 and 0xFF)
            g += share * (c shr 8 and 0xFF)
            b += share * (c and 0xFF)
        }
        if (a < 0.5f) return
        val color = ((r / a + 0.5f).toInt() shl 16) or ((g / a + 0.5f).toInt() shl 8) or (b / a + 0.5f).toInt()
        out.argb[at] = over(out.argb[at], color, (a + 0.5f).toInt())
    }

    companion object {
        /** How much of the picture a marker's colour covers. */
        const val MARKER_ALPHA = 0.4f

        /** How many squares of a mosaic fit along the longest side. */
        const val MOSAIC_SQUARES = 48

        /** [share] 255ths of [color] over [under], which may be clear: a layer that only holds the marks. */
        fun over(under: Int, color: Int, share: Int): Int {
            val below = under ushr 24
            if (below != 255) {
                // What shows of each, the ink first; the layer's colour is not darkened by what is clear under it.
                val kept = below * (255 - share)
                val all = share * 255 + kept
                if (all == 0) return 0
                val r = ((color shr 16 and 0xFF) * share * 255 + (under shr 16 and 0xFF) * kept + all / 2) / all
                val g = ((color shr 8 and 0xFF) * share * 255 + (under shr 8 and 0xFF) * kept + all / 2) / all
                val b = ((color and 0xFF) * share * 255 + (under and 0xFF) * kept + all / 2) / all
                return ((all + 127) / 255 shl 24) or (r shl 16) or (g shl 8) or b
            }
            val rest = 255 - share
            val r = ((under shr 16 and 0xFF) * rest + (color shr 16 and 0xFF) * share + 127) / 255
            val g = ((under shr 8 and 0xFF) * rest + (color shr 8 and 0xFF) * share + 127) / 255
            val b = ((under and 0xFF) * rest + (color and 0xFF) * share + 127) / 255
            return (under and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
        }
    }
}
