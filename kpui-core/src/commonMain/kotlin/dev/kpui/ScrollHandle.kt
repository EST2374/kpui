package dev.kpui

/**
 * Reads and sets the position of a scroll container from code, like GPUI's `ScrollHandle`.
 *
 * Keep the handle where it outlives a render, in a property of the view, and hand it to the
 * container with [Div.trackScroll]:
 *
 * ```
 * class ChatView : View() {
 *     private val messages = ScrollHandle()
 *
 *     override fun render() = div {
 *         div { overflowYScroll(); stickToBottom(); trackScroll(messages); /* the messages */ }
 *         button("Send") { model.send(); messages.scrollToBottom() }
 *     }
 * }
 * ```
 *
 * A request takes effect when the container is painted next, with the sizes of that frame: a
 * [scrollToBottom] right after adding a message goes to the end of the list that includes it.
 * Before the container was first painted, the position reads as 0 and requests wait for that
 * paint. Use it on the UI thread, as the view it belongs to. A handle follows one container; one
 * passed to two follows the one painted last.
 */
class ScrollHandle {
    private var window: Window? = null
    private var id: ElementId? = null
    private var state: ElementState? = null

    // What was asked for and not painted yet; NaN for an axis nobody asked to move.
    private var pendingX = Float.NaN
    private var pendingY = Float.NaN

    /** How far the content is scrolled to the left, in logical pixels, as of the last paint or scroll. */
    val scrollX: Float get() = state?.scrollX ?: 0f

    /** How far the content is scrolled up, in logical pixels, as of the last paint or scroll. */
    val scrollY: Float get() = state?.scrollY ?: 0f

    /** The largest [scrollX], as of the last paint: the content's width beyond the container's. */
    val maxScrollX: Float get() = state?.maxScrollX ?: 0f

    /** The largest [scrollY], as of the last paint: the content's height beyond the container's. */
    val maxScrollY: Float get() = state?.maxScrollY ?: 0f

    /** Whether the end of the content is in view, or there is nothing to scroll; see [Div.stickToBottom]. */
    val isAtBottom: Boolean get() = scrollY >= maxScrollY - AT_END_SLOP

    /** Scrolls to [x], [y], kept within the content. */
    fun scrollTo(x: Float, y: Float) {
        pendingX = x
        pendingY = y
        requestPaint()
    }

    /** Scrolls vertically to [y], kept within the content; the horizontal position stays. */
    fun scrollToY(y: Float) {
        pendingY = y
        requestPaint()
    }

    /** Scrolls to the start of the content. */
    fun scrollToTop() = scrollToY(0f)

    /** Scrolls to the end of the content as it is when the container is painted next. */
    fun scrollToBottom() = scrollToY(Float.POSITIVE_INFINITY)

    private fun requestPaint() {
        val window = window ?: return
        window.invalidate(id ?: return)
    }

    /**
     * Called by the container while it is painted, after its scroll range is known and before
     * its offsets are kept within it, so that what was asked for is clamped to this frame's range.
     */
    internal fun attach(window: Window, id: ElementId, state: ElementState) {
        this.window = window
        this.id = id
        this.state = state
        if (!pendingX.isNaN()) {
            state.scrollX = pendingX
            state.glideX = 0f
            pendingX = Float.NaN
        }
        if (!pendingY.isNaN()) {
            state.scrollY = pendingY
            state.glideY = 0f
            pendingY = Float.NaN
        }
    }

    internal companion object {
        /** Within half a pixel of the end counts as at the end, against rounding in layout. */
        const val AT_END_SLOP = 0.5f
    }
}
