package dev.kpui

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
    var scrollX = 0f
    var scrollY = 0f
    internal var maxScrollX = 0f
    internal var maxScrollY = 0f
    internal var lastFrame = 0L

    /** Free-form storage for custom elements and components. */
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
    val parent: Hitbox?,
    val element: Div,
)

/**
 * A window: owns the root [View], turns it into a [Scene] every frame and routes input to
 * elements. It is platform-independent; a [WindowHost] feeds it events and displays the scene.
 *
 * A frame runs in three steps, like in GPUI: `render` builds the element tree, layout sizes it,
 * and paint emits draw operations and registers hitboxes for the next round of input.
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
    private var hitboxById = HashMap<ElementId, Hitbox>()
    private val states = HashMap<ElementId, ElementState>()
    private var mouse: Point? = null
    private var hovered: Set<ElementId> = emptySet()
    private var pressed: List<ElementId> = emptyList()
    private var active: Set<ElementId> = emptySet()
    private var cursor = Cursor.Default

    var focused: ElementId? = null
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

    fun requestFrame() {
        if (!disposed) host.requestFrame()
    }

    fun requestFrameAfter(delayMillis: Long) {
        if (!disposed) host.requestFrameAfter(delayMillis)
    }

    /** Ask for another frame right after this one; used while something is animating. */
    fun requestAnimationFrame() { animating = true }

    var clipboardText: String?
        get() = host.clipboardText
        set(value) { host.clipboardText = value }

    fun dispose() {
        disposed = true
        Kpui.unregister(this)
    }

    // -----------------------------------------------------------------------------------------
    // Frame
    // -----------------------------------------------------------------------------------------

    /**
     * Produces the scene for a window of the given size in logical pixels. Pass [timeNanos]
     * only to get deterministic animations, e.g. in tests.
     */
    fun draw(width: Float, height: Float, scale: Float = 1f, timeNanos: Long = nowNanos()): Scene {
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
        clips.clear()
        textStyles.clear()
        textStyles.add(defaultTextStyle)

        val rootElement = ViewElement(root)
        val node = rootElement.layout(this)
        Layout.compute(node, width, height)
        val laidOut = if (stats != null) nowNanos() else 0L

        hitboxes = ArrayList()
        hitboxById = HashMap()
        rootElement.paint(Point.Zero, this)
        val painted = if (stats != null) nowNanos() else 0L

        updateHover()
        val focusedId = focused
        if (focusedId != null && focusedId !in hitboxById) setFocus(null)
        val stale = states.entries.iterator()
        while (stale.hasNext()) if (stale.next().value.lastFrame < frame - 1) stale.remove()
        text.endFrame()
        if (animating) requestFrame()
        if (stats != null) {
            // Views render while the layout tree is built, so their time is taken out of layout.
            stats.layoutNanos = laidOut - started - stats.renderNanos
            stats.paintNanos = painted - laidOut
            stats.totalNanos = nowNanos() - started
            stats.drawOps = scene.ops.size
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
        return state
    }

    /** Rounds a logical coordinate to the nearest device pixel so edges and text stay crisp. */
    fun snap(value: Float): Float = (value * scale).roundToInt() / scale

    fun snap(rect: Rect): Rect {
        val left = snap(rect.x)
        val top = snap(rect.y)
        return Rect(left, top, snap(rect.right) - left, snap(rect.bottom) - top)
    }

    fun pushClip(bounds: Rect, radii: Corners = Corners.Zero) {
        scene.add(DrawOp.PushClip(bounds, radii))
        clips.add(clips.lastOrNull()?.intersect(bounds) ?: bounds)
    }

    fun popClip() {
        scene.add(DrawOp.PopClip)
        clips.removeAt(clips.lastIndex)
    }

    internal fun pushHitbox(id: ElementId, bounds: Rect, element: Div) {
        val visible = clips.lastOrNull()?.intersect(bounds) ?: bounds
        val hitbox = Hitbox(id, bounds, visible, currentHitbox, element)
        hitboxes.add(hitbox)
        hitboxById[id] = hitbox
        currentHitbox = hitbox
    }

    internal fun popHitbox() { currentHitbox = currentHitbox?.parent }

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
            if (animation.value != animation.to) animating = true
        }
        return animation.value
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
        previous?.let { hitboxById[it] }?.element?.focusHandler?.invoke(false)
        val target = id?.let { hitboxById[it] }?.element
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
        val hitbox = id?.let { hitboxById[it] } ?: return emptyList()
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
            var restyle = false
            for (id in before) {
                if (id in now) continue
                val element = hitboxById[id]?.element ?: continue
                if (element.redrawsOnHover) restyle = true
                element.hoverHandler?.invoke(false)
            }
            for (hitbox in chain) {
                if (hitbox.id in before) continue
                if (hitbox.element.redrawsOnHover) restyle = true
                hitbox.element.hoverHandler?.invoke(true)
            }
            if (restyle) requestFrame()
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
        val chain = if (pressed.isNotEmpty()) pressed.mapNotNull { hitboxById[it] } else chainAt(point)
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
            if (chain.any { it.element.activeStyle != null }) requestFrame()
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
        val releaseChain = if (wasPressed.isNotEmpty()) wasPressed.mapNotNull { hitboxById[it] } else chainAt(point)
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
                requestFrame()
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
}
