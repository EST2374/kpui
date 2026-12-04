package dev.kpui.web

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * A glyph's outline as HarfBuzz draws it, in font units with y upwards: commands `M`, `L`, `Q`,
 * `C` and `Z` and the points they take, in [xs] and [ys].
 */
internal class Outline(val commands: CharArray, val xs: FloatArray, val ys: FloatArray) {
    /** The outline as an SVG path, with [ys] replaced by [hintedYs] and [xs] times [scaleX]. */
    fun toSvg(scaleX: Float, hintedYs: FloatArray): String {
        val out = StringBuilder(commands.size * 24)
        var p = 0
        for (command in commands) {
            out.append(command)
            val points = when (command) {
                'M', 'L' -> 1
                'Q' -> 2
                'C' -> 3
                else -> 0
            }
            for (k in 0 until points) {
                if (k > 0) out.append(' ')
                out.append(xs[p] * scaleX).append(',').append(hintedYs[p])
                p++
            }
        }
        return out.toString()
    }

    companion object {
        /** Reads what harfbuzzjs's `glyphToPath` writes: `M1,2L3,4Q5,6 7,8C...Z`. */
        fun parse(svg: String): Outline {
            val commands = ArrayList<Char>()
            val numbers = ArrayList<Float>()
            var i = 0
            while (i < svg.length) {
                val c = svg[i]
                when {
                    c.isLetter() -> { commands.add(c); i++ }
                    c == '-' || c == '.' || c.isDigit() -> {
                        var end = i + 1
                        while (end < svg.length && (svg[end].isDigit() || svg[end] == '.' || svg[end] == 'e' || svg[end] == 'E' ||
                                ((svg[end] == '-' || svg[end] == '+') && (svg[end - 1] == 'e' || svg[end - 1] == 'E')))
                        ) end++
                        numbers.add(svg.substring(i, end).toFloat())
                        i = end
                    }
                    else -> i++
                }
            }
            val count = numbers.size / 2
            return Outline(commands.toCharArray(), FloatArray(count) { numbers[2 * it] }, FloatArray(count) { numbers[2 * it + 1] })
        }
    }
}

/**
 * Where a face's letters line up, in font units, y upwards: the tops of flat and of round
 * lowercase letters (`x`, `o`) and capitals (`H`, `O`), the bottom of round letters (`o`) and of
 * descenders (`p`). `NaN` where the face lacks the letter.
 */
internal class Blues(
    val xHeight: Float,
    val xHeightRound: Float,
    val capHeight: Float,
    val capHeightRound: Float,
    val baselineRound: Float,
    val descender: Float,
)

/**
 * Light hinting, vertical only: what FreeType's auto-hinter does in its "light" mode, which
 * Skia uses on Linux for the JVM's text and kpui-native for its own, reduced to its main steps.
 * Without it, glyphs drawn from their outlines are softer at their tops, bottoms and horizontal
 * strokes than the same text on the desktop.
 *
 * 1. The vertical scale is adjusted a little so that the height of round lowercase letters
 *    falls on a whole pixel.
 * 2. Horizontal edges are found: straight horizontal stretches of the outline and the tops and
 *    bottoms of curves. An edge near one of the face's [Blues] (baseline, x-height, cap height,
 *    descender) is put on that line, rounded to the pixel grid, with its overshoot kept as
 *    FreeType keeps it (none below half a pixel).
 * 3. Horizontal strokes (an edge with ink above it facing one with ink below it, overlapping)
 *    get a lightly rounded thickness ([strokeWidth]) and are put on the grid by their middle or
 *    by the edge that moves less.
 * 4. Everything else moves with the edges around it: y is mapped piecewise linearly from the
 *    edges' old positions to their new ones.
 *
 * x is only scaled. Returns the outline's y in pixels, upwards.
 */
internal fun hintVertically(outline: Outline, upem: Int, size: Float, blues: Blues?): FloatArray {
    val ys = outline.ys
    var scale = size / upem
    if (blues != null && !blues.xHeightRound.isNaN() && blues.xHeightRound > 0f) {
        // FreeType: fitted = (scaled + 40) & ~63, in 64ths of a pixel.
        val scaled = blues.xHeightRound * scale
        val fitted = floor((scaled * 64f + 40f) / 64f)
        if (fitted > 0f) scale *= fitted / scaled
    }
    val pixels = FloatArray(ys.size) { ys[it] * scale }
    val xScale = size / upem
    val edges = findEdges(outline, FloatArray(ys.size) { outline.xs[it] * xScale }, pixels, upem / 200f * scale)
    if (edges.isEmpty()) return pixels

    // Which side of an edge the ink is on follows from the way the outlines run.
    val clockwise = signedArea(outline) < 0f
    for (edge in edges) edge.top = if (clockwise) edge.direction > 0 else edge.direction < 0

    // 2. The blue zones, fitted to the grid.
    if (blues != null) {
        val threshold = min(upem / 40f * scale, 0.5f)
        val tops = listOf(blues.xHeight to blues.xHeightRound, blues.capHeight to blues.capHeightRound)
        val bottoms = listOf(0f to blues.baselineRound, blues.descender to blues.descender)
        for (edge in edges) {
            var best = threshold
            for ((flat, round) in if (edge.top) tops else bottoms) {
                if (flat.isNaN()) continue
                val ref = flat * scale
                val fittedRef = round(ref)
                val shoot = if (round.isNaN()) ref else round * scale
                val delta = shoot - ref
                val fittedDelta = when {
                    abs(delta) < 0.5f -> 0f
                    abs(delta) < 0.75f -> 0.5f
                    else -> 1f
                } * (if (delta < 0f) -1f else 1f)
                val toRef = abs(edge.y - ref)
                val toShoot = abs(edge.y - shoot)
                if (toRef < best) { best = toRef; edge.fitted = fittedRef }
                if (toShoot < best) { best = toShoot; edge.fitted = fittedRef + fittedDelta }
            }
        }
    }

    // 3. Strokes: a bottom edge (ink above) with the nearest top edge above it that overlaps,
    // placed from the bottom up as FreeType's af_latin_hint_edges places them.
    val maxStroke = upem * 0.25f * scale
    var anchor: Edge? = null
    for (bottom in edges) {
        if (bottom.top) continue
        var partner: Edge? = null
        for (top in edges) {
            if (!top.top || top.y <= bottom.y || top.y - bottom.y > maxStroke) continue
            if (min(top.maxX, bottom.maxX) - max(top.minX, bottom.minX) <= 0f) continue
            if (partner == null || top.y < partner.y) partner = top
        }
        val top = partner ?: continue
        val width = strokeWidth(top.y - bottom.y, bottom.round || top.round)
        val b = bottom.fitted
        val t = top.fitted
        when {
            !b.isNaN() && !t.isNaN() -> {}
            !b.isNaN() -> top.fitted = b + width
            !t.isNaN() -> bottom.fitted = t - width
            else -> {
                // The first stroke placed is the anchor; the others keep their distance to it.
                val position = anchor?.let { it.fitted + (bottom.y - it.y) } ?: bottom.y
                val length = top.y - bottom.y
                if (width < 1.5f) {
                    // A thin stroke: its middle goes near a pixel edge, the stroke off it.
                    val up = if (width <= 1f) 0.5f else 38f / 64f
                    val down = if (width <= 1f) 0.5f else 26f / 64f
                    val center = position + length / 2f
                    var at = round(center)
                    at = if (abs(center - (at - up)) < abs(center - (at + down))) at - up else at + down
                    bottom.fitted = at - width / 2f
                } else if (anchor == null) {
                    bottom.fitted = round(position)
                } else {
                    // Whichever edge moves less goes on the grid.
                    val first = round(position)
                    val second = round(position + length) - width
                    bottom.fitted = if (abs(first - position) < abs(second - position)) first else second
                }
                top.fitted = bottom.fitted + width
                if (anchor == null) anchor = bottom
            }
        }
    }

    // 4. A monotone map from the edges' old positions to their new ones.
    val anchors = edges.filter { !it.fitted.isNaN() }.sortedBy { it.y }
    if (anchors.isEmpty()) return pixels
    val from = ArrayList<Float>(anchors.size)
    val to = ArrayList<Float>(anchors.size)
    for (edge in anchors) {
        if (from.isNotEmpty() && (edge.y <= from.last() || edge.fitted < to.last())) continue
        from.add(edge.y)
        to.add(edge.fitted)
    }
    for (i in pixels.indices) pixels[i] = map(pixels[i], from, to)
    return pixels
}

/**
 * The thickness FreeType's light hinting gives a horizontal stroke [width] pixels thick: thin
 * ones thickened (to a pixel if [round]), up to three pixels the fraction nudged to a sixth or
 * five sixths, wider ones rounded (af_latin_compute_stem_width).
 */
private fun strokeWidth(width: Float, round: Boolean): Float {
    var w = width
    if (round) {
        if (w < 80f / 64f) w = 1f
    } else if (w < 56f / 64f) {
        w = 56f / 64f
    }
    return if (w < 3f) {
        val whole = floor(w)
        val fraction = w - whole
        whole + when {
            fraction < 10f / 64f -> fraction
            fraction < 32f / 64f -> 10f / 64f
            fraction < 54f / 64f -> 54f / 64f
            else -> fraction
        }
    } else {
        round(w)
    }
}

private class Edge(val y: Float, val minX: Float, val maxX: Float, val direction: Int, val round: Boolean = false) {
    /** Whether the ink is below the edge, which makes it the top of a stroke. */
    var top = false
    var fitted = Float.NaN
}

private fun map(y: Float, from: List<Float>, to: List<Float>): Float {
    if (y <= from[0]) return y + (to[0] - from[0])
    val last = from.size - 1
    if (y >= from[last]) return y + (to[last] - from[last])
    var i = 1
    while (from[i] < y) i++
    val t = (y - from[i - 1]) / (from[i] - from[i - 1])
    return to[i - 1] + t * (to[i] - to[i - 1])
}

/** Twice the signed area of the outline's polygon of points: negative when it runs clockwise. */
private fun signedArea(outline: Outline): Float {
    var area = 0f
    var start = -1
    var p = 0
    var previous = -1
    fun close() {
        if (start >= 0 && previous >= 0) area += outline.xs[previous] * outline.ys[start] - outline.xs[start] * outline.ys[previous]
    }
    for (command in outline.commands) {
        val points = when (command) { 'M', 'L' -> 1; 'Q' -> 2; 'C' -> 3; else -> 0 }
        if (command == 'M') { close(); start = p; previous = -1 }
        for (k in 0 until points) {
            if (previous >= 0) area += outline.xs[previous] * outline.ys[p] - outline.xs[p] * outline.ys[previous]
            previous = p
            p++
        }
    }
    close()
    return area
}

/**
 * The horizontal edges of [outline], whose points are at [xs] and [ys] in pixels: straight
 * horizontal lines (or control legs) longer than [tolerance], and points on the curve where it
 * turns with a horizontal tangent (both neighbours at its height, on either side). Edges at the
 * same height and in the same direction are merged.
 */
private fun findEdges(outline: Outline, xs: FloatArray, ys: FloatArray, tolerance: Float): List<Edge> {
    val found = ArrayList<Edge>()
    // The points of each contour in order, to look at each point with its neighbours.
    val contour = ArrayList<Int>()
    val onCurve = ArrayList<Boolean>()

    fun flush() {
        val n = contour.size
        // A contour that ends where it starts repeats its first point.
        val count = if (n > 1 && xs[contour[0]] == xs[contour[n - 1]] && ys[contour[0]] == ys[contour[n - 1]]) n - 1 else n
        if (count >= 2) {
            for (k in 0 until count) {
                val a = contour[k]
                val b = contour[(k + 1) % count]
                val c = contour[(k + count - 1) % count]
                if (abs(ys[a] - ys[b]) <= tolerance && abs(xs[a] - xs[b]) > tolerance) {
                    // A control leg rather than a line: the edge of a curve.
                    val curved = !onCurve[k] || !onCurve[(k + 1) % count]
                    found.add(Edge((ys[a] + ys[b]) / 2f, min(xs[a], xs[b]), max(xs[a], xs[b]), if (xs[b] > xs[a]) 1 else -1, curved))
                }
                if (onCurve[k] && abs(ys[c] - ys[a]) <= tolerance && abs(ys[b] - ys[a]) <= tolerance &&
                    (xs[c] - xs[a]) * (xs[b] - xs[a]) < 0f
                ) {
                    found.add(Edge(ys[a], min(xs[b], xs[c]), max(xs[b], xs[c]), if (xs[b] > xs[c]) 1 else -1, round = true))
                }
            }
        }
        contour.clear()
        onCurve.clear()
    }

    var p = 0
    for (command in outline.commands) {
        if (command == 'M') flush()
        when (command) {
            'M', 'L' -> { contour.add(p++); onCurve.add(true) }
            'Q' -> { contour.add(p++); onCurve.add(false); contour.add(p++); onCurve.add(true) }
            'C' -> repeat(3) { contour.add(p++); onCurve.add(it == 2) }
        }
    }
    flush()
    if (found.isEmpty()) return found

    found.sortBy { it.y }
    val merged = ArrayList<Edge>()
    for (edge in found) {
        val index = merged.indexOfLast { it.direction == edge.direction && abs(it.y - edge.y) <= tolerance }
        if (index < 0) {
            merged.add(edge)
        } else {
            val same = merged[index]
            // The longer one decides the height.
            val y = if (edge.maxX - edge.minX > same.maxX - same.minX) edge.y else same.y
            // An edge is straight if any of its parts is.
            merged[index] = Edge(y, min(same.minX, edge.minX), max(same.maxX, edge.maxX), same.direction, same.round && edge.round)
        }
    }
    return merged
}
