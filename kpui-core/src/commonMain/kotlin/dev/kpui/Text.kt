package dev.kpui

/**
 * Shapes and measures text. Each platform provides one: Skia's paragraph API on desktop,
 * `StaticLayout` on Android.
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
