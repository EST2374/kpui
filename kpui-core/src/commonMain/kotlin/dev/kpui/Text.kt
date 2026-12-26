package dev.kpui

import kotlin.math.abs
import kotlin.math.min

/**
 * Shapes and measures text. [ShapedTextSystem] is the one for the desktop and for Android from
 * version 12 on; older Android versions have one around `StaticLayout`.
 */
@ExperimentalKpuiApi
interface TextSystem {
    /**
     * Lays [text] out at [maxWidth] (use [Float.POSITIVE_INFINITY] for a single unwrapped line).
     * With [ellipsis], text that exceeds [maxLines] is cut off with "…".
     */
    fun layout(
        text: String,
        style: TextStyle,
        maxWidth: Float = Float.POSITIVE_INFINITY,
        maxLines: Int = Int.MAX_VALUE,
        ellipsis: Boolean = false,
    ): TextLayout

    /**
     * Lays out a [text] whose stretches look different ([runs], which cover it from start to
     * end): shaped, broken into lines and aligned as one text, so a word is not broken because
     * it is bold, and letters join across a change of colour. A text system that knows one
     * look per text lays it all out in [style], which this default does.
     */
    fun layout(
        text: String,
        style: TextStyle,
        runs: List<StyleRun>,
        maxWidth: Float = Float.POSITIVE_INFINITY,
        maxLines: Int = Int.MAX_VALUE,
        ellipsis: Boolean = false,
    ): TextLayout = layout(text, style, maxWidth, maxLines, ellipsis)
}

/**
 * Where a text caret stands: before the character at [offset].
 *
 * Where text changes direction, one offset is at two places on screen. In "abc אבג", offset 4
 * is after "abc " (where the Latin ends, at the left end of the Hebrew word) and before "א" (at
 * the right end of the word, where it starts). [upstream] picks the first: the caret goes with
 * the text before it. At the start of a line it means the start of the line in the direction
 * the paragraph runs, the left edge, whatever character comes first. Everywhere else both
 * sides are the same place, and [upstream] makes no difference.
 */
data class Caret(val offset: Int, val upstream: Boolean = false)

/** Immutable, platform-specific result of a text layout; painted through the scene. */
interface TextLayout {
    val text: String

    /** Width of the widest line. */
    val width: Float
    val height: Float

    /** Width of the longest unbreakable run, i.e. the narrowest the text can get. */
    val minIntrinsicWidth: Float

    /**
     * Where the glyphs of the first line stand, from the top of the layout: what
     * [Align.Baseline] lines up. A layout that cannot tell gives its bottom edge.
     */
    val firstBaseline: Float get() = height

    /** Width of the text on a single line. */
    val maxIntrinsicWidth: Float
    val lineCount: Int

    /** Horizontal position of the caret before the character at [offset], on the first line. */
    fun caretX(offset: Int): Float

    /** Character offset closest to the given point. */
    fun offsetAt(x: Float, y: Float): Int

    /** Horizontal position of [caret], on the side of a change of direction it says. */
    fun caretX(caret: Caret): Float = caretX(caret.offset)

    /** The caret closest to the given point, with the side of the text it was put next to. */
    fun caretAt(x: Float, y: Float): Caret = Caret(offsetAt(x, y))

    /**
     * The index of the line [caret] is on, from 0 at the top. Where a line was wrapped, its end
     * and the start of the next line are the same offset: an [upstream][Caret.upstream] caret
     * there is on the line before. This default knows one line only, as do the next four.
     */
    fun lineAt(caret: Caret): Int = 0

    /** The first character of line [line]. */
    fun lineStart(line: Int): Int = 0

    /**
     * The last offset a caret can have on line [line]: before its line break, or before the
     * spaces a wrapped line ends with, which hang over its edge.
     */
    fun lineEnd(line: Int): Int = text.length

    /** The top edge of line [line], from the top of the layout. */
    fun lineTop(line: Int): Float = 0f

    /** The height of line [line]. */
    fun lineHeight(line: Int): Float = height

    /**
     * Where [caret] goes when it moves one character to the right, or to the left, on screen.
     * In a word that runs right to left that is backwards through the text. This default knows
     * no directions and steps through the text, over what a reader counts as one character
     * ([Graphemes]): a letter with its accents, an emoji of several code points.
     */
    fun moveCaret(caret: Caret, rightward: Boolean): Caret =
        Caret(if (rightward) Graphemes.next(text, caret.offset) else Graphemes.previous(text, caret.offset))

    /**
     * The boxes that cover the characters from [start] up to [end], to draw a selection behind:
     * four numbers each (left, top, width, height), from the top-left corner of the layout.
     *
     * Where text changes direction, characters that follow each other in the text are not next
     * to each other on screen, and one range is several stretches: in "abc אבג", the range from
     * "c" to the first Hebrew letter is "c" at the left end of the Hebrew word and "א" at its
     * right end. A layout that knows its runs returns one box per stretch and line. This default
     * knows only carets and returns one box from caret to caret, over the whole height.
     */
    fun selectionBoxes(start: Int, end: Int): FloatArray {
        if (end <= start) return FloatArray(0)
        val from = caretX(start)
        val to = caretX(end)
        return floatArrayOf(min(from, to), 0f, abs(to - from), height)
    }
}

/**
 * Remembers layouts across frames. A view that renders again builds new elements, but most of
 * its text does not change, so a layout is kept as long as it was requested in the current or
 * the previous frame. Elements that stay keep their layouts themselves and ask for nothing;
 * when their view does render again, they hand them back with [remember] first.
 */
@ExperimentalKpuiApi
class TextLayoutCache(private val system: TextSystem) : TextSystem {
    private data class Key(
        var text: String, var style: TextStyle, var maxWidth: Float, var maxLines: Int, var ellipsis: Boolean,
        var runs: List<StyleRun>? = null, val ownSize: Boolean = false,
    )

    // The one key that changes: what a layout is looked up with. Most questions were asked in
    // this frame before (a text is measured more than once), and those make no key at all;
    // the keys in the maps are made when an answer is stored and stay as they are.
    private val asked = Key("", TextStyle(), 0f, 0, false)

    private fun asked(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean, runs: List<StyleRun>?): Key {
        val key = asked
        key.text = text
        key.style = style
        key.maxWidth = maxWidth
        key.maxLines = maxLines
        key.ellipsis = ellipsis
        key.runs = runs
        return key
    }

    private var current = HashMap<Key, TextLayout>()
    private var previous = HashMap<Key, TextLayout>()

    /** What every text size is passed through before shaping; see [SystemAppearance.fontScale]. */
    var fontScale: FontScale = FontScale.Unscaled
        private set

    // Set from a change of the scale to the end of that frame. Elements hand back the layouts
    // they kept then, which were made at the old scale.
    private var rescaled = false

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
        current[asked(text, style, maxWidth, maxLines, ellipsis, null)]?.let { return it }
        val key = Key(text, style, maxWidth, maxLines, ellipsis)
        val layout = previous[key] ?: system.layout(text, scaled(style), maxWidth, maxLines, ellipsis)
        current[key] = layout
        return layout
    }

    override fun layout(
        text: String,
        style: TextStyle,
        runs: List<StyleRun>,
        maxWidth: Float,
        maxLines: Int,
        ellipsis: Boolean,
    ): TextLayout {
        if (runs.isEmpty()) return layout(text, style, maxWidth, maxLines, ellipsis)
        current[asked(text, style, maxWidth, maxLines, ellipsis, runs)]?.let { return it }
        val key = Key(text, style, maxWidth, maxLines, ellipsis, runs)
        // The runs keep their sizes: a text system takes the size of the whole text.
        val layout = previous[key] ?: system.layout(text, scaled(style), runs, maxWidth, maxLines, ellipsis)
        current[key] = layout
        return layout
    }

    /**
     * [text] on one line at the size [style] says, whatever [fontScale] is: text that is part of
     * a picture, such as a Lottie animation, and must keep its place in it.
     */
    internal fun layoutAtOwnSize(text: String, style: TextStyle): TextLayout {
        val key = Key(text, style, Float.POSITIVE_INFINITY, 1, false, ownSize = true)
        current[key]?.let { return it }
        val layout = previous[key] ?: system.layout(text, style, Float.POSITIVE_INFINITY, 1, false)
        current[key] = layout
        return layout
    }

    private fun scaled(style: TextStyle): TextStyle {
        val scale = fontScale
        if (scale === FontScale.Unscaled) return style
        val size = scale.scale(style.fontSize)
        return if (size == style.fontSize) style else style.copy(fontSize = size)
    }

    /**
     * Lays text out at [scale] from now on and forgets every layout made before. The window
     * calls it at the start of a frame in which all views render again.
     */
    internal fun changeFontScale(scale: FontScale) {
        fontScale = scale
        current.clear()
        previous.clear()
        rescaled = true
    }

    /**
     * Makes [layout] the answer to the given question for the rest of this frame, unless there
     * is one already. For an element that kept a layout longer than this cache did and is about
     * to be replaced by a new element, which will most likely ask for the same.
     */
    internal fun remember(
        text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean, layout: TextLayout,
        runs: List<StyleRun>? = null,
    ) {
        if (rescaled) return
        val key = Key(text, style, maxWidth, maxLines, ellipsis, runs)
        if (key !in current && key !in previous) previous[key] = layout
    }

    /** Call once per frame, after painting. */
    fun endFrame() {
        rescaled = false
        // Most frames ask for no layout at all; then there is nothing to move or to forget.
        if (current.isEmpty() && previous.isEmpty()) return
        val forgotten = previous
        previous = current
        forgotten.clear()
        current = forgotten
    }
}
