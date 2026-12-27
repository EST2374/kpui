package dev.kpui.editor.svg

import dev.kpui.Color
import dev.kpui.editor.model.Xml

/**
 * Reads one of Android's vector drawables, the `<vector>` of a `res/drawable` file, by saying the
 * same as an SVG file would, with what cannot be said in [leftOut]: both draw the same paths, groups, clips and gradients under other
 * names. Of an `<animated-vector>` it is the picture it begins as, with nothing cut off its lines.
 *
 * A colour can come from elsewhere. [colorOf] knows those of the project by name (`@color/name`);
 * those of a theme are only known on a phone, and are a grey here that is seen on light and dark.
 */
internal class DrawableReader(private val leftOut: MutableSet<String>, private val colorOf: (name: String) -> String?) {
    // What everything is coloured as instead of its own colour, or how its colour is changed.
    private var tint: Color? = null
    private var multiplies = false
    private var names = 0

    /** The SVG element that draws what [xml] says, or `null` when it is no such drawable. */
    fun read(xml: String): SvgNode? {
        var root = SvgNode.read(xml, ROOTS) ?: return null
        if (root.name != "vector") root = root.nodes.firstNotNullOfOrNull { said -> said.nodes.firstOrNull { it.name == "vector" } } ?: return null
        val across = root["android:viewportWidth"]?.trim()?.toFloatOrNull()?.takeIf { it > 0f } ?: return null
        val down = root["android:viewportHeight"]?.trim()?.toFloatOrNull()?.takeIf { it > 0f } ?: return null
        val mode = root["android:tintMode"] ?: "src_in"
        if (mode in TINTS) tint = root["android:tint"]?.let(::color)
        multiplies = mode == "multiply"
        val svg = node("svg", null, "viewBox" to "0 0 $across $down", "preserveAspectRatio" to "none", "width" to root["android:width"], "height" to root["android:height"], "opacity" to root["android:alpha"])
        inside(root, svg, 0)
        return svg
    }

    private fun node(name: String, parent: SvgNode?, vararg says: Pair<String, String?>): SvgNode {
        val attributes = HashMap<String, String>()
        for ((key, value) in says) if (value != null) attributes[key] = value
        return SvgNode(name, attributes, parent).also { parent?.inside?.add(it) }
    }

    private fun inside(from: SvgNode, to: SvgNode, depth: Int) {
        var into = to
        var deep = depth
        for (child in from.nodes) {
            // Deeper than anything is drawn.
            if (deep > DEEPEST) return
            when (child.name) {
                "path" -> path(child, into)
                "group" -> inside(child, node("g", into, "transform" to transform(child)), deep + 1)
                // It cuts what comes after it in the same group.
                "clip-path" -> child["android:pathData"]?.let { data ->
                    val id = "clip-${names++}"
                    node("path", node("clipPath", into, "id" to id), "d" to data, "clip-rule" to rule(child))
                    into = node("g", into, "clip-path" to "url(#$id)")
                    deep++
                }
            }
        }
    }

    private fun path(of: SvgNode, into: SvgNode) {
        node(
            "path", into, "d" to (of["android:pathData"] ?: return), "fill-rule" to rule(of),
            "fill" to paint(of, "android:fillColor", into), "fill-opacity" to of["android:fillAlpha"],
            "stroke" to paint(of, "android:strokeColor", into), "stroke-opacity" to of["android:strokeAlpha"],
            "stroke-width" to (of["android:strokeWidth"] ?: "0"), "stroke-linecap" to of["android:strokeLineCap"],
            "stroke-linejoin" to of["android:strokeLineJoin"], "stroke-miterlimit" to of["android:strokeMiterLimit"],
        )
    }

    private fun rule(of: SvgNode): String? = if (of["android:fillType"] == "evenOdd") "evenodd" else null

    // First the size, then the turn, both around the pivot, then the way.
    private fun transform(of: SvgNode): String {
        fun says(name: String, otherwise: Float) = of["android:$name"]?.trim()?.toFloatOrNull() ?: otherwise
        val x = says("pivotX", 0f)
        val y = says("pivotY", 0f)
        return "translate(${says("translateX", 0f) + x} ${says("translateY", 0f) + y}) rotate(${says("rotation", 0f)}) " +
            "scale(${says("scaleX", 1f)} ${says("scaleY", 1f)}) translate(${-x} ${-y})"
    }

    // ---- Colours

    // As an attribute, or in an element of its own, `<aapt:attr name="android:fillColor"><gradient …>`.
    private fun paint(of: SvgNode, name: String, into: SvgNode): String {
        of[name]?.let { said -> return color(said)?.let { hex(tinted(it)) } ?: "none" }
        val gradient = of.nodes.firstOrNull { it.name == "attr" && it["name"] == name }?.nodes?.firstOrNull { it.name == "gradient" } ?: return "none"
        val stops = ArrayList<Pair<String, Color>>()
        for (item in gradient.nodes) if (item.name == "item") stops += (item["android:offset"] ?: "0") to stop(item["android:color"])
        if (stops.isEmpty()) {
            stops += "0" to stop(gradient["android:startColor"])
            gradient["android:centerColor"]?.let { stops += "0.5" to stop(it) }
            stops += "1" to stop(gradient["android:endColor"])
        }
        val type = gradient["android:type"] ?: "linear"
        // Colours that go around a point are in no SVG file.
        if (type == "sweep") {
            leftOut += "colours that go around a point"
            return hex(tinted(stops[stops.size / 2].second))
        }
        val id = "colors-${names++}"
        val spread = when (gradient["android:tileMode"]) { "repeat" -> "repeat"; "mirror" -> "reflect"; else -> null }
        val made = if (type == "radial") node(
            "radialGradient", into, "id" to id, "gradientUnits" to "userSpaceOnUse", "spreadMethod" to spread,
            "cx" to (gradient["android:centerX"] ?: "0"), "cy" to (gradient["android:centerY"] ?: "0"), "r" to (gradient["android:gradientRadius"] ?: "0"),
        ) else node(
            "linearGradient", into, "id" to id, "gradientUnits" to "userSpaceOnUse", "spreadMethod" to spread,
            "x1" to (gradient["android:startX"] ?: "0"), "y1" to (gradient["android:startY"] ?: "0"),
            "x2" to (gradient["android:endX"] ?: "0"), "y2" to (gradient["android:endY"] ?: "0"),
        )
        for ((at, color) in stops) node("stop", made, "offset" to at, "stop-color" to hex(tinted(color)))
        return "url(#$id)"
    }

    private fun stop(says: String?): Color = says?.let(::color) ?: Color.Transparent

    private fun color(says: String): Color? {
        var said = says.trim()
        // One colour can be another by its name.
        repeat(MOST_NAMES) {
            if (said.startsWith("#")) return argb(said.substring(1))
            if (said.isEmpty() || said == "@null") return null
            said = when (said) {
                "@android:color/white" -> return Color.White
                "@android:color/black" -> return Color.Black
                "@android:color/transparent" -> return null
                else -> if (said.startsWith("@color/")) colorOf(said.substring("@color/".length))?.trim() ?: return unknown() else return unknown()
            }
        }
        return unknown()
    }

    private fun unknown(): Color {
        leftOut += "colours of a theme"
        return UNKNOWN
    }

    // `#RGB`, `#ARGB`, `#RRGGBB` or `#AARRGGBB`: how much is seen of it comes first.
    private fun argb(digits: String): Color? {
        val each = if (digits.length == 3 || digits.length == 4) buildString { for (digit in digits) append(digit).append(digit) } else digits
        if (each.length != 6 && each.length != 8) return null
        val value = each.toLongOrNull(16) ?: return null
        return Color((if (each.length == 6) value or 0xFF000000 else value).toInt())
    }

    private fun tinted(color: Color): Color {
        val by = tint ?: return color
        fun part(shift: Int): Int {
            val own = color.argb ushr shift and 0xFF
            val other = by.argb ushr shift and 0xFF
            return (if (multiplies || shift == 24) own * other / 255 else other) shl shift
        }
        return Color(part(24) or part(16) or part(8) or part(0))
    }

    private fun hex(color: Color): String = "#" + (color.argb and 0xFFFFFF).toString(16).padStart(6, '0') + color.alpha.toString(16).padStart(2, '0')

    companion object {
        private val ROOTS = setOf("vector", "animated-vector")
        private val TINTS = setOf("src_in", "src_atop", "multiply")
        private val UNKNOWN = Color(0xFF808080.toInt())
        private const val DEEPEST = 60
        private const val MOST_NAMES = 8

        /** Whether a file that begins with [start] is such a drawable, as far as its first element says. */
        fun isOne(start: String): Boolean {
            var at = 0
            while (true) {
                at = start.indexOf('<', at)
                if (at < 0) return false
                // A licence often stands before it.
                val end = if (start.startsWith("<!--", at)) "-->" else if (start.startsWith("<?", at)) "?>" else break
                at = start.indexOf(end, at)
                if (at < 0) return false
            }
            return start.substring(at + 1).takeWhile { !it.isWhitespace() && it != '>' } in ROOTS
        }

        /** The colours that a `res/values` file names, as they are written there. */
        fun colors(xml: String): Map<String, String> {
            val found = HashMap<String, String>()
            var of: String? = null
            Xml.scan(xml, object : Xml.Handler {
                override val takesText: Boolean get() = of != null
                override fun start(name: String, attributes: Map<String, String>) {
                    of = if (name == "color") attributes["name"] else null
                }
                override fun text(text: String) {
                    of?.let { found[it] = found[it].orEmpty() + text }
                }
                override fun end(name: String) {
                    of = null
                }
            })
            return found
        }
    }
}
