package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What a [Window] keeps of a [View] it rendered: the element tree, its layout nodes, the draw
 * operations and the hitboxes. While the view is unchanged, the window hands all of that out
 * again instead of rendering, laying out and painting the view (see `ViewElement`).
 *
 * A cache is never updated after a render; a view that renders again gets a new one. That keeps
 * the question "is this still current?" to comparing what was recorded here with the present.
 */
internal class ViewCache(
    val window: Window,
    val view: View,
    /** Id of the element around the view; with [view] it says where in the window the cache belongs. */
    val parentId: ElementId?,
    /** [Window] bumps its epoch when everything has to render again. */
    val epoch: Int,
    /** Text attributes the view inherited; different ones mean different text inside it. */
    val textStyle: TextStyle,
) {
    /** Taken before `render` runs, so a change that arrives while it runs is not lost. */
    val version: Any = view.version

    /** Set when something only this window knows about changed: hover, focus, scrolling, time. */
    var stale = false

    /** False until render and layout went through; an exception in between leaves a husk. */
    var ready = false

    // The lists below stay `null` while they are empty. A window with thousands of cached views
    // walks all of them in every frame, and each list would be one more object to fetch.

    /** Other entities whose `state` was read while rendering or painting, and their versions then. */
    private var dependencies: ArrayList<Entity>? = null
    private var dependencyVersions: ArrayList<Any>? = null

    /** Caches of the views embedded directly in this one. */
    var children: ArrayList<ViewCache>? = null
        private set

    /** Element state used by this view's own elements; kept alive while the cache is reused. */
    var states: ArrayList<ElementState>? = null
        private set

    var lastFrame = 0L
    var checkedFrame = 0L
    var checkedClean = false

    var content: Element? = null
    var node: LayoutNode? = null

    // --- What painting produced -----------------------------------------------------------------

    var painted = false

    /** [LayoutNode.layoutPass] of [node] when it was painted: unchanged means same geometry. */
    var paintedPass = 0

    /** Draw operations in window coordinates, valid while the view's box is at ([opsX], [opsY]). */
    var ops: List<DrawOp> = emptyList()
    var opsX = 0f
    var opsY = 0f

    /**
     * Hitboxes in paint order, valid while the box is at ([hitboxX], [hitboxY]) under [clip].
     * They move in every frame the view moves, the operations only when they are visible, which
     * is why the two keep separate positions.
     */
    var hitboxes: Array<Hitbox> = NO_HITBOXES
    var hitboxX = 0f
    var hitboxY = 0f
    var clip: Rect? = null

    /**
     * For each hitbox the index of its parent in [hitboxes], or -1 if that is outside the view;
     * `null` if all are outside.
     */
    var hitboxParents: IntArray? = null

    /**
     * For each hitbox how many clips of this view's own elements enclose it; `null` if none
     * does. The visible part of such a hitbox cannot be derived from [clip] alone.
     */
    var hitboxDepths: IntArray? = null

    // Bounds of everything [ops] draw, measured on first use.
    private var inkMeasured = false
    private var inkLeft = 0f
    private var inkTop = 0f
    private var inkRight = 0f
    private var inkBottom = 0f
    private var inkUnboundedX = false

    // --- Scratch values while this view is being laid out or painted ----------------------------

    var outer: ViewCache? = null
    var opStart = 0
    var hitboxStart = 0
    var clipDepth = 0

    /** Records that the view read `state` of [entity], so a change of it renders the view again. */
    fun dependOn(entity: Entity) {
        if (entity.trackedBy === this) return
        entity.trackedBy = this
        val known = dependencies ?: ArrayList<Entity>(2).also { dependencies = it }
        val versions = dependencyVersions ?: ArrayList<Any>(2).also { dependencyVersions = it }
        // Views in between may have taken the mark over; repainting must not add the entity twice.
        if (ready) for (i in known.indices) if (known[i] === entity) return
        known.add(entity)
        versions.add(entity.version)
        entity.retainedBy(window)
    }

    fun addChild(cache: ViewCache) {
        (children ?: ArrayList<ViewCache>(2).also { children = it }).add(cache)
    }

    fun addState(state: ElementState) {
        (states ?: ArrayList<ElementState>(2).also { states = it }).add(state)
    }

    /** Whether the view and everything it read are as they were when it rendered. */
    fun isCurrent(): Boolean {
        if (!ready || stale || !view.cacheable || view.version !== version) return false
        val known = dependencies ?: return true
        val versions = dependencyVersions ?: return true
        for (i in known.indices) if (known[i].version !== versions[i]) return false
        return true
    }

    /** Ends this cache's claim on its entities; they stop asking [window] for frames. */
    fun release() {
        if (view.cache === this) view.cache = null
        view.releasedBy(window)
        val known = dependencies ?: return
        for (i in known.indices) {
            val entity = known[i]
            // The mark would otherwise keep this cache, and with it the view's elements, alive.
            if (entity.trackedBy === this) entity.trackedBy = null
            entity.releasedBy(window)
        }
    }

    fun opsChanged() { inkMeasured = false }

    /** Moves [ops] by a whole number of device pixels of a window with the given [scale]. */
    fun translateOps(dx: Float, dy: Float, scale: Float) {
        val moved = ArrayList<DrawOp>(ops.size)
        for (i in ops.indices) moved.add(ops[i].translated(dx, dy, scale))
        ops = moved
        if (inkMeasured) {
            inkLeft += dx; inkRight += dx
            inkTop += dy; inkBottom += dy
        }
    }

    /**
     * Whether [ops], moved by ([dx], [dy]), can touch [area]. Errs on the side of `true`: the
     * answer only decides whether operations that would draw nothing are left out of the scene.
     */
    fun drawsInto(area: Rect, dx: Float, dy: Float): Boolean {
        if (ops.isEmpty()) return false
        if (!inkMeasured) measureInk()
        if (inkBottom + dy < area.top || inkTop + dy > area.bottom) return false
        return inkUnboundedX || (inkRight + dx >= area.left && inkLeft + dx <= area.right)
    }

    private fun measureInk() {
        inkMeasured = true
        inkUnboundedX = false
        inkLeft = Float.POSITIVE_INFINITY
        inkTop = Float.POSITIVE_INFINITY
        inkRight = Float.NEGATIVE_INFINITY
        inkBottom = Float.NEGATIVE_INFINITY
        for (i in ops.indices) {
            when (val op = ops[i]) {
                is DrawOp.Quad -> include(op.bounds.left, op.bounds.top, op.bounds.right, op.bounds.bottom)
                is DrawOp.Picture -> include(op.bounds.left, op.bounds.top, op.bounds.right, op.bounds.bottom)
                is DrawOp.Shadow -> {
                    val shadow = op.shadow
                    // A blur reaches about three sigma, and sigma is half the blur radius.
                    val reach = max(0f, shadow.spread) + 2f * shadow.blur + 1f
                    include(
                        op.bounds.left + shadow.offsetX - reach, op.bounds.top + shadow.offsetY - reach,
                        op.bounds.right + shadow.offsetX + reach, op.bounds.bottom + shadow.offsetY + reach,
                    )
                }
                is DrawOp.Text -> {
                    // A layout does not say how wide the box is that its lines are aligned in, so
                    // only the vertical extent is known; one line of slack covers tall glyphs.
                    val line = op.layout.height / max(1, op.layout.lineCount)
                    inkTop = min(inkTop, op.y - line)
                    inkBottom = max(inkBottom, op.y + op.layout.height + line)
                    inkUnboundedX = true
                }
                is DrawOp.Vector -> {
                    val points = op.path.points
                    val reach = if (op.stroke != null) op.strokeWidth * max(abs(op.scaleX), abs(op.scaleY)) + 1f else 1f
                    var j = 0
                    while (j + 1 < points.size) {
                        val x = op.x + points[j] * op.scaleX
                        val y = op.y + points[j + 1] * op.scaleY
                        include(x - reach, y - reach, x + reach, y + reach)
                        j += 2
                    }
                }
                is DrawOp.PushClip, DrawOp.PopClip, is DrawOp.PushLayer, DrawOp.PopLayer -> {}
            }
        }
    }

    private fun include(left: Float, top: Float, right: Float, bottom: Float) {
        inkLeft = min(inkLeft, left)
        inkTop = min(inkTop, top)
        inkRight = max(inkRight, right)
        inkBottom = max(inkBottom, bottom)
    }

    companion object {
        val NO_HITBOXES = emptyArray<Hitbox>()
    }
}
