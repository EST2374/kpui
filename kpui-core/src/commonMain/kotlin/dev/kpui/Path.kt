package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A platform-independent vector path. Build one with the `moveTo`/`lineTo`/... calls or parse
 * SVG path data with [Path.svg]; renderers translate it to their native path type once and
 * keep the result in [platformPath].
 *
 * Read it with [verbCount] and [verb], and [coordinateCount] and [coordinate]: the points of
 * the verbs one after another, each as its x and then its y. A [Verb.Move] and a [Verb.Line]
 * have one point, a [Verb.Quad] two (control point, end), a [Verb.Cubic] three and a
 * [Verb.Close] none. The coordinates are kept in a `FloatArray`, so that a path of thousands
 * of points is not thousands of boxed numbers, and only the building calls change them, which
 * is what tells renderers ([revision], [platformPath]) that it changed.
 *
 * Where shapes of one path lie over each other, their directions decide what is filled (the
 * non-zero rule): a shape within another is a hole only if it runs the other way round. With
 * [evenOdd] every second shape is a hole, whichever way it runs.
 *
 * Its edge is sharp, or fades out as a shadow's does with [blurred].
 */
class Path {
    enum class Verb { Move, Line, Quad, Cubic, Close }

    private var verbArray = NO_VERBS
    private var coordinateArray = NO_COORDINATES

    /** Whether ([x], [y]) is within the box around this path, drawn at ([left], [top]) and scaled. */
    internal fun spans(x: Float, y: Float, left: Float, top: Float, scaleX: Float, scaleY: Float): Boolean {
        var before = false
        var after = false
        var above = false
        var below = false
        var i = 0
        while (i + 1 < coordinateCount) {
            if (left + coordinateArray[i] * scaleX <= x) before = true else after = true
            if (top + coordinateArray[i + 1] * scaleY <= y) above = true else below = true
            if (before && after && above && below) return true
            i += 2
        }
        return false
    }

    /** How many verbs the path has. */
    var verbCount = 0
        private set

    /** How many coordinates the path has: two per point, see [coordinate]. */
    var coordinateCount = 0
        private set

    /** The verb at [index], from 0 to [verbCount] - 1, in the order they were added. */
    fun verb(index: Int): Verb {
        if (index >= verbCount) throw IndexOutOfBoundsException("verb $index of $verbCount")
        return verbArray[index]
    }

    /**
     * The coordinate at [index], from 0 to [coordinateCount] - 1: the x of a point at an even
     * index, its y at the odd one after it. The points come in the order of their verbs.
     */
    fun coordinate(index: Int): Float {
        if (index >= coordinateCount) throw IndexOutOfBoundsException("coordinate $index of $coordinateCount")
        return coordinateArray[index]
    }

    /** The coordinates themselves, for kpui's own loops over them; never changed from outside. */
    internal val coordinates: FloatArray get() = coordinateArray

    /** The verbs, read-only; boxes nothing, but [verb] needs no object at all. */
    @Deprecated("Read the verbs with verbCount and verb(index)", ReplaceWith("List(verbCount) { verb(it) }"))
    val verbs: List<Verb> get() = object : AbstractList<Verb>() {
        override val size: Int get() = verbCount
        override fun get(index: Int): Verb = verb(index)
    }

    /** The coordinates, read-only; each one read is boxed. */
    @Deprecated(
        "Read the coordinates with coordinateCount and coordinate(index), which box nothing",
        ReplaceWith("List(coordinateCount) { coordinate(it) }"),
    )
    val points: List<Float> get() = object : AbstractList<Float>() {
        override val size: Int get() = coordinateCount
        override fun get(index: Int): Float = coordinate(index)
    }

    /** Cache slot for the renderer's native path object. */
    var platformPath: Any? = null

    /**
     * Counts the changes to this path. A renderer that keeps something it made of the path (a
     * mask of its pixels, say) knows from it whether that still fits.
     */
    var revision = 0
        private set

    /** Whether the path is filled by the even-odd rule, see [evenOdd]. */
    var isEvenOdd = false
        private set

    /** How wide the path's edge fades out, see [blurred]; 0 for a sharp one. */
    var blur = 0f
        private set

    private var lastX = 0f
    private var lastY = 0f
    private var startX = 0f
    private var startY = 0f

    /**
     * Fills this path by the even-odd rule, SVG's `fill-rule="evenodd"` and Android's
     * `fillType="evenOdd"`: a point is inside if a line from it to the outside crosses the
     * outline an odd number of times. With [on] false it is the non-zero rule again, which a
     * path starts with. Strokes look the same either way.
     */
    fun evenOdd(on: Boolean = true): Path = apply {
        if (isEvenOdd == on) return@apply
        isEvenOdd = on
        platformPath = null
        revision++
    }

    /**
     * Blurs this path wherever it is drawn: its fill, its stroke, and what it cuts as the shape
     * or the hole of a [PathClip]. [blur] is how wide the edge fades out, in the path's own
     * coordinates and as [BoxShadow.blur] counts it: a Gaussian of half as much. The colours of
     * a gradient stay as they are, only the shape is blurred. 0 makes the edge sharp again.
     *
     * A renderer blurs a path anew whenever it changes or moves by a part of a pixel, which
     * costs more the larger and the softer it is: a few such shapes are nothing, a page full of
     * them that moves is much.
     */
    fun blurred(blur: Float): Path = apply {
        val wide = if (blur > 0f) blur else 0f
        if (this.blur == wide) return@apply
        this.blur = wide
        platformPath = null
        revision++
    }

    /** How far beyond its points this path is still seen because it is [blurred], drawn at a scale. */
    internal fun softReach(scaleX: Float = 1f, scaleY: Float = 1f): Float =
        // Three sigmas, and a sigma is half the blur.
        if (blur == 0f) 0f else 1.5f * blur * maxOf(abs(scaleX), abs(scaleY))

    fun moveTo(x: Float, y: Float): Path = apply {
        add(Verb.Move, 2)
        put(x, y)
        lastX = x; lastY = y; startX = x; startY = y
    }

    fun lineTo(x: Float, y: Float): Path = apply {
        add(Verb.Line, 2)
        put(x, y)
        lastX = x; lastY = y
    }

    fun quadTo(cx: Float, cy: Float, x: Float, y: Float): Path = apply {
        add(Verb.Quad, 4)
        put(cx, cy)
        put(x, y)
        lastX = x; lastY = y
    }

    fun cubicTo(c1x: Float, c1y: Float, c2x: Float, c2y: Float, x: Float, y: Float): Path = apply {
        add(Verb.Cubic, 6)
        put(c1x, c1y)
        put(c2x, c2y)
        put(x, y)
        lastX = x; lastY = y
    }

    fun close(): Path = apply {
        add(Verb.Close, 0)
        lastX = startX; lastY = startY
    }

    /** Appends [verb] and makes room for its [coordinates]; the path counts as changed. */
    private fun add(verb: Verb, coordinates: Int) {
        if (verbCount == verbArray.size) {
            val old = verbArray
            verbArray = Array(maxOf(8, verbCount * 2)) { if (it < old.size) old[it] else Verb.Close }
        }
        verbArray[verbCount++] = verb
        val needed = coordinateCount + coordinates
        if (needed > coordinateArray.size) coordinateArray = coordinateArray.copyOf(maxOf(16, needed, coordinateArray.size * 2))
        platformPath = null
        revision++
    }

    /** Makes room for a path whose points are known at once, so that it does not have to grow; for an empty one. */
    internal fun reserve(verbs: Int, coordinates: Int): Path = apply {
        verbArray = Array(verbs) { Verb.Close }
        coordinateArray = FloatArray(coordinates)
    }

    /** Takes everything out of this path, whose arrays stay as long as they have become. */
    internal fun clear() {
        verbCount = 0
        coordinateCount = 0
        lastX = 0f; lastY = 0f; startX = 0f; startY = 0f
        platformPath = null
        revision++
    }

    /** A path with the same outline as this one, and no more room than it needs. */
    internal fun copy(): Path = Path().also {
        it.verbArray = verbArray.copyOfRange(0, verbCount)
        it.coordinateArray = coordinateArray.copyOfRange(0, coordinateCount)
        it.verbCount = verbCount
        it.coordinateCount = coordinateCount
        it.lastX = lastX; it.lastY = lastY; it.startX = startX; it.startY = startY
    }

    private fun put(x: Float, y: Float) {
        coordinateArray[coordinateCount++] = x
        coordinateArray[coordinateCount++] = y
    }

    /** A number that is the same for paths with the same verbs, coordinates, fill rule and blur. */
    internal fun outlineHash(): Int {
        var hash = if (isEvenOdd) verbCount.inv() else verbCount
        if (blur != 0f) hash = hash * 31 + blur.toBits()
        for (i in 0 until verbCount) hash = hash * 31 + verbArray[i].ordinal
        for (i in 0 until coordinateCount) hash = hash * 31 + coordinateArray[i].toBits()
        return hash
    }

    /** SVG elliptical arc from the current point, converted to cubic curves. */
    fun arcTo(rx: Float, ry: Float, rotationDegrees: Float, largeArc: Boolean, sweep: Boolean, x: Float, y: Float): Path {
        val x0 = lastX
        val y0 = lastY
        if (rx == 0f || ry == 0f) return lineTo(x, y)
        if (x0 == x && y0 == y) return this
        var radiusX = abs(rx)
        var radiusY = abs(ry)
        val phi = rotationDegrees * PI.toFloat() / 180f
        val cosPhi = cos(phi)
        val sinPhi = sin(phi)
        val dx = (x0 - x) / 2f
        val dy = (y0 - y) / 2f
        val x1 = cosPhi * dx + sinPhi * dy
        val y1 = -sinPhi * dx + cosPhi * dy
        val lambda = (x1 * x1) / (radiusX * radiusX) + (y1 * y1) / (radiusY * radiusY)
        if (lambda > 1f) {
            val scale = sqrt(lambda)
            radiusX *= scale
            radiusY *= scale
        }
        val numerator = radiusX * radiusX * radiusY * radiusY - radiusX * radiusX * y1 * y1 - radiusY * radiusY * x1 * x1
        val denominator = radiusX * radiusX * y1 * y1 + radiusY * radiusY * x1 * x1
        var factor = if (denominator == 0f) 0f else sqrt(maxOf(0f, numerator / denominator))
        if (largeArc == sweep) factor = -factor
        val cxp = factor * radiusX * y1 / radiusY
        val cyp = -factor * radiusY * x1 / radiusX
        val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x) / 2f
        val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y) / 2f
        val startAngle = atan2((y1 - cyp) / radiusY, (x1 - cxp) / radiusX)
        var delta = atan2((-y1 - cyp) / radiusY, (-x1 - cxp) / radiusX) - startAngle
        if (sweep && delta < 0f) delta += 2f * PI.toFloat()
        if (!sweep && delta > 0f) delta -= 2f * PI.toFloat()

        val segments = maxOf(1, ceil(abs(delta) / (PI.toFloat() / 2f) - 0.001f).toInt())
        val step = delta / segments
        val handle = 4f / 3f * tan(step / 4f)
        var angle = startAngle
        repeat(segments) {
            val cos1 = cos(angle)
            val sin1 = sin(angle)
            val next = angle + step
            val cos2 = cos(next)
            val sin2 = sin(next)
            // The unit circle's points onto the ellipse, without an object per point.
            fun mapX(px: Float, py: Float): Float = cosPhi * radiusX * px - sinPhi * radiusY * py + cx
            fun mapY(px: Float, py: Float): Float = sinPhi * radiusX * px + cosPhi * radiusY * py + cy
            val c1px = cos1 - handle * sin1
            val c1py = sin1 + handle * cos1
            val c2px = cos2 + handle * sin2
            val c2py = sin2 - handle * cos2
            cubicTo(
                mapX(c1px, c1py), mapY(c1px, c1py),
                mapX(c2px, c2py), mapY(c2px, c2py),
                mapX(cos2, sin2), mapY(cos2, sin2),
            )
            angle = next
        }
        return this
    }

    companion object {
        private val NO_VERBS = emptyArray<Verb>()
        private val NO_COORDINATES = FloatArray(0)

        /** Parses SVG path data (the `d` attribute), supporting all standard commands. */
        fun svg(data: String): Path {
            val path = Path()
            val tokens = SvgTokenizer(data)
            var command = ' '
            var cx = 0f
            var cy = 0f
            var lastCtrlX = 0f
            var lastCtrlY = 0f
            var lastCommand = ' '
            while (tokens.hasMore()) {
                if (tokens.peekIsCommand()) command = tokens.nextCommand()
                // It takes no numbers, so going on with it would never end.
                else if (command == 'Z' || command == 'z') throw IllegalArgumentException("Expected a command after 'z' in SVG path data")
                else if (command == 'M') command = 'L'
                else if (command == 'm') command = 'l'
                val relative = command.isLowerCase()
                val ox = if (relative) cx else 0f
                val oy = if (relative) cy else 0f
                when (command.uppercaseChar()) {
                    'M' -> { cx = ox + tokens.number(); cy = oy + tokens.number(); path.moveTo(cx, cy) }
                    'L' -> { cx = ox + tokens.number(); cy = oy + tokens.number(); path.lineTo(cx, cy) }
                    'H' -> { cx = ox + tokens.number(); path.lineTo(cx, cy) }
                    'V' -> { cy = oy + tokens.number(); path.lineTo(cx, cy) }
                    'C' -> {
                        val c1x = ox + tokens.number(); val c1y = oy + tokens.number()
                        lastCtrlX = ox + tokens.number(); lastCtrlY = oy + tokens.number()
                        cx = ox + tokens.number(); cy = oy + tokens.number()
                        path.cubicTo(c1x, c1y, lastCtrlX, lastCtrlY, cx, cy)
                    }
                    'S' -> {
                        val smooth = lastCommand == 'C' || lastCommand == 'S'
                        val c1x = if (smooth) 2f * cx - lastCtrlX else cx
                        val c1y = if (smooth) 2f * cy - lastCtrlY else cy
                        lastCtrlX = ox + tokens.number(); lastCtrlY = oy + tokens.number()
                        cx = ox + tokens.number(); cy = oy + tokens.number()
                        path.cubicTo(c1x, c1y, lastCtrlX, lastCtrlY, cx, cy)
                    }
                    'Q' -> {
                        lastCtrlX = ox + tokens.number(); lastCtrlY = oy + tokens.number()
                        cx = ox + tokens.number(); cy = oy + tokens.number()
                        path.quadTo(lastCtrlX, lastCtrlY, cx, cy)
                    }
                    'T' -> {
                        val smooth = lastCommand == 'Q' || lastCommand == 'T'
                        lastCtrlX = if (smooth) 2f * cx - lastCtrlX else cx
                        lastCtrlY = if (smooth) 2f * cy - lastCtrlY else cy
                        cx = ox + tokens.number(); cy = oy + tokens.number()
                        path.quadTo(lastCtrlX, lastCtrlY, cx, cy)
                    }
                    'A' -> {
                        val rx = tokens.number(); val ry = tokens.number(); val rotation = tokens.number()
                        val large = tokens.flag(); val sweep = tokens.flag()
                        cx = ox + tokens.number(); cy = oy + tokens.number()
                        path.arcTo(rx, ry, rotation, large, sweep, cx, cy)
                    }
                    'Z' -> { path.close(); cx = path.startX; cy = path.startY }
                    else -> throw IllegalArgumentException("Unsupported SVG path command '$command'")
                }
                lastCommand = command.uppercaseChar()
            }
            return path
        }
    }
}

/**
 * The paths a window parsed from SVG path data for `icon(svgPath)`, by their data. An icon's
 * data is usually a constant, and `render` makes the icon anew every time it runs. A new path
 * each time would be built again by the renderer, and drawn again into the GPU atlas, which
 * knows paths by their identity. Two generations, as [ShapedTextSystem] keeps shaped text:
 * when the newer one is full, the older one is dropped.
 *
 * One per window, used on the thread that draws it, so it needs no lock.
 */
internal class SvgPathCache {
    private class Parsed(val path: Path, val revision: Int)

    private var recent = HashMap<String, Parsed>()
    private var older = HashMap<String, Parsed>()

    /** The path [data] describes; the one made before, unless someone changed that one since. */
    fun path(data: String): Path {
        val known = recent[data]
        if (known != null && known.path.revision == known.revision) return known.path
        val kept = older[data]?.takeIf { it.path.revision == it.revision }
        val parsed = kept ?: Path.svg(data).let { Parsed(it, it.revision) }
        if (recent.size >= GENERATION) {
            val dropped = older
            older = recent
            dropped.clear()
            recent = dropped
        }
        recent[data] = parsed
        return parsed.path
    }

    private companion object {
        /** Distinct icons an app shows; a generation holds this many. */
        const val GENERATION = 512
    }
}

/**
 * The path for `icon(svgPath)`: the window that is being drawn on this thread keeps it, so
 * that the same data gives the same path in every render. Outside a frame, a new one.
 */
internal fun iconPath(data: String): Path = Kpui.windowDrawingHere()?.svgPaths?.path(data) ?: Path.svg(data)

private class SvgTokenizer(private val data: String) {
    private var index = 0

    private fun skipSeparators() {
        while (index < data.length && (data[index].isWhitespace() || data[index] == ',')) index++
    }

    fun hasMore(): Boolean { skipSeparators(); return index < data.length }

    fun peekIsCommand(): Boolean {
        skipSeparators()
        val c = data[index]
        return c.isLetter() && c != 'e' && c != 'E'
    }

    fun nextCommand(): Char { skipSeparators(); return data[index++] }

    fun flag(): Boolean {
        skipSeparators()
        require(index < data.length) { "Unexpected end of SVG path data" }
        return data[index++] == '1'
    }

    fun number(): Float {
        skipSeparators()
        val start = index
        if (index < data.length && (data[index] == '-' || data[index] == '+')) index++
        var seenDot = false
        while (index < data.length) {
            val c = data[index]
            if (c.isDigit()) index++
            else if (c == '.' && !seenDot) { seenDot = true; index++ }
            else if ((c == 'e' || c == 'E') && index + 1 < data.length) {
                index++
                if (data[index] == '-' || data[index] == '+') index++
            } else break
        }
        require(index > start) { "Expected a number at position $start in SVG path data" }
        return data.substring(start, index).toFloat()
    }
}
