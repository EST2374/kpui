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
 *
 * [reveal] goes to an element instead of a distance: `page.reveal("warnings")` scrolls to what
 * was given `id("warnings")`. For a list that should open on one of its rows,
 * [Div.revealOnShow] on the row is shorter.
 */
class ScrollHandle {
    private var window: Window? = null
    private var id: ElementId? = null
    private var state: ElementState? = null

    // What was asked for and not painted yet; NaN for an axis nobody asked to move.
    private var pendingX = Float.NaN
    private var pendingY = Float.NaN

    // The element to scroll to, and whether to glide there; `null` when there is none.
    private var target: Any? = null
    private var glides = true

    // A glide on its way: where from and to, and since when. Its last step is where the
    // container has to be still, or somebody else scrolled it since.
    private var gliding = false
    private var fromX = 0f
    private var fromY = 0.0
    private var toX = 0f
    private var toY = 0.0
    private var since = 0L
    private var lastX = 0f
    private var lastY = 0.0

    /** How far the content is scrolled to the left, in logical pixels, as of the last paint or scroll. */
    val scrollX: Float get() = state?.scrollX ?: 0f

    /**
     * How far the content is scrolled up, in logical pixels, as of the last paint or scroll. Of a
     * list taller than 16 million pixels a `Float` says it only roughly; a [ListHandle] has the
     * item in view.
     */
    val scrollY: Float get() = state?.scrollY ?: 0f

    /** The largest [scrollX], as of the last paint: the content's width beyond the container's. */
    val maxScrollX: Float get() = state?.maxScrollX ?: 0f

    /** The largest [scrollY], as of the last paint: the content's height beyond the container's. */
    val maxScrollY: Float get() = state?.maxScrollY ?: 0f

    /** Whether the end of the content is in view, or there is nothing to scroll; see [Div.stickToBottom]. */
    val isAtBottom: Boolean get() = state?.let { it.offsetY >= it.rangeY - AT_END_SLOP } ?: true

    /** Scrolls to [x], [y], kept within the content. */
    fun scrollTo(x: Float, y: Float) {
        forget()
        pendingX = x
        pendingY = y
        requestPaint()
    }

    /** Scrolls vertically to [y], kept within the content; the horizontal position stays. */
    fun scrollToY(y: Float) {
        forget()
        pendingY = y
        requestPaint()
    }

    /** Scrolls to the start of the content. */
    fun scrollToTop() = scrollToY(0f)

    /** Scrolls to the end of the content as it is when the container is painted next. */
    fun scrollToBottom() = scrollToY(Float.POSITIVE_INFINITY)

    /**
     * Scrolls as little as needed to show the element with `id(key)` inside the container, with
     * a small margin around it; one that does not fit shows its start. It does not have to take
     * input, but one inside another scroll container of the content is not found.
     *
     * The content glides there, unless [glide] is `false` or the container was not shown yet. The
     * user has the last word: a finger or a wheel stops it. When no such element is there, as
     * in a list that still loads, the request waits for it until something else scrolls the
     * container.
     */
    fun reveal(key: Any, glide: Boolean = true) {
        forget()
        pendingX = Float.NaN
        pendingY = Float.NaN
        target = key
        glides = glide
        lastX = scrollX
        lastY = state?.offsetY ?: 0.0
        requestPaint()
    }

    private fun forget() {
        target = null
        gliding = false
    }

    private fun requestPaint() {
        val window = window ?: return
        window.invalidate(id ?: return)
    }

    /**
     * Called by the container while it is painted, after its scroll range is known and before
     * its offsets are kept within it, so that what was asked for is clamped to this frame's range.
     */
    internal fun attach(window: Window, id: ElementId, state: ElementState, container: Div) {
        val shownBefore = this.state === state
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
            state.glideY = 0.0
            pendingY = Float.NaN
        }
        if (target == null && !gliding) return
        if (shownBefore && (state.scrollX != lastX || state.offsetY != lastY)) return forget()
        if (target != null) aim(window, state, container, shownBefore)
        if (gliding) step(window, state)
        lastX = state.scrollX
        lastY = state.offsetY
    }

    /** Looks for [target] in the content as it is laid out now, and goes there or starts a glide. */
    private fun aim(window: Window, state: ElementState, container: Div, shownBefore: Boolean) {
        val box = placeOf(target!!, container.children, 0f, 0f) ?: return
        target = null
        val node = container.node
        val edges = node.style.borderWidths
        val covered = node.style.coveredEdges
        fun axis(now: Float, most: Float, start: Float, end: Float, before: Float, after: Float): Float {
            // Where the element's edges are in the container, as it is scrolled now.
            val delta = revealDelta(start - REVEAL_MARGIN - now, end + REVEAL_MARGIN - now, before, after)
            return (now + delta).coerceIn(0f, most)
        }
        toX = axis(state.scrollX, state.maxScrollX, box.x, box.right, edges.left + covered.left, node.width - edges.right - covered.right)
        // Up and down in the coordinates of the layout, which may leave out what is far above.
        val leftOut = container.leftOutAbove
        val now = (state.offsetY - leftOut).toFloat()
        val there = axis(now, (state.rangeY - leftOut).toFloat(), box.y, box.bottom, edges.top + covered.top, node.height - edges.bottom - covered.bottom)
        toY = if (there == now) state.offsetY else leftOut + there
        if (toX == state.scrollX && toY == state.offsetY) return
        if (glides && shownBefore) {
            gliding = true
            fromX = state.scrollX
            fromY = state.offsetY
            since = window.frameTimeNanos
        } else {
            state.scrollX = toX
            state.offsetY = toY
        }
    }

    private fun step(window: Window, state: ElementState) {
        val along = ((window.frameTimeNanos - since) / GLIDE_NANOS).coerceIn(0f, 1f)
        val eased = Easing.EaseInOut.transform(along)
        state.scrollX = if (along == 1f) toX else fromX + (toX - fromX) * eased
        state.offsetY = if (along == 1f) toY else fromY + (toY - fromY) * eased
        if (along == 1f) gliding = false else window.requestAnimationFrame()
    }

    /** Where the element with `id(key)` is among [elements] and what is in them, in the content's coordinates. */
    private fun placeOf(key: Any, elements: List<Element>, x: Float, y: Float): Rect? {
        for (element in elements) {
            val shown = if (element is ViewElement) element.shownContent ?: continue else element
            if (shown !is Div || !shown.isLaidOut || shown.node.style.display == Display.None) continue
            // A view lies where its element does; what it shows starts at its corner.
            val left = x + shown.node.x
            val top = y + shown.node.y
            if (shown.explicitKey == key) return Rect(left, top, shown.node.width, shown.node.height)
            val style = shown.node.style
            if (style.overflowX == Overflow.Scroll || style.overflowY == Overflow.Scroll) continue
            placeOf(key, shown.children, left, top)?.let { return it }
        }
        return null
    }

    internal companion object {
        /** Within half a pixel of the end counts as at the end, against rounding in layout. */
        const val AT_END_SLOP = 0.5f

        /** How long [reveal] glides: a page is a long way, and the eye has to follow it. */
        const val GLIDE_NANOS = 300_000_000f
    }
}

/** Space kept around an element that is scrolled into view, in logical pixels. */
internal const val REVEAL_MARGIN = 8f

/** How far to scroll to bring [start] to [end] into [viewStart] to [viewEnd]; something too long shows its start. */
internal fun revealDelta(start: Float, end: Float, viewStart: Float, viewEnd: Float): Float = when {
    start < viewStart || end - start > viewEnd - viewStart -> start - viewStart
    end > viewEnd -> end - viewEnd
    else -> 0f
}
