package dev.kpui

import kotlin.jvm.JvmInline

/**
 * Names one font face of a [FontSystem]: a family in one weight and slant, or a face that
 * stood in for it where it lacks a character. The number means something to that font system
 * only, and to the renderer that draws its glyphs.
 */
@JvmInline
value class FontId(val value: Int)

/**
 * The vertical measures of a font at one size, in pixels. [ascent] and [descent] are distances
 * from the baseline, both positive; the offsets of the two lines are distances from the baseline
 * to the middle of the line, [underlineOffset] downwards and [strikeoutOffset] upwards.
 */
@ExperimentalKpuiApi
class FontMetrics(
    val ascent: Float,
    val descent: Float,
    /** Extra room the font asks for between lines; half goes above a line and half below. */
    val leading: Float,
    val underlineOffset: Float,
    val strikeoutOffset: Float,
    /** Thickness of the underline, and of the strikethrough unless [strikeoutThickness] differs. */
    val lineThickness: Float,
    /**
     * Thickness of the strikethrough. Many fonts make it thinner than the underline (Arial,
     * Segoe UI); where a font says nothing, the underline's.
     */
    val strikeoutThickness: Float = lineThickness,
)

/** Finds fonts. The first of the three layers of a text system, below [TextShaper]. */
@ExperimentalKpuiApi
interface FontSystem {
    /** The face to start with for text in [family] (`null`: the platform's UI font). */
    fun font(family: String?, weight: FontWeight, italic: Boolean): FontId

    fun metrics(font: FontId, size: Float): FontMetrics

    /** Whether [font] has a glyph for the Unicode code point [codePoint]. */
    fun covers(font: FontId, codePoint: Int): Boolean

    /**
     * A face that has a glyph for [codePoint], which [font] lacks, and goes with it as well as
     * one can: the same weight and slant, and for an emoji the coloured kind. `null` if no font
     * of the system has the character.
     */
    fun fallback(font: FontId, codePoint: Int): FontId?

    /**
     * A face that draws [codePoint] in colour, for text that asks for the emoji of a character
     * [font] may have as a sign (one followed by U+FE0F, such as "❤️"). `null` if there is none,
     * or if the platform sees to that while it shapes.
     */
    fun emoji(font: FontId, codePoint: Int): FontId? = null
}

/** A stretch of a text in one font: from where the one before it ends up to [end]. */
@ExperimentalKpuiApi
class FontRun(val end: Int, val font: FontId)

/**
 * Glyphs of one font that run in one direction: what a renderer draws, and what a text layout
 * is made of. A renderer needs [font], [size], [glyphs] and [positions] and nothing else; the
 * rest says which characters the glyphs stand for, for carets and hit-testing.
 *
 * The glyphs are in visual order, left to right, also where the text runs right to left.
 */
@ExperimentalKpuiApi
class GlyphRun(
    /** The text the run is part of; it covers the characters from [start] up to [end]. */
    val text: String,
    val start: Int,
    val end: Int,
    val font: FontId,
    /** Font size in pixels. */
    val size: Float,
    /** Embedding level of the Unicode bidirectional algorithm; odd levels run right to left. */
    val level: Int,
    /** Glyph ids of [font]. */
    val glyphs: IntArray,
    /** x and y of every glyph, relative to the start of the run on the baseline, y downwards. */
    val positions: FloatArray,
    /**
     * For every glyph the offset in [text] of the first character it stands for. Several glyphs
     * can share one (a decomposed letter), and one glyph can stand for several characters (a
     * ligature). Ascending in a left-to-right run, descending in a right-to-left one.
     */
    val clusters: IntArray,
    /** Width of the run: where the next one starts. */
    val advance: Float,
) {
    val isRtl: Boolean get() = level and 1 == 1

    /**
     * For the renderer, to keep what it made of this run (a text blob, a place in an atlas).
     * A run is drawn by one kind of renderer at a time.
     */
    var rendererCache: Any? = null

    /** Left edge of the glyph at [index], or the end of the run for the index after the last. */
    internal fun x(index: Int): Float = if (index < glyphs.size) positions[2 * index] else advance

    /** The part of this run that stands for the characters from [from] up to [to]. */
    internal fun slice(from: Int, to: Int): GlyphRun {
        if (from <= start && to >= end) return this
        var first = 0
        var last = glyphs.size
        if (isRtl) {
            while (first < last && clusters[first] >= to) first++
            while (last > first && clusters[last - 1] < from) last--
        } else {
            while (first < last && clusters[first] < from) first++
            while (last > first && clusters[last - 1] >= to) last--
        }
        val left = x(first)
        val moved = FloatArray(2 * (last - first))
        for (i in first until last) {
            moved[2 * (i - first)] = positions[2 * i] - left
            moved[2 * (i - first) + 1] = positions[2 * i + 1]
        }
        return GlyphRun(
            text, maxOf(from, start), minOf(to, end), font, size, level,
            glyphs.copyOfRange(first, last), moved, clusters.copyOfRange(first, last), x(last) - left,
        )
    }

    /**
     * This run at another embedding [level]: the spaces a line ends with take the level of
     * their paragraph, whatever the run before them had (rule L1 of the Unicode bidirectional
     * algorithm). Where that turns the run around, its glyphs change places; made for spaces
     * and an ellipsis, whose glyphs stand for a character each and do not join.
     */
    internal fun atLevel(level: Int): GlyphRun {
        if (level == this.level) return this
        val count = glyphs.size
        if ((level xor this.level) and 1 == 0 || count == 0) {
            return GlyphRun(text, start, end, font, size, level, glyphs, positions, clusters, advance)
        }
        val turned = IntArray(count)
        val moved = FloatArray(2 * count)
        val offsets = IntArray(count)
        for (i in 0 until count) {
            val from = count - 1 - i
            turned[i] = glyphs[from]
            offsets[i] = clusters[from]
            // Each glyph keeps its width: the one that ended the run starts it.
            moved[2 * i] = advance - x(from + 1)
            moved[2 * i + 1] = positions[2 * from + 1]
        }
        return GlyphRun(text, start, end, font, size, level, turned, moved, offsets, advance)
    }

    /**
     * Where a caret before the character at [offset] stands, from the start of the run. Inside
     * a ligature the glyph is divided evenly among its characters, as a reader counts them
     * ([Graphemes]): "fi" in two, an emoji of seven code points not at all.
     */
    internal fun caret(offset: Int): Float {
        val count = glyphs.size
        if (count == 0) return 0f
        if (isRtl) {
            // The character that comes first is drawn last; the caret before it is at its right.
            if (offset <= start) return advance
            if (offset >= end) return 0f
            var i = 0
            while (i < count && clusters[i] > offset) i++
            if (i == count) return advance
            // `i` is the first glyph of the cluster that holds the offset.
            val cluster = clusters[i]
            var after = i
            while (after < count && clusters[after] == cluster) after++
            val right = x(after)
            if (cluster == offset) return right
            val clusterEnd = if (i > 0) clusters[i - 1] else end
            return right - (right - x(i)) * share(cluster, clusterEnd, offset)
        }
        if (offset <= start) return 0f
        if (offset >= end) return advance
        var i = 0
        while (i < count && clusters[i] < offset) i++
        if (i == 0 || (i < count && clusters[i] == offset)) return x(i)
        // The offset is inside the cluster that ends before glyph `i`.
        var first = i - 1
        while (first > 0 && clusters[first - 1] == clusters[first]) first--
        val cluster = clusters[first]
        val clusterEnd = if (i < count) clusters[i] else end
        return x(first) + (x(i) - x(first)) * share(cluster, clusterEnd, offset)
    }

    /** How much of the cluster from [cluster] up to [clusterEnd] is before [offset], which is inside it: 0 to 1. */
    private fun share(cluster: Int, clusterEnd: Int, offset: Int): Float {
        val characters = Graphemes.count(text, cluster, clusterEnd)
        if (characters <= 1) return 0f
        return Graphemes.count(text, cluster, Graphemes.floor(text, offset)).toFloat() / characters
    }

    /** The offset of the caret position closest to [x], measured from the start of the run. */
    internal fun offsetAt(x: Float): Int {
        val count = glyphs.size
        if (count == 0) return start
        var i = 0
        while (i + 1 < count && x(i + 1) <= x) i++
        // Widen to the whole cluster the glyph belongs to.
        var first = i
        while (first > 0 && clusters[first - 1] == clusters[i]) first--
        var after = i + 1
        while (after < count && clusters[after] == clusters[i]) after++
        val left = x(first)
        val right = x(after)
        val cluster = clusters[i]
        val clusterEnd = when {
            isRtl -> if (first > 0) clusters[first - 1] else end
            else -> if (after < count) clusters[after] else end
        }
        // One character to a cluster, as nearly always: its nearer side.
        val characters = if (clusterEnd - cluster <= 1) 1 else Graphemes.count(text, cluster, clusterEnd)
        val fraction = if (right > left) ((x - left) / (right - left)).coerceIn(0f, 1f) else 0f
        val steps = (fraction * characters + 0.5f).toInt().coerceIn(0, characters)
        // That many characters into the cluster, from its start in the text.
        val along = if (isRtl) characters - steps else steps
        if (along == 0) return cluster
        if (along == characters) return clusterEnd
        var offset = cluster
        repeat(along) { offset = Graphemes.next(text, offset) }
        return minOf(offset, clusterEnd)
    }
}

/**
 * Turns characters into glyphs. The second layer of a text system: it knows scripts, ligatures
 * and kerning and which way a script runs, but nothing of fonts to choose or of lines. Which
 * font a character comes from is decided before it is called, and breaking, ordering and
 * aligning lines after it, both in [ShapedTextSystem] and so the same on all platforms.
 */
@ExperimentalKpuiApi
interface TextShaper {
    /**
     * Shapes the characters of [text] from [start] up to [end], which contain no line break,
     * in the given [fonts]: these cover the range without a gap, in the order of the text.
     * Returns runs in that order too. A new run starts where the font or the direction changes.
     *
     * A platform whose fonts find stand-ins by themselves (Android's do) has a [FontSystem]
     * that claims to cover everything, gets one font here and returns runs in the fonts that
     * were really used.
     */
    fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun>

    /**
     * [shape] for a paragraph that runs right to left when [rtl]: the Unicode bidirectional
     * algorithm starts from level 1 then, so that what has no direction of its own (spaces,
     * punctuation, the order of words in two scripts) follows the paragraph, and text that
     * reads left to right gets level 2. Without [rtl], the same as the other [shape].
     *
     * A shaper that does not have this one treats every paragraph as running left to right.
     */
    fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun> =
        shape(text, start, end, fonts, size)

    /**
     * The offsets between [start] and [end] at which a new line may begin, ascending, as the
     * Unicode line breaking algorithm (UAX #14) finds them. In "to be or" these are 3 and 6:
     * a space stays at the end of its line.
     */
    fun lineBreaks(text: String, start: Int, end: Int): IntArray
}

/**
 * Finds out which character each glyph of a run stands for, for a platform that does not say:
 * Android gives the glyphs of a run with their positions, and the width of every character,
 * but not which belongs to which. Both lay the run out along the same line, so a glyph belongs
 * to the cluster in whose stretch of the line it starts.
 *
 * [advances] holds one width per character from [start] on, [count] of them, in the order of
 * the text; a character that forms a cluster with the one before it (the second letter of a
 * ligature, an accent) has the width 0. [glyphX] are the left edges of the glyphs from the
 * left end of the run, ascending, also in a run that reads right to left ([rtl]).
 *
 * Returns the offset of the first character of its cluster for every glyph, in the order
 * [GlyphRun.clusters] asks for.
 */
internal fun clustersFromAdvances(
    start: Int,
    advances: FloatArray,
    count: Int,
    rtl: Boolean,
    glyphX: FloatArray,
    glyphCount: Int,
): IntArray {
    val clusters = IntArray(glyphCount)
    if (count == 0) return clusters
    var total = 0f
    for (i in 0 until count) total += advances[i]
    // A glyph can start a hair before its cluster: positions are sums of rounded numbers.
    val slack = 0.01f + total / count * 0.05f

    if (!rtl) {
        var char = 0
        var before = 0f
        for (glyph in 0 until glyphCount) {
            // Move on while the next cluster starts at or before the glyph.
            while (true) {
                var next = char + 1
                while (next < count && advances[next] == 0f) next++
                if (next >= count || before + advances[char] > glyphX[glyph] + slack) break
                before += advances[char]
                char = next
            }
            clusters[glyph] = start + char
        }
        return clusters
    }

    // Right to left: the first character is at the right end, and glyphs come from the left,
    // so the characters are walked backwards. `left` is where the cluster of `char` starts.
    var char = count - 1
    while (char > 0 && advances[char] == 0f) char--
    var left = 0f
    for (glyph in 0 until glyphCount) {
        while (char > 0 && left + advances[char] <= glyphX[glyph] + slack) {
            left += advances[char]
            char--
            while (char > 0 && advances[char] == 0f) char--
        }
        clusters[glyph] = start + char
    }
    return clusters
}
