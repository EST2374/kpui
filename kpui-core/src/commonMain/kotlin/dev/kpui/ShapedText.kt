package dev.kpui

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private val NO_BOXES = FloatArray(0)

/** How close two stretches of a selection must be to make one box: rounding, not a gap. */
private const val JOIN = 0.01f

/**
 * One line of a [ShapedTextLayout]. All positions are relative to the top-left corner of the
 * layout.
 */
class TextLine internal constructor(
    /** The characters on this line, from [start] up to [end]; spaces it ends with included. */
    val start: Int,
    val end: Int,
    val top: Float,
    val height: Float,
    /** Where the glyphs stand, from the top of the layout. */
    val baseline: Float,
    /** Where the line begins, which alignment decides. */
    val left: Float,
    /**
     * The room the line takes. The spaces a wrapped line ends with hang over and do not count;
     * those before a hard break or at the end of the text do, up to the width the text was laid
     * out at, so that a text of only spaces, an indentation, is as wide as they are.
     */
    val width: Float,
    /** The glyphs, from left to right. */
    val runs: Array<GlyphRun>,
    /** Where each of [runs] starts, from the left edge of the layout. */
    val runX: FloatArray,
    /** The last offset a caret can have on this line. */
    internal val caretEnd: Int,
    /**
     * The baseline before it was put on a whole pixel, measured up from the bottom of the line.
     * Underline and strikethrough are placed against this one, as Skia's paragraphs do it.
     */
    internal val exactBaseline: Float,
    /**
     * Width of the line without the spaces it ends with: what alignment centres and what an
     * underline goes under, as in a Skia paragraph.
     */
    internal val visibleWidth: Float,
    /** The leading this line counted a second time above its text ([ShapedTextSystem]'s `leading`). */
    internal val leading: Float,
    /**
     * For each of [runs] how it differs from the look of the whole text, or `null` where it
     * does not; `null` for a line without such runs, which is most lines.
     */
    internal val paints: Array<RunPaint?>? = null,
    /**
     * Whether the paragraph this line is of runs right to left ([TextDirection]): the line
     * starts at its right end then, and the spaces a wrapped line ends with hang over the left.
     */
    val isRtl: Boolean = false,
) {
    /** Where what is seen of the line begins on the left: after the spaces that end a line read from the right. */
    internal val visibleLeft: Float get() = if (isRtl) left + width - visibleWidth else left
}

/** How a run of a line is drawn where a [StyleRun] says so. */
internal class RunPaint(
    val color: Color,
    /** An underline the whole text does not have. */
    val underline: Boolean,
    /** A strikethrough the whole text does not have. */
    val strikethrough: Boolean,
    val background: Fill?,
) {
    // The colour as the lines under and through the glyphs take it, boxed once.
    val fill: Fill = color
}

/**
 * Whether a layout of the same text at [width] would be this one: it was made without a width,
 * [width] holds its widest line, and no line of it is placed by the width it is given.
 */
internal fun TextLayout.staysAt(width: Float): Boolean = this is ShapedTextLayout && widthFree && this.width <= width

/**
 * A text broken into lines of glyphs, see [ShapedTextSystem]. Unlike the result of a platform's
 * own text layout it says what it consists of, down to glyph ids and positions, so any renderer
 * can draw it; painted through [Scene.text], it becomes one [DrawOp.Glyphs] per run.
 */
@ExperimentalKpuiApi
class ShapedTextLayout internal constructor(
    override val text: String,
    private val shaped: ShapedText,
    val lines: Array<TextLine>,
    val color: Color,
    private val underline: Boolean,
    private val strikethrough: Boolean,
    private val metrics: FontMetrics,
    /** The shadow drawn behind the glyphs, or `null` for none. */
    val shadow: TextShadow? = null,
) : TextLayout {
    override val width: Float
    override val height: Float
    override val lineCount: Int get() = lines.size
    override val minIntrinsicWidth: Float get() = shaped.minIntrinsicWidth
    override val maxIntrinsicWidth: Float get() = shaped.maxIntrinsicWidth
    override val firstBaseline: Float get() = lines[0].baseline

    /**
     * Whether this layout, made without a width, is line for line what a layout at any width
     * that holds it would be: its lines run from the left edge, none ends in an ellipsis. Then
     * a text measured without a width needs no second layout at the width it was given, which
     * most texts would otherwise get (see [staysAt]).
     */
    internal var widthFree = false

    // A colour is boxed where a `Fill` is asked for; once here instead of once per frame.
    private val fill: Fill = color

    init {
        var widest = 0f
        for (line in lines) widest = max(widest, line.width)
        width = widest
        val last = lines[lines.size - 1]
        height = last.top + last.height
    }

    /** The index in [lines] of the line a caret at [offset] is on. */
    fun lineAt(offset: Int): Int {
        // The last line that starts at or before the offset; a text area asks on every key.
        var low = 0
        var high = lines.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (lines[middle].start > offset) high = middle - 1 else low = middle
        }
        return low
    }

    /**
     * The index in [lines] of the line [caret] is on: an upstream caret at the start of a line
     * that was wrapped belongs to the end of the line before.
     */
    override fun lineAt(caret: Caret): Int {
        val index = lineAt(caret.offset)
        val wrapped = index > 0 && lines[index].start == caret.offset && lines[index - 1].end == caret.offset
        return if (caret.upstream && wrapped) index - 1 else index
    }

    override fun lineStart(line: Int): Int = lines[line].start

    override fun lineEnd(line: Int): Int = lines[line].caretEnd

    override fun lineTop(line: Int): Float = lines[line].top

    override fun lineHeight(line: Int): Float = lines[line].height

    /** The index in [lines] of the line at the height [y]; the first or last one outside of them. */
    fun lineAtY(y: Float): Int {
        var index = 0
        while (index + 1 < lines.size && y >= lines[index].top + lines[index].height) index++
        return index
    }

    /**
     * Horizontal position of the caret before the character at [offset], on the line it is on
     * ([lineAt]); in text that runs right to left that is the right side of the character.
     */
    override fun caretX(offset: Int): Float = caretX(lines[lineAt(offset)], offset)

    override fun caretX(caret: Caret): Float {
        val offset = caret.offset
        val line = lines[lineAt(caret)]
        if (caret.upstream) {
            val runs = line.runs
            for (i in runs.indices) {
                val run = runs[i]
                // At the end of a run: the side of the text before the offset.
                if (run.text === text && run.end == offset && run.start < offset) {
                    return line.runX[i] + run.caret(offset)
                }
            }
            if (offset == line.start) return startEdge(line)
        }
        return caretX(line, offset)
    }

    /** Where the caret before the character at [offset] is on [line], next to that character. */
    private fun caretX(line: TextLine, offset: Int): Float {
        val runs = line.runs
        var first = -1
        for (i in runs.indices) {
            val run = runs[i]
            // The ellipsis stands for no characters of this text.
            if (run.text !== text) continue
            if (offset >= run.start && offset < run.end) return line.runX[i] + run.caret(offset)
            if (first < 0 || run.start < runs[first].start) first = i
        }
        if (first < 0) return line.left
        // Before all characters of the line, or after them: the end of a paragraph, which is at
        // the right end of the line in a paragraph that runs left to right, whichever run ends it.
        return if (offset < runs[first].start) startEdge(line) else endEdge(line)
    }

    /** The edge of [line] its paragraph starts from: the left one, or the right one where it runs right to left. */
    private fun startEdge(line: TextLine): Float = if (line.isRtl) rightEdge(line) else leftEdge(line)

    /** The edge of [line] its paragraph runs towards. */
    private fun endEdge(line: TextLine): Float = if (line.isRtl) leftEdge(line) else rightEdge(line)

    /** Where the glyphs of [line] that stand for this text begin on the left. */
    private fun leftEdge(line: TextLine): Float {
        var left = Float.NaN
        for (i in line.runs.indices) {
            if (line.runs[i].text === text && !(line.runX[i] >= left)) left = line.runX[i]
        }
        return if (left.isNaN()) line.left else left
    }

    /** Where the glyphs of [line] that stand for this text end on the right. */
    private fun rightEdge(line: TextLine): Float {
        var right = Float.NaN
        for (i in line.runs.indices) {
            val end = line.runX[i] + line.runs[i].advance
            if (line.runs[i].text === text && !(end <= right)) right = end
        }
        return if (right.isNaN()) line.left else right
    }

    override fun caretAt(x: Float, y: Float): Caret {
        val lineIndex = lineAtY(y)
        val line = lines[lineIndex]
        val runs = line.runs
        val pastRight = x >= rightEdge(line)
        if (if (line.isRtl) !pastRight && x <= leftEdge(line) else pastRight) {
            // Past the end the paragraph runs towards. Where a word was broken, the line's end
            // is also the next line's start: upstream keeps the caret on this line.
            val shared = lineIndex + 1 < lines.size && lines[lineIndex + 1].start == line.caretEnd
            return Caret(line.caretEnd, upstream = shared)
        }
        if (pastRight || x <= leftEdge(line)) {
            // Before where it starts: the first place on that side.
            val stops = stops(line)
            val at = if (line.isRtl) stops.count - 1 else 0
            return Caret(stops.offsets[at], stops.upstream[at])
        }
        var index = 0
        while (index + 1 < runs.size && x >= line.runX[index + 1]) index++
        val run = runs[index]
        if (run.text !== text) return Caret(line.caretEnd)
        val offset = onBoundary(line, run.offsetAt(x - line.runX[index]).coerceIn(line.start, line.caretEnd), x)
        // A click near the end of a run puts the caret there, not at the start of the run that
        // continues the text, which may be at the other end of the line.
        return Caret(offset, upstream = offset == run.end && offset > run.start)
    }

    override fun moveCaret(caret: Caret, rightward: Boolean): Caret {
        val index = lineAt(caret)
        val stops = stops(lines[index])
        val x = caretX(caret)
        // The stop the caret is at: the nearest on screen, and of those at the same place, the
        // one with its offset and side.
        var at = 0
        var atDistance = Float.MAX_VALUE
        var atMismatch = Int.MAX_VALUE
        for (i in 0 until stops.count) {
            val distance = abs(stops.xs[i] - x).let { if (it < JOIN) 0f else it }
            val mismatch =
                (if (stops.offsets[i] != caret.offset) 2 else 0) + (if (stops.upstream[i] != caret.upstream) 1 else 0)
            if (distance < atDistance || (distance == atDistance && mismatch < atMismatch)) {
                at = i
                atDistance = distance
                atMismatch = mismatch
            }
        }
        // The next place on screen. Where two runs meet, two stops are at the same place; the
        // caret does not stop twice there.
        val step = if (rightward) 1 else -1
        var next = at + step
        while (next in 0 until stops.count && abs(stops.xs[next] - stops.xs[at]) < JOIN) next += step
        if (next in 0 until stops.count) return Caret(stops.offsets[next], stops.upstream[next])
        // Past the end of the line: on to the next one, or back to the one before. A line read
        // from the right goes on at its left end, and the next one starts at its right.
        val onward = rightward != lines[index].isRtl
        if (onward && index + 1 < lines.size) {
            val following = lines[index + 1]
            val places = stops(following)
            val at = if (following.isRtl) places.count - 1 else 0
            return Caret(places.offsets[at], places.upstream[at])
        }
        if (!onward && index > 0) {
            val before = lines[index - 1]
            val places = stops(before)
            val at = if (before.isRtl) 0 else places.count - 1
            return Caret(places.offsets[at], places.upstream[at])
        }
        return caret
    }

    /** The places on [line] where a caret can stand, from left to right. */
    private class Stops(val offsets: IntArray, val upstream: BooleanArray, val xs: FloatArray, val count: Int)

    private fun stops(line: TextLine): Stops {
        val runs = line.runs
        var size = 0
        for (run in runs) if (run.text === text) size += run.end - run.start + 1
        if (size == 0) return Stops(intArrayOf(line.start), booleanArrayOf(false), floatArrayOf(line.left), 1)
        val offsets = IntArray(size)
        val upstream = BooleanArray(size)
        val xs = FloatArray(size)
        var count = 0
        for (i in runs.indices) {
            val run = runs[i]
            if (run.text !== text) continue
            // Left to right on screen: backwards through a run that reads right to left.
            for (k in 0..run.end - run.start) {
                val offset = if (run.isRtl) run.end - k else run.start + k
                // No caret among the spaces a wrapped line ends with, nor inside what a reader
                // counts as one character: between a letter and its accent, inside an emoji.
                if (offset > line.caretEnd) continue
                if (!Graphemes.isBoundary(text, offset)) continue
                offsets[count] = offset
                upstream[count] = offset == run.end && offset > run.start
                xs[count] = line.runX[i] + run.caret(offset)
                count++
            }
        }
        if (count == 0) return Stops(intArrayOf(line.start), booleanArrayOf(false), floatArrayOf(leftEdge(line)), 1)
        return Stops(offsets, upstream, xs, count)
    }

    override fun offsetAt(x: Float, y: Float): Int {
        val line = lines[lineAtY(y)]
        val runs = line.runs
        if (runs.isEmpty()) return line.start
        var index = 0
        while (index + 1 < runs.size && x >= line.runX[index + 1]) index++
        val run = runs[index]
        if (run.text !== text) return line.caretEnd
        return onBoundary(line, run.offsetAt(x - line.runX[index]).coerceIn(line.start, line.caretEnd), x)
    }

    /**
     * [offset], or the nearer end on screen of the character it is inside: a font that has no
     * glyph for a family draws its people one by one, and a click on the second of them is
     * still a click on one character.
     */
    private fun onBoundary(line: TextLine, offset: Int, x: Float): Int {
        if (Graphemes.isBoundary(text, offset)) return offset
        val before = max(Graphemes.floor(text, offset), line.start)
        val after = min(Graphemes.next(text, offset), line.caretEnd)
        return if (abs(caretX(line, after) - x) < abs(caretX(line, before) - x)) after else before
    }

    override fun selectionBoxes(start: Int, end: Int): FloatArray {
        if (end <= start) return NO_BOXES
        var boxes = NO_BOXES
        var count = 0
        fun add(left: Float, line: TextLine, right: Float) {
            if (count + 4 > boxes.size) boxes = boxes.copyOf(maxOf(8, boxes.size * 2))
            boxes[count++] = left
            boxes[count++] = line.top
            boxes[count++] = right - left
            boxes[count++] = line.height
        }
        for (line in lines) {
            if (line.end <= start || line.start >= end) continue
            val runs = line.runs
            // Runs are in the order they are drawn in: a stretch that ends where the next one
            // starts grows by it, so that text in one direction makes one box.
            var left = Float.NaN
            var right = Float.NaN
            for (i in runs.indices) {
                val run = runs[i]
                // The ellipsis stands for no characters of this text.
                if (run.text !== text) continue
                val from = max(start, run.start)
                val to = min(end, run.end)
                if (from >= to) continue
                // Within one run the characters of a range are one stretch, whichever way it reads.
                val a = line.runX[i] + run.caret(from)
                val b = line.runX[i] + run.caret(to)
                val runLeft = min(a, b)
                val runRight = max(a, b)
                if (!left.isNaN() && abs(runLeft - right) < JOIN) {
                    right = runRight
                    continue
                }
                if (!left.isNaN()) add(left, line, right)
                left = runLeft
                right = runRight
            }
            if (!left.isNaN()) add(left, line, right)
        }
        return if (count == boxes.size) boxes else boxes.copyOf(count)
    }

    /**
     * Where an underline goes on the line whose box starts at [lineTop], as [paint] draws the
     * text's own: its top from the layout's top in `x` and its thickness in `y`; `null` when
     * no line starts there.
     */
    internal fun underlineAt(lineTop: Float): Point? {
        for (line in lines) {
            if (line.top != lineTop) continue
            val thickness = metrics.lineThickness
            return Point(line.exactBaseline - thickness / 2f + metrics.underlineOffset, thickness)
        }
        return null
    }

    /** Writes the glyphs, and the lines under or through them, with the top-left corner at ([x], [y]). */
    internal fun paint(scene: Scene, x: Float, y: Float) {
        // All shadows first, so that the shadow of a line does not fall over the one above it.
        val shadow = shadow
        if (shadow != null && shadow.color.alpha != 0) {
            for (l in lines.indices) {
                val line = lines[l]
                val runs = line.runs
                for (i in runs.indices) {
                    if (runs[i].glyphs.isNotEmpty()) scene.glyphShadow(runs[i], x, y, line.runX[i], line.baseline, shadow)
                }
            }
        }
        for (l in lines.indices) {
            val line = lines[l]
            val runs = line.runs
            val paints = line.paints
            if (paints == null) {
                for (i in runs.indices) {
                    if (runs[i].glyphs.isNotEmpty()) scene.glyphs(runs[i], x, y, line.runX[i], line.baseline, color)
                }
            } else {
                paintStretches(scene, line, x, y, BACKGROUND)
                for (i in runs.indices) {
                    if (runs[i].glyphs.isEmpty()) continue
                    val paint = paints[i]
                    scene.glyphs(runs[i], x, y, line.runX[i], line.baseline, if (paint != null) paint.color else color)
                }
                paintStretches(scene, line, x, y, UNDERLINE)
                paintStretches(scene, line, x, y, STRIKETHROUGH)
            }
            val width = line.visibleWidth
            if (width <= 0f || !(underline || strikethrough)) continue
            val thickness = metrics.lineThickness
            val top = y + line.exactBaseline - thickness / 2f
            if (underline) scene.fill(x + line.visibleLeft, top + metrics.underlineOffset, width, thickness, fill)
            if (strikethrough) {
                val strike = metrics.strikeoutThickness
                // Where the leading counts twice, Skia's paragraphs draw it half the leading
                // higher; measured against them with Liberation Sans (see `leading`).
                val middle = y + line.exactBaseline - metrics.strikeoutOffset - line.leading / 2f
                scene.fill(x + line.visibleLeft, middle - strike / 2f, width, strike, fill)
            }
        }
    }

    /**
     * What runs of [line] have of their own besides a colour: the background ([what] is
     * [BACKGROUND]), an underline or a strikethrough. Runs next to each other that have the
     * same make one box, so that no seam shows where a stretch changes its font or colour, and
     * none goes on over the spaces a wrapped line ends with.
     */
    private fun paintStretches(scene: Scene, line: TextLine, x: Float, y: Float, what: Int) {
        val runs = line.runs
        val paints = line.paints ?: return
        // What counts of the line: the spaces that hang over are beyond one of these.
        val start = line.left
        val end = line.left + line.width
        var i = 0
        while (i < runs.size) {
            val paint = paints[i]
            val fill = if (paint == null) null else stretchFill(paint, what)
            if (fill == null) {
                i++
                continue
            }
            var last = i
            while (last + 1 < runs.size) {
                val next = paints[last + 1] ?: break
                if (stretchFill(next, what) != fill) break
                last++
            }
            val right = if (line.isRtl) line.runX[last] + runs[last].advance else min(line.runX[last] + runs[last].advance, max(end, line.runX[i]))
            val left = if (line.isRtl) max(line.runX[i], min(start, right)) else line.runX[i]
            i = last + 1
            if (right <= left) continue
            when (what) {
                BACKGROUND -> scene.fill(x + left, y + line.top, right - left, line.height, fill)
                UNDERLINE -> {
                    val thickness = metrics.lineThickness
                    scene.fill(x + left, y + line.exactBaseline - thickness / 2f + metrics.underlineOffset, right - left, thickness, fill)
                }
                else -> {
                    val strike = metrics.strikeoutThickness
                    val middle = y + line.exactBaseline - metrics.strikeoutOffset - line.leading / 2f
                    scene.fill(x + left, middle - strike / 2f, right - left, strike, fill)
                }
            }
        }
    }

    private fun stretchFill(paint: RunPaint, what: Int): Fill? = when (what) {
        BACKGROUND -> paint.background
        UNDERLINE -> if (paint.underline) paint.fill else null
        else -> if (paint.strikethrough) paint.fill else null
    }

    private companion object {
        const val BACKGROUND = 0
        const val UNDERLINE = 1
        const val STRIKETHROUGH = 2
    }
}

/**
 * A text shaped once, without regard to any width: its paragraphs (what hard line breaks
 * separate) as runs of glyphs. Laying it out at another width only breaks these into lines
 * again; the expensive part is kept.
 *
 * [text] is the very string the runs refer to. Layouts tell the text's runs from an ellipsis by
 * that reference, so a layout of an equal string made later has to use this one.
 */
internal class ShapedText(val text: String, val paragraphs: Array<ShapedParagraph>) {
    /** Width of the text with no line broken that does not have to be. */
    val maxIntrinsicWidth: Float

    private var widestWord = Float.NaN

    /**
     * Width of the longest stretch that cannot be broken: the narrowest the text can get. Found
     * when it is first asked for, which for most text is never.
     */
    val minIntrinsicWidth: Float
        get() {
            if (widestWord.isNaN()) {
                var widest = 0f
                for (paragraph in paragraphs) widest = max(widest, paragraph.widestWord())
                widestWord = widest
            }
            return widestWord
        }

    init {
        var widest = 0f
        for (paragraph in paragraphs) widest = max(widest, paragraph.advance)
        maxIntrinsicWidth = widest
    }
}

/** The part of a text between two hard line breaks, as glyph runs in the order of the text. */
internal class ShapedParagraph(
    val text: String,
    val start: Int,
    val end: Int,
    val runs: List<GlyphRun>,
    private val shaper: TextShaper,
    /** Whether the paragraph runs right to left ([TextDirection]). */
    val rtl: Boolean = false,
) {
    // Where a line can end at all, and how wide the text is up to there: the offset at which
    // each cluster starts, in the order of the text, and the sum of the widths of those before
    // it. A cluster that starts inside what a reader counts as one character (a font without a
    // glyph for a flag draws its two letters) has no entry: no line ends there, and no ellipsis
    // cuts it. Both end with an entry for the end of the paragraph. A label that fits on its line
    // is never asked for either, so they are made when a line is first measured or broken.
    private var clusterOffsets: IntArray? = null
    private var clusterWidths: FloatArray? = null

    private var breakOffsets: IntArray? = null

    /** Where a line may be broken, asked for only when one has to be. */
    private val breaks: IntArray
        get() = breakOffsets ?: shaper.lineBreaks(text, start, end).also { breakOffsets = it }

    /** Width of the whole paragraph on one line. */
    val advance: Float

    init {
        var sum = 0f
        for (i in runs.indices) sum += runs[i].advance
        advance = sum
    }

    private val offsets: IntArray
        get() {
            if (clusterOffsets == null) measureClusters()
            return clusterOffsets!!
        }

    private val widths: FloatArray
        get() {
            if (clusterWidths == null) measureClusters()
            return clusterWidths!!
        }

    private fun measureClusters() {
        var count = 1
        for (run in runs) count += run.glyphs.size
        val at = IntArray(count)
        val before = FloatArray(count)
        var n = 0
        var sum = 0f
        for (run in runs) {
            val clusters = run.clusters
            val glyphs = clusters.size
            if (run.isRtl) {
                var after = glyphs
                while (after > 0) {
                    var first = after - 1
                    while (first > 0 && clusters[first - 1] == clusters[first]) first--
                    if (n == 0 || Graphemes.isBoundary(text, clusters[first])) {
                        at[n] = clusters[first]
                        before[n++] = sum
                    }
                    sum += max(0f, run.x(after) - run.x(first))
                    after = first
                }
            } else {
                var first = 0
                while (first < glyphs) {
                    var after = first + 1
                    while (after < glyphs && clusters[after] == clusters[first]) after++
                    if (n == 0 || Graphemes.isBoundary(text, clusters[first])) {
                        at[n] = clusters[first]
                        before[n++] = sum
                    }
                    sum += max(0f, run.x(after) - run.x(first))
                    first = after
                }
            }
        }
        at[n] = end
        // The same number as [advance], which was added up run by run.
        before[n++] = advance
        clusterOffsets = if (n == count) at else at.copyOf(n)
        clusterWidths = if (n == count) before else before.copyOf(n)
    }

    /** The index of the last entry of [offsets] that is not after [offset]. */
    private fun boundary(offset: Int): Int {
        val offsets = offsets
        var low = 0
        var high = offsets.size - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (offsets[middle] <= offset) low = middle else high = middle - 1
        }
        return low
    }

    /** Width of the text of this paragraph before [offset]. */
    fun widthBefore(offset: Int): Float {
        if (offset <= start) return 0f
        if (offset >= end) return advance
        val offsets = offsets
        val widths = widths
        val index = boundary(offset)
        val from = offsets[index]
        if (from >= offset || index + 1 >= offsets.size) return widths[index]
        // Inside a cluster, a ligature for instance: its characters share the width evenly.
        return widths[index] + (widths[index + 1] - widths[index]) * (offset - from) / (offsets[index + 1] - from)
    }

    /** [to] without the spaces before it, which hang over the end of a line. */
    fun trimmed(from: Int, to: Int): Int {
        var result = to
        while (result > from && isBreakingSpace(text[result - 1])) result--
        return result
    }

    private fun visibleWidth(from: Int, to: Int): Float = widthBefore(trimmed(from, to)) - widthBefore(from)

    /**
     * Where a line that starts at [from] and is [maxWidth] wide ends: after as many words as
     * fit. A word that is too long for a line of its own is broken where the line is full.
     */
    fun fit(from: Int, maxWidth: Float): Int {
        if (from >= end) return end
        val limit = maxWidth + SLACK
        if (visibleWidth(from, end) <= limit) return end
        val breaks = breaks
        var next = 0
        while (next < breaks.size && breaks[next] <= from) next++
        var best = -1
        while (next < breaks.size && breaks[next] < end && visibleWidth(from, breaks[next]) <= limit) {
            best = breaks[next++]
        }
        val wordEnd = if (next < breaks.size) breaks[next] else end
        // An empty line takes what fits of a word, and one glyph even if that does not.
        if (best < 0) return max(fitClusters(from, maxWidth, wordEnd), offsets[boundary(from) + 1])
        // A word too long for any line is broken somewhere in any case. Then it starts on this
        // line if more than one glyph of it fits here, as in a Skia paragraph, and not on a
        // line of its own.
        if (visibleWidth(best, wordEnd) > limit) {
            val cut = fitClusters(from, maxWidth, wordEnd)
            if (boundary(cut) - boundary(best) > 1) return cut
        }
        return best
    }

    /** The furthest offset up to [until] at which the text from [from] is at most [maxWidth] wide. */
    fun fitClusters(from: Int, maxWidth: Float, until: Int = end): Int {
        val base = widthBefore(from)
        val offsets = offsets
        val widths = widths
        var index = boundary(from)
        var cut = from
        val limit = base + maxWidth + SLACK
        while (index + 1 < offsets.size && offsets[index + 1] <= until && widths[index + 1] <= limit) {
            index++
            cut = offsets[index]
        }
        return cut
    }

    /** Width of the widest stretch between two places where a line may break. */
    fun widestWord(): Float {
        var widest = 0f
        var from = start
        for (to in breaks) {
            if (to <= from || to >= end) continue
            widest = max(widest, visibleWidth(from, to))
            from = to
        }
        return max(widest, visibleWidth(from, end))
    }

    private companion object {
        /** Rounding in sums of advances must not push a text over the width it was measured at. */
        const val SLACK = 0.01f
    }
}

/**
 * Whether the first letter from [start] up to [end] is of a script written right to left, which
 * is how a paragraph with [TextDirection.Auto] finds its direction (rules P2 and P3 of the
 * Unicode bidirectional algorithm, without the isolates): digits, punctuation, spaces and
 * emoji say nothing, and a paragraph without a letter runs left to right.
 */
internal fun startsRightToLeft(text: String, start: Int, end: Int): Boolean {
    var i = start
    while (i < end) {
        val char = text[i]
        val code = char.code
        when {
            // The marks that exist to say it without a letter.
            code == 0x200F || code == 0x061C -> return true
            code == 0x200E -> return false
            char.isHighSurrogate() && i + 1 < end && text[i + 1].isLowSurrogate() -> {
                val point = 0x10000 + ((code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00)
                // The old scripts of the Near East, and Adlam and the Arabic mathematical letters.
                if (point in 0x10800..0x10FFF || point in 0x1E800..0x1EFFF) return true
                // Pictures and symbols have no direction; the other planes hold letters.
                if (point !in 0x1F000..0x1FBFF && point < 0xE0000) return false
                i++
            }
            // Hebrew, Arabic, Syriac, Thaana, N'Ko and their neighbours, and the presentation forms.
            char.isLetter() -> return code in 0x0590..0x08FF || code in 0xFB1D..0xFDFF || code in 0xFE70..0xFEFC
        }
        i++
    }
    return false
}

/** Whether a line can end after [char] with it hanging over: a space, but not a non-breaking one. */
private fun isBreakingSpace(char: Char): Boolean =
    char == ' ' || char == '\t' || char == '　' || char == ' ' || char == ' ' ||
        (char in ' '..' ' && char != ' ')

/**
 * Lays text out with the two platform layers below it: a [FontSystem] and a [TextShaper]. What
 * a platform does is find fonts and turn characters into glyphs. Everything about lines is done
 * here, the same for all: breaking them at a width, the order of right-to-left runs, alignment,
 * `maxLines`, the ellipsis, and where the caret is.
 *
 * A text is shaped once and kept, so measuring it at one width and painting it at another
 * shapes it only the first time.
 */
@ExperimentalKpuiApi
class ShapedTextSystem(private val fonts: FontSystem, private val shaper: TextShaper) : TextSystem {
    // [faces] are the fonts of a text whose stretches differ ([StyleRun]): the end of each
    // stretch and its font's number, in turns.
    // [direction] is kept apart from the fonts, since the same letters make other runs in a
    // paragraph that runs the other way.
    private data class Key(
        var text: String,
        var font: FontId,
        var size: Float,
        var faces: List<Int>? = null,
        var direction: TextDirection = TextDirection.Ltr,
        var tabularNums: Boolean = false,
    )

    // The one key that changes: what a shaped text is looked up with. Most texts that are laid
    // out were shaped before, at another width or in a row that scrolled out of sight, and
    // those make no key; the keys in the maps are made when a text is stored and stay as they are.
    private val asked = Key("", FontId(0), 0f)

    // The lines of the layout that is being made and the runs of the line that is: lists kept
    // for the next one, since a layout keeps both as arrays of their own.
    private val lineScratch = ArrayList<TextLine>()
    private val pieceScratch = ArrayList<GlyphRun>()

    // Two generations: when the newer one is full, the older one is dropped. What is still in
    // use moves over as it is asked for.
    private var recent = HashMap<Key, ShapedText>()
    private var older = HashMap<Key, ShapedText>()
    private val ellipses = HashMap<Key, GlyphRun>()

    // The digits of a font at a size, for [TextStyle.tabularNums].
    private val figures = HashMap<Pair<FontId, Float>, Figures>()

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout =
        layoutStyled(text, style, null, maxWidth, maxLines, ellipsis)

    override fun layout(
        text: String,
        style: TextStyle,
        runs: List<StyleRun>,
        maxWidth: Float,
        maxLines: Int,
        ellipsis: Boolean,
    ): TextLayout = layoutStyled(text, style, runs.takeIf { it.isNotEmpty() }, maxWidth, maxLines, ellipsis)

    private fun layoutStyled(
        text: String,
        style: TextStyle,
        styles: List<StyleRun>?,
        maxWidth: Float,
        maxLines: Int,
        ellipsis: Boolean,
    ): TextLayout {
        val font = fonts.font(style.fontFamily, style.fontWeight, style.italic)
        val metrics = fonts.metrics(font, style.fontSize)
        val shaped = shape(text, font, style.fontSize, if (styles == null) null else faces(styles, font), style.direction, style.tabularNums)
        // One for every style that draws its stretch differently, made when a line first needs it.
        val paints = if (styles == null) null else arrayOfNulls<RunPaint>(styles.size)
        val bounded = maxWidth.isFinite()
        val paragraphs = shaped.paragraphs
        val lines = lineScratch
        lines.clear()
        var top = 0f
        // A width moves lines that are centred, at the right or run from the right, and decides
        // where an ellipsis goes; every other line is the same at any width it fits in.
        var widthFree = !bounded && style.align == TextAlign.Start

        outer@ for (index in paragraphs.indices) {
            val paragraph = paragraphs[index]
            var from = paragraph.start
            while (true) {
                val isLast = lines.size + 1 >= maxLines
                var to = if (bounded) paragraph.fit(from, maxWidth) else paragraph.end
                var dots: GlyphRun? = null
                if (isLast && ellipsis && (to < paragraph.end || index + 1 < paragraphs.size)) {
                    // Text is left over: as much as fits next to the ellipsis, wherever that ends.
                    // At any width too, where only a hard break leaves text over: a text that
                    // is measured that way asks for the room its ellipsis takes.
                    val run = ellipsis(font, style.fontSize, paragraph.rtl)
                    to = paragraph.trimmed(from, paragraph.fitClusters(from, maxWidth - run.advance))
                    dots = run
                }
                if (paragraph.rtl || dots != null) widthFree = false
                val line = line(paragraph, from, to, dots, top, style, font, metrics, maxWidth, styles, paints)
                lines.add(line)
                top += line.height
                if (isLast) break@outer
                if (to >= paragraph.end) break
                from = to
            }
        }
        // The string the runs were shaped from, which an equal one from the cache is not: a
        // field's value after a backspace is new, its shape from when it was typed. With the
        // other string the caret found no runs and went to the start of the line.
        val layout = ShapedTextLayout(
            shaped.text, shaped, lines.toTypedArray(), style.color, style.underline, style.strikethrough, metrics,
            style.shadow,
        )
        lines.clear()
        layout.widthFree = widthFree
        return layout
    }

    private fun line(
        paragraph: ShapedParagraph,
        from: Int,
        to: Int,
        dots: GlyphRun?,
        top: Float,
        style: TextStyle,
        font: FontId,
        metrics: FontMetrics,
        maxWidth: Float,
        styles: List<StyleRun>?,
        paints: Array<RunPaint?>?,
    ): TextLine {
        val rtl = paragraph.rtl
        val visibleEnd = paragraph.trimmed(from, to)
        val pieces = pieceScratch
        pieces.clear()
        val shapedRuns = paragraph.runs
        for (r in shapedRuns.indices) {
            val run = shapedRuns[r]
            if (run.end <= from || run.start >= to) continue
            var piece = run.slice(from, to)
            var spaces: GlyphRun? = null
            // The spaces a line ends with belong to the paragraph, not to the words before
            // them (rule L1 of the bidirectional algorithm): after a word that reads the other
            // way they still go to the end the paragraph runs towards. The shaper could not
            // know where lines would end.
            if (piece.end > visibleEnd && piece.isRtl != rtl) {
                spaces = (if (piece.start >= visibleEnd) piece else piece.slice(visibleEnd, piece.end)).atLevel(if (rtl) 1 else 0)
                if (piece.start >= visibleEnd) {
                    pieces.add(spaces)
                    continue
                }
                piece = piece.slice(piece.start, visibleEnd)
            }
            if (styles == null) pieces.add(piece) else splitAtStyles(piece, styles, pieces)
            if (spaces != null) pieces.add(spaces)
        }
        if (dots != null) pieces.add(dots)
        val runs = pieces.toTypedArray()
        pieces.clear()
        reorder(runs)
        var runPaints: Array<RunPaint?>? = null
        if (styles != null && paints != null) {
            for (i in runs.indices) {
                // The ellipsis looks as the text does.
                if (runs[i].text !== paragraph.text) continue
                val paint = paint(styles, paints, styleAt(styles, runs[i].start), style) ?: continue
                if (runPaints == null) runPaints = arrayOfNulls(runs.size)
                runPaints[i] = paint
            }
        }

        // Without glyphs a line is as tall as one in the font the text starts with.
        var ascent = if (runs.isEmpty()) ascent(metrics, style) else 0f
        var descent = if (runs.isEmpty()) descent(metrics, style) else 0f
        // Of the font the text starts with only: a fallback's (Samsung's has one) leaves lines alone.
        val leading = leading(metrics, style)
        val runX = FloatArray(runs.size)
        var x = 0f
        for (i in runs.indices) {
            val run = runs[i]
            runX[i] = x
            x += run.advance
            val own = if (run.font == font) metrics else fonts.metrics(run.font, run.size)
            ascent = max(ascent, ascent(own, style))
            descent = max(descent, descent(own, style))
        }

        val visible = paragraph.widthBefore(visibleEnd) - paragraph.widthBefore(from) + (dots?.advance ?: 0f)
        // A line broken for its width takes its trailing spaces along, where no caret goes.
        val wrapped = dots != null || to < paragraph.end
        // Where the line was broken, the spaces before the break hang over its end. Where the
        // paragraph ends they were put there on purpose: an indentation, the space between two
        // texts in a row, what was just typed in a field. They take room, as in Compose, but no
        // more than the line was given, so that they never make a text wrap or overflow.
        val width = when {
            wrapped || visibleEnd == to -> visible
            else -> max(visible, min(paragraph.widthBefore(to) - paragraph.widthBefore(from), maxWidth))
        }
        // Where what is seen of the line begins. A paragraph starts at the left, or at the
        // right if it runs right to left; there the spaces that end the line are on its left,
        // those that count ([width]) and those that hang over.
        val atRight = style.align == if (rtl) TextAlign.Start else TextAlign.End
        val visibleLeft = when {
            !maxWidth.isFinite() -> if (rtl) width - visible else 0f
            style.align == TextAlign.Center -> (maxWidth - visible) / 2f
            atRight -> maxWidth - visible
            else -> 0f
        }
        val left = if (rtl) visibleLeft - (width - visible) else visibleLeft
        // In a line from the right the spaces it ends with are at its left, and what is seen
        // starts behind them.
        val first = when {
            !rtl -> visibleLeft
            // Against the right edge or the middle: as far from it as the runs are wide.
            maxWidth.isFinite() && (atRight || style.align == TextAlign.Center) -> visibleLeft + visible - x
            // From the left edge: behind the spaces by their own widths, so that what is seen
            // starts at the edge exactly. The line's width less what is seen is the difference
            // of two sums over the paragraph and a little off, and a little decides which way
            // a glyph on the edge of a quarter of a pixel is rounded.
            maxWidth.isFinite() -> -hanging(runs, visibleEnd, paragraph.text)
            // Without a width every space counts, and the line starts with them.
            else -> 0f
        }
        if (first != 0f) for (i in runX.indices) runX[i] += first
        val height = floor(ascent + descent + leading + 0.5f)
        return TextLine(
            start = from,
            end = to,
            top = top,
            // Whole pixels, as Skia's paragraphs have them, which is what the layouts of the
            // other platform look like too: text stays as sharp on the second line as on the first.
            height = height,
            baseline = top + floor(ascent + leading + 0.5f),
            left = left,
            width = width,
            runs = runs,
            runX = runX,
            caretEnd = if (wrapped) visibleEnd else to,
            exactBaseline = top + height - descent,
            visibleWidth = visible,
            leading = leading,
            paints = runPaints,
            isRtl = rtl,
        )
    }

    /** How wide the spaces are that end a line from the right, from [visibleEnd] on: the glyphs at its left end. */
    private fun hanging(runs: Array<GlyphRun>, visibleEnd: Int, text: String): Float {
        var width = 0f
        for (run in runs) {
            // The ellipsis is seen, and so is every run that ends before the spaces.
            if (run.text !== text || run.end <= visibleEnd) continue
            if (run.start >= visibleEnd) {
                width += run.advance
                continue
            }
            // A run that goes on into the spaces has them as its first glyphs.
            var seen = 0
            while (seen < run.glyphs.size && run.clusters[seen] >= visibleEnd) seen++
            width += run.x(seen)
        }
        return width
    }

    /** The index of the one of [styles] that the character at [offset] is in. */
    private fun styleAt(styles: List<StyleRun>, offset: Int): Int {
        var index = 0
        while (index + 1 < styles.size && styles[index].end <= offset) index++
        return index
    }

    /**
     * Adds [run] to [into], cut where one of [styles] ends inside it: the shaper starts a new
     * run only where the font or the direction changes, and a stretch can differ in its colour
     * alone. A ligature across such a place stays whole, with the stretch it starts in.
     */
    private fun splitAtStyles(run: GlyphRun, styles: List<StyleRun>, into: ArrayList<GlyphRun>) {
        var from = run.start
        var index = styleAt(styles, from)
        while (from < run.end) {
            // The last style goes on to the end of the text, whatever it says.
            val to = if (index < styles.size - 1) min(styles[index].end, run.end) else run.end
            if (to > from) {
                into.add(if (from == run.start && to == run.end) run else run.slice(from, to))
                from = to
            }
            index++
        }
    }

    /** How a run in the style at [index] is drawn, or `null` if it is drawn as all of the text. */
    private fun paint(styles: List<StyleRun>, paints: Array<RunPaint?>, index: Int, style: TextStyle): RunPaint? {
        paints[index]?.let { return it }
        val run = styles[index]
        val underline = run.style.underline && !style.underline
        val strikethrough = run.style.strikethrough && !style.strikethrough
        if (run.style.color == style.color && !underline && !strikethrough && run.background == null) return null
        return RunPaint(run.style.color, underline, strikethrough, run.background).also { paints[index] = it }
    }

    /**
     * The font each stretch of a text with [styles] starts from, as the end of the stretch and
     * the font's number in turns, or `null` if all of it is in [font].
     */
    private fun faces(styles: List<StyleRun>, font: FontId): List<Int>? {
        var differs = false
        val result = ArrayList<Int>(styles.size * 2)
        for (run in styles) {
            val face = fonts.font(run.style.fontFamily, run.style.fontWeight, run.style.italic)
            if (face != font) differs = true
            addFace(result, run.end, face)
        }
        return if (differs) result else null
    }

    private fun addFace(into: ArrayList<Int>, end: Int, font: FontId) {
        val size = into.size
        if (size >= 2 && into[size - 1] == font.value) into[size - 2] = end else {
            into.add(end)
            into.add(font.value)
        }
    }

    /** Distance from the top of a line to its baseline for [metrics]: half the leading is above it. */
    private fun ascent(metrics: FontMetrics, style: TextStyle): Float {
        val natural = metrics.ascent + metrics.leading / 2f
        return natural * heightScale(metrics, style)
    }

    /**
     * What a line gets on top of [ascent] and [descent]: the leading once more, as Skia's
     * paragraphs count it, above the text. Most UI fonts have none (Noto, Inter, Segoe UI,
     * Roboto); Helvetica Neue and Arial have some, and there lines were a pixel shorter than
     * Skia's. A line height given in the style replaces the font's leading.
     */
    private fun leading(metrics: FontMetrics, style: TextStyle): Float = if (style.lineHeight == null) metrics.leading else 0f

    private fun descent(metrics: FontMetrics, style: TextStyle): Float {
        val natural = metrics.descent + metrics.leading / 2f
        return natural * heightScale(metrics, style)
    }

    /** A line height given as a multiple of the font size stretches what is above and below alike. */
    private fun heightScale(metrics: FontMetrics, style: TextStyle): Float {
        val multiplier = style.lineHeight ?: return 1f
        val natural = metrics.ascent + metrics.descent + metrics.leading
        return if (natural > 0f) multiplier * style.fontSize / natural else 1f
    }

    /**
     * Puts the runs of a line, given in the order of the text, into the order they are read
     * in: rule L2 of the Unicode bidirectional algorithm. From the highest level down to the
     * lowest odd one, every stretch of runs at that level or above is reversed.
     */
    private fun reorder(runs: Array<GlyphRun>) {
        if (runs.size < 2) return
        var highest = 0
        var lowestOdd = Int.MAX_VALUE
        for (run in runs) {
            if (run.level > highest) highest = run.level
            if (run.isRtl && run.level < lowestOdd) lowestOdd = run.level
        }
        if (lowestOdd == Int.MAX_VALUE) return
        for (level in highest downTo lowestOdd) {
            var i = 0
            while (i < runs.size) {
                if (runs[i].level < level) {
                    i++
                    continue
                }
                var end = i
                while (end + 1 < runs.size && runs[end + 1].level >= level) end++
                var a = i
                var b = end
                while (a < b) {
                    val swapped = runs[a]
                    runs[a++] = runs[b]
                    runs[b--] = swapped
                }
                i = end + 1
            }
        }
    }

    /** The ellipsis, which ends a line on the side its paragraph runs towards: at the level of the paragraph. */
    private fun ellipsis(font: FontId, size: Float, rtl: Boolean): GlyphRun {
        val direction = if (rtl) TextDirection.Rtl else TextDirection.Ltr
        return ellipses.getOrPut(Key(ELLIPSIS, font, size, null, direction)) {
            val run = shaper.shape(ELLIPSIS, 0, ELLIPSIS.length, fontRuns(ELLIPSIS, 0, ELLIPSIS.length, font), size).firstOrNull()
                ?: GlyphRun(ELLIPSIS, 0, ELLIPSIS.length, font, size, 0, IntArray(0), FloatArray(0), IntArray(0), 0f)
            run.atLevel(if (rtl) 1 else 0)
        }
    }

    private fun shape(
        text: String, font: FontId, size: Float, faces: List<Int>?, direction: TextDirection, tabularNums: Boolean,
    ): ShapedText {
        val lookup = asked
        lookup.text = text
        lookup.font = font
        lookup.size = size
        lookup.faces = faces
        lookup.direction = direction
        lookup.tabularNums = tabularNums
        val known = recent[lookup]
        // The key that is kept holds neither the text nor the fonts' list of the last question.
        lookup.text = ""
        lookup.faces = null
        if (known != null) return known
        val key = Key(text, font, size, faces, direction, tabularNums)
        val shaped = older[key] ?: ShapedText(text, paragraphs(text, font, size, faces, direction, tabularNums))
        if (recent.size >= GENERATION) {
            val dropped = older
            older = recent
            dropped.clear()
            recent = dropped
        }
        recent[key] = shaped
        return shaped
    }

    private fun paragraphs(
        text: String,
        font: FontId,
        size: Float,
        faces: List<Int>?,
        direction: TextDirection,
        tabularNums: Boolean,
    ): Array<ShapedParagraph> {
        val result = ArrayList<ShapedParagraph>(1)
        var start = 0
        while (true) {
            val newline = text.indexOf('\n', start)
            val next = if (newline < 0) text.length else newline
            // A carriage return before the line feed belongs to the break, not to the line.
            val end = if (newline > start && text[newline - 1] == '\r') newline - 1 else next
            val rtl = when (direction) {
                TextDirection.Ltr -> false
                TextDirection.Rtl -> true
                TextDirection.Auto -> startsRightToLeft(text, start, end)
            }
            val tab = text.indexOf('\t', start)
            val runs = if (tab < 0 || tab >= end) shapePart(text, start, end, font, size, faces, rtl, tabularNums)
            else shapeWithTabs(text, start, end, font, size, faces, rtl, tabularNums)
            result.add(ShapedParagraph(text, start, end, runs, shaper, rtl))
            if (newline < 0) break
            start = newline + 1
        }
        return result.toTypedArray()
    }

    // The characters from start up to end, which have no tab among them, in the fonts that have them.
    private fun shapePart(
        text: String, start: Int, end: Int, font: FontId, size: Float, faces: List<Int>?, rtl: Boolean, tabularNums: Boolean,
    ): List<GlyphRun> {
        if (end <= start) return emptyList()
        val fontRuns = if (faces == null) fontRuns(text, start, end, font) else fontRuns(text, start, end, font, faces)
        val even = if (tabularNums) shapeEvenly(text, start, end, fontRuns, size, rtl) else null
        return even
            // A shaper from before paragraphs had a direction has only the first of the two.
            ?: if (rtl) shaper.shape(text, start, end, fontRuns, size, rtl = true) else shaper.shape(text, start, end, fontRuns, size)
    }

    /**
     * A paragraph with tabs, for which fonts have no glyph but the box of a missing one. A tab is
     * a gap up to the next multiple of [TAB_SPACES] spaces from where the paragraph starts, as in
     * a browser, so that columns stand below each other from one line to the next. On a line that
     * the paragraph was wrapped into the gaps stay as they are. The parts between tabs are shaped
     * each for itself: neither letters nor directions reach across one.
     */
    private fun shapeWithTabs(
        text: String, start: Int, end: Int, font: FontId, size: Float, faces: List<Int>?, rtl: Boolean, tabularNums: Boolean,
    ): List<GlyphRun> {
        val space = shaper.shape(" ", 0, 1, fontRuns(" ", 0, 1, font), size).firstOrNull()
        if (space == null || space.advance <= 0f) return shapePart(text, start, end, font, size, faces, rtl, tabularNums)
        val stop = space.advance * TAB_SPACES
        val runs = ArrayList<GlyphRun>()
        var x = 0f
        var at = start
        while (at < end) {
            if (text[at] != '\t') {
                val tab = text.indexOf('\t', at)
                val next = if (tab < 0 || tab > end) end else tab
                for (run in shapePart(text, at, next, font, size, faces, rtl, tabularNums)) {
                    runs.add(run)
                    x += run.advance
                }
                at = next
                continue
            }
            var next = (floor(x / stop) + 1f) * stop
            // A gap that nobody would see is none.
            if (next - x < space.advance / 2f) next += stop
            runs.add(
                GlyphRun(
                    text, at, at + 1, space.font, size, if (rtl) 1 else 0,
                    space.glyphs, space.positions, IntArray(space.glyphs.size) { _ -> at }, next - x,
                ),
            )
            x = next
            at++
        }
        return runs
    }

    /**
     * [text] shaped so that no digit moves anything ([TextStyle.tabularNums]), or `null` where
     * the font does not draw each digit by itself. All of them are shaped as zeros, each gets a
     * room as wide as the font's widest digit, and the digit that is really there goes into the
     * middle of it. A pair that a font sets closer together (a 7 and a full stop) would
     * otherwise still shift the rest. Done here and not by the font's own `tnum` figures: it is
     * the same on every platform, and works in a font that has none.
     */
    private fun shapeEvenly(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun>? {
        var any = false
        for (i in start until end) if (text[i] in '0'..'9') { any = true; break }
        if (!any) return null
        val zeros = buildString(text.length) { for (char in text) append(if (char in '0'..'9') '0' else char) }
        val runs = if (rtl) shaper.shape(zeros, start, end, fonts, size, rtl = true) else shaper.shape(zeros, start, end, fonts, size)
        return runs.map { withDigits(it, text, fonts) ?: return null }
    }

    /** [run], shaped with zeros from [fonts], with the digits of [text]; `null` where one is not a glyph of its own. */
    private fun withDigits(run: GlyphRun, text: String, fonts: List<FontRun>): GlyphRun? {
        val count = run.glyphs.size
        val glyphs = run.glyphs.copyOf()
        val positions = run.positions.copyOf()
        var digits: Figures? = null
        // How far what comes next has moved.
        var shift = 0f
        for (i in 0 until count) {
            positions[2 * i] += shift
            val offset = run.clusters[i]
            val digit = text[offset] - '0'
            if (digit !in 0..9) continue
            // The font that was asked for, which on Android is not the one the glyphs are from.
            val known = digits ?: (figures((fonts.firstOrNull { it.end > offset } ?: return null).font, run.size) ?: return null).also { digits = it }
            if (known.font != run.font) return null
            val before = if (i > 0) run.clusters[i - 1] else -1
            val after = if (i + 1 < count) run.clusters[i + 1] else -1
            // An accent on it, or a glyph for it and its neighbour: the cluster is not the digit alone.
            if (before == offset || after == offset || (!run.isRtl && (if (after < 0) run.end else after) != offset + 1)) return null
            glyphs[i] = known.glyphs[digit]
            positions[2 * i] += (known.room - known.widths[digit]) / 2f
            shift += known.room - known.widths[0]
        }
        return GlyphRun(text, run.start, run.end, run.font, run.size, run.level, glyphs, positions, run.clusters, run.advance + shift)
    }

    /** The digits of a font at a size, each by itself: its glyph in [font], its width, and the width of the widest. */
    private class Figures(val font: FontId, val glyphs: IntArray, val widths: FloatArray, val room: Float)

    private fun figures(font: FontId, size: Float): Figures? {
        // An animated size asks for new ones with every frame.
        if (figures.size >= MAX_FIGURES) figures.clear()
        return figures.getOrPut(font to size) {
            val glyphs = IntArray(10)
            val widths = FloatArray(10)
            var drawn = font
            for (i in 0..9) {
                val run = shaper.shape(DIGITS, i, i + 1, listOf(FontRun(i + 1, font)), size).singleOrNull() ?: return null
                if (run.glyphs.size != 1 || (i > 0 && run.font != drawn)) return null
                drawn = run.font
                glyphs[i] = run.glyphs[0]
                widths[i] = run.advance
            }
            Figures(drawn, glyphs, widths, widths.max())
        }
    }

    /**
     * Which font each character from [start] up to [end] comes from: [font] wherever it has a
     * glyph, and otherwise a face the font system finds for the character. So a word in a
     * script the font lacks comes from another font, and the space after it from this one again.
     */
    private fun fontRuns(text: String, start: Int, end: Int, font: FontId): List<FontRun> {
        var runs: ArrayList<FontRun>? = null
        var current = font
        var i = start
        while (i < end) {
            val first = text[i]
            val pair = first.isHighSurrogate() && i + 1 < end && text[i + 1].isLowSurrogate()
            val codePoint = when {
                pair -> 0x10000 + ((first.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00)
                else -> first.code
            }
            val wanted = when {
                // What joins on to the character before it comes from the same font, or an
                // accent would not sit on its letter and an emoji sequence would fall apart.
                i > start && joins(first, codePoint) -> current
                // A variation selector asks for the coloured picture of a character that the
                // text's own font draws as a sign: "❤️" beside "😀".
                (i + if (pair) 2 else 1).let { it < end && text[it] == COLOURED } ->
                    fonts.emoji(font, codePoint) ?: if (fonts.covers(font, codePoint)) font else fonts.fallback(font, codePoint) ?: font
                fonts.covers(font, codePoint) -> font
                current != font && fonts.covers(current, codePoint) -> current
                else -> fonts.fallback(font, codePoint) ?: font
            }
            if (wanted != current) {
                if (i > start) {
                    if (runs == null) runs = ArrayList()
                    runs.add(FontRun(i, current))
                }
                current = wanted
            }
            i += if (pair) 2 else 1
        }
        if (runs == null) return listOf(FontRun(end, current))
        runs.add(FontRun(end, current))
        return runs
    }

    /**
     * [fontRuns] for a text whose stretches start from different fonts ([faces], see [Key]):
     * each stretch from its own font, with stand-ins found for it alone.
     */
    private fun fontRuns(text: String, start: Int, end: Int, font: FontId, faces: List<Int>): List<FontRun> {
        val result = ArrayList<FontRun>()
        var from = start
        var i = 0
        while (i < faces.size && from < end) {
            val to = min(faces[i], end)
            if (to > from) {
                addFontRuns(result, fontRuns(text, from, to, FontId(faces[i + 1])))
                from = to
            }
            i += 2
        }
        // Past the last stretch the styles name: the text's own font.
        if (from < end) addFontRuns(result, fontRuns(text, from, end, font))
        return result
    }

    private fun addFontRuns(into: ArrayList<FontRun>, runs: List<FontRun>) {
        for (run in runs) {
            // One run where two stretches meet in the same font: letters join across it.
            if (into.isNotEmpty() && into[into.size - 1].font == run.font) into[into.size - 1] = run else into.add(run)
        }
    }

    /** Combining marks, the joiner of emoji sequences, variation selectors and skin tones. */
    private fun joins(char: Char, codePoint: Int): Boolean {
        if (codePoint == 0x200D || codePoint in 0xFE00..0xFE0F || codePoint in 0x1F3FB..0x1F3FF) return true
        if (codePoint in 0xE0100..0xE01EF) return true
        if (codePoint > 0xFFFF) return false
        val category = char.category
        return category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK ||
            category == CharCategory.ENCLOSING_MARK
    }

    private companion object {
        const val ELLIPSIS = "…"
        const val DIGITS = "0123456789"

        /** U+FE0F: the character before it is meant as an emoji. */
        const val COLOURED = '\uFE0F'

        /** How many spaces apart tabs stop, as in a browser and a terminal. */
        const val TAB_SPACES = 8

        /** How many fonts and sizes [figures] knows before it starts over. */
        const val MAX_FIGURES = 64

        /** How many shaped texts one generation holds. */
        const val GENERATION = 2048
    }
}
