package dev.kpui

import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** What a [Window] needs from the platform it lives on. Implemented by the desktop and Android hosts. */
interface WindowHost {
    val textSystem: TextSystem

    /** Schedule a call to [Window.draw] soon. Must be callable from any thread. */
    fun requestFrame()

    /** Schedule a call to [Window.draw] in about [delayMillis] milliseconds. */
    fun requestFrameAfter(delayMillis: Long)

    fun setCursor(cursor: Cursor)

    /** Called when the focused element starts or stops accepting text (soft keyboard on Android). */
    fun setTextInputActive(active: Boolean)

    var clipboardText: String?
}

/**
 * Identity of an element across frames: the chain of keys from the root down to the element.
 * A key is the value passed to `id(...)`, or the element's position among its siblings.
 */
class ElementId internal constructor(val parent: ElementId?, val key: Any) {
    private val hash: Int = (parent?.hash ?: 17) * 31 + key.hashCode()

    override fun hashCode(): Int = hash

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ElementId || other.hash != hash) return false
        return key == other.key && parent == other.parent
    }

    override fun toString(): String = (parent?.toString()?.plus("/") ?: "") + key
}

/** State that survives while an element with the same [ElementId] keeps being rendered. */
class ElementState internal constructor() {
    /** Scroll offsets of a scroll container. After assigning one, call [Window.invalidate] with the element's id. */
    var scrollX = 0f
    var scrollY = 0f
    internal var maxScrollX = 0f
    internal var maxScrollY = 0f
    internal var lastFrame = 0L

    /** The view cache that listed this state last, so each lists it once. */
    internal var recordedBy: Any? = null

    /**
     * Free-form storage for custom elements and components. A change that should show needs
     * [Window.invalidate] with the element's id, like a change of the scroll offsets.
     */
    val slots = HashMap<Any, Any?>()

    inline fun <reified T : Any> slot(key: Any, create: () -> T): T {
        val existing = slots[key]
        if (existing is T) return existing
        return create().also { slots[key] = it }
    }
}

fun interface Easing {
    fun transform(t: Float): Float

    companion object {
        val Linear = Easing { it }
        val EaseOut = Easing { 1f - (1f - it) * (1f - it) * (1f - it) }
        val EaseInOut = Easing { if (it < 0.5f) 4f * it * it * it else 1f - 4f * (1f - it) * (1f - it) * (1f - it) }
    }
}

private class Animation(var value: Float) {
    var from = value
    var to = value
    var startNanos = 0L
}

internal class Hitbox(
    val id: ElementId,
    val bounds: Rect,
    val visibleBounds: Rect,
    /** Assigned again in every frame: a cached view's hitboxes are kept, what encloses them is not. */
    var parent: Hitbox?,
    val element: Div,
) {
    /** Position in the list of the frame's hitboxes. */
    var index = 0

    /** Number of clips in effect where it was registered. */
    var clipDepth = 0
}

/**
 * A window: owns the root [View], turns it into a [Scene] every frame and routes input to
 * elements. It is platform-independent; a [WindowHost] feeds it events and displays the scene.
 *
 * A frame runs in three steps, like in GPUI: `render` builds the element tree, layout sizes it,
 * and paint emits draw operations and registers hitboxes for the next round of input. A view
 * that did not change since the last frame skips all three: the window kept what they produced.
 */
class Window(private val host: WindowHost, private val root: View) {
    var width = 0f
        private set
    var height = 0f
        private set

    /** Device pixels per logical pixel. */
    var scale = 1f
        private set

    /** Time of the frame being drawn, from a monotonic clock. */
    var frameTimeNanos = 0L
        private set

    /** Text attributes the root starts with; elements refine them with `textColor`, `textSize`, ... */
    var defaultTextStyle = TextStyle()
        set(value) { field = value; requestFrame() }

    val text = TextLayoutCache(host.textSystem)
    val scene = Scene()

    private val clock = TimeSource.Monotonic.markNow()
    private var frame = 0L
    private var animating = false
    private var disposed = false

    // Tree-walk state, valid during layout and paint.
    private var currentId: ElementId? = null
    private val textStyles = ArrayList<TextStyle>()
    private val clips = ArrayList<Rect>()
    private var currentHitbox: Hitbox? = null

    // Interaction state, carried from frame to frame.
    private var hitboxes = ArrayList<Hitbox>()

    // Built from `hitboxes` when someone asks for a hitbox by id, which most frames nobody does.
    private var hitboxIndex: HashMap<ElementId, Hitbox>? = null
    private val states = HashMap<ElementId, ElementState>()
    private var mouse: Point? = null
    private var hovered: Set<ElementId> = emptySet()
    private var pressed: List<ElementId> = emptyList()
    private var active: Set<ElementId> = emptySet()
    private var cursor = Cursor.Default

    var focused: ElementId? = null
        private set

    // View caching, see ViewCache. `epoch` moves on when no cache may be used any more.
    private val viewCaches = HashMap<ElementId, ViewCache>()
    private val replacedCaches = ArrayList<ViewCache>()
    private var currentView: ViewCache? = null
    private var liveViews = 0

    /** The thread that is inside [draw] right now; `state` it reads belongs to [currentView]. */
    @Volatile internal var drawingThread: Any? = null
        private set

    // The pairs of equal ids and of equal text styles compared last. Sibling views all sit
    // under the same two ids and inherit the same two styles, one from the frame they rendered
    // in and one from this frame.
    private var matchedKept: ElementId? = null
    private var matchedCurrent: ElementId? = null
    private var matchedKeptStyle: TextStyle? = null
    private var matchedCurrentStyle: TextStyle? = null
    private var epoch = 0
    private var bounds = Rect.Zero
    private var uncachedViews = false
    @Volatile private var refreshRequested = false

    /** Whether the last frame had a view with [View.cacheable] off; such a window follows every change. */
    @Volatile internal var hasUncachedViews = false
        private set

    /**
     * Called at the end of every [draw] with the timings of that frame. Meant for the benchmark
     * harness: while it is `null` (the default) the window reads no clocks and counts nothing.
     * Measuring costs two clock reads per rendered view, which shows up in trees with thousands
     * of views.
     */
    @InternalKpuiApi
    var onFrameStats: ((FrameStats) -> Unit)? = null
        set(value) {
            field = value
            frameStats = if (value != null) frameStats ?: FrameStats() else null
        }

    /** Non-null exactly while [onFrameStats] is set; elements add their share during layout. */
    internal var frameStats: FrameStats? = null
        private set

    init {
        Kpui.register(this)
    }

    fun nowNanos(): Long = clock.elapsedNow().inWholeNanoseconds

    /**
     * Asks the host for a frame. Unchanged views are reused in it; to have a view rendered
     * again, call [Entity.notify] on it, [invalidate] for one of its elements, or [refresh].
     * An element that calls this while it is laid out or painted gets its view rendered again.
     */
    fun requestFrame() {
        currentView?.stale = true
        scheduleFrame()
    }

    /** Like [requestFrame] in about [delayMillis] milliseconds, e.g. for a blinking caret. */
    fun requestFrameAfter(delayMillis: Long) {
        currentView?.stale = true
        if (!disposed) host.requestFrameAfter(delayMillis)
    }

    /** Ask for another frame right after this one; used while something is animating. */
    fun requestAnimationFrame() {
        currentView?.stale = true
        animating = true
    }

    /** Asks for a frame in which every view renders again. Safe to call from any thread. */
    fun refresh() {
        refreshRequested = true
        scheduleFrame()
    }

    /**
     * Has the view that contains the element [id] rendered again in the next frame. Needed after
     * changing something that `render` does not see as `state`: an [ElementState] or anything
     * else an element looks up while it is laid out or painted. Call it on the UI thread.
     */
    fun invalidate(id: ElementId) {
        var current: ElementId? = id
        var cache: ViewCache? = null
        while (current != null && cache == null) {
            if (current.key is View) cache = viewCaches[current]
            current = current.parent
        }
        if (cache != null) cache.stale = true else refreshRequested = true
        scheduleFrame()
    }

    /** Asks the host for a frame without touching any view; safe from any thread. */
    internal fun scheduleFrame() {
        if (!disposed) host.requestFrame()
    }

    var clipboardText: String?
        get() = host.clipboardText
        set(value) { host.clipboardText = value }

    fun dispose() {
        disposed = true
        Kpui.unregister(this)
        for (cache in viewCaches.values) cache.release()
        viewCaches.clear()
        // Only there after a frame that threw before it got to release them.
        for (i in replacedCaches.indices) replacedCaches[i].release()
        replacedCaches.clear()
    }

    // -----------------------------------------------------------------------------------------
    // Frame
    // -----------------------------------------------------------------------------------------

    /**
     * Produces the scene for a window of the given size in logical pixels. Pass [timeNanos]
     * only to get deterministic animations, e.g. in tests.
     */
    fun draw(width: Float, height: Float, scale: Float = 1f, timeNanos: Long = nowNanos()): Scene {
        drawingThread = currentThread()
        try {
            return drawFrame(width, height, scale, timeNanos)
        } finally {
            currentView = null
            drawingThread = null
        }
    }

    private fun drawFrame(width: Float, height: Float, scale: Float, timeNanos: Long): Scene {
        // Elements may look at the size and the scale of the window, and pixel snapping depends
        // on the scale, so a change of either leaves nothing to reuse.
        val resized = width != this.width || height != this.height || scale != this.scale
        if (resized) bounds = Rect(0f, 0f, width, height)
        if (refreshRequested) {
            refreshRequested = false
            epoch++
        } else if (resized) {
            epoch++
        }
        this.width = width
        this.height = height
        this.scale = scale
        frameTimeNanos = timeNanos
        frame++
        animating = false
        val stats = frameStats
        val started = if (stats != null) nowNanos() else 0L
        stats?.reset()

        scene.clear()
        currentId = null
        currentHitbox = null
        enterView(null)
        liveViews = 0
        uncachedViews = false
        clips.clear()
        textStyles.clear()
        textStyles.add(defaultTextStyle)

        val rootElement = ViewElement(root)
        val node = rootElement.layout(this)
        Layout.compute(node, width, height)
        val laidOut = if (stats != null) nowNanos() else 0L

        // Most frames have about as many hitboxes as the one before; sizing for that spares
        // growing the list step by step.
        hitboxes = ArrayList(hitboxes.size)
        hitboxIndex = null
        rootElement.paint(Point.Zero, this)
        val painted = if (stats != null) nowNanos() else 0L
        dropUnusedViews()

        updateHover()
        val focusedId = focused
        if (focusedId != null && hitbox(focusedId) == null) setFocus(null)
        val stale = states.entries.iterator()
        while (stale.hasNext()) if (stale.next().value.lastFrame < frame - 1) stale.remove()
        text.endFrame()
        if (animating) requestFrame()
        if (stats != null) {
            // Views render while the layout tree is built, so their time is taken out of layout.
            stats.layoutNanos = laidOut - started - stats.renderNanos
            stats.paintNanos = painted - laidOut
            stats.totalNanos = nowNanos() - started
            stats.drawOps = scene.size
            onFrameStats?.invoke(stats)
        }
        return scene
    }

    // -----------------------------------------------------------------------------------------
    // API for elements, valid during layout and paint
    // -----------------------------------------------------------------------------------------

    fun pushId(key: Any): ElementId = ElementId(currentId, key).also { currentId = it }

    fun popId() { currentId = currentId?.parent }

    val textStyle: TextStyle get() = textStyles.last()

    fun pushTextStyle(style: TextStyle) { textStyles.add(style) }

    fun popTextStyle() { textStyles.removeAt(textStyles.lastIndex) }

    fun isHovered(id: ElementId): Boolean = id in hovered
    fun isActive(id: ElementId): Boolean = id in active
    fun isFocused(id: ElementId): Boolean = id == focused

    fun state(id: ElementId): ElementState {
        val state = states.getOrPut(id) { ElementState() }
        state.lastFrame = frame
        val view = currentView
        if (view != null && state.recordedBy !== view) {
            state.recordedBy = view
            view.addState(state)
        }
        return state
    }

    /**
     * Rounds a logical coordinate to the nearest device pixel so edges and text stay crisp.
     *
     * An edge exactly between two pixels goes to the higher one. Such edges are common (half a
     * logical pixel, or a whole one at a scale of 1.5) and arrive here with the rounding error
     * of the sums that produced them, a little below or above the middle. The bias keeps that
     * error from deciding: the same box then snaps the same way wherever it is, which a cached
     * view that is moved instead of painted again relies on.
     */
    fun snap(value: Float): Float = (value * scale + SNAP_BIAS).roundToInt() / scale

    fun snap(rect: Rect): Rect {
        val left = snap(rect.x)
        val top = snap(rect.y)
        return Rect(left, top, snap(rect.right) - left, snap(rect.bottom) - top)
    }

    fun pushClip(bounds: Rect, radii: Corners = Corners.Zero) {
        scene.pushClip(bounds, radii)
        clips.add(clips.lastOrNull()?.intersect(bounds) ?: bounds)
    }

    fun popClip() {
        scene.popClip()
        clips.removeAt(clips.lastIndex)
    }

    internal fun pushHitbox(id: ElementId, bounds: Rect, element: Div) {
        val visible = clips.lastOrNull()?.intersect(bounds) ?: bounds
        val hitbox = Hitbox(id, bounds, visible, currentHitbox, element)
        hitbox.clipDepth = clips.size
        register(hitbox)
        currentHitbox = hitbox
    }

    internal fun popHitbox() { currentHitbox = currentHitbox?.parent }

    private fun register(hitbox: Hitbox) {
        hitbox.index = hitboxes.size
        hitboxes.add(hitbox)
        hitboxIndex = null
    }

    /** The hitbox the element [id] registered in the last painted frame, or so far in this one. */
    private fun hitbox(id: ElementId): Hitbox? {
        var index = hitboxIndex
        if (index == null) {
            index = HashMap(hitboxes.size * 4 / 3 + 1)
            for (i in hitboxes.indices) index[hitboxes[i].id] = hitboxes[i]
            hitboxIndex = index
        }
        return index[id]
    }

    /**
     * Moves a value towards [target] over [durationMillis] and returns where it is in this
     * frame. The first call for a given [id] and [key] starts at the target, so elements do
     * not animate in when they first appear.
     */
    fun animate(
        id: ElementId,
        key: Any,
        target: Float,
        durationMillis: Int = 150,
        easing: Easing = Easing.EaseOut,
    ): Float {
        val animation = state(id).slot(key) { Animation(target) }
        if (animation.to != target) {
            animation.from = animation.value
            animation.to = target
            animation.startNanos = frameTimeNanos
        }
        if (animation.value != animation.to) {
            val elapsed = (frameTimeNanos - animation.startNanos) / 1_000_000f
            val t = if (durationMillis <= 0) 1f else (elapsed / durationMillis).coerceIn(0f, 1f)
            animation.value =
                if (t >= 1f) animation.to
                else animation.from + (animation.to - animation.from) * easing.transform(t)
            if (animation.value != animation.to) requestAnimationFrame()
        }
        return animation.value
    }

    // -----------------------------------------------------------------------------------------
    // View caching, used by ViewElement
    // -----------------------------------------------------------------------------------------

    private fun enterView(cache: ViewCache?) {
        currentView = cache
    }

    /** Called for every `state` read on the thread that draws this window. */
    internal fun trackRead(entity: Entity) {
        val view = currentView ?: return
        if (entity !== view.view) view.dependOn(entity)
    }

    /**
     * The cache of [view] as a child of the current element if nothing it was built from
     * changed, marked as used in this frame together with the views inside it. `null` means the
     * view has to render. Call it before pushing the view's id.
     */
    internal fun reusableView(view: View): ViewCache? {
        // A view without a cache anywhere is new, which is every view of a first frame.
        var cache = view.cache ?: return null
        if (cache.window !== this || !sameId(cache.parentId, currentId)) {
            // The view is shown a second time, here or in another window.
            cache = viewCaches[ElementId(currentId, view)] ?: return null
        }
        // Used in this frame already: the view is shown twice under the same element. The two
        // share an id but need layout nodes of their own, so the second one renders.
        if (cache.lastFrame == frame) return null
        if (cache.view !== view || !sameTextStyle(cache.textStyle, textStyle) || !isClean(cache)) return null
        keep(cache)
        currentView?.addChild(cache)
        return cache
    }

    private fun sameId(kept: ElementId?, current: ElementId?): Boolean {
        if (kept === current || (kept === matchedKept && current === matchedCurrent)) return true
        if (kept != current) return false
        matchedKept = kept
        matchedCurrent = current
        return true
    }

    private fun sameTextStyle(kept: TextStyle, current: TextStyle): Boolean {
        if (kept === current || (kept === matchedKeptStyle && current === matchedCurrentStyle)) return true
        if (kept != current) return false
        matchedKeptStyle = kept
        matchedCurrentStyle = current
        return true
    }

    /** A view is clean if it and every view inside it are; asked once per frame and cache. */
    private fun isClean(cache: ViewCache): Boolean {
        if (cache.checkedFrame == frame) return cache.checkedClean
        var clean = cache.epoch == epoch && cache.isCurrent()
        val children = cache.children
        if (children != null) {
            var i = 0
            while (clean && i < children.size) clean = isClean(children[i++])
        }
        cache.checkedFrame = frame
        cache.checkedClean = clean
        return clean
    }

    /** Elements of a reused view are not visited, so what they would have kept alive is kept here. */
    private fun keep(cache: ViewCache) {
        cache.lastFrame = frame
        if (cache.registered) liveViews++
        val used = cache.states
        if (used != null) for (i in used.indices) used[i].lastFrame = frame
        val children = cache.children
        if (children != null) for (i in children.indices) keep(children[i])
    }

    /** Starts a new cache for [view]; everything up to [endView] is attributed to it. */
    internal fun beginView(id: ElementId, view: View): ViewCache {
        val cache = ViewCache(this, view, id.parent, epoch, textStyle)
        // The entities of the cache this replaces are released at the end of the frame, after
        // the new one took hold of them, so they do not lose and regain the window in between.
        val replaced = viewCaches.put(id, cache)
        if (replaced != null) {
            replaced.registered = false
            replacedCaches.add(replaced)
            // Counted when it was used earlier in this frame, and not among the caches any more.
            if (replaced.lastFrame == frame) liveViews--
        }
        view.cache = cache
        view.retainedBy(this)
        cache.lastFrame = frame
        liveViews++
        if (!view.cacheable) uncachedViews = true
        currentView?.addChild(cache)
        cache.outer = currentView
        enterView(cache)
        return cache
    }

    internal fun endView(cache: ViewCache) {
        enterView(cache.outer)
        // Not kept: the outer cache is replaced sooner or later, and this would hold on to it.
        cache.outer = null
    }

    internal fun beginViewPaint(cache: ViewCache) {
        cache.outer = currentView
        cache.opStart = scene.size
        cache.floatStart = scene.floatCount
        cache.intStart = scene.intCount
        cache.objectStart = scene.objectCount
        cache.hitboxStart = hitboxes.size
        cache.clipDepth = clips.size
        cache.painted = false
        cache.startCapture()
        enterView(cache)
    }

    /**
     * Keeps what the view painted between [beginViewPaint] and now, for [replayView]. With
     * [complete] false, painting threw part-way and there is nothing worth keeping.
     */
    internal fun endViewPaint(cache: ViewCache, x: Float, y: Float, complete: Boolean) {
        val outer = cache.outer
        enterView(outer)
        cache.outer = null
        if (!complete) return
        if (cache.partial) outer?.leftOut(cache, 0f, 0f, whole = false)
        cache.opsClip = clips.lastOrNull()
        if (scene.size > cache.opStart || cache.ops != null) {
            val ops = cache.ops ?: Scene().also { cache.ops = it }
            ops.assign(scene, cache.opStart, cache.floatStart, cache.intStart, cache.objectStart)
        }
        cache.opsChanged()
        cache.opsX = x
        cache.opsY = y

        val first = cache.hitboxStart
        val count = hitboxes.size - first
        var parents: IntArray? = null
        var depths: IntArray? = null
        for (i in 0 until count) {
            val hitbox = hitboxes[first + i]
            val parent = hitbox.parent
            if (parent != null && parent.index >= first) {
                if (parents == null) parents = IntArray(count) { -1 }
                parents[i] = parent.index - first
            }
            val depth = hitbox.clipDepth - cache.clipDepth
            if (depth > 0) {
                if (depths == null) depths = IntArray(count)
                depths[i] = depth
            }
        }
        cache.hitboxes = if (count == 0) ViewCache.NO_HITBOXES else Array(count) { hitboxes[first + it] }
        cache.hitboxParents = parents
        cache.hitboxDepths = depths
        cache.hitboxX = x
        cache.hitboxY = y
        cache.clip = clips.lastOrNull()
        cache.paintedPass = cache.node?.layoutPass ?: 0
        cache.painted = true
    }

    /**
     * Paints a reused view from its cache, with its box now at ([x], [y]). Returns `false` if
     * the cache cannot stand in for painting the elements; the caller then paints them.
     */
    internal fun replayView(cache: ViewCache, x: Float, y: Float): Boolean {
        if (!cache.painted || cache.paintedPass != cache.node?.layoutPass) return false
        val opsDx = x - cache.opsX
        val opsDy = y - cache.opsY
        val boxDx = x - cache.hitboxX
        val boxDy = y - cache.hitboxY
        // Elements snap their edges to device pixels one by one. Moving what they drew gives
        // the same pixels only if it moves by whole pixels.
        if (!wholePixels(opsDx) || !wholePixels(opsDy) || !wholePixels(boxDx) || !wholePixels(boxDy)) return false
        val clip = clips.lastOrNull()
        val boxesMoved = boxDx != 0f || boxDy != 0f || clip != cache.clip
        val depths = cache.hitboxDepths
        if (boxesMoved && depths != null) return false

        // What lies outside the clip draws nothing, so it does not go into the scene at all.
        val visible = cache.drawsInto(clip ?: bounds, opsDx, opsDy)
        // A picture that lacks views which were outside the clip cannot be shown anywhere else:
        // the elements paint, and each view inside is looked at on its own.
        if (visible && cache.partial && (opsDx != 0f || opsDy != 0f || clip != cache.opsClip)) return false
        val capturing = currentView
        if (visible) {
            if (opsDx != 0f || opsDy != 0f) {
                cache.translateOps(opsDx, opsDy, scale)
                cache.opsX = x
                cache.opsY = y
            }
            cache.ops?.let { scene.append(it) }
            if (cache.partial) capturing?.leftOut(cache, 0f, 0f, whole = false)
        } else {
            // The view around this one is being painted and keeps what goes into the scene.
            // It has to know that this part is missing from it.
            capturing?.leftOut(cache, opsDx, opsDy, whole = true)
        }

        val boxes = cache.hitboxes
        val parents = cache.hitboxParents
        if (!boxesMoved) {
            for (i in boxes.indices) {
                val hitbox = boxes[i]
                val parent = parents?.get(i) ?: -1
                hitbox.parent = if (parent < 0) currentHitbox else boxes[parent]
                hitbox.clipDepth = clips.size + (depths?.get(i) ?: 0)
                register(hitbox)
            }
        } else {
            // Hitboxes are shared with the caches of enclosing and embedded views, which keep
            // them for other positions, so moved ones are new objects.
            val first = hitboxes.size
            for (i in boxes.indices) {
                val old = boxes[i]
                val box = if (boxDx != 0f || boxDy != 0f) old.bounds.offset(boxDx, boxDy) else old.bounds
                val parent = parents?.get(i) ?: -1
                val hitbox = Hitbox(
                    old.id, box, clip?.intersect(box) ?: box,
                    if (parent < 0) currentHitbox else hitboxes[first + parent], old.element,
                )
                hitbox.clipDepth = clips.size
                register(hitbox)
            }
            if (boxes.isNotEmpty()) cache.hitboxes = Array(boxes.size) { hitboxes[first + it] }
            cache.hitboxX = x
            cache.hitboxY = y
            cache.clip = clip
        }
        return true
    }

    private fun wholePixels(distance: Float): Boolean {
        if (distance == 0f) return true
        val pixels = distance * scale
        return abs(pixels - pixels.roundToInt()) < 0.001f
    }

    /** Forgets the views that were neither rendered nor reused in this frame. */
    private fun dropUnusedViews() {
        if (liveViews != viewCaches.size) {
            val caches = viewCaches.values.iterator()
            while (caches.hasNext()) {
                val cache = caches.next()
                if (cache.lastFrame != frame) {
                    caches.remove()
                    cache.registered = false
                    cache.release()
                }
            }
        }
        for (i in replacedCaches.indices) replacedCaches[i].release()
        replacedCaches.clear()
        enterView(null)
        hasUncachedViews = uncachedViews
    }

    // -----------------------------------------------------------------------------------------
    // Focus
    // -----------------------------------------------------------------------------------------

    fun focus(id: ElementId) = setFocus(id)

    fun blur() = setFocus(null)

    private fun setFocus(id: ElementId?) {
        if (id == focused) return
        val previous = focused
        focused = id
        // Focus styles and carets are part of what the views of both elements painted.
        previous?.let { invalidate(it) }
        id?.let { invalidate(it) }
        previous?.let { hitbox(it) }?.element?.focusHandler?.invoke(false)
        val target = id?.let { hitbox(it) }?.element
        target?.focusHandler?.invoke(true)
        host.setTextInputActive(target?.textInputHandler != null)
        requestFrame()
    }

    private fun moveFocus(forward: Boolean) {
        val candidates = hitboxes.filter { it.element.focusable && it.element.enabled }
        if (candidates.isEmpty()) return
        val index = candidates.indexOfFirst { it.id == focused }
        val next = when {
            index < 0 -> if (forward) 0 else candidates.lastIndex
            forward -> (index + 1) % candidates.size
            else -> (index - 1 + candidates.size) % candidates.size
        }
        setFocus(candidates[next].id)
    }

    // -----------------------------------------------------------------------------------------
    // Input, called by the host
    // -----------------------------------------------------------------------------------------

    /** Hitboxes under [point], innermost first, followed by its interactive ancestors. */
    private fun chainAt(point: Point): List<Hitbox> {
        for (i in hitboxes.indices.reversed()) {
            val hitbox = hitboxes[i]
            if (hitbox.visibleBounds.contains(point)) return generateSequence(hitbox) { it.parent }.toList()
        }
        return emptyList()
    }

    private fun chainOf(id: ElementId?): List<Hitbox> {
        val hitbox = id?.let { hitbox(it) } ?: return emptyList()
        return generateSequence(hitbox) { it.parent }.toList()
    }

    private inline fun <E : InputEvent> bubble(chain: List<Hitbox>, event: E, handler: (Div) -> ((E) -> Unit)?): Boolean {
        for (hitbox in chain) {
            val element = hitbox.element
            if (!element.enabled) return true
            val callback = handler(element) ?: continue
            event.bounds = hitbox.bounds
            event.propagating = false
            callback(event)
            if (!event.propagating) return true
        }
        return false
    }

    private fun updateHover() {
        val chain = mouse?.let { chainAt(it) } ?: emptyList()
        val now = HashSet<ElementId>(chain.size)
        for (hitbox in chain) now.add(hitbox.id)
        if (now != hovered) {
            val before = hovered
            hovered = now
            for (id in before) {
                if (id in now) continue
                val element = hitbox(id)?.element ?: continue
                if (element.redrawsOnHover) invalidate(id)
                element.hoverHandler?.invoke(false)
            }
            for (hitbox in chain) {
                if (hitbox.id in before) continue
                if (hitbox.element.redrawsOnHover) invalidate(hitbox.id)
                hitbox.element.hoverHandler?.invoke(true)
            }
        }
        val wanted = chain.firstNotNullOfOrNull { hitbox ->
            if (hitbox.element.enabled) hitbox.element.style.cursor else Cursor.Default
        } ?: Cursor.Default
        if (wanted != cursor) {
            cursor = wanted
            host.setCursor(wanted)
        }
    }

    fun mouseMove(x: Float, y: Float, modifiers: Modifiers = Modifiers.None) {
        val point = Point(x, y)
        mouse = point
        updateHover()
        val chain = if (pressed.isNotEmpty()) pressed.mapNotNull { hitbox(it) } else chainAt(point)
        bubble(chain, MouseEvent(point, MouseButton.Left, modifiers, isDragging = pressed.isNotEmpty())) { it.mouseMoveHandler }
    }

    fun mouseExit() {
        mouse = null
        updateHover()
    }

    fun mouseDown(
        x: Float,
        y: Float,
        button: MouseButton = MouseButton.Left,
        modifiers: Modifiers = Modifiers.None,
        clickCount: Int = 1,
    ) {
        val point = Point(x, y)
        mouse = point
        updateHover()
        val chain = chainAt(point)
        if (button == MouseButton.Left) {
            pressed = chain.map { it.id }
            active = pressed.toSet()
            for (hitbox in chain) if (hitbox.element.activeStyle != null) invalidate(hitbox.id)
            setFocus(chain.firstOrNull { it.element.focusable && it.element.enabled }?.id)
        }
        bubble(chain, MouseEvent(point, button, modifiers, clickCount)) { it.mouseDownHandler }
    }

    fun mouseUp(
        x: Float,
        y: Float,
        button: MouseButton = MouseButton.Left,
        modifiers: Modifiers = Modifiers.None,
        clickCount: Int = 1,
    ) {
        val point = Point(x, y)
        mouse = point
        val wasPressed = pressed
        val releaseChain = if (wasPressed.isNotEmpty()) wasPressed.mapNotNull { hitbox(it) } else chainAt(point)
        bubble(releaseChain, MouseEvent(point, button, modifiers, clickCount)) { it.mouseUpHandler }
        if (button == MouseButton.Left) {
            val pressedSet = wasPressed.toSet()
            val clickChain = chainAt(point).filter { it.id in pressedSet }
            bubble(clickChain, MouseEvent(point, button, modifiers, clickCount)) { it.clickHandler }
            releasePress()
        }
        updateHover()
    }

    /**
     * Forgets the current press without producing a click. Hosts call this when a touch turns
     * into a scroll gesture.
     */
    fun cancelPress() = releasePress()

    private fun releasePress() {
        pressed = emptyList()
        if (active.isNotEmpty()) {
            for (id in active) if (hitbox(id)?.element?.activeStyle != null) invalidate(id)
            active = emptySet()
            requestFrame()
        }
    }

    /** Scrolls whatever is under the pointer. Returns `false` if nothing could scroll. */
    fun scroll(x: Float, y: Float, deltaX: Float, deltaY: Float, modifiers: Modifiers = Modifiers.None): Boolean {
        val point = Point(x, y)
        val event = ScrollEvent(point, deltaX, deltaY, modifiers)
        for (hitbox in chainAt(point)) {
            val element = hitbox.element
            val handler = element.scrollHandler
            if (handler != null) {
                event.bounds = hitbox.bounds
                event.propagating = false
                handler(event)
                if (!event.propagating) return true
            }
            val scrollsX = element.style.overflowX == Overflow.Scroll
            val scrollsY = element.style.overflowY == Overflow.Scroll
            if (!scrollsX && !scrollsY) continue
            val state = states[hitbox.id] ?: continue
            val newX = if (scrollsX) (state.scrollX + deltaX).coerceIn(0f, state.maxScrollX) else state.scrollX
            val newY = if (scrollsY) (state.scrollY + deltaY).coerceIn(0f, state.maxScrollY) else state.scrollY
            if (newX != state.scrollX || newY != state.scrollY) {
                state.scrollX = newX
                state.scrollY = newY
                invalidate(hitbox.id)
                return true
            }
        }
        return false
    }

    /** Whether a scroll by the given delta at this point would move anything; used for touch gestures. */
    fun canScroll(x: Float, y: Float, deltaX: Float, deltaY: Float): Boolean {
        for (hitbox in chainAt(Point(x, y))) {
            val element = hitbox.element
            if (element.scrollHandler != null) return true
            val state = states[hitbox.id] ?: continue
            if (element.style.overflowX == Overflow.Scroll && deltaX != 0f &&
                (state.scrollX + deltaX).coerceIn(0f, state.maxScrollX) != state.scrollX
            ) return true
            if (element.style.overflowY == Overflow.Scroll && deltaY != 0f &&
                (state.scrollY + deltaY).coerceIn(0f, state.maxScrollY) != state.scrollY
            ) return true
        }
        return false
    }

    /** Returns `true` if an element or a default action (Tab, Enter/Space on a clickable) used the key. */
    fun keyDown(key: String, modifiers: Modifiers = Modifiers.None, isRepeat: Boolean = false): Boolean {
        val event = KeyEvent(key, modifiers, isRepeat)
        val focusChain = chainOf(focused)
        val chain = focusChain.ifEmpty { listOfNotNull(hitboxes.firstOrNull { it.parent == null }) }
        for (hitbox in chain) {
            val element = hitbox.element
            if (!element.enabled) break
            val shortcut = element.shortcuts.firstOrNull { it.first.matches(event) }
            if (shortcut != null) {
                shortcut.second()
                return true
            }
            val handler = element.keyDownHandler ?: continue
            event.bounds = hitbox.bounds
            event.propagating = false
            handler(event)
            if (!event.propagating) return true
        }
        val target = focusChain.firstOrNull()
        if (target != null && target.element.enabled && (key == Keys.Enter || key == Keys.Space) &&
            !modifiers.primary && !modifiers.alt
        ) {
            val click = target.element.clickHandler
            if (click != null) {
                val clickEvent = MouseEvent(target.bounds.center, MouseButton.Left, modifiers)
                clickEvent.bounds = target.bounds
                click(clickEvent)
                return true
            }
        }
        if (key == Keys.Tab && !modifiers.primary && !modifiers.alt) {
            moveFocus(forward = !modifiers.shift)
            return true
        }
        return false
    }

    fun keyUp(key: String, modifiers: Modifiers = Modifiers.None): Boolean =
        bubble(chainOf(focused), KeyEvent(key, modifiers)) { it.keyUpHandler }

    /** Delivers typed text to the focused element. Returns `false` if nothing accepted it. */
    fun textInput(text: String): Boolean {
        for (hitbox in chainOf(focused)) {
            val element = hitbox.element
            if (!element.enabled) return true
            val handler = element.textInputHandler ?: continue
            handler(text)
            return true
        }
        return false
    }

    /** Whether the focused element accepts text; hosts use it to decide about soft keyboards. */
    val acceptsTextInput: Boolean
        get() = chainOf(focused).any { it.element.textInputHandler != null }

    private companion object {
        /** In device pixels: far above the rounding error of a coordinate, far below anything visible. */
        const val SNAP_BIAS = 0.01f
    }
}
