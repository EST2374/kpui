package dev.kpui.web

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Light hinting as FreeType's auto-hinter does it for Latin script (src/autofit/aflatin.c and
// afhints.c, FreeType 2.14), which Skia asks for on Linux and kpui-native uses directly: the
// glyphs on the JVM's screenshots are drawn with it. This is a port of the parts that light
// hinting runs (vertical only, stems keep their widths), in the same 26.6 fixed-point numbers,
// so that the same outline lands on the same pixels. FreeType is used under the FreeType
// License (FTL): portions of this file are copyright (C) 2003-2025 by David Turner, Robert
// Wilhelm, and Werner Lemberg.

/**
 * A glyph's outline as HarfBuzz draws it, in font units with y upwards: commands `M`, `L`, `Q`,
 * `C` and `Z` and the points they take, in [xs] and [ys].
 */
internal class Outline(val commands: CharArray, val xs: FloatArray, val ys: FloatArray) {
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

/** A blue zone: a height that letters line up at ([ref]) and how far round ones overshoot it ([shoot]), in font units. */
internal class Blue(val ref: Int, val shoot: Int, val top: Boolean, val adjustment: Boolean, val neutral: Boolean = false)

/** Letters whose tops or bottoms make a blue zone, as afblue.dat lists them. */
internal class BlueLetters(val letters: String, val top: Boolean, val xHeight: Boolean = false, val neutral: Boolean = false)

/**
 * The scripts that FreeType hints with its Latin writing system, each with its blue zones, the
 * letters it measures stroke thickness on, and the characters it is used for (afscript.h,
 * afblue.dat, afranges.c). A glyph of none of them is hinted with the CJK writing system
 * ([hintCjk]), FreeType's fallback.
 */
internal enum class HintingStyle(private val ranges: IntArray, val standard: String, private val blueLetters: List<BlueLetters>) {
    Arabic(
        intArrayOf(0x0600, 0x06FF, 0x0750, 0x07FF, 0x0870, 0x089F, 0x08A0, 0x08FF, 0xFB50, 0xFDFF, 0xFE70, 0xFEFF, 0x10EC0, 0x10EFF, 0x1EE00, 0x1EEFF),
        "\u0644\u062D\u0640",
        listOf(
            BlueLetters("\u0627\u0625\u0644\u0643\u0637\u0638", top = true),
            BlueLetters("\u062A\u062B\u0637\u0638\u0643", top = false),
            BlueLetters("\u0640", top = false, neutral = true),
        ),
    ),
    Cyrillic(
        intArrayOf(0x0400, 0x04FF, 0x0500, 0x052F, 0x2DE0, 0x2DFF, 0xA640, 0xA69F, 0x1C80, 0x1C8F, 0x1E030, 0x1E08F),
        "\u043E\u041E",
        listOf(
            BlueLetters("\u0411\u0412\u0415\u041F\u0417\u041E\u0421\u042D", top = true),
            BlueLetters("\u0411\u0412\u0415\u0428\u0417\u041E\u0421\u042D", top = false),
            BlueLetters("\u0445\u043F\u043D\u0448\u0435\u0437\u043E\u0441", top = true, xHeight = true),
            BlueLetters("\u0445\u043F\u043D\u0448\u0435\u0437\u043E\u0441", top = false),
            BlueLetters("\u0440\u0443\u0444", top = false),
        ),
    ),
    Greek(
        intArrayOf(0x0370, 0x03FF, 0x1F00, 0x1FFF),
        "\u03BF\u039F",
        listOf(
            BlueLetters("\u0393\u0392\u0395\u0396\u0398\u039F\u03A9", top = true),
            BlueLetters("\u0392\u0394\u0396\u039E\u0398\u039F", top = false),
            BlueLetters("\u03B2\u03B8\u03B4\u03B6\u03BB\u03BE", top = true),
            BlueLetters("\u03B1\u03B5\u03B9\u03BF\u03C0\u03C3\u03C4\u03C9", top = true, xHeight = true),
            BlueLetters("\u03B1\u03B5\u03B9\u03BF\u03C0\u03C3\u03C4\u03C9", top = false),
            BlueLetters("\u03B2\u03B3\u03B7\u03BC\u03C1\u03C6\u03C7\u03C8", top = false),
        ),
    ),
    Hebrew(
        intArrayOf(0x0590, 0x05FF, 0xFB1D, 0xFB4F),
        "\u05DD",
        listOf(
            BlueLetters("\u05D1\u05D3\u05D4\u05D7\u05DA\u05DB\u05DD\u05E1", top = true),
            BlueLetters("\u05D1\u05D8\u05DB\u05DD\u05E1\u05E6", top = false),
            BlueLetters("\u05E7\u05DA\u05DF\u05E3\u05E5", top = false),
        ),
    ),
    Latin(
        intArrayOf(
            0x0020, 0x007F, 0x00A0, 0x00A9, 0x00AB, 0x00B1, 0x00B4, 0x00B8, 0x00BB, 0x00FF, 0x0100, 0x017F,
            0x0180, 0x024F, 0x0250, 0x02AF, 0x02B9, 0x02DF, 0x02E5, 0x02FF, 0x0300, 0x036F, 0x1AB0, 0x1ABE,
            0x1D00, 0x1D2B, 0x1D6B, 0x1D77, 0x1D79, 0x1D7F, 0x1D80, 0x1D9A, 0x1DC0, 0x1DFF, 0x1E00, 0x1EFF,
            0x2000, 0x206F, 0x20A0, 0x20B8, 0x20BA, 0x20CF, 0x2150, 0x218F, 0x2C60, 0x2C7B, 0x2C7E, 0x2C7F,
            0x2E00, 0x2E7F, 0xA720, 0xA76F, 0xA771, 0xA7F0, 0xA7F2, 0xA7F7, 0xA7FA, 0xA7FF, 0xAB30, 0xAB5B,
            0xAB60, 0xAB68, 0xAB6A, 0xAB6F, 0xFB00, 0xFB06, 0x1D400, 0x1D7FF, 0x1DF00, 0x1DFFF,
        ),
        "oO0",
        listOf(
            BlueLetters("THEZOCQS", top = true),
            BlueLetters("HEZLOCUS", top = false),
            BlueLetters("fijkdbh", top = true),
            BlueLetters("uvxzoesc", top = true, xHeight = true),
            BlueLetters("nrxzoesc", top = false),
            BlueLetters("pqgjy", top = false),
        ),
    );

    /** The characters of the style: pairs of first and last. */
    fun ranges(): IntArray = ranges

    internal fun blues(): List<BlueLetters> = blueLetters

    companion object {
        /** The style for a run of [WebShaper.scriptOf]'s [script], or null. */
        fun ofScript(script: Int): HintingStyle? = when (script) {
            1 -> Latin
            2 -> Greek
            3 -> Cyrillic
            5 -> Hebrew
            6 -> Arabic
            else -> null
        }
    }
}

/**
 * What the auto-hinter measures of a face for a [HintingStyle] once (af_latin_metrics_init): its
 * blue zones, and the thickness of the horizontal strokes of the style's standard letter.
 */
internal class LatinMetrics(
    val upem: Int,
    val blues: List<Blue>,
    /** Horizontal stroke thicknesses, ascending, in font units. */
    val widths: IntArray,
    /** The largest extent of the letters measured, at least the em; limits the x-height fit. */
    val maxHeight: Int,
) {
    val edgeDistanceThreshold = (if (widths.isNotEmpty()) widths[0] else 50 * upem / 2048) / 5
}

/**
 * The hinting of one font face: the [HintingStyle] of each glyph, from the characters that map
 * to it (af_face_globals_compute_style_coverage) or the run it was shaped in, and the face's
 * [LatinMetrics] per style. Measured on first use.
 */
internal class FaceHinting(private val upem: Int, private val glyphOf: (Int) -> Int, private val outlineOf: (Int) -> Outline?) {
    private var styles: HashMap<Int, HintingStyle>? = null
    private val metrics = HashMap<HintingStyle, LatinMetrics?>()

    private fun styles(): HashMap<Int, HintingStyle> = styles ?: HashMap<Int, HintingStyle>().also { map ->
        // In FreeType's order of styles: a glyph that several scripts share gets the first.
        for (style in HintingStyle.entries) {
            val ranges = style.ranges()
            for (i in 0 until ranges.size step 2) for (c in ranges[i]..ranges[i + 1]) {
                val glyph = glyphOf(c)
                if (glyph != 0 && glyph !in map) map[glyph] = style
            }
        }
        styles = map
    }

    /** The style [glyph] is hinted in, or null to leave it as it is. */
    fun styleOf(glyph: Int): HintingStyle? = styles()[glyph]

    /**
     * Gives [glyph] the [style] of a run it was shaped in, unless a character maps to it: how a
     * ligature or an Arabic joining form gets its script, as FreeType finds it through HarfBuzz.
     */
    fun noteStyle(glyph: Int, style: HintingStyle) {
        val map = styles()
        if (glyph !in map) map[glyph] = style
    }

    /** The face's metrics for glyphs of no [HintingStyle], hinted with the CJK writing system. */
    val cjk: CjkMetrics by lazy { cjkMetrics(upem, outlineOf) }

    /** The face's metrics for [style], or null if FreeType would not hint with it. */
    fun metrics(style: HintingStyle): LatinMetrics? =
        if (style in metrics) metrics[style] else latinMetrics(upem, style, outlineOf).also { metrics[style] = it }
}

/**
 * Measures a face as [LatinMetrics] for [style]; [outlineOf] gives a character's outline in font
 * units, or null. Null if the face has none of the style's blue letters, as FreeType then does
 * not hint with it.
 */
internal fun latinMetrics(upem: Int, style: HintingStyle, outlineOf: (Int) -> Outline?): LatinMetrics? {
    val flatThreshold = upem / 14
    val blues = ArrayList<Blue>()
    var maxHeight = upem
    for (zone in style.blues()) {
        val top = zone.top
        val flats = ArrayList<Int>()
        val rounds = ArrayList<Int>()
        var ascender = 0
        var descender = 0
        for (letter in zone.letters) {
            val points = outlineOf(letter.code)?.let { FontPoints(it) } ?: continue
            if (points.count <= 2) continue
            val x = points.fx
            val y = points.fy
            // The highest (or lowest) point, and the contour it is in.
            var best = -1
            var contourFirst = -1
            var contourLast = -1
            for (c in points.contourFirst.indices) {
                val first = points.contourFirst[c]
                val last = points.contourLast[c]
                if (last <= first) continue
                for (p in first..last) {
                    if (best < 0 || (if (top) y[p] > y[best] else y[p] < y[best])) {
                        best = p
                        if (top) ascender = max(ascender, y[p]) else descender = min(descender, y[p])
                    } else if (top) {
                        descender = min(descender, y[p])
                    } else {
                        ascender = max(ascender, y[p])
                    }
                }
                if (best > contourLast) { contourFirst = first; contourLast = last }
            }
            if (best < 0) continue
            // How far the outline stays at that height on either side: a flat top or bottom
            // runs between points on the curve, a round one is reached by a control point.
            val bestX = x[best]
            val bestY = y[best]
            var segmentFirst = best
            var segmentLast = best
            var onFirst = if (points.flags[best] == 0) best else -1
            var onLast = onFirst
            var prev = best
            do {
                prev = if (prev > contourFirst) prev - 1 else contourLast
                val dist = abs(y[prev] - bestY)
                if (dist > 5 && abs(x[prev] - bestX) <= 20 * dist) break
                segmentFirst = prev
                if (points.flags[prev] == 0) {
                    onFirst = prev
                    if (onLast < 0) onLast = prev
                }
            } while (prev != best)
            var next = best
            do {
                next = if (next < contourLast) next + 1 else contourFirst
                val dist = abs(y[next] - bestY)
                if (dist > 5 && abs(x[next] - bestX) <= 20 * dist) break
                segmentLast = next
                if (points.flags[next] == 0) {
                    onLast = next
                    if (onFirst < 0) onFirst = next
                }
            } while (next != best)
            val round = if (onFirst >= 0 && onLast >= 0 && abs(x[onLast] - x[onFirst]) > flatThreshold) {
                false
            } else {
                points.flags[segmentFirst] != 0 || points.flags[segmentLast] != 0
            }
            // A neutral zone (Arabic's joining line) is measured on flat letters only.
            if (round && zone.neutral) continue
            if (round) rounds.add(bestY) else flats.add(bestY)
        }
        if (flats.isEmpty() && rounds.isEmpty()) continue
        flats.sort()
        rounds.sort()
        var ref = if (flats.isEmpty()) rounds[rounds.size / 2] else flats[flats.size / 2]
        var shoot = if (rounds.isEmpty()) flats[flats.size / 2] else rounds[rounds.size / 2]
        // An overshoot on the wrong side of its line is no overshoot.
        if (shoot != ref && top xor (shoot > ref)) {
            ref = (shoot + ref) / 2
            shoot = ref
        }
        maxHeight = max(maxHeight, max(ascender, -descender))
        blues.add(Blue(ref, shoot, top, zone.xHeight, zone.neutral))
    }
    if (blues.isEmpty()) return null
    // Zones that overlap are cut back, in the order of their heights (af_latin_metrics_init_blues).
    val sorted = blues.indices.sortedBy { if (blues[it].top) blues[it].ref else blues[it].shoot }.toMutableList()
    val refs = IntArray(blues.size) { blues[it].ref }
    val shoots = IntArray(blues.size) { blues[it].shoot }
    for (i in 0 until sorted.size - 1) {
        val a = sorted[i]
        val b = sorted[i + 1]
        val bValue = if (blues[b].top) shoots[b] else refs[b]
        if (blues[a].top) { if (shoots[a] > bValue) shoots[a] = bValue } else if (refs[a] > bValue) refs[a] = bValue
    }
    val fixed = blues.indices.map { Blue(refs[it], shoots[it], blues[it].top, blues[it].adjustment, blues[it].neutral) }

    return LatinMetrics(upem, fixed, strokeWidths(upem, style.standard, outlineOf), maxHeight)
}

/**
 * The thickness of the horizontal strokes of the first of [standard] the face has, ascending, in
 * font units (af_latin_metrics_init_widths, af_cjk_metrics_init_widths).
 */
internal fun strokeWidths(upem: Int, standard: String, outlineOf: (Int) -> Outline?): IntArray {
    val widths = ArrayList<Int>()
    val points = standard.firstNotNullOfOrNull { c -> outlineOf(c.code)?.let { FontPoints(it) }?.takeIf { it.count > 0 } }
    if (points != null) {
        val hints = Hints(points, upem, 0x10000)
        hints.computeSegments()
        hints.linkSegments(0)
        val segments = hints.segments
        for (i in segments.indices) {
            val link = segments[i].link ?: continue
            if (link.link === segments[i] && segments.indexOf(link) > i && widths.size < 16) widths.add(abs(segments[i].pos - link.pos))
        }
    }
    return quantize(widths, upem / 100)
}

/** Sorts [widths] and replaces each group within [threshold] of its smallest by its mean (af_sort_and_quantize_widths). */
private fun quantize(widths: List<Int>, threshold: Int): IntArray {
    if (widths.size <= 1) return widths.toIntArray()
    val sorted = widths.sorted()
    val out = ArrayList<Int>()
    var start = 0
    while (start < sorted.size) {
        var end = start + 1
        while (end < sorted.size && sorted[end] - sorted[start] <= threshold) end++
        out.add(sorted.subList(start, end).sum() / (end - start))
        start = end
    }
    return out.toIntArray()
}

/**
 * Light hinting of [outline] (font units) at [size] pixels per em: returns the outline's y in
 * pixels, upwards, for each of its points; x is only scaled, by the caller.
 *
 * 1. The vertical scale is adjusted a little so that the height of round lowercase letters
 *    falls on a whole pixel.
 * 2. Segments of the outline that run horizontally are found, joined into edges and paired into
 *    strokes.
 * 3. Edges near a blue zone go to its line on the pixel grid, the first stroke to the grid, and
 *    the others keep their distance to it, their thickness unchanged.
 * 4. The other points move with the edges around them.
 */
internal fun hintVertically(outline: Outline, upem: Int, size: Float, metrics: LatinMetrics): FloatArray {
    val result = FloatArray(outline.ys.size)
    val points = FontPoints(outline)
    var scale = divFix((size * 64f).roundToInt(), upem)

    // 1. The x-height on the grid, if that changes no height by more than two pixels.
    metrics.blues.firstOrNull { it.adjustment }?.let { blue ->
        val scaled = mulFix(blue.shoot, scale)
        val fitted = (scaled + 40) and -64
        if (scaled != fitted && scaled != 0) {
            val adjusted = mulDiv(scale, fitted, scaled)
            val dist = mulFix(metrics.maxHeight, adjusted - scale)
            if (dist > -128 && dist < 128) scale = adjusted
        }
    }

    if (points.count > 0) {
        val hints = Hints(points, upem, scale)
        // 2.
        hints.computeSegments()
        hints.linkSegments(if (metrics.widths.isNotEmpty()) metrics.widths.last() else 0)
        hints.computeEdges(metrics.edgeDistanceThreshold)
        // 3.
        hints.computeBlueEdges(metrics)
        hints.hintEdges()
        // 4.
        hints.alignEdgePoints()
        hints.alignStrongPoints()
        hints.alignWeakPoints()
        for (p in 0 until points.count) result[points.source[p]] = hints.y[p] / 64f
    }
    points.complete(result)
    return result
}

// ---------------------------------------------------------------------------------------------
// FreeType's fixed-point arithmetic.
// ---------------------------------------------------------------------------------------------

internal fun mulFix(a: Int, b: Int): Int {
    val r = ((abs(a.toLong()) * abs(b.toLong()) + 0x8000L) shr 16).toInt()
    return if ((a < 0) != (b < 0)) -r else r
}

internal fun divFix(a: Int, b: Int): Int {
    if (b == 0) return Int.MAX_VALUE
    val ub = abs(b.toLong())
    val r = (((abs(a.toLong()) shl 16) + (ub shr 1)) / ub).toInt()
    return if ((a < 0) != (b < 0)) -r else r
}

internal fun mulDiv(a: Int, b: Int, c: Int): Int {
    if (c == 0) return Int.MAX_VALUE
    val uc = abs(c.toLong())
    val r = ((abs(a.toLong()) * abs(b.toLong()) + (uc shr 1)) / uc).toInt()
    return if (((a < 0) != (b < 0)) != (c < 0)) -r else r
}

internal fun pixRound(x: Int) = (x + 32) and -64

// ---------------------------------------------------------------------------------------------
// The outline as the font stores it.
// ---------------------------------------------------------------------------------------------

internal const val CONIC = 1
internal const val CUBIC = 2
internal const val CONTROL = CONIC or CUBIC
internal const val TOUCH = 4
internal const val WEAK = 8

/**
 * The points of an [Outline] as the font file has them, which is what FreeType hints: HarfBuzz
 * adds the points on the curve that TrueType leaves implied (halfway between two control
 * points) and repeats a contour's first point at its end; these are left out here and put
 * back by [complete].
 */
internal class FontPoints(private val outline: Outline) {
    var count = 0
    private val n = outline.xs.size
    /** The index in the outline of each point. */
    val source = IntArray(n)
    val fx = IntArray(n)
    val fy = IntArray(n)
    /** [CONIC] or [CUBIC] for control points. */
    val flags = IntArray(n)
    val next = IntArray(n)
    val prev = IntArray(n)
    val contourFirst = ArrayList<Int>()
    val contourLast = ArrayList<Int>()
    /** Outline points left out: pairs of a point and the one it repeats. */
    private val copies = ArrayList<Int>()
    /** Outline points left out: triples of a point and the two controls it is halfway between. */
    private val implied = ArrayList<Int>()

    init {
        val contour = ArrayList<Int>()
        val types = ArrayList<Int>()
        var p = 0
        for (command in outline.commands) {
            when (command) {
                'M' -> { flush(contour, types); contour.add(p++); types.add(0) }
                'L' -> { contour.add(p++); types.add(0) }
                'Q' -> { contour.add(p++); types.add(CONIC); contour.add(p++); types.add(0) }
                'C' -> { contour.add(p++); types.add(CUBIC); contour.add(p++); types.add(CUBIC); contour.add(p++); types.add(0) }
                'Z' -> flush(contour, types)
            }
        }
        flush(contour, types)
    }

    private fun same(a: Int, b: Int) = outline.xs[a] == outline.xs[b] && outline.ys[a] == outline.ys[b]

    private fun flush(contour: ArrayList<Int>, types: ArrayList<Int>) {
        var size = contour.size
        if (size > 1 && types[size - 1] == 0 && same(contour[0], contour[size - 1])) {
            copies.add(contour[size - 1]); copies.add(contour[0])
            size--
        }
        val keep = BooleanArray(size) { true }
        val xs = outline.xs
        val ys = outline.ys
        for (k in 0 until size) {
            if (types[k] != 0) continue
            val a = (k + size - 1) % size
            val b = (k + 1) % size
            if (a == k || types[a] != CONIC || types[b] != CONIC) continue
            val i = contour[k]
            val ia = contour[a]
            val ib = contour[b]
            if (abs(2f * xs[i] - xs[ia] - xs[ib]) < 0.01f && abs(2f * ys[i] - ys[ia] - ys[ib]) < 0.01f) {
                keep[k] = false
                implied.add(i); implied.add(ia); implied.add(ib)
            }
        }
        val first = count
        for (k in 0 until size) {
            if (!keep[k]) continue
            val i = contour[k]
            source[count] = i
            fx[count] = xs[i].roundToInt()
            fy[count] = ys[i].roundToInt()
            flags[count] = types[k]
            count++
        }
        if (count > first) {
            contourFirst.add(first)
            contourLast.add(count - 1)
            for (q in first until count) {
                next[q] = if (q == count - 1) first else q + 1
                prev[q] = if (q == first) count - 1 else q - 1
            }
        }
        contour.clear()
        types.clear()
    }

    /** Fills in [ys] for the points left out, from those of the others. */
    fun complete(ys: FloatArray) {
        for (k in 0 until implied.size step 3) ys[implied[k]] = (ys[implied[k + 1]] + ys[implied[k + 2]]) / 2f
        for (k in 0 until copies.size step 2) ys[copies[k]] = ys[copies[k + 1]]
    }

    /** Whether the outer contours run counter-clockwise, as PostScript's do (FT_Outline_Get_Orientation). */
    fun postScript(): Boolean {
        var area = 0L
        for (c in contourFirst.indices) {
            var previous = contourLast[c]
            for (p in contourFirst[c]..contourLast[c]) {
                area += (fy[p] - fy[previous]).toLong() * (fx[p] + fx[previous])
                previous = p
            }
        }
        return area > 0
    }
}

// ---------------------------------------------------------------------------------------------
// The auto-hinter's analysis of a glyph, for the vertical dimension (horizontal edges).
// ---------------------------------------------------------------------------------------------

internal const val DIR_NONE = 4
internal const val DIR_RIGHT = 1
internal const val DIR_LEFT = -1
internal const val DIR_UP = 2
internal const val DIR_DOWN = -2

internal const val EDGE_ROUND = 1
internal const val EDGE_SERIF = 2
internal const val EDGE_DONE = 4
internal const val EDGE_NEUTRAL = 8

internal class Segment {
    var dir = 0
    var first = 0
    var last = 0
    var pos = 0
    var delta = 0
    var minCoord = 0
    var maxCoord = 0
    var height = 0
    var flags = 0
    var score = 32000
    /** How far it overlaps its link (CJK only). */
    var len = 0
    var link: Segment? = null
    var serif: Segment? = null
    var edge: Edge? = null

    fun copyFrom(o: Segment) {
        dir = o.dir; first = o.first; last = o.last; pos = o.pos; delta = o.delta
        minCoord = o.minCoord; maxCoord = o.maxCoord; height = o.height; flags = o.flags
        score = o.score; len = o.len; link = o.link; serif = o.serif; edge = o.edge
    }
}

internal class Edge(val fpos: Int, var dir: Int, val opos: Int) {
    var pos = opos
    var flags = 0
    val segments = ArrayList<Segment>(2)
    var link: Edge? = null
    var serif: Edge? = null
    var hasBlue = false
    var blue = 0
}

/** Direction of a vector, or none if it is not within about 4 degrees of an axis (af_direction_compute). */
private fun direction(dx: Int, dy: Int): Int {
    val dir: Int
    val long: Int
    val short: Int
    if (dy >= dx) {
        if (dy >= -dx) { dir = DIR_UP; long = dy; short = dx } else { dir = DIR_LEFT; long = -dx; short = dy }
    } else {
        if (dy >= -dx) { dir = DIR_RIGHT; long = dx; short = dy } else { dir = DIR_DOWN; long = -dy; short = dx }
    }
    return if (long <= 14 * abs(short)) DIR_NONE else dir
}

private fun hypot(x: Int, y: Int): Int {
    val ax = abs(x)
    val ay = abs(y)
    return if (ax > ay) ax + (3 * ay shr 3) else ay + (3 * ax shr 3)
}

private fun cornerIsFlat(inX: Int, inY: Int, outX: Int, outY: Int): Boolean {
    val dIn = hypot(inX, inY)
    val dOut = hypot(outX, outY)
    val dHypot = hypot(inX + outX, inY + outY)
    return dIn + dOut - dHypot < (dHypot shr 4)
}

internal class Hints(val points: FontPoints, val upem: Int, val scale: Int) {
    private val n = points.count
    val fx = points.fx
    val fy = points.fy
    val next = points.next
    private val prev = points.prev
    val flags = IntArray(n) { points.flags[it] }
    private val inDir = IntArray(n) { DIR_NONE }
    private val outDir = IntArray(n) { DIR_NONE }
    /** Original and hinted y, 26.6. */
    val oy = IntArray(n) { mulFix(fy[it], scale) }
    val y = oy.copyOf()

    /** For a TrueType outline left, for a PostScript one right: the direction of the bottoms of strokes. */
    val majorDir = if (points.postScript()) DIR_RIGHT else DIR_LEFT
    val segments = ArrayList<Segment>()
    val edges = ArrayList<Edge>()

    init { reload() }

    /** Directions in and out of each point, and which points are weak (af_glyph_hints_reload). */
    private fun reload() {
        val nearLimit = 20 * upem / 2048
        val nearLimit2 = 2 * nearLimit - 1
        // The next and previous points that are not near, in u and v.
        val u = IntArray(n)
        val v = IntArray(n)
        for (c in points.contourFirst.indices) {
            var first = points.contourFirst[c]
            var point = first
            var before = prev[first]
            while (before != first) {
                if (abs(fx[point] - fx[before]) + abs(fy[point] - fy[before]) >= nearLimit2) break
                point = before
                before = prev[before]
            }
            first = point
            var curr = first
            u[curr] = first
            v[first] = curr
            var outX = 0
            var outY = 0
            var after = first
            do {
                point = after
                after = next[point]
                outX += fx[after] - fx[point]
                outY += fy[after] - fy[point]
                if (abs(outX) + abs(outY) < nearLimit) {
                    flags[after] = flags[after] or WEAK
                    continue
                }
                u[curr] = after
                v[after] = curr
                val dir = direction(outX, outY)
                outDir[curr] = dir
                curr = next[curr]
                while (curr != after) {
                    inDir[curr] = dir
                    outDir[curr] = dir
                    curr = next[curr]
                }
                inDir[after] = dir
                u[curr] = first
                v[first] = curr
                outX = 0
                outY = 0
            } while (after != first)
        }
        // Runs of vectors into the same quadrant count as one.
        for (p in 0 until n) {
            if (flags[p] and WEAK != 0) continue
            if (inDir[p] == DIR_NONE && outDir[p] == DIR_NONE) {
                val nextU = u[p]
                val prevV = v[p]
                val inX = fx[p] - fx[prevV]
                val inY = fy[p] - fy[prevV]
                val outX = fx[nextU] - fx[p]
                val outY = fy[nextU] - fy[p]
                if ((inX xor outX) >= 0 && (inY xor outY) >= 0) {
                    flags[p] = flags[p] or WEAK
                    u[prevV] = nextU
                    v[nextU] = prevV
                }
            }
        }
        for (p in 0 until n) {
            if (flags[p] and WEAK != 0) continue
            if (flags[p] and CONTROL != 0) {
                flags[p] = flags[p] or WEAK
            } else if (outDir[p] == inDir[p]) {
                if (outDir[p] != DIR_NONE) {
                    flags[p] = flags[p] or WEAK
                } else {
                    val nextU = u[p]
                    val prevV = v[p]
                    if (cornerIsFlat(fx[p] - fx[prevV], fy[p] - fy[prevV], fx[nextU] - fx[p], fy[nextU] - fy[p])) {
                        u[prevV] = nextU
                        v[nextU] = prevV
                        flags[p] = flags[p] or WEAK
                    }
                }
            } else if (inDir[p] == -outDir[p]) {
                flags[p] = flags[p] or WEAK
            }
        }
    }

    /** Runs of points that go horizontally (af_latin_hints_compute_segments): pos is y, coord x. */
    fun computeSegments() {
        val majorDir = abs(this.majorDir)
        var segmentDir = majorDir
        val flatThreshold = upem / 14
        segments.clear()
        for (c in points.contourFirst.indices) {
            var point = points.contourFirst[c]
            var last = prev[point]
            var onEdge = false
            var minPos = 32000
            var maxPos = -32000
            var minCoord = 32000
            var maxCoord = -32000
            var minFlags = 0
            var maxFlags = 0
            var minOn = 32000
            var maxOn = -32000
            var prevSegment: Segment? = null
            var prevMinPos = minPos
            var prevMaxPos = maxPos
            var prevMinCoord = minCoord
            var prevMaxCoord = maxCoord
            var prevMinFlags = minFlags
            var prevMaxFlags = maxFlags
            var prevMinOn = minOn
            var prevMaxOn = maxOn
            var segment: Segment? = null

            // Start where no segment runs through.
            if (abs(outDir[last]) == majorDir && abs(outDir[point]) == majorDir) {
                last = point
                while (true) {
                    point = prev[point]
                    if (abs(outDir[point]) != majorDir) {
                        point = next[point]
                        break
                    }
                    if (point == last) break
                }
            }
            last = point
            var passed = false
            while (true) {
                if (onEdge) {
                    val seg = segment!!
                    val u = fy[point]
                    if (u < minPos) minPos = u
                    if (u > maxPos) maxPos = u
                    val v = fx[point]
                    if (v < minCoord) { minCoord = v; minFlags = flags[point] }
                    if (v > maxCoord) { maxCoord = v; maxFlags = flags[point] }
                    if (flags[point] and CONTROL == 0) {
                        if (v < minOn) minOn = v
                        if (v > maxOn) maxOn = v
                    }
                    if (outDir[point] != segmentDir || point == last) {
                        val previous = prevSegment
                        if (previous == null || seg.first != previous.last) {
                            seg.last = point
                            seg.pos = (minPos + maxPos) shr 1
                            seg.delta = (maxPos - minPos) shr 1
                            if ((minFlags or maxFlags) and CONTROL != 0 && maxOn - minOn < flatThreshold) seg.flags = seg.flags or EDGE_ROUND
                            seg.minCoord = minCoord
                            seg.maxCoord = maxCoord
                            seg.height = maxCoord - minCoord
                            prevSegment = seg
                            prevMinPos = minPos; prevMaxPos = maxPos
                            prevMinCoord = minCoord; prevMaxCoord = maxCoord
                            prevMinFlags = minFlags; prevMaxFlags = maxFlags
                            prevMinOn = minOn; prevMaxOn = maxOn
                        } else {
                            // A segment that turns back on the previous one is merged with it.
                            if (inDir[previous.last] == inDir[point]) {
                                if (prevMinPos < minPos) minPos = prevMinPos
                                if (prevMaxPos > maxPos) maxPos = prevMaxPos
                                if (prevMinCoord < minCoord) { minCoord = prevMinCoord; minFlags = prevMinFlags }
                                if (prevMaxCoord > maxCoord) { maxCoord = prevMaxCoord; maxFlags = prevMaxFlags }
                                if (prevMinOn < minOn) minOn = prevMinOn
                                if (prevMaxOn > maxOn) maxOn = prevMaxOn
                                previous.last = point
                                previous.pos = (minPos + maxPos) shr 1
                                previous.delta = (maxPos - minPos) shr 1
                                previous.flags = if ((minFlags or maxFlags) and CONTROL != 0 && maxOn - minOn < flatThreshold) {
                                    previous.flags or EDGE_ROUND
                                } else {
                                    previous.flags and EDGE_ROUND.inv()
                                }
                                previous.minCoord = minCoord
                                previous.maxCoord = maxCoord
                                previous.height = maxCoord - minCoord
                            } else if (abs(prevMaxCoord - prevMinCoord) > abs(maxCoord - minCoord)) {
                                if (minPos < prevMinPos) prevMinPos = minPos
                                if (maxPos > prevMaxPos) prevMaxPos = maxPos
                                previous.last = point
                                previous.pos = (prevMinPos + prevMaxPos) shr 1
                                previous.delta = (prevMaxPos - prevMinPos) shr 1
                            } else {
                                if (prevMinPos < minPos) minPos = prevMinPos
                                if (prevMaxPos > maxPos) maxPos = prevMaxPos
                                seg.last = point
                                seg.pos = (minPos + maxPos) shr 1
                                seg.delta = (maxPos - minPos) shr 1
                                if ((minFlags or maxFlags) and CONTROL != 0 && maxOn - minOn < flatThreshold) seg.flags = seg.flags or EDGE_ROUND
                                seg.minCoord = minCoord
                                seg.maxCoord = maxCoord
                                seg.height = maxCoord - minCoord
                                previous.copyFrom(seg)
                                prevMinPos = minPos; prevMaxPos = maxPos
                                prevMinCoord = minCoord; prevMaxCoord = maxCoord
                                prevMinFlags = minFlags; prevMaxFlags = maxFlags
                                prevMinOn = minOn; prevMaxOn = maxOn
                            }
                            segments.removeAt(segments.size - 1)
                        }
                        onEdge = false
                        segment = null
                    }
                }
                if (point == last) {
                    if (passed) break
                    passed = true
                }
                if (!onEdge && (abs(outDir[point]) == majorDir || point == prev[point])) {
                    if (segments.size > 1000) {
                        segments.clear()
                        return
                    }
                    segmentDir = outDir[point]
                    val seg = Segment()
                    segments.add(seg)
                    seg.dir = segmentDir
                    seg.first = point
                    seg.last = point
                    minPos = fy[point]; maxPos = minPos
                    minCoord = fx[point]; maxCoord = minCoord
                    minFlags = flags[point]; maxFlags = minFlags
                    if (flags[point] and CONTROL != 0) {
                        minOn = 32000; maxOn = -32000
                    } else {
                        minOn = fx[point]; maxOn = minOn
                    }
                    onEdge = true
                    segment = seg
                    if (point == prev[point]) {
                        // A contour of one point.
                        seg.pos = minPos
                        if (flags[point] and CONTROL != 0) seg.flags = seg.flags or EDGE_ROUND
                        seg.minCoord = fx[point]
                        seg.maxCoord = fx[point]
                        seg.height = 0
                        onEdge = false
                        segment = null
                    }
                }
                point = next[point]
            }
        }
        // A segment's height includes half the way to its neighbours beyond it.
        for (seg in segments) {
            val firstV = fx[seg.first]
            val lastV = fx[seg.last]
            if (firstV < lastV) {
                val p = prev[seg.first]
                if (fx[p] < firstV) seg.height += (firstV - fx[p]) shr 1
                val q = next[seg.last]
                if (fx[q] > lastV) seg.height += (fx[q] - lastV) shr 1
            } else {
                val p = prev[seg.first]
                if (fx[p] > firstV) seg.height += (fx[p] - firstV) shr 1
                val q = next[seg.last]
                if (fx[q] < lastV) seg.height += (lastV - fx[q]) shr 1
            }
        }
    }

    /** Pairs segments into strokes, or marks a segment a serif of one (af_latin_hints_link_segments). */
    fun linkSegments(maxWidth: Int) {
        val lenThreshold = (8 * upem / 2048).coerceAtLeast(1)
        val lenScore = 6000 * upem / 2048
        val distScore = 3000
        for (seg1 in segments) {
            if (seg1.dir != majorDir) continue
            for (seg2 in segments) {
                if (seg1.dir + seg2.dir != 0 || seg2.pos <= seg1.pos) continue
                val len = min(seg1.maxCoord, seg2.maxCoord) - max(seg1.minCoord, seg2.minCoord)
                if (len < lenThreshold) continue
                val dist = seg2.pos - seg1.pos
                val demerit = if (maxWidth != 0) {
                    val delta = (dist shl 10) / maxWidth - (1 shl 10)
                    when {
                        delta > 10000 -> 32000
                        delta > 0 -> delta * delta / distScore
                        else -> 0
                    }
                } else {
                    dist
                }
                val score = demerit + lenScore / len
                if (score < seg1.score) { seg1.score = score; seg1.link = seg2 }
                if (score < seg2.score) { seg2.score = score; seg2.link = seg1 }
            }
        }
        for (seg1 in segments) {
            val seg2 = seg1.link ?: continue
            if (seg2.link !== seg1) {
                seg1.link = null
                seg1.serif = seg2.link
            }
        }
    }

    /** Joins segments at about the same height into edges, in order of height (af_latin_hints_compute_edges). */
    fun computeEdges(edgeDistance: Int) {
        val segmentWidthThreshold = divFix(32, scale)
        var threshold = mulFix(edgeDistance, scale)
        if (threshold > 64 / 4) threshold = 64 / 4
        threshold = divFix(threshold, scale)
        for (seg in segments) {
            if (seg.height < 0 || seg.delta > segmentWidthThreshold || seg.dir == DIR_NONE) continue
            val found = edges.firstOrNull { abs(seg.pos - it.fpos) < threshold && it.dir == seg.dir }
            if (found != null) {
                found.segments.add(seg)
                continue
            }
            val edge = Edge(seg.pos, seg.dir, mulFix(seg.pos, scale))
            edge.segments.add(seg)
            // In order of height; of two at the same height, the one in the major direction last.
            var at = edges.size
            while (at > 0) {
                if (edges[at - 1].fpos < seg.pos) break
                if (edges[at - 1].fpos == seg.pos && seg.dir == majorDir) break
                at--
            }
            edges.add(at, edge)
        }
        for (seg in segments) {
            if (seg.dir != DIR_NONE) continue
            edges.firstOrNull { abs(seg.pos - it.fpos) < threshold }?.segments?.add(seg)
        }
        for (edge in edges) for (seg in edge.segments) seg.edge = edge
        for (edge in edges) {
            var round = 0
            var straight = 0
            var ups = 0
            var downs = 0
            for (seg in edge.segments) {
                if (seg.flags and EDGE_ROUND != 0) round++ else straight++
                if (seg.dir == DIR_RIGHT) ups += seg.maxCoord - seg.minCoord else downs += seg.maxCoord - seg.minCoord
                val serif = seg.serif
                val isSerif = serif != null && serif.edge != null && serif.edge !== edge
                val link = seg.link
                if ((link != null && link.edge != null) || isSerif) {
                    var edge2 = if (isSerif) edge.serif else edge.link
                    val seg2 = if (isSerif) serif!! else link!!
                    if (edge2 != null) {
                        if (abs(seg.pos - seg2.pos) < abs(edge.fpos - edge2.fpos)) edge2 = seg2.edge
                    } else {
                        edge2 = seg2.edge
                    }
                    if (isSerif) {
                        edge.serif = edge2
                        edge2!!.flags = edge2.flags or EDGE_SERIF
                    } else {
                        edge.link = edge2
                    }
                }
            }
            edge.flags = if (round > 0 && round >= straight) EDGE_ROUND else 0
            edge.dir = when {
                ups > downs -> DIR_RIGHT
                ups < downs -> -DIR_RIGHT
                else -> 0
            }
            if (edge.serif != null && edge.link != null) edge.serif = null
        }
    }

    /** Which blue zone line, if any, each edge goes to (af_latin_hints_compute_blue_edges). */
    fun computeBlueEdges(metrics: LatinMetrics) {
        // The zones at this scale: active when their overshoot is under ¾ pixel.
        val blues = metrics.blues
        val refFit = IntArray(blues.size)
        val shootFit = IntArray(blues.size)
        val active = BooleanArray(blues.size)
        for (i in blues.indices) {
            val blue = blues[i]
            val dist = mulFix(blue.ref - blue.shoot, scale)
            if (dist in -48..48) {
                var delta = abs(dist)
                delta = when {
                    delta < 32 -> 0
                    delta < 48 -> 32
                    else -> 64
                }
                if (dist < 0) delta = -delta
                refFit[i] = pixRound(mulFix(blue.ref, scale))
                shootFit[i] = refFit[i] - delta
                active[i] = true
            }
        }
        for (edge in edges) {
            var bestDist = mulFix(metrics.upem / 40, scale)
            if (bestDist > 64 / 2) bestDist = 64 / 2
            var found = false
            var neutral = false
            var best = 0
            for (i in blues.indices) {
                if (!active[i]) continue
                val blue = blues[i]
                val majorDirection = edge.dir == majorDir
                if (!(blue.top xor majorDirection) && !blue.neutral) continue
                var dist = mulFix(abs(edge.fpos - blue.ref), scale)
                if (dist < bestDist) {
                    bestDist = dist
                    best = refFit[i]
                    found = true
                    neutral = blue.neutral
                }
                if (edge.flags and EDGE_ROUND != 0 && dist != 0 && !blue.neutral) {
                    val underRef = edge.fpos < blue.ref
                    if (blue.top xor underRef) {
                        dist = mulFix(abs(edge.fpos - blue.shoot), scale)
                        if (dist < bestDist) {
                            bestDist = dist
                            best = shootFit[i]
                            found = true
                            neutral = false
                        }
                    }
                }
            }
            if (found) {
                edge.hasBlue = true
                edge.blue = best
                if (neutral) edge.flags = edge.flags or EDGE_NEUTRAL
            }
        }
    }

    /** Puts the edges on the grid (af_latin_hint_edges, light: stems keep their widths). */
    fun hintEdges() {
        var anchor: Edge? = null
        var hasNonStemEdges = false

        // Edges at blue zones, and the edges of their strokes.
        for (edge in edges) {
            if (edge.flags and EDGE_DONE != 0) continue
            var edge2 = edge.link
            var edge1: Edge? = null
            val blue: Int
            // Of a stroke at two zones, one neutral, only the other one counts.
            if (edge.hasBlue && edge2 != null && edge2.hasBlue) {
                if (edge2.flags and EDGE_NEUTRAL != 0) {
                    edge2.hasBlue = false
                    edge2.flags = edge2.flags and EDGE_NEUTRAL.inv()
                } else if (edge.flags and EDGE_NEUTRAL != 0) {
                    edge.hasBlue = false
                    edge.flags = edge.flags and EDGE_NEUTRAL.inv()
                }
            }
            if (edge.hasBlue) {
                edge1 = edge
                blue = edge.blue
            } else if (edge2 != null && edge2.hasBlue) {
                edge1 = edge2
                blue = edge2.blue
                edge2 = edge
            } else {
                continue
            }
            edge1.pos = blue
            edge1.flags = edge1.flags or EDGE_DONE
            if (edge2 != null && !edge2.hasBlue) {
                alignLinked(edge1, edge2)
                edge2.flags = edge2.flags or EDGE_DONE
            }
            if (anchor == null) anchor = edge
        }

        // Strokes.
        for (index in edges.indices) {
            val edge = edges[index]
            if (edge.flags and EDGE_DONE != 0) continue
            val edge2 = edge.link
            if (edge2 == null) {
                hasNonStemEdges = true
                continue
            }
            if (edge2.hasBlue) {
                alignLinked(edge2, edge)
                edge.flags = edge.flags or EDGE_DONE
                continue
            }
            val currentAnchor = anchor
            if (currentAnchor == null) {
                val length = edge2.opos - edge.opos
                if (length < 96) {
                    val (up, down) = if (length <= 64) 32 to 32 else 38 to 26
                    val center = edge.opos + (length shr 1)
                    var at = pixRound(center)
                    at = if (abs(center - (at - up)) < abs(center - (at + down))) at - up else at + down
                    edge.pos = at - length / 2
                    edge2.pos = edge.pos + length
                } else {
                    edge.pos = pixRound(edge.opos)
                }
                anchor = edge
                edge.flags = edge.flags or EDGE_DONE
                alignLinked(edge, edge2)
            } else {
                val position = currentAnchor.pos + (edge.opos - currentAnchor.opos)
                val length = edge2.opos - edge.opos
                val center = position + (length shr 1)
                if (edge2.flags and EDGE_DONE != 0) {
                    edge.pos = edge2.pos - length
                } else if (length < 96) {
                    val (up, down) = if (length <= 64) 32 to 32 else 38 to 26
                    var at = pixRound(center)
                    at = if (abs(center - (at - up)) < abs(center - (at + down))) at - up else at + down
                    edge.pos = at - length / 2
                    edge2.pos = at + length / 2
                } else {
                    val first = pixRound(position)
                    val second = pixRound(position + length) - length
                    val delta1 = abs(first + (length shr 1) - center)
                    val delta2 = abs(second + (length shr 1) - center)
                    edge.pos = if (delta1 < delta2) first else second
                    edge2.pos = edge.pos + length
                }
                edge.flags = edge.flags or EDGE_DONE
                edge2.flags = edge2.flags or EDGE_DONE
                if (index > 0 && edge.pos < edges[index - 1].pos) {
                    val link = edge.link
                    if (link != null && abs(link.pos - edges[index - 1].pos) > 16) edge.pos = edges[index - 1].pos
                }
            }
        }

        // Serifs and edges on their own.
        if (!hasNonStemEdges && anchor != null) return
        for (index in edges.indices) {
            val edge = edges[index]
            if (edge.flags and EDGE_DONE != 0) continue
            var delta = 1000
            val serif = edge.serif
            if (serif != null) {
                delta = serif.opos - edge.opos
                val top: Edge
                val bottom: Edge
                if (delta < 0) {
                    delta = -delta
                    top = edge
                    bottom = serif
                } else {
                    top = serif
                    bottom = edge
                }
                if (delta < 64 + 32) {
                    // Not a serif if other edges overlap between the two.
                    val minPos = min(extent(top, false), extent(bottom, false))
                    val maxPos = max(extent(top, true), extent(bottom, true))
                    for (e in edges.indexOf(bottom) + 1 until edges.indexOf(top)) {
                        val eMin = extent(edges[e], false)
                        val eMax = extent(edges[e], true)
                        if (!((eMin < minPos && eMax < minPos) || (eMin > maxPos && eMax > maxPos))) {
                            delta = 1000
                            break
                        }
                    }
                    if (delta == 1000) continue
                }
            }
            if (delta < 64 + 16) {
                edge.pos = serif!!.pos + (edge.opos - serif.opos)
            } else if (anchor == null) {
                edge.pos = pixRound(edge.opos)
                anchor = edge
            } else {
                var before = index - 1
                while (before >= 0 && edges[before].flags and EDGE_DONE == 0) before--
                var after = index + 1
                while (after < edges.size && edges[after].flags and EDGE_DONE == 0) after++
                if (before >= 0 && after < edges.size) {
                    val b = edges[before]
                    val a = edges[after]
                    edge.pos = if (a.opos == b.opos) b.pos else b.pos + mulDiv(edge.opos - b.opos, a.pos - b.pos, a.opos - b.opos)
                } else {
                    edge.pos = anchor.pos + ((edge.opos - anchor.opos + 16) and -32)
                }
            }
            edge.flags = edge.flags or EDGE_DONE
            val link = edge.link
            if (index > 0 && edge.pos < edges[index - 1].pos) {
                if (link != null && abs(link.pos - edges[index - 1].pos) > 16) edge.pos = edges[index - 1].pos
            }
            if (index + 1 < edges.size && edges[index + 1].flags and EDGE_DONE != 0 && edge.pos > edges[index + 1].pos) {
                if (index > 0 && link != null && abs(link.pos - edges[index - 1].pos) > 16) edge.pos = edges[index + 1].pos
            }
        }
    }

    /** The smallest or largest x of the ends of an edge's first and last segments. */
    private fun extent(edge: Edge, largest: Boolean): Int {
        val a = edge.segments.first()
        val b = edge.segments.last()
        val values = intArrayOf(fx[a.first], fx[a.last], fx[b.first], fx[b.last])
        return if (largest) values.max() else values.min()
    }

    /** A stroke's other edge, at its unchanged distance (af_latin_align_linked_edge in light mode). */
    private fun alignLinked(base: Edge, stem: Edge) {
        stem.pos = base.pos + (stem.opos - base.opos)
    }

    /** The points of every segment go where its edge went. */
    fun alignEdgePoints() {
        for (seg in segments) {
            val edge = seg.edge ?: continue
            var p = seg.first
            while (true) {
                y[p] = edge.pos
                flags[p] = flags[p] or TOUCH
                if (p == seg.last) break
                p = next[p]
            }
        }
    }

    /** Strong points between edges move in proportion to them (af_glyph_hints_align_strong_points). */
    fun alignStrongPoints() {
        if (edges.isEmpty()) return
        for (p in 0 until n) {
            if (flags[p] and (TOUCH or WEAK) != 0) continue
            val u = fy[p]
            val first = edges.first()
            val last = edges.last()
            y[p] = when {
                first.fpos - u >= 0 -> first.pos - (first.opos - oy[p])
                u - last.fpos >= 0 -> last.pos + (oy[p] - last.opos)
                else -> {
                    var at = 0
                    while (edges[at].fpos < u) at++
                    if (edges[at].fpos == u) {
                        edges[at].pos
                    } else {
                        val before = edges[at - 1]
                        val after = edges[at]
                        before.pos + mulFix(u - before.fpos, divFix(after.pos - before.pos, after.fpos - before.fpos))
                    }
                }
            }
            flags[p] = flags[p] or TOUCH
        }
    }

    /** The other points move with their touched neighbours on the contour (af_glyph_hints_align_weak_points). */
    fun alignWeakPoints() {
        val u = y
        val v = oy
        for (c in points.contourFirst.indices) {
            val first = points.contourFirst[c]
            val end = points.contourLast[c]
            var point = first
            while (point <= end && flags[point] and TOUCH == 0) point++
            if (point > end) continue
            val firstTouched = point
            var lastTouched: Int
            while (true) {
                while (point < end && flags[point + 1] and TOUCH != 0) point++
                lastTouched = point
                point++
                while (point <= end && flags[point] and TOUCH == 0) point++
                if (point > end) break
                interpolate(lastTouched + 1, point - 1, lastTouched, point, u, v)
            }
            if (lastTouched == firstTouched) {
                val delta = u[firstTouched] - v[firstTouched]
                if (delta != 0) for (p in first..end) if (p != firstTouched) u[p] = v[p] + delta
            } else {
                if (lastTouched < end) interpolate(lastTouched + 1, end, lastTouched, firstTouched, u, v)
                if (firstTouched > 0) interpolate(first, firstTouched - 1, lastTouched, firstTouched, u, v)
            }
        }
    }

    private fun interpolate(p1: Int, p2: Int, a: Int, b: Int, u: IntArray, v: IntArray) {
        if (p1 > p2) return
        val ref1 = if (v[a] > v[b]) b else a
        val ref2 = if (v[a] > v[b]) a else b
        val v1 = v[ref1]
        val v2 = v[ref2]
        val u1 = u[ref1]
        val u2 = u[ref2]
        val d1 = u1 - v1
        val d2 = u2 - v2
        val scale = if (u1 == u2 || v1 == v2) 0 else divFix(u2 - u1, v2 - v1)
        for (p in p1..p2) {
            val at = v[p]
            u[p] = when {
                at <= v1 -> at + d1
                at >= v2 -> at + d2
                u1 == u2 || v1 == v2 -> u1
                else -> u1 + mulFix(at - v1, scale)
            }
        }
    }
}
