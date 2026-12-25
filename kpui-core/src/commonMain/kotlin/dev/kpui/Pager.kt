package dev.kpui

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * What a [Pager] keeps across frames and renders, in its [ElementState]: where it is between its
 * pages as a fractional index, the gesture in course, and the pages of the window it built.
 */
internal class PagerMemory {
    /** The position at the pager's left edge, in pages: 3.0 is page 3, 3.4 is a third into page 4. */
    var position = 0f

    /**
     * The `page` the position last followed. A `page` that differs is a change from outside:
     * the position jumps to it and a settle or a drag in course is given up.
     */
    var followedPage = -1

    /** The inner width of one page as the last paint left it; NaN before the first paint. */
    var pageWidth = Float.NaN

    /** The width the pages of the window were built at. */
    var builtWidth = Float.NaN

    /** The window built: the pages from [from] up to [to], not counting [to]. */
    var from = 0
    var to = 0

    /** The pages built for [from] until [to]; [spare] takes them apart while a window is rebuilt. */
    var shown = ArrayList<Div>()
    var spare = ArrayList<Div>()

    /** The pager element that built [shown]; another one (after a `render`) builds its own. */
    var builtBy: Pager? = null

    var dragging = false
    var dragX = 0f
    var dragPosition = 0f

    /** How far a settle that the press caught still had to go, in pages; 0 when the pager was still. */
    var dragLead = 0f

    /** The window's [Window.pressEpoch] as the press that [dragX] belongs to began. */
    var pressEpoch = 0

    /** Whether a wheel's or a touchpad's gesture is in course, or was the last to move the pages. */
    var wheeling = false

    /** Whether that gesture turned its page; the rest of it does nothing more. */
    var wheelTurned = false

    /** Where the gesture began, in pages, and how far it went since, in logical pixels, forward positive. */
    var wheelPosition = 0f
    var wheelTravel = 0f

    /** When its last step came. */
    var wheelNanos = 0L

    /** Whether the pages stand where a wheel moved them, and go back when nothing more comes. */
    val wheelMoves: Boolean get() = wheeling && !wheelTurned

    var settleFrom = 0f
    var settleTo = 0f
    var settleStart = 0L
    var settleMillis = 0f
}

/**
 * Pages side by side that a drag follows and a fling turns, as a launcher's home pages or a
 * photo viewer's pictures: the framework item K11. Only the pages near the shown one are built,
 * so tens of thousands of pages cost no more than the few in view, and a page's index is
 * controlled state, as an input's value is:
 *
 * ```
 * pager(count = model.pages.size, page = model.page, onPageChange = { model.showPage(it) },
 *         block = { flex1() }) { index ->
 *     icon(model.pages[index].icon)
 * }
 * ```
 *
 * A drag moves the pages with the finger (a touch's drag that no scroll container took arrives
 * as pointer events, with the speed the finger lifted at on [MouseEvent.velocityX]); past the
 * first and the last page it stops at the edge. On release the pager snaps to a page: a flick
 * ([TouchSettings.minFlingVelocity] and faster) turns one page in the direction of the flick, a
 * slow release keeps the page the position is more than half into, and the glide to where it
 * goes takes as long as the finger's speed suggests, within [MAX_SETTLE_MILLIS]. The page it
 * lands on is reported through [onPageChange] when the release decides it; a caller that does
 * not take the report sees the pages go back. A `page` set from outside jumps there at once.
 *
 * Two fingers moving sideways on a touchpad turn a page as well, and so do a wheel that tilts and
 * Shift with the wheel: the pages follow a little, and once the gesture has clearly gone one way
 * the next page glides in. One gesture turns one page, however long it is, since nothing tells
 * when the fingers lift. What scrolls sideways inside a page keeps the gestures it began.
 *
 * The pager is a row of page-sized boxes and clips what falls outside; give it a size in
 * [block] (`flex1()` or an explicit one), as a list's block gives the list its height. Each
 * page is a column as tall as the pager: what a page holds with `flex1()` fills it. The
 * pointer handlers are the pager's own: a page whose content takes a press itself (a text
 * field) drags nothing; put handlers on a page's content rather than on the pager.
 */
class Pager internal constructor(
    private val count: Int,
    private val keyOf: ((Int) -> Any)?,
    private val page: Int,
    private val onPageChange: ((Int) -> Unit)?,
    private val content: Div.(Int) -> Unit,
) : Div() {
    init {
        row()
        style.overflowX = Overflow.Hidden
        style.overflowY = Overflow.Hidden
        onMouseDown(::press)
        onMouseMove(::drag)
        onMouseUp(::release)
        onPressCancel(::letGo)
        // Only wheels and touchpads: a finger's drag comes as the pointer events above.
        onScrollWheel(fingers = false, ::wheel)
    }

    override val kind: String get() = "pager"

    // The pages are built while the pager is laid out, from [content], which cannot be compared.
    override val renderedChildren: List<Element> get() = emptyList()

    override fun describe(into: MutableList<String>) {
        into.add("count=$count")
        into.add("page=$page")
        super.describe(into)
    }

    // For a press taken back, which comes without an event to say where.
    private var shownIn: Window? = null

    private fun memoryOf(cx: Window): PagerMemory = cx.state(elementId).slot(MEMORY) { PagerMemory() }

    // -----------------------------------------------------------------------------------------
    // Layout: follow the controlled page, step a settle, build the window of pages
    // -----------------------------------------------------------------------------------------

    override fun prepare(cx: Window) {
        shownIn = cx
        val mem = memoryOf(cx)
        val n = max(0, count)
        // The controlled page wins over everything: a change from outside lands here, and so
        // does the caller taking or refusing what a release reported.
        val asked = page.coerceIn(0, max(0, n - 1))
        if (asked != mem.followedPage) {
            mem.followedPage = asked
            mem.position = asked.toFloat()
            mem.dragging = false
            mem.settleMillis = 0f
            // What is left of a wheel's gesture was meant for the page before.
            mem.wheelTurned = true
        }
        if (mem.wheelMoves && cx.nowNanos() - mem.wheelNanos > WHEEL_QUIET_NANOS) {
            mem.wheeling = false
            settle(cx, mem, mem.followedPage, speed = 0f, if (mem.pageWidth.isNaN()) cx.width else mem.pageWidth)
        }
        // A settle in course advances by the time since the frame before; the next frame is
        // asked of the host as the pager is painted, below.
        if (mem.settleMillis > 0f) {
            val t = ((cx.nowNanos() - mem.settleStart) / 1e6f) / mem.settleMillis
            if (t >= 1f) {
                mem.position = mem.settleTo
                mem.settleMillis = 0f
            } else {
                val ease = 1f - (1f - t) * (1f - t) * (1f - t)
                mem.position = mem.settleFrom + (mem.settleTo - mem.settleFrom) * ease
            }
        }
        if (n == 0) {
            mem.from = 0
            mem.to = 0
            if (children.isNotEmpty()) clearChildren()
            return
        }
        // One page's width: the box the last paint left, the window's width before it. Paint
        // asks for another frame when the guess was wrong, as the lists do.
        val width = if (mem.pageWidth.isNaN()) cx.width else mem.pageWidth
        val first = floor(mem.position).toInt().coerceIn(0, n - 1)
        val from = (first - 1).coerceAtLeast(0)
        val to = min(n, first + 2)
        build(mem, from, to, width)
    }

    /** Makes the pages of the window, keeping those a narrower window already had. */
    private fun build(mem: PagerMemory, from: Int, to: Int, width: Float) {
        // The pages kept are this element's: a pager that `render` made again brings a
        // [content] that may build them differently (another label, other handlers), so its
        // pages are built anew. Their element state stays, keyed as before.
        if (mem.builtBy !== this) {
            mem.builtBy = this
            mem.shown.clear()
        } else if (from == mem.from && to == mem.to && width == mem.builtWidth && children.isNotEmpty()) {
            return
        }
        val keep = HashMap<Any, Div>(mem.shown.size)
        for (page in mem.shown) keep[page.explicitKey!!] = page
        val pages = mem.spare
        pages.clear()
        val build = content
        for (index in from until to) {
            val key = keyOf?.invoke(index) ?: index
            val kept = keep.remove(key)
            if (kept == null) {
                val page = Div()
                page.id(key)
                page.style.width = Px(width)
                page.shrink0()
                // A column, so that what a page holds with `flex1()` fills it, as a photo does.
                page.col()
                build(page, index)
                pages.add(page)
            } else {
                val known = kept.style.width
                if (known !is Px || known.value != width) {
                    kept.style.width = Px(width)
                    // Its style is the same object as before, which layout takes for no change.
                    kept.node.invalidateLayout()
                }
                pages.add(kept)
            }
        }
        mem.spare = mem.shown
        mem.shown = pages
        mem.from = from
        mem.to = to
        mem.builtWidth = width

        clearChildren()
        for (page in pages) add(page)
    }

    // -----------------------------------------------------------------------------------------
    // The gesture: a press follows the finger, a release snaps
    // -----------------------------------------------------------------------------------------

    private fun press(event: MouseEvent) {
        val mem = memoryOf(event.window)
        mem.dragging = true
        mem.dragX = event.position.x
        mem.dragPosition = mem.position
        mem.dragLead = if (mem.settleMillis > 0f) mem.settleTo - mem.position else 0f
        mem.pressEpoch = event.window.pressEpoch
        // A finger down takes over from a settle, wherever it was, and from a wheel.
        mem.settleMillis = 0f
        mem.wheeling = false
    }

    private fun drag(event: MouseEvent) {
        val mem = memoryOf(event.window)
        if (!event.isDragging) return
        // A press an inner gesture took (a photo its page zooms) reaches here again when that
        // gesture hands it over at the picture's edge: the drag is adopted where the finger is
        // now, without the jump the press's anchor would give. Only an inner element that lets
        // the moves through (`event.propagate()`) hands a press over; one that keeps them never
        // reaches here.
        if (mem.pressEpoch != event.window.pressEpoch) {
            mem.pressEpoch = event.window.pressEpoch
            mem.dragging = true
            mem.dragX = event.position.x
            mem.dragPosition = mem.position
            mem.dragLead = 0f
            mem.settleMillis = 0f
        }
        if (!mem.dragging) return
        val width = mem.pageWidth
        if (width.isNaN() || width <= 0f) return
        // The pages follow the finger: it moving left takes the position forward.
        val moved = mem.dragPosition + (mem.dragX - event.position.x) / width
        val clamped = moved.coerceIn(0f, max(0, count - 1).toFloat())
        if (clamped != mem.position) {
            mem.position = clamped
            event.window.invalidate(elementId)
        }
    }

    // What the press moved before a page's list, or a drag inside the page, took it: a few
    // points within the slop. Without this the page stayed off its place until the next touch.
    private fun letGo() {
        val window = shownIn ?: return
        val mem = memoryOf(window)
        if (!mem.dragging) return
        mem.dragging = false
        val width = mem.pageWidth
        if (width.isNaN() || width <= 0f) return
        settle(window, mem, mem.followedPage, speed = 0f, width)
    }

    private fun release(event: MouseEvent) {
        val mem = memoryOf(event.window)
        if (!mem.dragging) return
        mem.dragging = false
        val width = mem.pageWidth
        if (width.isNaN() || width <= 0f) return
        // The page followed the finger, so what was pressed is still under it: without this a
        // slow swipe opened what it began on.
        if (abs(mem.dragX - event.position.x) > event.window.touchSettings.slop) event.window.claimPress()
        // A flick that catches the pager on its way turns the page it was going to: pages turned
        // quickly one after the other count each time.
        val from = if (event.velocityX == 0f) mem.position else (mem.position + mem.dragLead).coerceIn(0f, max(0, count - 1).toFloat())
        val target = snapTarget(from, event.velocityX, event.window.touchSettings.minFlingVelocity, count)
        // The page the release decided on is the caller's to take; while the pager glides
        // there, it follows its own position, and a caller that refuses snaps it back.
        if (target != mem.followedPage) {
            // The page clicks into place under the finger that let it go.
            event.window.performHaptic(Haptic.Tick)
            onPageChange?.invoke(target)
            if (onPageChange != null) mem.followedPage = target
        }
        settle(event.window, mem, target, abs(event.velocityX), width)
    }

    // -----------------------------------------------------------------------------------------
    // The wheel and the touchpad: a gesture sideways turns one page
    // -----------------------------------------------------------------------------------------

    private fun wheel(event: ScrollEvent) {
        val window = event.window
        val mem = memoryOf(window)
        val width = mem.pageWidth
        // What goes up or down is for a list around the pager. What began in something on the
        // page is that one's to its end, also at its edge: nobody means to turn the page with
        // the rest of a scroll.
        val sideways = abs(event.deltaX) > abs(event.deltaY)
        val foreign = event.takenBy != null && event.takenBy != elementId
        if (!sideways || foreign || mem.dragging || width.isNaN() || width <= 0f) return event.propagate()
        val now = window.nowNanos()
        if (!mem.wheeling || now - mem.wheelNanos > WHEEL_QUIET_NANOS) {
            // Nothing to turn to: a pager around this one may have a page there.
            if (beside(mem, event.deltaX) == mem.followedPage) return event.propagate()
            mem.wheeling = true
            mem.wheelTurned = false
            mem.wheelTravel = 0f
            mem.wheelPosition = mem.position
            // The next page of quick swipes is caught on its way, as a finger catches it.
            mem.settleMillis = 0f
        }
        mem.wheelNanos = now
        if (mem.wheelTurned) return
        mem.wheelTravel += event.deltaX
        val target = beside(mem, mem.wheelTravel)
        if (target != mem.followedPage && abs(mem.wheelTravel) >= min(WHEEL_TURN, width * WHEEL_TURN_PART)) {
            mem.wheelTurned = true
            onPageChange?.invoke(target)
            if (onPageChange != null) mem.followedPage = target
            settle(window, mem, mem.followedPage, speed = 0f, width)
            return
        }
        mem.position = (mem.wheelPosition + mem.wheelTravel / width).coerceIn(0f, max(0, count - 1).toFloat())
        window.invalidate(elementId)
    }

    /** The page beside the shown one in the direction of [way], or the shown one where there is none. */
    private fun beside(mem: PagerMemory, way: Float): Int =
        (mem.followedPage + if (way > 0f) 1 else -1).coerceIn(0, max(0, count - 1))

    /** Glides to page [target], let go of at [speed] in logical pixels a second. */
    private fun settle(window: Window, mem: PagerMemory, target: Int, speed: Float, width: Float) {
        if (target.toFloat() == mem.position) return
        mem.settleFrom = mem.position
        mem.settleTo = target.toFloat()
        mem.settleStart = window.nowNanos()
        val distance = abs(mem.settleTo - mem.settleFrom) * width
        mem.settleMillis = if (speed > 1f) {
            // As fast as the finger, eased out from three times its mean speed, as the
            // launcher's drawer glides; never longer than an unhurried settle.
            (3_000f * distance / speed).coerceIn(MIN_SETTLE_MILLIS, MAX_SETTLE_MILLIS)
        } else {
            (MAX_SETTLE_MILLIS * abs(mem.settleTo - mem.settleFrom)).coerceIn(MIN_SETTLE_MILLIS, MAX_SETTLE_MILLIS)
        }
        window.invalidate(elementId)
    }

    // -----------------------------------------------------------------------------------------
    // Paint: the row where the position says, one page's width, and the settle's next frame
    // -----------------------------------------------------------------------------------------

    override fun pushChildTransform(childOrigin: Point, cx: Window): Boolean {
        val mem = memoryOf(cx)
        val width = mem.pageWidth
        // Page i is laid out at (i - from) widths and stands at (i - position) ones; the row is
        // moved the rest of the way while it is painted, which keeps the pages' layout, which a
        // drag does not change, from being made again on every frame of it.
        if (width.isNaN()) return false
        val shift = (mem.from - mem.position) * width
        if (shift == 0f) return false
        cx.pushPaintTransform(1f, shift, 0f)
        return true
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val mem = memoryOf(cx)
        val s = node.style
        val inner = node.width - s.padding.horizontal - s.borderWidths.horizontal
        val previous = mem.pageWidth
        mem.pageWidth = inner
        // The settle's next step is a layout away, and so is a page width other than the one
        // the pages were built at: both ask for the pager to be laid out again. So does a wheel
        // that may have stopped, which only the time tells.
        if (previous.isNaN() || previous != inner || mem.settleMillis > 0f || mem.wheelMoves) cx.invalidate(elementId)
    }

    private companion object {
        const val MEMORY = "kpui.pager"

        /** How long an unhurried settle takes, at the most; a short one is quicker. */
        const val MAX_SETTLE_MILLIS = 280f

        /** The shortest a settle takes, so that a flick's turn is seen. */
        const val MIN_SETTLE_MILLIS = 100f

        /** How long nothing comes from the wheel until its gesture is over: nothing says so. */
        const val WHEEL_QUIET_NANOS = 200_000_000L

        /**
         * How far a wheel's gesture goes until it turns the page: two notches, since a touchpad
         * on X11 sends whole notches and a finger's drift makes one. A narrow pager takes less.
         */
        const val WHEEL_TURN = 96f
        const val WHEEL_TURN_PART = 0.25f
    }
}

/**
 * The page a release at [position] with the finger's [velocityX] (logical pixels a second,
 * positive to the right) goes to. A flick from [minVelocity] turns one page in the direction of
 * the flick; without one, the page the position is more than half into keeps the pager.
 */
internal fun snapTarget(position: Float, velocityX: Float, minVelocity: Float, count: Int): Int {
    val last = max(0, count - 1)
    return when {
        velocityX <= -minVelocity -> (floor(position) + 1f).toInt().coerceIn(0, last)
        velocityX >= minVelocity -> (ceil(position) - 1f).toInt().coerceIn(0, last)
        position - floor(position) >= 0.5f -> (floor(position) + 1f).toInt().coerceIn(0, last)
        else -> floor(position).toInt().coerceIn(0, last)
    }
}

// -----------------------------------------------------------------------------------------
// Builder functions
// -----------------------------------------------------------------------------------------

/** Creates a standalone [Pager], see [ParentElement.pager]. */
fun pager(
    count: Int,
    page: Int,
    onPageChange: (Int) -> Unit,
    key: ((Int) -> Any)? = null,
    block: Pager.() -> Unit = {},
    content: Div.(Int) -> Unit,
): Pager = Pager(count, key, page, onPageChange, content).apply(block)

/**
 * Adds a [Pager]: pages side by side that a drag follows and a fling turns, of which only the
 * ones near [page] are built. [block] styles the pager itself (give it a size or `flex1()`);
 * [content] builds the page for an index:
 *
 * ```
 * pager(count = photos.size, page = shown, onPageChange = { shown = it }, block = { flex1() }) { index ->
 *     img(photos[index])
 * }
 * ```
 *
 * [key] names the page at an index, so that a page keeps its element, with the state it made,
 * while the pages around it change; without it the index is the key.
 */
fun ParentElement.pager(
    count: Int,
    page: Int,
    onPageChange: (Int) -> Unit,
    key: ((Int) -> Any)? = null,
    block: Pager.() -> Unit = {},
    content: Div.(Int) -> Unit,
): Pager = add(dev.kpui.pager(count, page, onPageChange, key, block, content))
