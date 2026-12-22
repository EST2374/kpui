package dev.kpui

import kotlin.math.max
import kotlin.math.min

/** One entry of a [HitboxList] as an object, made when input has to be delivered to it. */
internal class Hitbox(val id: ElementId, val bounds: Rect, val element: Div)

/**
 * The areas that take input, in paint order. Every interactive element registers one per frame,
 * visible or not, so a long list means thousands of them: they are rows in arrays that are kept
 * between frames instead of objects.
 *
 * A [Window] has one list for the frame it painted last. A cached view has one for what its
 * elements registered; there, [parents] count from the view's first hitbox and [clipDepths] from
 * the clips around the view, so the rows can be appended to the window's list wherever the view
 * ends up.
 */
internal class HitboxList {
    var size = 0
        private set

    var ids = arrayOfNulls<ElementId>(0)
        private set
    var elements = arrayOfNulls<Div>(0)
        private set

    /** Index of the hitbox of the nearest interactive ancestor, or -1. */
    var parents = IntArray(0)
        private set

    /** Number of clips in effect where the hitbox was registered. */
    var clipDepths = IntArray(0)
        private set

    // Hash of each id, to find one without touching the ids themselves.
    private var hashes = IntArray(0)

    // Eight numbers per hitbox: x, y, width and height of the element's box, then of the part of
    // it that the clips leave visible.
    private var rects = FloatArray(0)

    /** In a view's list: whether a clip of the view's own elements encloses one of the hitboxes. */
    var hasOwnClips = false
        private set

    /** How many of the elements take the back action ([Div.onBack]), so the window need not look. */
    var backHandlers = 0
        private set

    /** How many of the elements keep the system's gestures off ([Div.systemGestureExclusion]). */
    var gestureExclusions = 0
        private set

    /** How many of the elements keep the screen on ([Div.keepScreenOn]). */
    var screenOnHolders = 0
        private set

    fun clear() {
        // References must go, or the list would keep elements of old frames alive.
        ids.fill(null, 0, size)
        elements.fill(null, 0, size)
        size = 0
        hasOwnClips = false
        backHandlers = 0
        gestureExclusions = 0
        screenOnHolders = 0
    }

    private fun reserve(count: Int) {
        if (count <= parents.size) return
        val capacity = max(count, max(parents.size * 2, 8))
        ids = ids.copyOf(capacity)
        elements = elements.copyOf(capacity)
        parents = parents.copyOf(capacity)
        clipDepths = clipDepths.copyOf(capacity)
        hashes = hashes.copyOf(capacity)
        rects = rects.copyOf(capacity * 8)
    }

    /** Appends a hitbox for [bounds], of which [clip] leaves a part visible, and returns its index. */
    fun add(id: ElementId, element: Div, bounds: Rect, clip: Rect?, parent: Int, clipDepth: Int): Int {
        reserve(size + 1)
        val index = size++
        ids[index] = id
        elements[index] = element
        hashes[index] = id.hashCode()
        parents[index] = parent
        clipDepths[index] = clipDepth
        if (element.backHandler != null) backHandlers++
        if (element.excludesSystemGestures) gestureExclusions++
        if (element.keepsScreenOn) screenOnHolders++
        val at = index * 8
        rects[at] = bounds.x
        rects[at + 1] = bounds.y
        rects[at + 2] = bounds.width
        rects[at + 3] = bounds.height
        clipTo(at, clip)
        return index
    }

    /** Writes the visible part of the box whose numbers start at [at]; the same as `Rect.intersect`. */
    private fun clipTo(at: Int, clip: Rect?) {
        val r = rects
        if (clip == null) {
            r[at + 4] = r[at]
            r[at + 5] = r[at + 1]
            r[at + 6] = r[at + 2]
            r[at + 7] = r[at + 3]
            return
        }
        val left = max(r[at], clip.left)
        val top = max(r[at + 1], clip.top)
        r[at + 4] = left
        r[at + 5] = top
        r[at + 6] = max(0f, min(r[at] + r[at + 2], clip.right) - left)
        r[at + 7] = max(0f, min(r[at + 1] + r[at + 3], clip.bottom) - top)
    }

    fun bounds(index: Int): Rect {
        val at = index * 8
        return Rect(rects[at], rects[at + 1], rects[at + 2], rects[at + 3])
    }

    /** The part of the box at [index] that the clips left visible. */
    fun visibleBounds(index: Int): Rect {
        val at = index * 8 + 4
        return Rect(rects[at], rects[at + 1], rects[at + 2], rects[at + 3])
    }

    fun hitbox(index: Int): Hitbox = Hitbox(ids[index]!!, bounds(index), elements[index]!!)

    /** The hitbox registered last for [id], or -1. */
    fun indexOf(id: ElementId): Int {
        val hash = id.hashCode()
        for (i in size - 1 downTo 0) if (hashes[i] == hash && ids[i] == id) return i
        return -1
    }

    /** The topmost hitbox whose visible part contains the point, or -1. */
    fun indexAt(x: Float, y: Float): Int {
        val r = rects
        for (i in size - 1 downTo 0) {
            val at = i * 8 + 4
            if (x >= r[at] && x < r[at] + r[at + 2] && y >= r[at + 1] && y < r[at + 1] + r[at + 3]) return i
        }
        return -1
    }

    /**
     * Makes this list a copy of the hitboxes of [source] from [first] on, as a cached view keeps
     * them: parents inside the range count from [first], those outside become -1, and clip
     * depths count from [clipDepth].
     */
    fun assign(source: HitboxList, first: Int, clipDepth: Int) {
        clear()
        val count = source.size - first
        if (count > parents.size) {
            // Exactly as large as needed: thousands of views keep one of these each.
            ids = arrayOfNulls(count)
            elements = arrayOfNulls(count)
            parents = IntArray(count)
            clipDepths = IntArray(count)
            hashes = IntArray(count)
            rects = FloatArray(count * 8)
        }
        source.ids.copyInto(ids, 0, first, source.size)
        source.elements.copyInto(elements, 0, first, source.size)
        source.hashes.copyInto(hashes, 0, first, source.size)
        source.rects.copyInto(rects, 0, first * 8, source.size * 8)
        for (i in 0 until count) {
            val parent = source.parents[first + i]
            parents[i] = if (parent >= first) parent - first else -1
            val depth = source.clipDepths[first + i] - clipDepth
            clipDepths[i] = depth
            if (depth > 0) hasOwnClips = true
        }
        backHandlers = if (source.backHandlers == 0) 0 else source.countFrom(first) { it.backHandler != null }
        gestureExclusions = if (source.gestureExclusions == 0) 0 else source.countFrom(first) { it.excludesSystemGestures }
        screenOnHolders = if (source.screenOnHolders == 0) 0 else source.countFrom(first) { it.keepsScreenOn }
        size = count
    }

    /**
     * Appends the hitboxes of a cached view. Those without a parent in [view] get [parent], and
     * [clipDepth] is the number of clips around the view now.
     */
    fun append(view: HitboxList, parent: Int, clipDepth: Int) {
        val count = view.size
        if (count == 0) return
        val first = size
        if (first + count > parents.size) reserve(first + count)
        // One loop over arrays held in locals rather than a copyInto per array: a cached view has
        // a box or two, and on Kotlin/Native each copyInto is a call with checks that costs
        // more than the copy, as does reading a property again in every step (M9).
        val toIds = ids
        val toElements = elements
        val toHashes = hashes
        val toParents = parents
        val toDepths = clipDepths
        val toRects = rects
        val fromIds = view.ids
        val fromElements = view.elements
        val fromHashes = view.hashes
        val fromParents = view.parents
        val fromDepths = view.clipDepths
        val fromRects = view.rects
        for (i in 0 until count) {
            val to = first + i
            toIds[to] = fromIds[i]
            toElements[to] = fromElements[i]
            toHashes[to] = fromHashes[i]
            val inner = fromParents[i]
            toParents[to] = if (inner < 0) parent else first + inner
            toDepths[to] = clipDepth + fromDepths[i]
            val at = to * 8
            val from = i * 8
            for (k in 0 until 8) toRects[at + k] = fromRects[from + k]
        }
        size = first + count
        backHandlers += view.backHandlers
        gestureExclusions += view.gestureExclusions
        screenOnHolders += view.screenOnHolders
    }

    /**
     * Appends the hitboxes [from] until [to] of a cached view's list [view], as a part of the
     * view's picture put together again around views inside it that painted anew. A parent
     * inside [view] becomes [base] plus its index there, or, once [shifted], the index
     * [newIndex] gives for it here; one outside gets [parent]. [clipDepth] is the number of
     * clips around the view.
     */
    fun appendRange(
        view: HitboxList, from: Int, to: Int, parent: Int, clipDepth: Int,
        base: Int, shifted: Boolean, newIndex: IndexMap,
    ) {
        val count = to - from
        if (count <= 0) return
        val first = size
        if (first + count > parents.size) reserve(first + count)
        val toIds = ids
        val toElements = elements
        val toHashes = hashes
        val toParents = parents
        val toDepths = clipDepths
        val toRects = rects
        val fromIds = view.ids
        val fromElements = view.elements
        val fromHashes = view.hashes
        val fromParents = view.parents
        val fromDepths = view.clipDepths
        val fromRects = view.rects
        // In blocks where nothing changes: a list of thousands of rows copies all of theirs
        // when one row paints again.
        fromIds.copyInto(toIds, first, from, to)
        fromElements.copyInto(toElements, first, from, to)
        fromHashes.copyInto(toHashes, first, from, to)
        fromRects.copyInto(toRects, first * 8, from * 8, to * 8)
        for (i in 0 until count) {
            val source = from + i
            val target = first + i
            val inner = fromParents[source]
            toParents[target] = if (inner < 0) parent else if (!shifted) base + inner else newIndex.map(inner)
            toDepths[target] = clipDepth + fromDepths[source]
        }
        size = first + count
        if (view.backHandlers > 0) {
            for (i in first until size) if (toElements[i]!!.backHandler != null) backHandlers++
        }
        if (view.gestureExclusions > 0) {
            for (i in first until size) if (toElements[i]!!.excludesSystemGestures) gestureExclusions++
        }
        if (view.screenOnHolders > 0) {
            for (i in first until size) if (toElements[i]!!.keepsScreenOn) screenOnHolders++
        }
    }

    /** Turns an index into one list into an index into another. */
    fun interface IndexMap {
        fun map(index: Int): Int
    }

    /** How many of the hitboxes from [first] on belong to elements that [match]. */
    private inline fun countFrom(first: Int, match: (Div) -> Boolean): Int {
        var count = 0
        for (i in first until size) if (match(elements[i]!!)) count++
        return count
    }

    /** The visible parts of the boxes of elements with [Div.systemGestureExclusion], in paint order. */
    fun gestureExclusionAreas(): List<Rect> {
        if (gestureExclusions == 0) return emptyList()
        val areas = ArrayList<Rect>(gestureExclusions)
        for (i in 0 until size) {
            if (!elements[i]!!.excludesSystemGestures) continue
            val area = visibleBounds(i)
            if (area.width > 0f && area.height > 0f) areas.add(area)
        }
        return areas
    }

    /** The smallest rectangle around the visible parts of the elements with [Div.inputMethodArea], or `null`. */
    fun inputMethodArea(): Rect? {
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (i in 0 until size) {
            if (!elements[i]!!.isInputMethodArea) continue
            val area = visibleBounds(i)
            if (area.width <= 0f || area.height <= 0f) continue
            left = min(left, area.x); top = min(top, area.y)
            right = max(right, area.x + area.width); bottom = max(bottom, area.y + area.height)
        }
        return if (left > right) null else Rect(left, top, right - left, bottom - top)
    }

    /** Moves every box by ([dx], [dy]) and works out again what [clip] leaves visible of it. */
    fun move(dx: Float, dy: Float, clip: Rect?) {
        val r = rects
        for (i in 0 until size) {
            val at = i * 8
            if (dx != 0f) r[at] += dx
            if (dy != 0f) r[at + 1] += dy
            clipTo(at, clip)
        }
    }
}
