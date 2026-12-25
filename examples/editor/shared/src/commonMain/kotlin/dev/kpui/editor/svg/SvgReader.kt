@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.editor.svg

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathClip
import dev.kpui.PathGradient
import dev.kpui.PathPaint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reads an SVG file into the shapes it draws: shapes and paths with their colours, gradients and
 * lines, groups, `use` and symbols, style rules, clips, arrowheads and text. What moves stands
 * still as it begins. A file may be broken off anywhere, since it is read while it is typed.
 *
 * What a file can ask for is bounded: a few lines of `use` in `use` name millions of shapes.
 */
internal class SvgReader(private val text: String) {
    private val marks = ArrayList<VectorPicture.Mark>()
    private val leftOut = LinkedHashSet<String>()
    private val ids = HashMap<String, SvgNode>()
    private var visited = 0
    private var work = 0L
    private var points = 0L
    private var tolerance = 0.05f
    private var width = 0f
    private var height = 0f

    /** What an element takes from those around it. */
    private data class Look(
        val fill: String = "black",
        val fillAlpha: Float = 1f,
        val evenOdd: Boolean = false,
        val clipEvenOdd: Boolean = false,
        val stroke: String = "none",
        val strokeAlpha: Float = 1f,
        val strokeWidth: Float = 1f,
        val cap: LineCap = LineCap.Butt,
        val join: LineJoin = LineJoin.Miter,
        val miterLimit: Float = 4f,
        val dashes: FloatArray? = null,
        val dashOffset: Float = 0f,
        val color: Color = Color.Black,
        val hidden: Boolean = false,
        val size: Float = 16f,
        val family: String? = null,
        val weight: Int = 400,
        val italic: Boolean = false,
        val anchor: Float = 0f,
        val markerStart: String? = null,
        val markerMid: String? = null,
        val markerEnd: String? = null,
        // These are not taken over but add up: how much of it is seen, and through what.
        val alpha: Float = 1f,
        val clips: List<PathClip> = emptyList(),
    )

    fun read(): VectorPicture? {
        val root = SvgNode.read(text) ?: return null
        val sheets = ArrayList<String>()
        gather(root, sheets)
        SvgStyles(sheets).apply(root)

        val box = viewBox(root)
        val w = root["width"]?.takeIf { !it.trim().endsWith("%") && it.trim() != "auto" }?.let { length(it, 0f, 16f) }?.takeIf { it > 0f }
        val h = root["height"]?.takeIf { !it.trim().endsWith("%") && it.trim() != "auto" }?.let { length(it, 0f, 16f) }?.takeIf { it > 0f }
        width = w ?: if (box == null) 300f else if (h != null) h * box[2] / box[3] else box[2]
        height = h ?: if (box == null) 150f else if (w != null) w * box[3] / box[2] else box[3]
        if (!(width in 1e-3f..1e6f) || !(height in 1e-3f..1e6f)) return null
        tolerance = min(max(width, height) / 8000f, 0.05f)
        val matrix = if (box == null) Affine.Same else viewport(box, 0f, 0f, width, height, root["preserveAspectRatio"])
        val view = box?.let { floatArrayOf(it[2], it[3]) } ?: floatArrayOf(width, height)
        val look = if (root["display"] == "none") null else look(root, Look(), matrix, view)
        if (look != null) inside(root, matrix, look, view, 0)
        return VectorPicture(width, height, marks, leftOut.toList())
    }

    private fun gather(node: SvgNode, sheets: MutableList<String>) {
        node.attributes["id"]?.let { if (it !in ids) ids[it] = node }
        if (node.name == "style") sheets.add(node.text())
        if (node.name in ANIMATED) leftOut.add("animations")
        for (child in node.inside) if (child is SvgNode) gather(child, sheets)
    }

    private fun inside(node: SvgNode, matrix: Affine, look: Look, view: FloatArray, depth: Int) {
        for (child in node.inside) if (child is SvgNode) draw(child, matrix, look, view, depth + 1)
    }

    private fun draw(node: SvgNode, around: Affine, taken: Look, view: FloatArray, depth: Int) {
        if (node.name in NEVER_DRAWN) return
        if (depth > DEEPEST || !visit(node) || marks.size > MOST_MARKS || points > MOST_POINTS) {
            leftOut.add("what is too much of it")
            return
        }
        if (node["display"] == "none") return
        val matrix = node["transform"]?.let { around * transform(it) } ?: around
        val look = look(node, taken, matrix, view) ?: return
        if (look.alpha <= 0f) return
        when (node.name) {
            "g", "a" -> inside(node, matrix, look, view, depth)
            "svg" -> {
                val x = length(node["x"], view[0], look.size)
                val y = length(node["y"], view[1], look.size)
                nested(node, node["width"], node["height"], matrix * Affine.moved(x, y), look, view, depth)
            }
            "switch" -> node.nodes.firstOrNull { it.name != "foreignObject" }?.let { draw(it, matrix, look, view, depth + 1) }
            "use" -> {
                val used = node.target?.let { ids[it] } ?: return
                val there = matrix * Affine.moved(length(node["x"], view[0], look.size), length(node["y"], view[1], look.size))
                if (used.name == "symbol" || used.name == "svg") {
                    val inner = look(used, look, there, view) ?: return
                    nested(used, node["width"] ?: used["width"], node["height"] ?: used["height"], there, inner, view, depth)
                } else {
                    draw(used, there, look, view, depth + 1)
                }
            }
            "text" -> words(node, matrix, look, view)
            "image" -> leftOut.add("embedded pictures")
            "foreignObject" -> leftOut.add("HTML")
            else -> outline(node, look, view)?.let { shape(it, matrix, look, view, depth, node.name) }
        }
    }

    // False when enough was read. What is used often is read as often.
    private fun visit(node: SvgNode): Boolean {
        work += node.weight
        return ++visited <= MOST_NODES && work <= MOST_WORK
    }

    private fun add(path: Path, paint: PathPaint) {
        points += path.coordinateCount
        marks.add(VectorPicture.Shape(path, paint))
    }

    // A picture in the picture, with units of its own.
    private fun nested(node: SvgNode, wide: String?, high: String?, matrix: Affine, look: Look, view: FloatArray, depth: Int) {
        val w = if (wide == null || wide == "auto") view[0] else length(wide, view[0], look.size)
        val h = if (high == null || high == "auto") view[1] else length(high, view[1], look.size)
        if (!(w > 0f) || !(h > 0f)) return
        val box = viewBox(node)
        if (box == null) inside(node, matrix, look, floatArrayOf(w, h), depth)
        else inside(node, matrix * viewport(box, 0f, 0f, w, h, node["preserveAspectRatio"]), look, floatArrayOf(box[2], box[3]), depth)
    }

    private fun shape(path: Path, matrix: Affine, look: Look, view: FloatArray, depth: Int, name: String) {
        if (path.verbCount == 0) return
        val scale = matrix.scale
        if (!(scale > 0f) || scale.isInfinite()) return
        val fine = tolerance / scale
        if (!look.hidden) {
            var bounds: Bounds? = null
            val box = { bounds ?: Bounds.of(path, fine).also { bounds = it } }
            if (look.fill != "none") {
                paint(look.fill, look.fillAlpha * look.alpha, look, matrix, view, box)?.let {
                    add(matrix.map(if (look.evenOdd) evenOddAsWinding(path, fine) else path), it)
                }
            }
            if (look.stroke != "none" && look.strokeWidth > 0f) {
                paint(look.stroke, look.strokeAlpha * look.alpha, look, matrix, view, box)?.let {
                    val pen = Pen(look.strokeWidth, look.cap, look.join, look.miterLimit, look.dashes, look.dashOffset)
                    val line = lineAsShape(path, pen, fine)
                    if (line.verbCount > 0) add(matrix.map(line), it)
                }
            }
        }
        if (name in WITH_MARKERS && (look.markerStart ?: look.markerMid ?: look.markerEnd) != null) markers(path, matrix, look, view, depth)
    }

    // ---- Colours

    private fun paint(says: String, alpha: Float, look: Look, matrix: Affine, view: FloatArray, bounds: () -> Bounds): PathPaint? {
        if (says.startsWith("url(")) {
            val server = ids[link(says)]
            val fallback = says.substringAfter(')', "").trim()
            if (server == null || server.name == "pattern" || server.name !in GRADIENTS) {
                if (server?.name == "pattern") leftOut.add("patterns")
                return if (fallback.isEmpty() || fallback == "none" || fallback.startsWith("url(")) null else paint(fallback, alpha, look, matrix, view, bounds)
            }
            return gradient(server, alpha, look, matrix, view, bounds())
        }
        val color = color(says, look) ?: return null
        val seen = color.withAlpha(color.alpha / 255f * alpha)
        return if (seen.isTransparent) null else PathPaint(seen, null, look.clips)
    }

    private fun color(says: String, look: Look): Color? =
        if (says.equals("currentColor", ignoreCase = true) || says.startsWith("context-")) look.color else SvgColors.read(says)

    private fun gradient(node: SvgNode, alpha: Float, look: Look, matrix: Affine, view: FloatArray, bounds: Bounds): PathPaint? {
        // A gradient can take from another what it does not say itself.
        val chain = ArrayList<SvgNode>()
        var next: SvgNode? = node
        while (next != null && next.name in GRADIENTS && next !in chain && chain.size < 16) {
            chain.add(next)
            next = next.target?.let { ids[it] }
        }
        fun says(name: String): String? = chain.firstNotNullOfOrNull { it[name] }
        val stops = ArrayList<LinearGradient.Stop>()
        val holder = chain.firstOrNull { of -> of.nodes.any { it.name == "stop" } } ?: return null
        for (stop in holder.nodes) {
            if (stop.name != "stop" || stops.size >= MOST_STOPS) continue
            val at = part(stop["offset"], 0f).coerceIn(stops.lastOrNull()?.position ?: 0f, 1f)
            val own = stop["color"]?.let { color(it, look) }
            val color = color(stop["stop-color"] ?: "black", if (own != null) look.copy(color = own) else look) ?: Color.Black
            stops.add(LinearGradient.Stop(at, color.withAlpha(color.alpha / 255f * part(stop["stop-opacity"], 1f).coerceIn(0f, 1f) * alpha)))
        }
        val last = PathPaint(stops.last().color, null, look.clips).takeIf { !it.color.isTransparent }
        if (stops.size == 1) return last
        val inBox = says("gradientUnits") != "userSpaceOnUse"
        if (inBox && (bounds.isEmpty || bounds.width <= 0f || bounds.height <= 0f)) return last
        fun place(name: String, of: Float, otherwise: Float): Float {
            val said = says(name) ?: return if (inBox) otherwise else otherwise * of
            return if (inBox) part(said, otherwise) else length(said, of, look.size)
        }
        // One that repeats is a longer one, whose colours come that many times.
        val spread = says("spreadMethod")
        val more = if (spread == "reflect" || spread == "repeat") min(REPEATED, MOST_STOPS / stops.size) else 0
        val line = if (node.name == "linearGradient") {
            val x1 = place("x1", view[0], 0f)
            val y1 = place("y1", view[1], 0f)
            val dx = place("x2", view[0], 1f) - x1
            val dy = place("y2", view[1], 0f) - y1
            PathGradient.linear(x1 - more * dx, y1 - more * dy, x1 + (more + 1) * dx, y1 + (more + 1) * dy, repeated(stops, -more, more, spread))
        } else {
            val across = sqrt((view[0] * view[0] + view[1] * view[1]) / 2f)
            val radius = place("r", across, 0.5f) * (more + 1)
            PathGradient.radial(place("cx", view[0], 0.5f), place("cy", view[1], 0.5f), radius, repeated(stops, 0, more, spread))
        }
        var there = matrix
        if (inBox) there = there * Affine(bounds.width, 0f, 0f, bounds.height, bounds.left, bounds.top)
        says("gradientTransform")?.let { there = there * transform(it) }
        val placed = line.mapped(there.a, there.b, there.c, there.d, there.e, there.f)
        return if (placed.hasExtent) PathPaint(placed, look.clips) else last
    }

    // The colours of [stops] from the time numbered [first] to that numbered [last]; every other
    // one runs backwards where the gradient is reflected.
    private fun repeated(stops: List<LinearGradient.Stop>, first: Int, last: Int, spread: String?): List<LinearGradient.Stop> {
        if (first == last) return stops
        val times = last - first + 1
        return (first..last).flatMap { time ->
            val back = spread == "reflect" && time % 2 != 0
            (if (back) stops.asReversed() else stops).map {
                LinearGradient.Stop((time - first + if (back) 1f - it.position else it.position) / times, it.color)
            }
        }
    }

    // ---- What an element looks like

    // Null when nothing of it is seen, because of what it is cut to.
    private fun look(node: SvgNode, taken: Look, matrix: Affine, view: FloatArray): Look? {
        val look = plainLook(node, taken, view)
        val clip = node["clip-path"]?.takeIf { it != "none" }
        val mask = node["mask"]?.takeIf { it != "none" }
        if (node["filter"].let { it != null && it != "none" }) leftOut.add("filters")
        if (clip == null && mask == null) return look
        val clips = ArrayList(look.clips)
        if (clip != null) {
            val by = ids[link(clip)]
            if (by != null && by.name == "clipPath") {
                val inBox = by["clipPathUnits"] == "objectBoundingBox"
                val bounds = if (inBox) outline(node, look, view)?.let { Bounds.of(it, tolerance / matrix.scale) } else null
                if (inBox && (bounds == null || bounds.isEmpty)) {
                    leftOut.add("clips of groups")
                } else {
                    var there = if (bounds == null) matrix else matrix * Affine(bounds.width, 0f, 0f, bounds.height, bounds.left, bounds.top)
                    by["transform"]?.let { there = there * transform(it) }
                    val shapes = ArrayList<Path>()
                    clipShapes(by, there, Look(clipEvenOdd = look.clipEvenOdd), view, shapes, 0) { true }
                    if (shapes.isEmpty()) return null
                    if (!coversAll(shapes)) clips.add(PathClip(shapes))
                }
            }
        }
        if (mask != null) {
            val by = ids[link(mask)]
            if (by != null && by.name == "mask") {
                // Drawing programs write a clip as a mask that is one plain shape.
                val shapes = ArrayList<Path>()
                val byAlpha = by["mask-type"] == "alpha"
                val plain = by["maskContentUnits"] != "objectBoundingBox" && clipShapes(by, matrix, Look(), view, shapes, 0) { of ->
                    val color = color(of.fill, of)
                    of.stroke == "none" && of.alpha * of.fillAlpha == 1f && color?.alpha == 255 && (byAlpha || color == Color.White)
                }
                if (!plain || shapes.isEmpty()) leftOut.add("masks") else if (!coversAll(shapes)) clips.add(PathClip(shapes))
            }
        }
        return look.copy(clips = clips)
    }

    // The shapes in [node] that something is cut to; false when one of them is not as [fits] asks.
    private fun clipShapes(
        node: SvgNode, matrix: Affine, look: Look, view: FloatArray, into: MutableList<Path>, depth: Int, fits: (Look) -> Boolean,
    ): Boolean {
        if (depth > 8) return true
        val here = plainLook(node, look, view)
        for (child in node.nodes) {
            if (child["display"] == "none" || child.name in NEVER_DRAWN || !visit(child)) continue
            var there = child["transform"]?.let { matrix * transform(it) } ?: matrix
            var shown = child
            if (child.name == "use") {
                there = there * Affine.moved(length(child["x"], view[0], 16f), length(child["y"], view[1], 16f))
                shown = child.target?.let { ids[it] } ?: continue
                shown["transform"]?.let { there = there * transform(it) }
            }
            if (shown.name == "g") {
                if (!clipShapes(shown, there, here, view, into, depth + 1, fits)) return false
                continue
            }
            val own = plainLook(shown, here, view)
            val path = outline(shown, own, view)
            if (path == null) {
                if (shown.name == "text" || shown.name == "image") return false
                continue
            }
            if (!fits(own)) return false
            if (!own.hidden) into.add(there.map(if (own.clipEvenOdd) evenOddAsWinding(path, tolerance / there.scale) else path))
        }
        return true
    }

    // Whether a single rectangle holds the whole picture, as those of drawing programs do that cut it to itself.
    private fun coversAll(shapes: List<Path>): Boolean {
        val shape = shapes.singleOrNull() ?: return false
        val line = flattened(shape, 1f).singleOrNull()?.takeIf { it.count == 4 } ?: return false
        for (i in 0 until 4) {
            val k = (i + 1) % 4
            if (line.points[2 * i] != line.points[2 * k] && line.points[2 * i + 1] != line.points[2 * k + 1]) return false
        }
        val box = Bounds().apply { add(line) }
        val spare = max(width, height) * 1e-4f
        return box.left <= spare && box.top <= spare && box.right >= width - spare && box.bottom >= height - spare
    }

    private fun plainLook(node: SvgNode, taken: Look, view: FloatArray): Look {
        if (node.styles == null && node.attributes.isEmpty()) return taken
        fun says(name: String): String? = node[name]?.trim()?.takeIf { it.isNotEmpty() && it != "inherit" }?.let(::resolved)
        var look = taken
        says("font-size")?.let { look = look.copy(size = fontSize(it, look.size)) }
        says("color")?.let { said -> color(said, look)?.let { look = look.copy(color = it) } }
        // The colour an element was given is the one those in it take, whatever theirs is.
        fun paint(said: String) = if (said.equals("currentColor", ignoreCase = true)) hex(look.color) else said
        says("fill")?.let { look = look.copy(fill = paint(it)) }
        says("stroke")?.let { look = look.copy(stroke = paint(it)) }
        says("fill-opacity")?.let { look = look.copy(fillAlpha = part(it, 1f).coerceIn(0f, 1f)) }
        says("stroke-opacity")?.let { look = look.copy(strokeAlpha = part(it, 1f).coerceIn(0f, 1f)) }
        says("fill-rule")?.let { look = look.copy(evenOdd = it == "evenodd") }
        says("clip-rule")?.let { look = look.copy(clipEvenOdd = it == "evenodd") }
        val across = max(view[0], view[1])
        says("stroke-width")?.let { look = look.copy(strokeWidth = length(it, across, look.size)) }
        says("stroke-linecap")?.let { look = look.copy(cap = when (it) { "round" -> LineCap.Round; "square" -> LineCap.Square; else -> LineCap.Butt }) }
        says("stroke-linejoin")?.let { look = look.copy(join = when (it) { "round" -> LineJoin.Round; "bevel" -> LineJoin.Bevel; else -> LineJoin.Miter }) }
        says("stroke-miterlimit")?.toFloatOrNull()?.let { look = look.copy(miterLimit = it) }
        says("stroke-dasharray")?.let { look = look.copy(dashes = dashes(it, across, look.size)) }
        says("stroke-dashoffset")?.let { look = look.copy(dashOffset = length(it, across, look.size)) }
        says("visibility")?.let { look = look.copy(hidden = it != "visible") }
        says("font-family")?.let { look = look.copy(family = family(it)) }
        says("font-weight")?.let { look = look.copy(weight = when (it) { "bold", "bolder" -> 700; "lighter" -> 300; else -> it.toFloatOrNull()?.toInt()?.coerceIn(100, 900) ?: 400 }) }
        says("font-style")?.let { look = look.copy(italic = it == "italic" || it.startsWith("oblique")) }
        says("text-anchor")?.let { look = look.copy(anchor = when (it) { "middle" -> 0.5f; "end" -> 1f; else -> 0f }) }
        fun marker(name: String): String? = (says(name) ?: says("marker"))
        marker("marker-start")?.let { look = look.copy(markerStart = link(it)) }
        marker("marker-mid")?.let { look = look.copy(markerMid = link(it)) }
        marker("marker-end")?.let { look = look.copy(markerEnd = link(it)) }
        says("opacity")?.let { look = look.copy(alpha = look.alpha * part(it, 1f).coerceIn(0f, 1f)) }
        return look
    }

    // `var(--name, otherwise)`: the names are those of the page the picture is shown in.
    private fun resolved(says: String): String? {
        if (!says.startsWith("var(")) return says
        return says.substring(4, max(4, says.lastIndexOf(')'))).substringAfter(',', "").trim().takeIf { it.isNotEmpty() }?.let(::resolved)
    }

    private fun hex(color: Color): String = "#" + (color.argb and 0xFFFFFF).toString(16).padStart(6, '0') + color.alpha.toString(16).padStart(2, '0')

    private fun family(says: String): String? {
        val first = says.substringBefore(',').trim().trim('"', '\'').trim()
        return when {
            says.contains("mono", ignoreCase = true) || first.contains("courier", ignoreCase = true) || first.contains("consolas", ignoreCase = true) -> "monospace"
            first == "serif" || first.startsWith("Times", ignoreCase = true) || first == "Georgia" -> "serif"
            else -> null
        }
    }

    private fun fontSize(says: String, around: Float): Float = when (says) {
        "small" -> 13f
        "medium" -> 16f
        "large" -> 18f
        "x-large" -> 24f
        "smaller" -> around / 1.2f
        "larger" -> around * 1.2f
        else -> if (number(says) == null) around else length(says, around, around)
    }

    private fun dashes(says: String, of: Float, size: Float): FloatArray? {
        if (says == "none") return null
        val each = says.split(',', ' ', '\n', '\t').filter { it.isNotEmpty() }.map { length(it, of, size) }
        if (each.isEmpty() || each.size > 1000 || each.any { !(it >= 0f) } || each.all { it == 0f }) return null
        return (if (each.size % 2 == 1) each + each else each).toFloatArray()
    }

    // ---- Shapes

    private fun outline(node: SvgNode, look: Look, view: FloatArray): Path? {
        fun x(name: String) = length(node[name], view[0], look.size)
        fun y(name: String) = length(node[name], view[1], look.size)
        return when (node.name) {
            "path" -> node["d"]?.let { path(it.removePrefix("path(").trim('"', '\'', ')')) }
            "rect" -> {
                val w = x("width")
                val h = y("height")
                if (!(w > 0f) || !(h > 0f)) return null
                val rx = node["rx"]?.takeIf { it != "auto" }?.let { length(it, view[0], look.size) }
                val ry = node["ry"]?.takeIf { it != "auto" }?.let { length(it, view[1], look.size) }
                box(x("x"), y("y"), w, h, (rx ?: ry ?: 0f).coerceIn(0f, w / 2f), (ry ?: rx ?: 0f).coerceIn(0f, h / 2f))
            }
            "circle" -> length(node["r"], max(view[0], view[1]), look.size).takeIf { it > 0f }?.let { oval(x("cx"), y("cy"), it, it) }
            "ellipse" -> {
                val rx = node["rx"]?.let { length(it, view[0], look.size) } ?: y("ry")
                val ry = node["ry"]?.let { length(it, view[1], look.size) } ?: rx
                if (rx > 0f && ry > 0f) oval(x("cx"), y("cy"), rx, ry) else null
            }
            "line" -> Path().moveTo(x("x1"), y("y1")).lineTo(x("x2"), y("y2"))
            "polyline", "polygon" -> {
                val at = numbers(node["points"] ?: return null)
                if (at.size < 2) return null
                val path = Path().moveTo(at[0], at[1])
                for (i in 2 until at.size - 1 step 2) path.lineTo(at[i], at[i + 1])
                if (node.name == "polygon") path.close()
                path
            }
            else -> null
        }
    }

    // Up to a mistake, as browsers draw it; while it is typed, the last number is often one.
    private fun path(data: String): Path? {
        val broken = NO_COMMAND.find(data)
        var end = if (broken == null) data.length else broken.range.first + 1
        repeat(8) {
            try {
                return Path.svg(data.substring(0, end))
            } catch (_: IllegalArgumentException) {
                end--
                while (end > 0 && !(data[end].isLetter() && data[end] != 'e' && data[end] != 'E')) end--
                if (end <= 0) return null
            }
        }
        return null
    }

    private fun box(x: Float, y: Float, w: Float, h: Float, rx: Float, ry: Float): Path {
        if (rx <= 0f || ry <= 0f) return Path().moveTo(x, y).lineTo(x + w, y).lineTo(x + w, y + h).lineTo(x, y + h).close()
        val hx = rx * (1f - ROUND)
        val hy = ry * (1f - ROUND)
        val r = x + w
        val b = y + h
        return Path().moveTo(x + rx, y).lineTo(r - rx, y).cubicTo(r - hx, y, r, y + hy, r, y + ry)
            .lineTo(r, b - ry).cubicTo(r, b - hy, r - hx, b, r - rx, b)
            .lineTo(x + rx, b).cubicTo(x + hx, b, x, b - hy, x, b - ry)
            .lineTo(x, y + ry).cubicTo(x, y + hy, x + hx, y, x + rx, y).close()
    }

    private fun oval(x: Float, y: Float, rx: Float, ry: Float): Path {
        val hx = rx * ROUND
        val hy = ry * ROUND
        return Path().moveTo(x + rx, y).cubicTo(x + rx, y + hy, x + hx, y + ry, x, y + ry)
            .cubicTo(x - hx, y + ry, x - rx, y + hy, x - rx, y).cubicTo(x - rx, y - hy, x - hx, y - ry, x, y - ry)
            .cubicTo(x + hx, y - ry, x + rx, y - hy, x + rx, y).close()
    }

    // ---- Arrowheads

    private fun markers(path: Path, matrix: Affine, look: Look, view: FloatArray, depth: Int) {
        // Where the corners are and which way the line comes and goes there.
        class Corner(val x: Float, val y: Float, val inX: Float, val inY: Float, var outX: Float = 0f, var outY: Float = 0f)
        val corners = ArrayList<Corner>()
        var x = 0f
        var y = 0f
        var startX = 0f
        var startY = 0f
        var i = 0
        for (v in 0 until path.verbCount) {
            val points = when (path.verb(v)) {
                Path.Verb.Move, Path.Verb.Line -> 1
                Path.Verb.Quad -> 2
                Path.Verb.Cubic -> 3
                Path.Verb.Close -> 0
            }
            val ex = if (points == 0) startX else path.coordinate(i + 2 * points - 2)
            val ey = if (points == 0) startY else path.coordinate(i + 2 * points - 1)
            if (path.verb(v) == Path.Verb.Move) {
                corners.add(Corner(ex, ey, 0f, 0f))
                startX = ex
                startY = ey
            } else {
                // The first and the last point that are somewhere else give the directions.
                var outX = 0f
                var outY = 0f
                var inX = 0f
                var inY = 0f
                for (k in 0 until max(points, 1)) {
                    val px = if (points == 0) ex else path.coordinate(i + 2 * k)
                    val py = if (points == 0) ey else path.coordinate(i + 2 * k + 1)
                    if (outX == 0f && outY == 0f) { outX = px - x; outY = py - y }
                    if (k < points - 1 && (px != ex || py != ey)) { inX = ex - px; inY = ey - py }
                }
                if (inX == 0f && inY == 0f) { inX = ex - x; inY = ey - y }
                corners.lastOrNull()?.let { it.outX = outX; it.outY = outY }
                corners.add(Corner(ex, ey, inX, inY))
            }
            x = ex
            y = ey
            i += 2 * points
            if (corners.size > 2000) return
        }
        for ((at, corner) in corners.withIndex()) {
            val first = at == 0
            val last = at == corners.size - 1
            val name = (if (first) look.markerStart else if (last) look.markerEnd else look.markerMid) ?: continue
            val marker = ids[name]?.takeIf { it.name == "marker" } ?: continue
            val into = if (corner.inX != 0f || corner.inY != 0f) atan2(corner.inY, corner.inX) else null
            val from = if (corner.outX != 0f || corner.outY != 0f) atan2(corner.outY, corner.outX) else null
            var turn = if (into != null && from != null) atan2(sin(into) + sin(from), cos(into) + cos(from)) else into ?: from ?: 0f
            turn = turn * 180f / PI.toFloat()
            val orient = marker["orient"] ?: "0"
            val degrees = when {
                orient == "auto" -> turn
                orient == "auto-start-reverse" -> if (first) turn + 180f else turn
                else -> number(orient) ?: 0f
            }
            val w = marker["markerWidth"]?.let { length(it, view[0], look.size) } ?: 3f
            val h = marker["markerHeight"]?.let { length(it, view[1], look.size) } ?: 3f
            if (!(w > 0f) || !(h > 0f)) continue
            var there = matrix * Affine.moved(corner.x, corner.y) * Affine.turned(degrees)
            if (marker["markerUnits"] != "userSpaceOnUse") there = there * Affine.scaled(look.strokeWidth, look.strokeWidth)
            val box = viewBox(marker)
            val inner = if (box == null) Affine.Same else viewport(box, 0f, 0f, w, h, marker["preserveAspectRatio"])
            val refX = length(marker["refX"], box?.get(2) ?: w, look.size)
            val refY = length(marker["refY"], box?.get(3) ?: h, look.size)
            there = there * Affine.moved(-inner.x(refX, refY), -inner.y(refX, refY)) * inner
            // A marker takes nothing from the line it is on, but for how much of it is seen.
            val plain = plainLook(marker, Look(alpha = look.alpha, clips = look.clips, color = look.color), view)
            inside(marker, there, plain, box?.let { floatArrayOf(it[2], it[3]) } ?: floatArrayOf(w, h), depth + 8)
        }
    }

    // ---- Text

    private fun words(node: SvgNode, matrix: Affine, look: Look, view: FloatArray) {
        val scale = matrix.scale
        if (!(scale > 0f) || scale.isInfinite()) return
        val degrees = atan2(matrix.b, matrix.a) * 180f / PI.toFloat()
        var x = 0f
        var y = 0f
        var anchor = 0f
        var runs = ArrayList<VectorPicture.Run>()
        var space = true
        fun end() {
            // Nobody sees the space at the end, but it would move what is centred.
            val last = runs.lastOrNull()
            if (last != null && last.text.endsWith(" ")) {
                runs.removeAt(runs.size - 1)
                if (last.text.length > 1) runs.add(VectorPicture.Run(last.text.dropLast(1), last.size, last.color, last.weight, last.italic, last.family, last.dx, last.dy))
            }
            if (runs.isNotEmpty()) marks.add(VectorPicture.Words(matrix.x(x, y), matrix.y(x, y), degrees, anchor, runs))
            runs = ArrayList()
            space = true
        }
        fun go(part: SvgNode, look: Look, depth: Int) {
            val newX = part["x"]?.let { first(it) }
            val newY = part["y"]?.let { first(it) }
            if (newX != null || newY != null) {
                end()
                if (newX != null) x = length(newX, view[0], look.size)
                if (newY != null) y = length(newY, view[1], look.size)
            }
            if (runs.isEmpty()) anchor = look.anchor
            var dx = (part["dx"]?.let { length(first(it), view[0], look.size) } ?: 0f) * scale
            var dy = (part["dy"]?.let { length(first(it), view[1], look.size) } ?: 0f) * scale
            val lowered = when (part["dominant-baseline"] ?: part["alignment-baseline"]) {
                "middle", "central" -> look.size * 0.33f
                "hanging", "text-before-edge", "text-top" -> look.size * 0.8f
                else -> 0f
            } * scale
            dy += lowered
            val paint = paint(look.fill, look.fillAlpha * look.alpha, look, matrix, view) { Bounds().apply { add(0f, 0f); add(1f, 1f) } }
            for (inner in part.inside) {
                if (inner is SvgNode) {
                    if (inner["display"] == "none" || depth > 20) continue
                    if (inner.name == "tspan" || inner.name == "a") go(inner, plainLook(inner, look, view), depth + 1)
                    else if (inner.name == "textPath") leftOut.add("text along a path")
                    continue
                }
                val text = StringBuilder()
                for (c in inner as String) {
                    if (c.isWhitespace()) {
                        if (!space) text.append(' ')
                        space = true
                    } else {
                        text.append(c)
                        space = false
                    }
                }
                if (text.isEmpty() || look.hidden) continue
                runs.add(VectorPicture.Run(text.toString(), look.size * scale, paint?.color ?: Color.Transparent, look.weight, look.italic, look.family, dx, dy))
                dx = 0f
                dy = 0f
            }
            // What was lowered for this part alone.
            if (lowered != 0f && runs.isNotEmpty()) runs.add(VectorPicture.Run("", look.size * scale, Color.Transparent, 400, false, null, 0f, -lowered))
        }
        go(node, look, 0)
        end()
    }

    private fun first(says: String): String = says.trim().split(' ', ',').first()

    // ---- Numbers

    private fun viewBox(node: SvgNode): FloatArray? =
        node["viewBox"]?.let { numbers(it) }?.takeIf { it.size == 4 && it[2] > 0f && it[3] > 0f && it.none { n -> n.isInfinite() } }

    private fun viewport(box: FloatArray, x: Float, y: Float, w: Float, h: Float, says: String?): Affine {
        var sx = w / box[2]
        var sy = h / box[3]
        val fit = says?.trim() ?: "xMidYMid"
        if (!fit.startsWith("none")) {
            sx = if (fit.endsWith("slice")) max(sx, sy) else min(sx, sy)
            sy = sx
        }
        fun beside(room: Float, least: String, most: String) = if (least in fit || fit.startsWith("none")) 0f else if (most in fit) room else room / 2f
        val left = x + beside(w - box[2] * sx, "xMin", "xMax")
        val top = y + beside(h - box[3] * sy, "YMin", "YMax")
        return Affine(sx, 0f, 0f, sy, left - box[0] * sx, top - box[1] * sy)
    }

    private fun link(says: String): String = says.substringAfter("url(").substringBefore(')').trim().trim('"', '\'').removePrefix("#")

    private fun number(says: String): Float? = NUMBER.find(says)?.takeIf { it.range.first == 0 }?.value?.toFloatOrNull()

    private fun numbers(says: String): FloatArray =
        NUMBER.findAll(says).mapNotNull { it.value.toFloatOrNull() }.toList().toFloatArray()

    // A part of the whole, as `0.5` or `50%`.
    private fun part(says: String?, otherwise: Float): Float {
        val value = number(says?.trim() ?: return otherwise) ?: return otherwise
        return if (says.trim().endsWith("%")) value / 100f else value
    }

    private fun length(says: String?, of: Float, size: Float): Float {
        val text = says?.trim() ?: return 0f
        val found = NUMBER.find(text)?.takeIf { it.range.first == 0 } ?: return 0f
        val value = found.value.toFloatOrNull()?.takeIf { !it.isInfinite() } ?: return 0f
        return value * when (text.substring(found.range.last + 1).trim().lowercase()) {
            "%" -> of / 100f
            "em", "rem" -> size
            "ex", "ch" -> size / 2f
            "pt" -> 96f / 72f
            "pc" -> 16f
            "in" -> 96f
            "cm" -> 96f / 2.54f
            "mm" -> 96f / 25.4f
            else -> 1f
        }
    }

    private fun transform(says: String): Affine {
        var out = Affine.Same
        for (each in TRANSFORM.findAll(says)) {
            val n = numbers(each.groupValues[2])
            if (n.isEmpty()) continue
            out = out * when (each.groupValues[1]) {
                "matrix" -> if (n.size == 6) Affine(n[0], n[1], n[2], n[3], n[4], n[5]) else Affine.Same
                "translate" -> Affine.moved(n[0], n.getOrElse(1) { 0f })
                "translateX" -> Affine.moved(n[0], 0f)
                "translateY" -> Affine.moved(0f, n[0])
                "scale" -> Affine.scaled(n[0], n.getOrElse(1) { n[0] })
                "rotate" -> if (n.size >= 3) Affine.moved(n[1], n[2]) * Affine.turned(n[0]) * Affine.moved(-n[1], -n[2]) else Affine.turned(n[0])
                "skewX" -> Affine.skewed(n[0], 0f)
                "skewY" -> Affine.skewed(0f, n[0])
                else -> Affine.Same
            }
        }
        return out
    }

    private companion object {
        const val DEEPEST = 60
        const val MOST_NODES = 200_000
        const val MOST_MARKS = 20_000

        /** How many characters are read and how many points are drawn, those used again counted again. */
        const val MOST_WORK = 40_000_000L
        const val MOST_POINTS = 8_000_000L
        const val MOST_STOPS = 256

        /** How often a gradient that repeats does so on either side of itself. */
        const val REPEATED = 8

        /** How long the handles of a quarter of a circle are, for a radius of 1. */
        const val ROUND = 0.5522848f

        val GRADIENTS = setOf("linearGradient", "radialGradient")
        val ANIMATED = setOf("animate", "animateTransform", "animateMotion", "set")
        val WITH_MARKERS = setOf("path", "line", "polyline", "polygon")
        val NEVER_DRAWN = setOf(
            "defs", "symbol", "clipPath", "mask", "marker", "pattern", "linearGradient", "radialGradient", "filter",
            "style", "title", "desc", "metadata", "script", "stop",
        )
        val NUMBER = Regex("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?")
        val TRANSFORM = Regex("([A-Za-z]{1,12})\\s{0,9}\\(([^()]*)\\)")

        /** Behind `z` only a letter can follow. */
        val NO_COMMAND = Regex("[zZ][\\s,]*[^A-Za-z\\s,]|[zZ][\\s,]*[eE]")
    }
}
