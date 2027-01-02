package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** One entry of a [HitboxList] as an object, made when input has to be delivered to it. */
internal class Hitbox(val id: ElementId, val bounds: Rect, val element: Div) {
    /**
     * The turn the element was painted in ([HitboxList.beginTurn]), or -1: its [bounds] are as it
     * lies before the turn, and a pointer is brought there before the element hears of it.
     */
    var turn = -1
}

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
    // it that the clips leave visible, with the [Div.touchOutset] around the box.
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

    /** How many of the elements are out of input with what is in them ([Div.inert]). */
    private var inertElements = 0

    /** How many of the elements take input around their box too ([Div.touchOutset]). */
    private var outsetElements = 0

    // -----------------------------------------------------------------------------------------
    // Turns: the hitboxes of what is painted in a turned layer (`rotate()`) keep the box the
    // element has before the turn, as its draw operations do. A turn says which of them these
    // are, a stretch of the list, and how they were turned, so that a pointer can be brought
    // to where it is for them. Turns nest as the layers do. Most windows have none.
    // -----------------------------------------------------------------------------------------

    /** How many turns the list has. */
    var turnCount = 0
        private set

    /** The turn that is being painted in, or -1. */
    var openTurn = -1
        private set

    // Three per turn: its first hitbox, one past its last (while it is open, -1), and the turn
    // around it or -1.
    private var turnRanges = IntArray(0)

    // Eight per turn: the point it turns around, the cosine and the sine of its angle
    // (clockwise), and the clip around it (left, top, right, bottom), all as the turn around
    // it has them, or the window.
    private var turnNumbers = FloatArray(0)

    /** Where [toLocal] and [toWindow] put the point they worked out. */
    var mappedX = 0f
        private set
    var mappedY = 0f
        private set

    /**
     * Begins a turn by the angle with the cosine [cos] and the sine [sin], clockwise, around
     * ([pivotX], [pivotY]): the hitboxes added until [endTurn] are inside it. [clip] is what
     * is visible of the turned content, in the coordinates around the turn; `null` for all.
     */
    fun beginTurn(pivotX: Float, pivotY: Float, cos: Float, sin: Float, clip: Rect?) {
        if (turnCount * 3 == turnRanges.size) {
            val capacity = max(4, turnCount * 2)
            turnRanges = turnRanges.copyOf(capacity * 3)
            turnNumbers = turnNumbers.copyOf(capacity * 8)
        }
        val index = turnCount++
        turnRanges[index * 3] = size
        turnRanges[index * 3 + 1] = -1
        turnRanges[index * 3 + 2] = openTurn
        val at = index * 8
        val n = turnNumbers
        n[at] = pivotX
        n[at + 1] = pivotY
        n[at + 2] = cos
        n[at + 3] = sin
        n[at + 4] = clip?.left ?: Float.NEGATIVE_INFINITY
        n[at + 5] = clip?.top ?: Float.NEGATIVE_INFINITY
        n[at + 6] = clip?.right ?: Float.POSITIVE_INFINITY
        n[at + 7] = clip?.bottom ?: Float.POSITIVE_INFINITY
        openTurn = index
    }

    /** Ends the turn begun last. One that nothing in it takes input in is forgotten. */
    fun endTurn() {
        val index = openTurn
        if (index < 0) return
        openTurn = turnRanges[index * 3 + 2]
        if (turnRanges[index * 3] == size && index == turnCount - 1) {
            turnCount--
        } else {
            turnRanges[index * 3 + 1] = size
        }
    }

    /** The innermost turn the hitbox at [index] is in, or -1. */
    fun turnOf(index: Int): Int {
        val ranges = turnRanges
        // The turn begun last at or before the hitbox is the innermost, if it has not ended
        // before it; else one of the turns around that one.
        var turn = turnCount - 1
        while (turn >= 0 && ranges[turn * 3] > index) turn--
        while (turn >= 0) {
            val end = ranges[turn * 3 + 1]
            if (end < 0 || end > index) return turn
            turn = ranges[turn * 3 + 2]
        }
        return -1
    }

    /**
     * Brings the window's point ([x], [y]) to where it is for what was painted in [turn], into
     * [mappedX] and [mappedY]. Returns `false` when the point is outside what a clip around one
     * of the turns leaves visible: nothing in the turn is under it then. Without [clipped] the
     * clips are not asked, as for a drag that goes on outside them.
     */
    fun toLocal(turn: Int, x: Float, y: Float, clipped: Boolean = true): Boolean {
        if (turn < 0) {
            mappedX = x
            mappedY = y
            return true
        }
        if (!toLocal(turnRanges[turn * 3 + 2], x, y, clipped)) return false
        val n = turnNumbers
        val at = turn * 8
        val px = mappedX
        val py = mappedY
        if (clipped && (px < n[at + 4] || px >= n[at + 6] || py < n[at + 5] || py >= n[at + 7])) return false
        val dx = px - n[at]
        val dy = py - n[at + 1]
        // Back by the angle.
        mappedX = n[at] + dx * n[at + 2] + dy * n[at + 3]
        mappedY = n[at + 1] + dy * n[at + 2] - dx * n[at + 3]
        return true
    }

    /**
     * Brings a distance ([dx], [dy]) in the window, as a wheel's or a fling's, to what it is for
     * what was painted in [turn], into [mappedX] and [mappedY]: turned back, wherever it is.
     */
    fun toLocalDistance(turn: Int, dx: Float, dy: Float) {
        var x = dx
        var y = dy
        var current = turn
        val n = turnNumbers
        // Turns only add up, so the order does not matter.
        while (current >= 0) {
            val cos = n[current * 8 + 2]
            val sin = n[current * 8 + 3]
            val nx = x * cos + y * sin
            y = y * cos - x * sin
            x = nx
            current = turnRanges[current * 3 + 2]
        }
        mappedX = x
        mappedY = y
    }

    /** Brings the point ([x], [y]) of what was painted in [turn] to where it is in the window, into [mappedX] and [mappedY]. */
    fun toWindow(turn: Int, x: Float, y: Float) {
        var px = x
        var py = y
        var current = turn
        val n = turnNumbers
        while (current >= 0) {
            val at = current * 8
            val dx = px - n[at]
            val dy = py - n[at + 1]
            px = n[at] + dx * n[at + 2] - dy * n[at + 3]
            py = n[at + 1] + dx * n[at + 3] + dy * n[at + 2]
            current = turnRanges[current * 3 + 2]
        }
        mappedX = px
        mappedY = py
    }

    /**
     * The smallest upright rectangle of the window around [rect] of what was painted in [turn],
     * cut to what the clips around the turns leave; [rect] itself without a turn.
     */
    fun toWindow(turn: Int, rect: Rect): Rect {
        if (turn < 0) return rect
        var left = rect.left
        var top = rect.top
        var right = rect.right
        var bottom = rect.bottom
        var current = turn
        val n = turnNumbers
        while (current >= 0) {
            val at = current * 8
            val cos = n[at + 2]
            val sin = n[at + 3]
            // The box around the four corners, turned.
            val cx = (left + right) / 2f - n[at]
            val cy = (top + bottom) / 2f - n[at + 1]
            val halfWidth = (right - left) / 2f
            val halfHeight = (bottom - top) / 2f
            val middleX = n[at] + cx * cos - cy * sin
            val middleY = n[at + 1] + cx * sin + cy * cos
            val reachX = abs(halfWidth * cos) + abs(halfHeight * sin)
            val reachY = abs(halfWidth * sin) + abs(halfHeight * cos)
            left = max(middleX - reachX, n[at + 4])
            top = max(middleY - reachY, n[at + 5])
            right = max(left, min(middleX + reachX, n[at + 6]))
            bottom = max(top, min(middleY + reachY, n[at + 7]))
            current = turnRanges[current * 3 + 2]
        }
        return Rect(left, top, right - left, bottom - top)
    }

    /** Where the hitbox at [index] lies in the window: its [bounds], or the upright box around them once turned. */
    fun windowBounds(index: Int): Rect {
        val box = bounds(index)
        return if (turnCount == 0) box else toWindow(turnOf(index), box)
    }

    /** [visibleBounds] as [windowBounds] has the bounds. */
    fun windowVisibleBounds(index: Int): Rect {
        val box = visibleBounds(index)
        return if (turnCount == 0) box else toWindow(turnOf(index), box)
    }

    fun clear() {
        // References must go, or the list would keep elements of old frames alive.
        ids.fill(null, 0, size)
        elements.fill(null, 0, size)
        size = 0
        hasOwnClips = false
        backHandlers = 0
        gestureExclusions = 0
        screenOnHolders = 0
        inertElements = 0
        outsetElements = 0
        turnCount = 0
        openTurn = -1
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
    fun add(id: ElementId, element: Div, bounds: Rect, clip: Rect?, parent: Int, clipDepth: Int): Int =
        add(id, element, bounds.x, bounds.y, bounds.width, bounds.height, clip, parent, clipDepth)

    /** [add] of a box given as numbers, as a box that is painted has them. */
    fun add(id: ElementId, element: Div, x: Float, y: Float, width: Float, height: Float, clip: Rect?, parent: Int, clipDepth: Int): Int {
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
        if (element.isInert) inertElements++
        if (element.hasTouchOutset) outsetElements++
        val at = index * 8
        rects[at] = x
        rects[at + 1] = y
        rects[at + 2] = width
        rects[at + 3] = height
        if (element.hasTouchOutset) clipOutset(at, element, clip) else clipTo(at, clip)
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

    /** [clipTo] for a box that takes input around it: what the clips leave of the larger one, or nothing once the box is out of sight. */
    private fun clipOutset(at: Int, element: Div, clip: Rect?) {
        clipTo(at, clip)
        val r = rects
        if (r[at + 6] <= 0f || r[at + 7] <= 0f) return
        val x = element.touchOutsetX
        val y = element.touchOutsetY
        val left = max(r[at] - x, clip?.left ?: Float.NEGATIVE_INFINITY)
        val top = max(r[at + 1] - y, clip?.top ?: Float.NEGATIVE_INFINITY)
        r[at + 4] = left
        r[at + 5] = top
        r[at + 6] = max(0f, min(r[at] + r[at + 2] + x, clip?.right ?: Float.POSITIVE_INFINITY) - left)
        r[at + 7] = max(0f, min(r[at + 1] + r[at + 3] + y, clip?.bottom ?: Float.POSITIVE_INFINITY) - top)
    }

    fun bounds(index: Int): Rect {
        val at = index * 8
        return Rect(rects[at], rects[at + 1], rects[at + 2], rects[at + 3])
    }

    /** The part of the box at [index] that the clips left visible. */
    fun visibleBounds(index: Int): Rect {
        val at = index * 8 + 4
        val visible = Rect(rects[at], rects[at + 1], rects[at + 2], rects[at + 3])
        return if (outsetElements > 0 && elements[index]!!.hasTouchOutset) visible.intersect(bounds(index)) else visible
    }

    fun hitbox(index: Int): Hitbox {
        val hitbox = Hitbox(ids[index]!!, bounds(index), elements[index]!!)
        if (turnCount > 0) hitbox.turn = turnOf(index)
        return hitbox
    }

    /** The hitbox registered last for [id], or -1. */
    fun indexOf(id: ElementId): Int {
        val hash = id.hashCode()
        for (i in size - 1 downTo 0) if (hashes[i] == hash && ids[i] == id) return i
        return -1
    }

    /**
     * Whether the element at [index], or one around it, takes itself and what is in it out of
     * input ([Div.inert]). What is in a popover is not in the element the popover hangs from.
     */
    fun isInert(index: Int): Boolean {
        if (inertElements == 0) return false
        var current = index
        while (current >= 0) {
            val element = elements[current]!!
            if (element.isInert) return true
            if (element.endsPointerChain) return false
            current = parents[current]
        }
        return false
    }

    /**
     * The topmost hitbox that takes input and whose visible part contains the point, or -1; see
     * [Div.touchOutset] for a point beside a box that takes input around it.
     */
    fun indexAt(x: Float, y: Float): Int {
        if (turnCount > 0 || outsetElements > 0) return searchedIndexAt(x, y)
        val r = rects
        for (i in size - 1 downTo 0) {
            val at = i * 8 + 4
            if (x >= r[at] && x < r[at] + r[at + 2] && y >= r[at + 1] && y < r[at + 1] + r[at + 3] && !isInert(i)) return i
        }
        return -1
    }

    /**
     * [indexAt] for a list with turns, where the point is brought into each turn its hitboxes are
     * tested in, or with touch outsets. A point only in the outset of a box is kept in mind while
     * the search goes on: a nearer box may come, or one that holds the point itself. That one
     * wins if it lies beside the box with the outset, and loses if it lies behind it.
     */
    private fun searchedIndexAt(x: Float, y: Float): Int {
        val r = rects
        var near = -1
        var nearest = Float.POSITIVE_INFINITY
        var turn = -2
        var inside = true
        var px = x
        var py = y
        for (i in size - 1 downTo 0) {
            val own = turnOf(i)
            if (own != turn) {
                turn = own
                inside = toLocal(own, x, y)
                px = mappedX
                py = mappedY
            }
            if (!inside) continue
            val at = i * 8 + 4
            if (px < r[at] || px >= r[at] + r[at + 2] || py < r[at + 1] || py >= r[at + 1] + r[at + 3] || isInert(i)) continue
            val away = if (outsetElements > 0 && elements[i]!!.hasTouchOutset) squaredDistance(i, px, py) else 0f
            if (away > 0f) {
                if (away < nearest) {
                    near = i
                    nearest = away
                }
                continue
            }
            return if (near >= 0 && isBehind(i, near)) near else i
        }
        return near
    }

    /** The square of how far the point is from the box at [index]; 0 in it. */
    private fun squaredDistance(index: Int, x: Float, y: Float): Float {
        val at = index * 8
        val dx = max(0f, max(rects[at] - x, x - (rects[at] + rects[at + 2])))
        val dy = max(0f, max(rects[at + 1] - y, y - (rects[at + 1] + rects[at + 3])))
        return dx * dx + dy * dy
    }

    /** Whether the box at [index] is around the one at [front], or lies under its middle. */
    private fun isBehind(index: Int, front: Int): Boolean {
        var current = parents[front]
        while (current >= 0) {
            if (current == index) return true
            current = parents[current]
        }
        val middle = (if (turnCount > 0) toWindow(turnOf(front), bounds(front)) else bounds(front)).center
        val at = index * 8
        var mx = middle.x
        var my = middle.y
        if (turnCount > 0) {
            toLocal(turnOf(index), mx, my, clipped = false)
            mx = mappedX
            my = mappedY
        }
        return mx >= rects[at] && mx <= rects[at] + rects[at + 2] && my >= rects[at + 1] && my <= rects[at + 1] + rects[at + 3]
    }

    /**
     * Makes this list a copy of the hitboxes of [source] from [first] on, as a cached view keeps
     * them: parents inside the range count from [first], those outside become -1, and clip
     * depths count from [clipDepth]. The turns of [source] from [firstTurn] on, those begun
     * since the view began, come along.
     */
    fun assign(source: HitboxList, first: Int, clipDepth: Int, firstTurn: Int = source.turnCount) {
        clear()
        val turns = source.turnCount - firstTurn
        if (turns > 0) {
            if (turns * 3 > turnRanges.size) {
                turnRanges = IntArray(turns * 3)
                turnNumbers = FloatArray(turns * 8)
            }
            for (t in 0 until turns) {
                val from = (firstTurn + t) * 3
                val around = source.turnRanges[from + 2]
                turnRanges[t * 3] = source.turnRanges[from] - first
                turnRanges[t * 3 + 1] = source.turnRanges[from + 1] - first
                turnRanges[t * 3 + 2] = if (around >= firstTurn) around - firstTurn else -1
            }
            source.turnNumbers.copyInto(turnNumbers, 0, firstTurn * 8, source.turnCount * 8)
            turnCount = turns
        }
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
        inertElements = if (source.inertElements == 0) 0 else source.countFrom(first) { it.isInert }
        outsetElements = if (source.outsetElements == 0) 0 else source.countFrom(first) { it.hasTouchOutset }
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
        inertElements += view.inertElements
        outsetElements += view.outsetElements
        if (view.turnCount > 0) appendTurns(view, first)
    }

    /** Appends the turns of a cached view whose hitboxes now begin at [first]; the outermost are inside [openTurn]. */
    private fun appendTurns(view: HitboxList, first: Int) {
        val base = turnCount
        val total = base + view.turnCount
        if (total * 3 > turnRanges.size) {
            val capacity = max(total, turnCount * 2)
            turnRanges = turnRanges.copyOf(capacity * 3)
            turnNumbers = turnNumbers.copyOf(capacity * 8)
        }
        for (t in 0 until view.turnCount) {
            val around = view.turnRanges[t * 3 + 2]
            val to = (base + t) * 3
            turnRanges[to] = first + view.turnRanges[t * 3]
            turnRanges[to + 1] = first + view.turnRanges[t * 3 + 1]
            turnRanges[to + 2] = if (around < 0) openTurn else base + around
        }
        view.turnNumbers.copyInto(turnNumbers, base * 8, 0, view.turnCount * 8)
        turnCount = total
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
        if (view.inertElements > 0) {
            for (i in first until size) if (toElements[i]!!.isInert) inertElements++
        }
        if (view.outsetElements > 0) {
            for (i in first until size) if (toElements[i]!!.hasTouchOutset) outsetElements++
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
            val area = windowVisibleBounds(i)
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
            val area = windowVisibleBounds(i)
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
            if (outsetElements > 0 && elements[i]!!.hasTouchOutset) clipOutset(at, elements[i]!!, clip) else clipTo(at, clip)
        }
    }
}
