package dev.kpui

import kotlin.math.abs
import kotlin.math.min

/**
 * Shapes and measures text. [ShapedTextSystem] is the one for the desktop and for Android from
 * version 12 on; older Android versions have one around `StaticLayout`.
 */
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

/** Immutable, platform-specific result of a text layout; painted through the scene. */
interface TextLayout {
    val text: String

    /** Width of the widest line. */
    val width: Float
    val height: Float

    /** Width of the longest unbreakable run, i.e. the narrowest the text can get. */
    val minIntrinsicWidth: Float

    /** Width of the text on a single line. */
    val maxIntrinsicWidth: Float
    val lineCount: Int

    /** Horizontal position of the caret before the character at [offset], on the first line. */
    fun caretX(offset: Int): Float

    /** Character offset closest to the given point. */
    fun offsetAt(x: Float, y: Float): Int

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
class TextLayoutCache(private val system: TextSystem) : TextSystem {
    private data class Key(
        val text: String, val style: TextStyle, val maxWidth: Float, val maxLines: Int, val ellipsis: Boolean,
    )

    private var current = HashMap<Key, TextLayout>()
    private var previous = HashMap<Key, TextLayout>()

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
        val key = Key(text, style, maxWidth, maxLines, ellipsis)
        current[key]?.let { return it }
        val layout = previous[key] ?: system.layout(text, style, maxWidth, maxLines, ellipsis)
        current[key] = layout
        return layout
    }

    /**
     * Makes [layout] the answer to the given question for the rest of this frame, unless there
     * is one already. For an element that kept a layout longer than this cache did and is about
     * to be replaced by a new element, which will most likely ask for the same.
     */
    internal fun remember(
        text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean, layout: TextLayout,
    ) {
        val key = Key(text, style, maxWidth, maxLines, ellipsis)
        if (key !in current && key !in previous) previous[key] = layout
    }

    /** Call once per frame, after painting. */
    fun endFrame() {
        // Most frames ask for no layout at all; then there is nothing to move or to forget.
        if (current.isEmpty() && previous.isEmpty()) return
        val forgotten = previous
        previous = current
        forgotten.clear()
        current = forgotten
    }
}
