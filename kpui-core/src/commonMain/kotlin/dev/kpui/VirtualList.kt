package dev.kpui

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Moves a [VirtualList] or a [UniformList] from code and tells which items it shows, as GPUI's
 * `ListState` does for its `list`. Keep it where it outlives a render, in a property of the view, and hand it to the
 * list:
 *
 * ```
 * class FeedView : View() {
 *     private val feed = ListHandle()
 *
 *     override fun render() = div {
 *         list(count = posts.size, key = { posts[it].id }, handle = feed, block = { flex1() }) { index ->
 *             text(posts[index].text)
 *         }
 *         button("Back to top") { feed.scrollToTop() }
 *     }
 * }
 * ```
 *
 * A request takes effect when the list is laid out next, with the items it has then, so
 * [scrollToEnd] right after adding an item goes to the end that includes it. What the getters
 * report is as of the last paint; before the list was first painted they read 0 and `false`.
 *
 * Which items are in view and whether the end is are state: a view that reads
 * [firstVisibleIndex], [lastVisibleIndex] or [isAtEnd] in `render` renders again when they
 * change, one frame later. Read them in a view of their own, not in the one that builds the
 * list, so that scrolling does not build the list again:
 *
 * ```
 * private inner class PageNumber : View() {
 *     override fun render() = text("${pages.firstVisibleIndex + 1} of ${model.pageCount}")
 * }
 * ```
 *
 * Use it on the UI thread, as the view it belongs to. A handle follows one list; one passed to
 * two follows the one laid out last.
 */
class ListHandle {
    private var window: Window? = null
    private var id: ElementId? = null
    private var memory: ListMemory? = null

    // A request not carried out yet, see the constants below.
    private var request = NONE
    private var requestIndex = 0
    private var requestOffset = 0f

    // What the getters below say: the values of the last paint, set once that frame is drawn, one
    // entity each, so that a view depends on those it reads.
    private val first = Told(0)
    private val last = Told(-1)
    private val end = Told(false)

    /** The first item that is at least partly in view. */
    val firstVisibleIndex: Int get() = first.value

    /** The last item that is at least partly in view; -1 where there is none. */
    val lastVisibleIndex: Int get() = last.value

    /**
     * How many pixels of [firstVisibleIndex] are scrolled out above the list's top edge. It
     * changes with every pixel and is no state: ask for it in a handler.
     */
    val firstVisibleOffset: Float get() = memory?.anchorOffset ?: 0f

    /** Whether the end of the list is in view, or there is nothing to scroll. */
    val isAtEnd: Boolean get() = end.value

    /**
     * Scrolls so that item [index] starts at the top edge, with [offset] pixels of it above
     * that edge. Near the end the list stops where its last item reaches the bottom edge.
     */
    fun scrollToItem(index: Int, offset: Float = 0f) = ask(TOP, index, offset)

    /**
     * Scrolls as little as needed to show item [index] whole: to its top if it is above the
     * view, to its bottom if it is below, not at all if it is in view already. An item taller
     * than the list shows its top.
     */
    fun revealItem(index: Int) = ask(REVEAL, index, 0f)

    /** Scrolls to the first item. */
    fun scrollToTop() = ask(TOP, 0, 0f)

    /** Scrolls to the end of the list as it is when laid out next. */
    fun scrollToEnd() = ask(END, 0, 0f)

    private fun ask(kind: Int, index: Int, offset: Float) {
        request = kind
        requestIndex = index
        requestOffset = offset
        val window = window ?: return
        window.invalidate(id ?: return)
    }

    /** Called by the list while it is laid out. */
    internal fun attach(window: Window, id: ElementId, memory: ListMemory) {
        this.window = window
        this.id = id
        this.memory = memory
    }

    /** Called by the list once it is painted: the getters follow once the frame is drawn. */
    internal fun painted(window: Window) {
        val memory = memory ?: return
        if (memory.anchorIndex != first.known || memory.lastIndex != last.known || memory.atEnd != end.known) window.reportList(this)
    }

    /** Called by the window after a frame in which the list came to show something else. */
    internal fun tell() {
        val memory = memory ?: return
        first.tell(memory.anchorIndex)
        last.tell(memory.lastIndex)
        end.tell(memory.atEnd)
    }

    private class Told<T>(initial: T) : Entity() {
        var value: T by state(initial)
            private set

        /** [value], for the list itself, whose view does not depend on it. */
        var known: T = initial
            private set

        fun tell(now: T) {
            known = now
            value = now
        }
    }

    /** Whether something was asked for that no layout has carried out yet. */
    internal val isPending: Boolean get() = request != NONE

    /** The pending request's kind, which is then forgotten; its index and offset stay readable. */
    internal fun take(): Int = request.also { request = NONE }

    internal val index: Int get() = requestIndex
    internal val offset: Float get() = requestOffset

    internal companion object {
        const val NONE = 0
        const val TOP = 1
        const val REVEAL = 2
        const val END = 3
    }
}

// What a list leaves out of its layout above the rows in view is a multiple of this, so that they
// are laid out near the top, where a `Float` is good for a hundredth of a pixel, and move there only
// every few thousand rows.
private const val LEFT_OUT_STEP = 65_536.0

/** The height from which on the sum of a list's rows is not left to the layout, which adds in `Float`s. */
internal const val ROUGH_HEIGHT = 1_048_576f

/** How much of what is [above] the first row a list lays out is left out, see [Div.leftOutAbove]. */
internal fun leftOutOf(above: Double): Double = floor(above / LEFT_OUT_STEP) * LEFT_OUT_STEP

/** The height of one item as laid out, and the width generation it belongs to. */
internal class Measured(var height: Float, var generation: Int)

/**
 * What a [VirtualList] keeps across frames and renders, in its [ElementState]: the heights of
 * the items it has seen, by key, and where it is scrolled to, as an item and an offset in it.
 */
internal class ListMemory {
    val heights = HashMap<Any, Measured>()
    private var sum = 0.0

    /** Goes up when the width changes: heights of an older generation are only estimates. */
    var generation = 0

    /** Width and height of the list's padding box at the last paint; NaN before. */
    var width = Float.NaN
    var viewport = Float.NaN

    var started = false

    /** The item at the top edge, how far it is scrolled out above it, and its key. */
    var anchorIndex = 0
    var anchorOffset = 0f
    var anchorKey: Any? = null

    var atEnd = false

    /** The last item that is at least partly in view, or -1. */
    var lastIndex = -1

    /** The scroll offset the last paint ended with; anything else means someone scrolled. */
    var lastScrollY = 0.0

    // Geometry of the last paint, in the list's scroll coordinates less `leftOut`: the rows from
    // `shownFrom` to `shownTo` began at `tops` (one more entry for the end of the last), and every
    // item outside them took `fillerHeight`.
    var leftOut = 0.0
    var shownFrom = 0
    var shownTo = 0
    var tops = FloatArray(16)
    var fillerHeight = 0f

    /** The mean height of the items seen, which stands in for those never seen. */
    fun average(estimate: Float): Float = if (heights.isEmpty()) estimate else (sum / heights.size).toFloat()

    /** Stores [height] for [key]; returns whether that changed what was known. */
    fun record(key: Any, height: Float): Boolean {
        val known = heights[key]
        if (known == null) {
            heights[key] = Measured(height, generation)
            sum += height
            return true
        }
        val same = known.height == height && known.generation == generation
        sum += height - known.height
        known.height = height
        known.generation = generation
        return !same
    }

    /** Forgets the heights of keys that [keyAt] no longer gives for any of [count] items. */
    fun prune(count: Int, keyAt: (Int) -> Any) {
        val kept = HashMap<Any, Measured>(count)
        var total = 0.0
        for (i in 0 until count) {
            val key = keyAt(i)
            val known = heights[key] ?: continue
            kept[key] = known
            total += known.height
        }
        heights.clear()
        heights.putAll(kept)
        sum = total
    }
}

/**
 * A vertically scrolling list of [count] items whose rows may each have their own height,
 * GPUI's `list`: chats, feeds, wrapped text. Only the rows in view are built and measured, when
 * they come into view; their heights are kept per item key, and items never seen count with the
 * mean height of those that were (at first [estimatedHeight]).
 *
 * The position is kept as an item and an offset in it, not in pixels: rows above the view that
 * change height, or items inserted above it (with a [key]), do not move what is shown. A list
 * scrolled to its very top stays there and shows the items inserted above, as a feed or an
 * inbox does (not one that starts at its end, whose items above are older ones). The
 * scrollbar is drawn from the estimates, so it can shift a little while new rows are measured.
 * `stickToBottom()` starts the list at its end and keeps it there while items are added, as a
 * chat needs; [startAtEnd] only starts there. A [ListHandle] scrolls to an item from code.
 * Items that do not fill the list are at its top; with [fillFromBottom] they are at its bottom,
 * as the first messages of a chat stand above its composer.
 */
class VirtualList internal constructor(
    private val count: Int,
    private val keyOf: ((Int) -> Any)?,
    private val estimatedHeight: Float,
    private val handle: ListHandle?,
    private val item: Div.(Int) -> Unit,
) : Div() {
    private var startsAtEnd = false

    // The rows built in the last layout, for the indices from [from] up to [to]. Within one
    // element the items do not change, so a row is the same for the same index; rows made
    // while measuring, before they are placed, wait in [made].
    private var shown = ArrayList<Div>()
    private var spare = ArrayList<Div>()
    private val made = HashMap<Int, Div>()
    private var from = 0
    private var to = 0
    private var fillerUnit = 0f

    // How much of the filler above is not in the layout, see [leftOutAbove].
    private var leftOut = 0.0
    private var before: Div? = null
    private var after: Div? = null

    // Of the layout running, for paint.
    private lateinit var window: Window
    private lateinit var memory: ListMemory
    private var measureWidth = 0f
    private var viewport = 0f
    private var alignEnd = false

    // Whether rows that do not fill the list are at its bottom: the box above them, which stands
    // for the rows that are not built, grows into the room they leave.
    private var fillsUpwards = false

    init {
        style.overflowY = Overflow.Scroll
    }

    /** Starts the list scrolled to its end, as a log does; unlike `stickToBottom()` it does not stay there. */
    fun startAtEnd(start: Boolean = true): VirtualList = apply { startsAtEnd = start }

    /**
     * Puts items that do not fill the list at its bottom instead of its top, as a chat shows its
     * first messages above the composer. Once they fill it the list scrolls as any other; add
     * [stickToBottom] to begin at the last item and follow new ones.
     */
    fun fillFromBottom(): VirtualList = apply {
        fillsUpwards = true
        style.display = Display.Flex
        style.direction = FlexDirection.Column
    }

    override val kind: String get() = "list"

    // The rows are built while the list is laid out, from [item], which cannot be compared.
    override val renderedChildren: List<Element> get() = emptyList()

    override val placesOwnScroll: Boolean get() = true

    override val leftOutAbove: Double get() = leftOut

    // Of a long list the layout's sum is as rough as a `Float` is there.
    override fun scrollRange(): Double {
        if (node.contentHeight < ROUGH_HEIGHT) return super.scrollRange()
        val s = node.style
        val rows = if (shown.isEmpty()) 0f else shown.last().node.let { it.y + it.height } - shown.first().node.y
        val fillers = (from + count - to) * fillerUnit.toDouble()
        return max(0.0, fillers + rows + s.padding.vertical + s.borderWidths.vertical - node.height)
    }

    override fun describe(into: MutableList<String>) {
        into.add("count=$count")
        into.add("estimatedHeight=$estimatedHeight")
        if (startsAtEnd) into.add("startAtEnd")
        super.describe(into)
    }

    // The numbers that stand as keys for the items of a list without keys, by their last digits:
    // the heights are looked up for every row in view in every frame, and each lookup would box
    // its number again. A viewport shows fewer rows than this holds.
    private var numbers: Array<Int?>? = null

    private fun keyAt(index: Int): Any {
        val given = keyOf
        if (given != null) return given(index)
        val kept = numbers ?: arrayOfNulls<Int>(KEPT_NUMBERS).also { numbers = it }
        val slot = index and (KEPT_NUMBERS - 1)
        val known = kept[slot]
        if (known != null && known == index) return known
        kept[slot] = index
        return kept[slot]!!
    }

    // -----------------------------------------------------------------------------------------
    // Layout: decide where to be and build the rows for it
    // -----------------------------------------------------------------------------------------

    override fun prepare(cx: Window) {
        window = cx
        val state = cx.state(elementId)
        val mem = state.slot(MEMORY) { ListMemory() }
        memory = mem
        handle?.attach(cx, elementId, mem)
        val n = count
        // Where the list was before the window was made again, taken once it has items (they
        // often come after the first frame).
        val restored = state.restoredList
        if (restored != null && n > 0) {
            state.restoredList = null
            restoreList(mem, restored, n, state.offsetY)
        }
        // The first frame knows neither size; the window's is the best guess, and paint asks
        // for another frame if rows turn out to be missing.
        measureWidth = if (mem.width.isNaN()) cx.width else mem.width
        viewport = if (mem.viewport.isNaN()) cx.height else mem.viewport
        alignEnd = false
        made.clear()
        if (keyOf != null && mem.heights.size > 2 * n + PRUNE_SLACK) mem.prune(n, ::keyAt)

        val indexBefore = mem.anchorIndex
        follow(mem, n)
        val shift = mem.anchorIndex - indexBefore
        var bottomAt = -1
        val request = handle?.take() ?: ListHandle.NONE
        when {
            request == ListHandle.END -> bottomAt = n - 1
            request == ListHandle.TOP -> {
                mem.anchorIndex = handle!!.index
                mem.anchorOffset = handle.offset
            }
            request == ListHandle.REVEAL -> bottomAt = reveal(mem, handle!!.index, n)
            !mem.started -> if (startsAtEnd || sticksToBottom) bottomAt = n - 1
            state.offsetY != mem.lastScrollY -> {
                // The offset points into the rows of the last paint, which are counted as they
                // were then: items may have come or gone above them since.
                anchorAt(mem, state.offsetY, n - shift)
                if (mem.anchorIndex + shift < 0) mem.anchorOffset = 0f
                mem.anchorIndex = max(0, mem.anchorIndex + shift)
            }
            sticksToBottom && mem.atEnd -> bottomAt = n - 1
        }
        mem.started = true
        // Seen: a second layout in this frame must not take it for another scroll.
        mem.lastScrollY = state.offsetY

        if (n == 0) {
            mem.anchorIndex = 0
            mem.anchorOffset = 0f
            mem.anchorKey = null
            build(0, 0, mem)
            return
        }
        if (bottomAt >= 0) {
            alignBottom(mem, min(bottomAt, n - 1))
            alignEnd = bottomAt >= n - 1
        }
        normalize(mem, n)

        // Rows from the anchor down until the viewport is full.
        var y = -mem.anchorOffset
        var i = mem.anchorIndex
        while (i < n && y < viewport) y += heightOf(i++)
        var start = mem.anchorIndex
        if (i == n && y < viewport && !alignEnd && !mem.viewport.isNaN()) {
            // The items run out above the bottom edge: the end shows, as in any scroll container,
            // so the rows above the anchor that fill the rest are needed too. The anchor stays,
            // and scrolling to it stops at the end by itself: the viewport is the one painted
            // last, and in a box that has got lower since (a phone turned on its side) the items
            // no longer run out.
            while (start > 0 && y < viewport) y += heightOf(--start)
        }
        mem.anchorKey = keyAt(mem.anchorIndex)
        // Rows show behind the system's buttons too where the list ends at them.
        var end = i
        var below = y - viewport
        while (end < n && below < cx.roomUnderBar) below += heightOf(end++)
        // And in the padding at the top, where a list scrolls up under a bar that floats over
        // it (underTop) and the status bar: the rows above the anchor that fill that much.
        var first = start
        var above = mem.anchorOffset
        val padding = style.padding.top
        while (first > 0 && above < padding) above += heightOf(--first)
        build(max(0, first - OVERSCAN), min(n, max(end, i + OVERSCAN)), mem)
    }

    // Puts the anchor where restored says: by its item's key where it has one that was saved,
    // as after any change of the items, otherwise by its index. A list that was at its end and
    // keeps to its end starts there again.
    private fun restoreList(mem: ListMemory, restored: SavedState, n: Int, scrollY: Double) {
        val atEnd = restored.getBoolean(LIST_AT_END) == true
        mem.anchorIndex = (restored.getInt(LIST_INDEX) ?: 0).coerceIn(0, n - 1)
        mem.anchorOffset = max(0f, restored.getFloat(LIST_OFFSET) ?: 0f)
        mem.anchorKey = restored.getString(LIST_KEY_STRING) ?: restored.getLong(LIST_KEY_LONG) ?: restored.getInt(LIST_KEY_INT)
        mem.atEnd = atEnd
        mem.started = !(atEnd && (startsAtEnd || sticksToBottom))
        mem.lastScrollY = scrollY
    }

    /** Height of item [index]: as known for this width, or measured now. */
    private fun heightOf(index: Int): Float {
        val mem = memory
        val key = keyAt(index)
        val known = mem.heights[key]
        if (known != null && known.generation == mem.generation) return known.height
        val cx = window
        val height = cx.measureHeight(rowFor(index).layout(cx), measureWidth)
        mem.record(key, height)
        return height
    }

    private fun rowFor(index: Int): Div {
        if (index >= from && index < to && index - from < shown.size) return shown[index - from]
        made[index]?.let { return it }
        val row = Div()
        row.id(keyAt(index))
        val build = item
        row.build(index)
        if (fillsUpwards) row.style.shrink = 0f
        made[index] = row
        return row
    }

    /**
     * After the items changed: finds the anchor's item again by its key, so that the view stays
     * on it. A list shown from its very top stays at its top instead, and shows what came above
     * (a conversation that moved up, a new photo), unless it is one that starts at its end: there
     * items above are older ones loaded while scrolling up, and the view must stay on its item.
     */
    private fun follow(mem: ListMemory, n: Int) {
        val key = mem.anchorKey
        val index = mem.anchorIndex
        if (key == null || keyOf == null || (index < n && keyAt(index) == key)) return
        if (index == 0 && mem.anchorOffset <= 0f && !startsAtEnd && !sticksToBottom) return
        var distance = 1
        while (index + distance < n || index - distance >= 0) {
            val down = index + distance
            if (down < n && keyAt(down) == key) {
                mem.anchorIndex = down
                return
            }
            val up = index - distance
            if (up in 0 until n && keyAt(up) == key) {
                mem.anchorIndex = up
                return
            }
            distance++
        }
        // Gone: what is in its place now takes over.
    }

    /** Sets the anchor from a scroll offset [y], with the geometry of the last paint. */
    private fun anchorAt(mem: ListMemory, y: Double, n: Int) {
        val first = mem.shownFrom
        val shownCount = mem.shownTo - first
        val tops = mem.tops
        val unit = mem.fillerHeight.toDouble()
        val at = y - mem.leftOut
        var index: Int
        var offset: Float
        if (shownCount > 0 && at >= tops[0] && at < tops[shownCount]) {
            var r = 0
            while (tops[r + 1] <= at) r++
            index = first + r
            offset = (at - tops[r]).toFloat()
        } else if (unit <= 0.0) {
            index = 0
            offset = y.toFloat()
        } else if (shownCount <= 0 || at < tops[0]) {
            index = floor(y / unit).toInt().coerceIn(0, max(0, first - 1))
            offset = (y - index * unit).toFloat()
        } else {
            val k = floor((at - tops[shownCount]) / unit).toInt()
            index = mem.shownTo + k
            offset = (at - tops[shownCount] - k * unit).toFloat()
        }
        if (index >= n) {
            index = max(0, n - 1)
            offset = Float.POSITIVE_INFINITY
        }
        mem.anchorIndex = index
        mem.anchorOffset = max(0f, offset)
    }

    /** For [ListHandle.revealItem]: the item to align with the bottom edge, or -1 to stay or align its top. */
    private fun reveal(mem: ListMemory, target: Int, n: Int): Int {
        if (n == 0) return -1
        val index = target.coerceIn(0, n - 1)
        normalize(mem, n)
        if (index < mem.anchorIndex || (index == mem.anchorIndex && mem.anchorOffset > 0f)) {
            mem.anchorIndex = index
            mem.anchorOffset = 0f
            return -1
        }
        var y = -mem.anchorOffset
        var i = mem.anchorIndex
        while (i < index && y < viewport) y += heightOf(i++)
        if (i == index && y + heightOf(index) <= viewport) return -1
        if (heightOf(index) >= viewport) {
            mem.anchorIndex = index
            mem.anchorOffset = 0f
            return -1
        }
        return index
    }

    /** Puts the bottom of item [index] at the bottom edge, or the first item at the top if they do not reach. */
    private fun alignBottom(mem: ListMemory, index: Int) {
        var y = 0f
        var i = index + 1
        while (i > 0 && y < viewport) y += heightOf(--i)
        mem.anchorIndex = i
        mem.anchorOffset = max(0f, y - viewport)
    }

    /** Moves the anchor to the item its offset points into, measuring the items it passes. */
    private fun normalize(mem: ListMemory, n: Int) {
        var index = mem.anchorIndex.coerceIn(0, max(0, n - 1))
        var offset = mem.anchorOffset
        while (offset < 0f && index > 0) offset += heightOf(--index)
        if (offset < 0f) offset = 0f
        while (index < n - 1) {
            val height = heightOf(index)
            if (offset < height) break
            offset -= height
            index++
        }
        mem.anchorIndex = index
        mem.anchorOffset = offset
    }

    /** Makes the children: a filler for the items above, the rows from [start] to [end], one for those below. */
    private fun build(start: Int, end: Int, mem: ListMemory) {
        val unit = mem.average(estimatedHeight)
        if (start == from && end == to && unit == fillerUnit && made.isEmpty() && children.isNotEmpty()) return
        val rows = spare
        rows.clear()
        for (i in start until end) rows.add(rowFor(i))
        spare = shown
        spare.clear()
        shown = rows
        made.clear()
        from = start
        to = end
        fillerUnit = unit

        clearChildren()
        val above = start * unit.toDouble()
        leftOut = leftOutOf(above)
        if (start > 0 || fillsUpwards) {
            add(filler(before, BEFORE, (above - leftOut).toFloat()).also { before = it; if (fillsUpwards) it.style.grow = 1f })
        }
        for (i in rows.indices) add(rows[i])
        // What is left out above counts here, so that the content is as tall as all its items.
        if (end < count || leftOut > 0.0) {
            add(filler(after, AFTER, ((count - end) * unit.toDouble() + leftOut).toFloat()).also { after = it })
        }
    }

    /**
     * The box for the items out of sight: [kept] where there is one, with its layout if it has
     * [height] already and laid out again otherwise. The height follows the average of the
     * rows measured, so it changes with nearly every row that comes in: a new box each time
     * was most of what scrolling a list made.
     */
    private fun filler(kept: Div?, key: String, height: Float): Div {
        if (kept != null) {
            val current = kept.style.height
            if (current !is Px || current.value != height) {
                kept.style.height = Px(height)
                kept.restyled()
            }
            return kept
        }
        val box = Div()
        box.id(key)
        box.style.height = Px(height)
        box.style.shrink = 0f
        return box
    }

    // -----------------------------------------------------------------------------------------
    // Paint: scroll to the anchor, then remember what came of it
    // -----------------------------------------------------------------------------------------

    override fun paint(origin: Point, cx: Window) {
        if (node.style.display != Display.None && ::memory.isInitialized) {
            val state = cx.state(elementId)
            val s = node.style
            val r = memory.anchorIndex - from
            if (alignEnd) {
                // Kept within the range by the scroll container, which knows it only now.
                state.scrollY = Float.POSITIVE_INFINITY
            } else if (r >= 0 && r < shown.size) {
                state.offsetY = leftOut + (shown[r].node.y - (s.padding.top + s.borderWidths.top)) + memory.anchorOffset
            }
        }
        super.paint(origin, cx)
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val mem = memory
        val state = cx.state(elementId)
        val s = node.style
        val innerTop = s.padding.top + s.borderWidths.top
        val innerWidth = node.width - s.padding.horizontal - s.borderWidths.horizontal
        val innerHeight = node.height - s.padding.vertical - s.borderWidths.vertical
        // Rows measured at another width (a guess, or before a resize) are estimates from now on.
        if (innerWidth != measureWidth) mem.generation++
        mem.width = innerWidth
        mem.viewport = innerHeight

        val n = shown.size
        if (mem.tops.size < n + 1) mem.tops = FloatArray(max(n + 1, mem.tops.size * 2))
        val tops = mem.tops
        for (r in 0 until n) {
            val row = shown[r]
            tops[r] = row.node.y - innerTop
            // The key the row was made with: asking for it again could box an index every frame.
            mem.record(row.explicitKey!!, row.node.height)
        }
        tops[n] = if (n > 0) tops[n - 1] + shown[n - 1].node.height else (from * fillerUnit.toDouble() - leftOut).toFloat()
        mem.leftOut = leftOut
        mem.shownFrom = from
        mem.shownTo = to
        mem.fillerHeight = fillerUnit

        // Where it ended up, kept within the range and perhaps moved by a ScrollHandle.
        mem.lastScrollY = state.offsetY
        mem.atEnd = state.offsetY >= state.rangeY - ScrollHandle.AT_END_SLOP
        if (count > 0) {
            anchorAt(mem, state.offsetY, count)
            mem.anchorKey = keyAt(mem.anchorIndex)
        }
        // As `tops` are.
        val scroll = (state.offsetY - leftOut).toFloat()
        var last = min(mem.anchorIndex, count - 1)
        // Above the rows that were laid out (kept within a range that turned out shorter): the next
        // layout has the ones in view.
        while (last + 1 in from..<to && tops[last + 1 - from] < scroll + innerHeight) last++
        mem.lastIndex = last
        handle?.painted(cx)
        // Rows missing at an edge (shorter than measured, a jump, a new size): another layout
        // with what is known now fills them in.
        val covered = (from == 0 || tops[0] <= scroll + COVER_SLOP) &&
            (to == count || tops[n] >= scroll + innerHeight - COVER_SLOP)
        if (!covered) cx.requestAnimationFrame()
    }

    internal companion object {
        const val MEMORY = "kpui.list"
        const val BEFORE = "kpui.before"
        const val AFTER = "kpui.after"
        const val OVERSCAN = 2
        const val PRUNE_SLACK = 1024

        // How many boxed item numbers a list keeps: a power of two, see `keyAt`.
        const val KEPT_NUMBERS = 64
        const val COVER_SLOP = 0.5f
    }
}

/** Creates a standalone [VirtualList], see [ParentElement.list]. */
fun list(
    count: Int,
    key: ((Int) -> Any)? = null,
    estimatedHeight: Px = 40.px,
    handle: ListHandle? = null,
    block: VirtualList.() -> Unit = {},
    item: Div.(Int) -> Unit,
): VirtualList = VirtualList(count, key, estimatedHeight.value, handle, item).apply(block)

/**
 * Adds a virtualised list whose rows may each have their own height (see [VirtualList]).
 * [key] names the item at an index, so that heights and the scroll position follow items when
 * the data changes; without it the index is the key. [block] styles the list itself (give it a
 * height or `flex1()`), [item] builds the row for an index:
 *
 * ```
 * list(count = messages.size, key = { messages[it].id }, block = { flex1(); stickToBottom() }) { index ->
 *     text(messages[index].text)
 * }
 * ```
 *
 * With [fillFromBottom][VirtualList.fillFromBottom] in [block], rows that do not fill the list
 * are at its bottom.
 *
 * When every row has the same height, [uniformList] is cheaper.
 */
fun ParentElement.list(
    count: Int,
    key: ((Int) -> Any)? = null,
    estimatedHeight: Px = 40.px,
    handle: ListHandle? = null,
    block: VirtualList.() -> Unit = {},
    item: Div.(Int) -> Unit,
): VirtualList = add(VirtualList(count, key, estimatedHeight.value, handle, item).apply(block))

// The keys under which a list's place is saved (Window.saveState).
private const val LIST_INDEX = "list.index"
private const val LIST_OFFSET = "list.offset"
private const val LIST_AT_END = "list.end"
private const val LIST_KEY_STRING = "list.key.s"
private const val LIST_KEY_LONG = "list.key.l"
private const val LIST_KEY_INT = "list.key.i"

// The place of the VirtualList whose memory [state] holds, or null when it has none yet.
internal fun saveListState(state: ElementState): SavedState? {
    val mem = state.slots[VirtualList.MEMORY] as? ListMemory ?: return null
    if (!mem.started) return null
    val out = SavedState()
    out.putInt(LIST_INDEX, mem.anchorIndex)
    out.putFloat(LIST_OFFSET, mem.anchorOffset)
    out.putBoolean(LIST_AT_END, mem.atEnd)
    when (val key = mem.anchorKey) {
        is String -> out.putString(LIST_KEY_STRING, key)
        is Long -> out.putLong(LIST_KEY_LONG, key)
        is Int -> out.putInt(LIST_KEY_INT, key)
    }
    return out
}

// Whether [saved] is a list's place, as saveListState writes it.
internal fun isListState(saved: SavedState): Boolean = saved.getInt(LIST_INDEX) != null
