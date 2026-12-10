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
     * no directions and steps through the text, over surrogate pairs as one character.
     */
    fun moveCaret(caret: Caret, rightward: Boolean): Caret {
        val offset = caret.offset
        val next = if (rightward) {
            if (offset >= text.length) return Caret(text.length)
            val pair = offset + 1 < text.length && text[offset].isHighSurrogate() && text[offset + 1].isLowSurrogate()
            offset + if (pair) 2 else 1
        } else {
            if (offset <= 0) return Caret(0)
            val pair = offset >= 2 && text[offset - 1].isLowSurrogate() && text[offset - 2].isHighSurrogate()
            offset - if (pair) 2 else 1
        }
        return Caret(next)
    }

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
        val text: String, val style: TextStyle, val maxWidth: Float, val maxLines: Int, val ellipsis: Boolean,
    )

    private var current = HashMap<Key, TextLayout>()
    private var previous = HashMap<Key, TextLayout>()

    /** What every text size is passed through before shaping; see [SystemAppearance.fontScale]. */
    var fontScale: FontScale = FontScale.Unscaled
        private set

    // Set from a change of the scale to the end of that frame. Elements hand back the layouts
    // they kept then, which were made at the old scale.
    private var rescaled = false

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
        val key = Key(text, style, maxWidth, maxLines, ellipsis)
        current[key]?.let { return it }
        val layout = previous[key] ?: system.layout(text, scaled(style), maxWidth, maxLines, ellipsis)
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
    ) {
        if (rescaled) return
        val key = Key(text, style, maxWidth, maxLines, ellipsis)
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
