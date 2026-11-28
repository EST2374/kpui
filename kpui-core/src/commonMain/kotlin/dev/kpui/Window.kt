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

    /**
     * The window ended a composition of the platform's input method by itself, because focus
     * moved on or the field was clicked, and inserted what was composed: the input method should
     * forget it without committing it again. See [Window.endComposition].
     */
    fun resetInputMethod() {}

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

    /** The view cache that listed this state last, and in which of its layouts, so each lists it once. */
    internal var recordedBy: Any? = null
    internal var recordedPass = 0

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

/**
 * A window: owns the root [View], turns it into a [Scene] every frame and routes input to
 * elements. It is platform-independent; a [WindowHost] feeds it events and displays the scene.
 *
 * A frame runs in three steps, like in GPUI: `render` builds the element tree, layout sizes it,
 * and paint emits draw operations and registers hitboxes for the next round of input. The
 * window keeps what each step produced per view. A view that did not change since the last
 * frame skips all three; one in which only something the window knows about changed (hover,
 * focus, scrolling, an animation) skips `render` and has its kept elements laid out and painted.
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
    private val layoutEngine = LayoutEngine()

    // Kept like the elements of any view that does not render again.
    private val rootElement = ViewElement(root)

    private val clock = TimeSource.Monotonic.markNow()
    private var frame = 0L
    private var animating = false
    private var disposed = false

    // Tree-walk state, valid during layout and paint.
    internal var currentId: ElementId? = null
        private set
    private val textStyles = ArrayList<TextStyle>()

    // The last of textStyles, asked for by every view in every frame: a field, not a list call.
    private var currentTextStyle = defaultTextStyle
    private val clips = ArrayList<Rect>()

    // The last of clips, or null: asked for by every cached view that is painted.
    private var currentClip: Rect? = null
    private var currentHitbox = -1

    // Interaction state, carried from frame to frame. The hitboxes are those of the frame
    // painted last, or of the one being painted as far as it got.
    private val hitboxes = HitboxList()
    private val states = HashMap<ElementId, ElementState>()
    private var mouse: Point? = null
    private var hovered: Set<ElementId> = emptySet()
    private var pressed: List<ElementId> = emptyList()
    private var active: Set<ElementId> = emptySet()
    private var cursor = Cursor.Default

    var focused: ElementId? = null
        private set

    // Whether the focus should be shown, as a browser's `:focus-visible`: it came by keyboard or
    // by `focus(id)`, or a key was pressed since, not by a click or a tap.
    private var focusVisible = false

    // A touch moves focus when the finger lifts, so that one that turns into a scroll leaves it
    // (and a soft keyboard) where it was. `pendingFocus` is the target; `null` there blurs.
    private var focusPending = false
    private var pendingFocus: ElementId? = null
    private var revealFocus = false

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
     * again, call [Entity.notify] on it or [refresh]. An element that calls this while it is
     * laid out or painted is laid out and painted again in that frame, like after [invalidate].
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
     * Has the elements of the view that contains the element [id] laid out and painted again
     * in the next frame. Needed after changing something an element looks up while it is laid
     * out or painted, such as its [ElementState]. The view's `render` does not run for it: it
     * cannot see such data, so it would return the same elements. Call it on the UI thread.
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
        val fontScale = SystemAppearance.fontScale
        if (fontScale != text.fontScale) {
            // Every text changes size, and kept views hold layouts made at the old one.
            text.changeFontScale(fontScale)
            refreshRequested = true
        }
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
        currentHitbox = -1
        enterView(null)
        liveViews = 0
        uncachedViews = false
        clips.clear()
        currentClip = null
        textStyles.clear()
        textStyles.add(defaultTextStyle)
        currentTextStyle = defaultTextStyle

        val node = rootElement.layout(this)
        layoutEngine.compute(node, width, height)
        val laidOut = if (stats != null) nowNanos() else 0L

        hitboxes.clear()
        rootElement.paint(Point.Zero, this)
        val painted = if (stats != null) nowNanos() else 0L
        dropUnusedViews()

        updateHover()
        val focusedId = focused
        if (focusedId != null && hitboxes.indexOf(focusedId) < 0) setFocus(null, visible = false)
        if (revealFocus) {
            revealFocus = false
            focused?.let { scrollIntoView(it) }
        }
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

    /**
     * Enters the scope of an element that was laid out before, with the id it got then. The
     * caller knows that the id still describes where the element is.
     */
    internal fun pushId(id: ElementId) { currentId = id }

    fun popId() { currentId = currentId?.parent }

    val textStyle: TextStyle get() = currentTextStyle

    fun pushTextStyle(style: TextStyle) {
        textStyles.add(style)
        currentTextStyle = style
    }

    fun popTextStyle() {
        textStyles.removeAt(textStyles.lastIndex)
        currentTextStyle = textStyles[textStyles.lastIndex]
    }

    fun isHovered(id: ElementId): Boolean = id in hovered
    fun isActive(id: ElementId): Boolean = id in active
    fun isFocused(id: ElementId): Boolean = id == focused

    /**
     * Whether [id] has focus that should be shown, like a browser's `:focus-visible`: focus that
     * came by keyboard or by [focus], or after a key was pressed, and not by a click or a tap.
     */
    fun isFocusVisible(id: ElementId): Boolean = focusVisible && id == focused

    fun state(id: ElementId): ElementState {
        val state = states.getOrPut(id) { ElementState() }
        state.lastFrame = frame
        val view = currentView
        if (view != null && (state.recordedBy !== view || state.recordedPass != view.pass)) {
            state.recordedBy = view
            state.recordedPass = view.pass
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

    fun snap(rect: Rect): Rect = snap(rect.x, rect.y, rect.width, rect.height)

    /** The box with every edge on a device pixel; its size follows from the snapped edges. */
    fun snap(x: Float, y: Float, width: Float, height: Float): Rect {
        val left = snap(x)
        val top = snap(y)
        return Rect(left, top, snap(x + width) - left, snap(y + height) - top)
    }

    fun pushClip(bounds: Rect, radii: Corners = Corners.Zero) {
        scene.pushClip(bounds, radii)
        val clip = currentClip?.intersect(bounds) ?: bounds
        clips.add(clip)
        currentClip = clip
    }

    fun popClip() {
        scene.popClip()
        clips.removeAt(clips.lastIndex)
        currentClip = if (clips.isEmpty()) null else clips[clips.lastIndex]
    }

    internal fun pushHitbox(id: ElementId, bounds: Rect, element: Div) {
        currentHitbox = hitboxes.add(id, element, bounds, currentClip, currentHitbox, clips.size)
    }

    internal fun popHitbox() {
        if (currentHitbox >= 0) currentHitbox = hitboxes.parents[currentHitbox]
    }

    /** The hitbox the element [id] registered in the last painted frame, or so far in this one. */
    private fun hitbox(id: ElementId): Hitbox? {
        val index = hitboxes.indexOf(id)
        return if (index < 0) null else hitboxes.hitbox(index)
    }

    /** The element that registered a hitbox as [id], found without making an object for the hitbox. */
    private fun elementOf(id: ElementId): Div? {
        val index = hitboxes.indexOf(id)
        return if (index < 0) null else hitboxes.elements[index]
    }

    /** The hitbox at [index] followed by the hitboxes of its interactive ancestors. */
    private fun chainFrom(index: Int): List<Hitbox> {
        if (index < 0) return emptyList()
        val chain = ArrayList<Hitbox>(4)
        var current = index
        while (current >= 0) {
            chain.add(hitboxes.hitbox(current))
            current = hitboxes.parents[current]
        }
        return chain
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
     * The cache of [view] as a child of the current element while the elements in it still
     * stand: neither the view nor anything it read changed since it rendered. `null` means the
     * view has to render. Call it before pushing the view's id.
     */
    internal fun keptView(view: View): ViewCache? {
        // A view without a cache anywhere is new, which is every view of a first frame.
        var cache = view.cache ?: return null
        if (cache.window !== this || !sameId(cache.parentId, currentId)) {
            // The view is shown a second time, here or in another window.
            cache = viewCaches[ElementId(currentId, view)] ?: return null
        }
        // Used in this frame already: the view is shown twice under the same element. The two
        // share an id but need elements and layout nodes of their own, so the second one renders.
        if (cache.lastFrame == frame) return null
        if (cache.view !== view || cache.epoch != epoch || !cache.isCurrent()) return null
        return cache
    }

    /**
     * Whether the layout nodes in [cache] can be used as they are, because nothing changed in
     * the view or in a view inside it. If so, the cache is marked as used in this frame
     * together with those of the views inside it. If not, the kept elements have to be laid
     * out again, between [beginViewLayout] and [endView].
     */
    internal fun reuseView(cache: ViewCache): Boolean {
        if (!sameTextStyle(cache.textStyle, textStyle) || !isClean(cache)) return false
        keep(cache)
        currentView?.addChild(cache)
        return true
    }

    /** Starts laying out the elements [cache] keeps; everything up to [endView] is attributed to it. */
    internal fun beginViewLayout(cache: ViewCache) {
        cache.beginLayout()
        cache.textStyle = textStyle
        cache.lastFrame = frame
        if (cache.registered) liveViews++
        currentView?.addChild(cache)
        cache.outer = currentView
        enterView(cache)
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
        var clean = cache.epoch == epoch && !cache.stale && cache.isCurrent()
        val children = cache.children
        if (children != null) {
            var i = 0
            val count = cache.childCount
            while (clean && i < count) clean = isClean(children[i++]!!)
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
        if (children != null) for (i in 0 until cache.childCount) keep(children[i]!!)
    }

    /** Starts a new cache for [view]; everything up to [endView] is attributed to it. */
    internal fun beginView(id: ElementId, view: View): ViewCache {
        val cache = ViewCache(this, view, id, epoch, textStyle)
        // The entities of the cache this replaces are released at the end of the frame, after
        // the new one took hold of them, so they do not lose and regain the window in between.
        val replaced = viewCaches.put(id, cache)
        if (replaced != null) {
            // Most of the text in the elements that go is in those that come as well.
            replaced.content?.keepText(text)
            replaced.registered = false
            replacedCaches.add(replaced)
            if (replaced.lastFrame == frame) {
                // Counted when it was used earlier in this frame, and not among the caches any
                // more. It still paints what it was used for, so its buffers stay with it.
                liveViews--
            } else {
                cache.takeBuffersOf(replaced)
            }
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
        cache.opsClip = currentClip
        if (scene.size > cache.opStart || cache.ops != null) {
            val ops = cache.ops ?: Scene().also { cache.ops = it }
            ops.assign(scene, cache.opStart, cache.floatStart, cache.intStart, cache.objectStart)
        }
        cache.opsChanged()
        cache.opsX = x
        cache.opsY = y

        if (hitboxes.size > cache.hitboxStart || cache.hitboxes != null) {
            val boxes = cache.hitboxes ?: HitboxList().also { cache.hitboxes = it }
            boxes.assign(hitboxes, cache.hitboxStart, cache.clipDepth)
        }
        cache.hitboxX = x
        cache.hitboxY = y
        cache.clip = currentClip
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
        val clip = currentClip
        val boxes = cache.hitboxes
        val boxesMoved = boxDx != 0f || boxDy != 0f || clip != cache.clip
        // What a clip of the view's own leaves visible of a hitbox cannot be worked out here.
        if (boxesMoved && boxes != null && boxes.hasOwnClips) return false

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

        if (boxes != null) {
            if (boxesMoved) {
                boxes.move(boxDx, boxDy, clip)
                cache.hitboxX = x
                cache.hitboxY = y
                cache.clip = clip
            }
            hitboxes.append(boxes, currentHitbox, clips.size)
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

    /** Focuses [id], shows that it has focus and scrolls it into view in the next frame. */
    fun focus(id: ElementId) {
        setFocus(id, visible = true)
        revealFocused()
    }

    fun blur() = setFocus(null, visible = false)

    /**
     * Scrolls the containers around the focused element in the next frame so that it is in
     * view. Hosts call it when the space for the UI shrank, e.g. when a soft keyboard opened.
     */
    fun revealFocused() {
        revealFocus = true
        scheduleFrame()
    }

    private fun setFocus(id: ElementId?, visible: Boolean) {
        if (id == focused) {
            if (id != null && visible != focusVisible) {
                focusVisible = visible
                invalidate(id)
            }
            return
        }
        // What is composed belongs to the field it was typed into, as in browsers and native fields.
        endComposition()
        focusVisible = visible
        val previous = focused
        focused = id
        // Focus styles and carets are part of what the views of both elements painted.
        previous?.let { invalidate(it) }
        id?.let { invalidate(it) }
        previous?.let { elementOf(it) }?.focusHandler?.invoke(false)
        val target = id?.let { elementOf(it) }
        target?.focusHandler?.invoke(true)
        host.setTextInputActive(target?.textInputHandler != null)
        requestFrame()
    }

    private fun moveFocus(forward: Boolean) {
        val candidates = ArrayList<ElementId>()
        for (i in 0 until hitboxes.size) {
            val element = hitboxes.elements[i] ?: continue
            if (element.focusable && element.enabled) hitboxes.ids[i]?.let { candidates.add(it) }
        }
        if (candidates.isEmpty()) return
        val index = candidates.indexOfFirst { it == focused }
        val next = when {
            index < 0 -> if (forward) 0 else candidates.lastIndex
            forward -> (index + 1) % candidates.size
            else -> (index - 1 + candidates.size) % candidates.size
        }
        setFocus(candidates[next], visible = true)
        revealFocus = true
    }

    /**
     * Scrolls every scroll container around [id], innermost first, by as little as brings the
     * element's box into the container's, with a small margin. One taller or wider than the
     * container shows its start.
     */
    private fun scrollIntoView(id: ElementId) {
        val index = hitboxes.indexOf(id)
        if (index < 0) return
        val target = hitboxes.hitbox(index).bounds
        var left = target.x - REVEAL_MARGIN
        var top = target.y - REVEAL_MARGIN
        var right = target.x + target.width + REVEAL_MARGIN
        var bottom = target.y + target.height + REVEAL_MARGIN
        var current = hitboxes.parents[index]
        while (current >= 0) {
            val element = hitboxes.elements[current]
            val containerId = hitboxes.ids[current]
            val state = containerId?.let { states[it] }
            if (element != null && state != null) {
                val box = hitboxes.hitbox(current).bounds
                val dx = if (element.style.overflowX == Overflow.Scroll) revealDelta(left, right, box.x, box.x + box.width) else 0f
                val dy = if (element.style.overflowY == Overflow.Scroll) revealDelta(top, bottom, box.y, box.y + box.height) else 0f
                val newX = (state.scrollX + dx).coerceIn(0f, state.maxScrollX)
                val newY = (state.scrollY + dy).coerceIn(0f, state.maxScrollY)
                if (newX != state.scrollX || newY != state.scrollY) {
                    // What lies inside moves the other way, and the next container sees it there.
                    left -= newX - state.scrollX; right -= newX - state.scrollX
                    top -= newY - state.scrollY; bottom -= newY - state.scrollY
                    state.scrollX = newX
                    state.scrollY = newY
                    invalidate(containerId)
                }
            }
            current = hitboxes.parents[current]
        }
    }

    /** How far to scroll so that the span from [start] to [end] lies within [from]..[to]. */
    private fun revealDelta(start: Float, end: Float, from: Float, to: Float): Float = when {
        start < from || end - start > to - from -> start - from
        end > to -> end - to
        else -> 0f
    }

    // -----------------------------------------------------------------------------------------
    // Input, called by the host
    // -----------------------------------------------------------------------------------------

    /** Hitboxes under [point], innermost first, followed by its interactive ancestors. */
    private fun chainAt(point: Point): List<Hitbox> = chainFrom(hitboxes.indexAt(point.x, point.y))

    private fun chainOf(id: ElementId?): List<Hitbox> =
        if (id == null) emptyList() else chainFrom(hitboxes.indexOf(id))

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
                val element = elementOf(id) ?: continue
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

    /**
     * A button went down at ([x], [y]). The left one moves focus to the focusable element there,
     * or takes it away. With [touch], that happens in [mouseUp] instead, and not at all if the
     * host calls [cancelPress] first because the touch became a scroll.
     */
    fun mouseDown(
        x: Float,
        y: Float,
        button: MouseButton = MouseButton.Left,
        modifiers: Modifiers = Modifiers.None,
        clickCount: Int = 1,
        touch: Boolean = false,
    ) {
        val point = Point(x, y)
        mouse = point
        updateHover()
        val chain = chainAt(point)
        if (button == MouseButton.Left) {
            pressed = chain.map { it.id }
            active = pressed.toSet()
            for (hitbox in chain) if (hitbox.element.activeStyle != null) invalidate(hitbox.id)
            val target = chain.firstOrNull { it.element.focusable && it.element.enabled }?.id
            focusPending = touch
            pendingFocus = if (touch) target else null
            if (!touch) setFocus(target, visible = false)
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
        if (button == MouseButton.Left && focusPending) {
            focusPending = false
            setFocus(pendingFocus, visible = false)
            pendingFocus = null
        }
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
     * Forgets the current press without producing a click or, for a touch, moving focus. Hosts
     * call this when a touch turns into a scroll gesture.
     */
    fun cancelPress() {
        focusPending = false
        pendingFocus = null
        releasePress()
    }

    private fun releasePress() {
        pressed = emptyList()
        if (active.isNotEmpty()) {
            for (id in active) if (elementOf(id)?.activeStyle != null) invalidate(id)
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
        // A key that reaches the window was not taken by an input method: what follows is typed.
        echo = null
        val event = KeyEvent(key, modifiers, isRepeat)
        // Someone using the keyboard needs to see where the keys go, whatever focused it.
        focused?.let { setFocus(it, visible = true) }
        val focusChain = chainOf(focused)
        // Without focus, the keys go to the root element, whose hitbox has no parent.
        val chain = focusChain.ifEmpty {
            var root = -1
            for (i in 0 until hitboxes.size) if (hitboxes.parents[i] < 0) { root = i; break }
            if (root < 0) emptyList() else listOf(hitboxes.hitbox(root))
        }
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
        if (isEcho(text)) return true
        // Typed past the input method: the text takes the place of what it composed.
        if (composition != null) return commitComposition(text)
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
        get() = chainOf(focused).any { it.element.textInputHandler != null || it.element.compositionHandler != null }

    // -----------------------------------------------------------------------------------------
    // Input methods, called by the host (and by elements, to end a composition)
    // -----------------------------------------------------------------------------------------

    /**
     * What the platform's input method is composing in the focused element, or `null` when it
     * composes nothing. Set through [setComposition], ended by [commitComposition],
     * [cancelComposition] and [endComposition].
     */
    var composition: String? = null
        private set

    /**
     * What [endComposition] inserted. Input methods told to forget a composition may commit it
     * all the same (AWT's do, IBus engines may), so the next text is dropped if it is this one.
     * A key or a new composition first means it is not coming.
     */
    private var echo: String? = null

    private fun isEcho(text: String): Boolean {
        val expected = echo ?: return false
        echo = null
        return text == expected
    }

    /** The innermost enabled element around the focused one that takes text, or `null`. */
    private fun textTarget(): Hitbox? {
        for (hitbox in chainOf(focused)) {
            val element = hitbox.element
            if (!element.enabled) return null
            if (element.textInputHandler != null || element.compositionHandler != null) return hitbox
        }
        return null
    }

    private fun compose(target: Hitbox, text: String, cursor: Int, commit: Boolean) {
        val handler = target.element.compositionHandler
        if (handler != null) {
            val event = CompositionEvent(text, cursor.coerceIn(0, text.length), commit)
            event.bounds = target.bounds
            handler(event)
        } else if (commit && text.isNotEmpty()) {
            // An element that takes typed text only gets what was composed when it is done.
            target.element.textInputHandler?.invoke(text)
        }
    }

    /**
     * Shows [text] as what the input method composes in the focused element, with the input
     * method's caret at [cursor], in place of what it composed before. Empty [text] ends the
     * composition without inserting anything. Returns `false` if the focused element takes no
     * text.
     */
    fun setComposition(text: String, cursor: Int = text.length): Boolean {
        val target = textTarget() ?: return false
        if (text.isEmpty() && composition == null) return true
        echo = null
        composition = text.ifEmpty { null }
        compose(target, text, cursor, commit = false)
        return true
    }

    /**
     * Ends the composition and inserts [text], by default what was composed, as typed text.
     * Hosts call this when the input method commits; it also inserts text that the input method
     * commits without composing it first. Returns `false` if the focused element takes no text.
     */
    fun commitComposition(text: String = composition.orEmpty()): Boolean {
        if (composition == null && isEcho(text)) return true
        composition = null
        val target = textTarget() ?: return false
        compose(target, text, text.length, commit = true)
        return true
    }

    /** Ends the composition without inserting anything, as an empty [setComposition] does. */
    fun cancelComposition(): Boolean = setComposition("")

    /**
     * Inserts what the input method is composing, ends the composition and has the host's input
     * method forget it ([WindowHost.resetInputMethod]). The window calls it when focus moves on;
     * a text element calls it before it moves its caret by a click.
     */
    fun endComposition() {
        val composed = composition ?: return
        commitComposition()
        echo = composed
        host.resetInputMethod()
    }

    /**
     * Where the caret of the focused element is, in window coordinates, so that a host can put
     * an input method's candidate window next to it; `null` when the focused element does not
     * say (see [Div.caretBounds]). Asked after a frame, it describes that frame.
     */
    val imeCursorRect: Rect?
        get() {
            for (hitbox in chainOf(focused)) {
                val provider = hitbox.element.caretBoundsProvider ?: continue
                val caret = provider() ?: return null
                return Rect(hitbox.bounds.x + caret.x, hitbox.bounds.y + caret.y, caret.width, caret.height)
            }
            return null
        }

    private companion object {
        /** In device pixels: far above the rounding error of a coordinate, far below anything visible. */
        const val SNAP_BIAS = 0.01f

        /** Space kept around an element that is scrolled into view, in logical pixels. */
        const val REVEAL_MARGIN = 8f
    }
}
