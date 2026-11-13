package dev.kpui

import kotlin.math.max

/**
 * A node of the UI tree. Elements are cheap, short-lived objects: a [View] builds a new tree in
 * every `render`, the window lays it out, paints it and throws it away. Anything that must
 * outlive a frame lives in a [View], or in [ElementState] keyed by the element's [ElementId].
 */
abstract class Element {
    /** Layout box of this element; valid once [layout] ran. */
    lateinit var node: LayoutNode
        private set

    internal var indexInParent = 0

    /** Creates this element's layout subtree. Called once per frame, before [paint]. */
    fun layout(cx: Window): LayoutNode = buildLayout(cx).also { node = it }

    protected abstract fun buildLayout(cx: Window): LayoutNode

    /** Emits draw operations. [origin] is the parent's top-left corner in window coordinates. */
    abstract fun paint(origin: Point, cx: Window)

    /** This element's border box in window coordinates, aligned to device pixels. */
    protected fun boundsAt(origin: Point, cx: Window): Rect =
        cx.snap(Rect(origin.x + node.x, origin.y + node.y, node.width, node.height))
}

/** An element that can have children. The builder functions (`div`, `text`, ...) extend this. */
@KpuiDsl
interface ParentElement {
    /** Appends [element] and returns it. */
    fun <E : Element> child(element: E): E
}

/** Embeds another view; its `render` result becomes a child of this element. */
fun ParentElement.child(view: View): ViewElement = child(ViewElement(view))

fun ParentElement.children(elements: Iterable<Element>) {
    for (element in elements) child(element)
}

/**
 * Shows a [View] in place and scopes the ids of everything inside it to that view instance.
 *
 * The window keeps what the view rendered, laid out and painted in a [ViewCache]. If nothing
 * the view was built from has changed since, this element hands the kept layout nodes to its
 * parent and the kept draw operations to the scene, and `render` does not run.
 */
class ViewElement(val view: View) : Element() {
    private var cache: ViewCache? = null

    override fun buildLayout(cx: Window): LayoutNode {
        val kept = cx.reusableView(view)
        val keptNode = kept?.node
        if (kept != null && keptNode != null) {
            cache = kept
            return keptNode
        }
        val id = cx.pushId(view)
        try {
            val fresh = cx.beginView(id, view)
            cache = fresh
            try {
                val stats = cx.frameStats
                val rendered = if (stats == null) {
                    view.render()
                } else {
                    val started = cx.nowNanos()
                    view.render().also {
                        stats.renderNanos += cx.nowNanos() - started
                        stats.viewsRendered++
                    }
                }
                val laidOut = rendered.layout(cx)
                fresh.content = rendered
                fresh.node = laidOut
                fresh.ready = true
                return laidOut
            } finally {
                cx.endView(fresh)
            }
        } finally {
            cx.popId()
        }
    }

    override fun paint(origin: Point, cx: Window) {
        val cache = cache ?: return
        val content = cache.content ?: return
        val x = origin.x + node.x
        val y = origin.y + node.y
        if (cx.replayView(cache, x, y)) return
        // Either the view rendered in this frame, or its box changed size or moved by a
        // fraction of a pixel: the elements are still right, what they painted is not.
        cx.pushId(view)
        cx.beginViewPaint(cache)
        var complete = false
        try {
            content.paint(origin, cx)
            complete = true
        } finally {
            cx.endViewPaint(cache, x, y, complete)
            cx.popId()
        }
    }
}

private class AnimatedStyle(
    val target: Float,
    val durationMillis: Int,
    val easing: Easing,
    val apply: StyleScope.(Float) -> Unit,
)

/**
 * The universal building block, as in GPUI: a box that lays out children with flexbox, paints
 * a background, border and shadows, clips or scrolls its content and reacts to input.
 */
@KpuiDsl
open class Div : Element(), Styled, ParentElement {
    final override val style = Style()
    val children = ArrayList<Element>()

    private var key: Any? = null
    private var animations: ArrayList<AnimatedStyle>? = null
    private var autoFocus = false
    private var occluding = false
    private var showScrollbars = true

    internal var enabled = true
    internal var focusable = false
    internal var hoverStyle: (StyleScope.() -> Unit)? = null
    internal var activeStyle: (StyleScope.() -> Unit)? = null
    internal var focusStyle: (StyleScope.() -> Unit)? = null
    internal var disabledStyle: (StyleScope.() -> Unit)? = null
    internal var clickHandler: ((ClickEvent) -> Unit)? = null
    internal var mouseDownHandler: ((MouseEvent) -> Unit)? = null
    internal var mouseUpHandler: ((MouseEvent) -> Unit)? = null
    internal var mouseMoveHandler: ((MouseEvent) -> Unit)? = null
    internal var hoverHandler: ((Boolean) -> Unit)? = null
    internal var scrollHandler: ((ScrollEvent) -> Unit)? = null
    internal var keyDownHandler: ((KeyEvent) -> Unit)? = null
    internal var keyUpHandler: ((KeyEvent) -> Unit)? = null
    internal var textInputHandler: ((String) -> Unit)? = null
    internal var focusHandler: ((Boolean) -> Unit)? = null
    internal val shortcuts = ArrayList<Pair<Keystroke, () -> Unit>>()

    /** Identity of this element in the current frame; available from [prepare] on. */
    protected lateinit var elementId: ElementId
        private set

    /** Border box in window coordinates as of the last paint. */
    protected var paintedBounds: Rect = Rect.Zero
        private set

    override fun <E : Element> child(element: E): E {
        element.indexInParent = children.size
        children.add(element)
        return element
    }

    // -----------------------------------------------------------------------------------------
    // Identity and state
    // -----------------------------------------------------------------------------------------

    /**
     * Gives the element a stable identity among its siblings. Without it the position in the
     * parent is used, which is fine for static layouts; set an id on items of lists that can
     * reorder so scroll position, focus and animations follow the item.
     */
    fun id(key: Any) { this.key = key }

    fun enabled(value: Boolean) { enabled = value }

    /** Lets the element take keyboard focus by click or Tab. */
    fun focusable(value: Boolean = true) { focusable = value }

    /** Focuses the element when it first appears. */
    fun autoFocus() { focusable = true; autoFocus = true }

    /** Makes the element catch pointer input even without any handler, shielding what is behind it. */
    fun occlude() { occluding = true }

    fun scrollbars(visible: Boolean) { showScrollbars = visible }

    // -----------------------------------------------------------------------------------------
    // State-dependent styles
    // -----------------------------------------------------------------------------------------

    private fun chain(
        first: (StyleScope.() -> Unit)?,
        second: StyleScope.() -> Unit,
    ): StyleScope.() -> Unit {
        if (first == null) return second
        return { first(this); second(this) }
    }

    /** Style overrides while the pointer is over the element. Repeated calls add up. */
    fun hover(block: StyleScope.() -> Unit) { hoverStyle = chain(hoverStyle, block) }

    /** Style overrides while the element is pressed. */
    fun active(block: StyleScope.() -> Unit) { activeStyle = chain(activeStyle, block) }

    /** Style overrides while the element has keyboard focus. */
    fun focus(block: StyleScope.() -> Unit) { focusStyle = chain(focusStyle, block) }

    /** Style overrides while the element is disabled with `enabled(false)`. */
    fun whenDisabled(block: StyleScope.() -> Unit) { disabledStyle = chain(disabledStyle, block) }

    /**
     * Animates part of the style. Whenever [target] differs from the value of the previous
     * frame, the value passed to [apply] glides there over [durationMillis]:
     *
     * ```
     * animate(if (open) 1f else 0f) { t -> opacity(t) }
     * ```
     */
    fun animate(
        target: Float,
        durationMillis: Int = 150,
        easing: Easing = Easing.EaseOut,
        apply: StyleScope.(Float) -> Unit,
    ) {
        val list = animations ?: ArrayList<AnimatedStyle>().also { animations = it }
        list.add(AnimatedStyle(target, durationMillis, easing, apply))
    }

    // -----------------------------------------------------------------------------------------
    // Input
    // -----------------------------------------------------------------------------------------

    fun onClick(handler: (ClickEvent) -> Unit) { clickHandler = handler }
    fun onMouseDown(handler: (MouseEvent) -> Unit) { mouseDownHandler = handler }
    fun onMouseUp(handler: (MouseEvent) -> Unit) { mouseUpHandler = handler }

    /** Called while the pointer moves over the element, and during a drag that started on it. */
    fun onMouseMove(handler: (MouseEvent) -> Unit) { mouseMoveHandler = handler }
    fun onHover(handler: (Boolean) -> Unit) { hoverHandler = handler }
    fun onScrollWheel(handler: (ScrollEvent) -> Unit) { scrollHandler = handler }
    fun onKeyDown(handler: (KeyEvent) -> Unit) { keyDownHandler = handler }
    fun onKeyUp(handler: (KeyEvent) -> Unit) { keyUpHandler = handler }

    /** Receives typed characters while the element is focused; implies [focusable]. */
    fun onTextInput(handler: (String) -> Unit) { textInputHandler = handler; focusable = true }
    fun onFocusChange(handler: (Boolean) -> Unit) { focusHandler = handler }

    /**
     * Runs [action] when the key combination is pressed while this element or something inside
     * it has focus, e.g. `onKey("ctrl-s") { save() }`. On the root element it acts window-wide.
     */
    fun onKey(keystroke: String, action: () -> Unit) {
        shortcuts.add(Keystroke.parse(keystroke) to action)
    }

    /** Scroll containers show their scrollbars on hover, so they need a frame when it changes. */
    internal val redrawsOnHover: Boolean
        get() = hoverStyle != null || style.overflowX == Overflow.Scroll || style.overflowY == Overflow.Scroll

    private val isInteractive: Boolean
        get() = clickHandler != null || mouseDownHandler != null || mouseUpHandler != null ||
            mouseMoveHandler != null || hoverHandler != null || scrollHandler != null ||
            keyDownHandler != null || keyUpHandler != null || textInputHandler != null ||
            focusHandler != null || shortcuts.isNotEmpty() || focusable || occluding || !enabled ||
            hoverStyle != null || activeStyle != null || focusStyle != null || style.cursor != null ||
            style.overflowX == Overflow.Scroll || style.overflowY == Overflow.Scroll

    // -----------------------------------------------------------------------------------------
    // Layout and paint
    // -----------------------------------------------------------------------------------------

    /**
     * Hook for subclasses that build their content late, when [elementId] and with it the
     * element's state are known. Runs at the start of layout.
     */
    protected open fun prepare(cx: Window) {}

    override fun buildLayout(cx: Window): LayoutNode {
        elementId = cx.pushId(key ?: indexInParent)
        try {
            prepare(cx)
            var resolved = style
            val animated = animations
            val restyle = if (enabled) {
                (hoverStyle != null && cx.isHovered(elementId)) ||
                    (focusStyle != null && cx.isFocused(elementId)) ||
                    (activeStyle != null && cx.isActive(elementId))
            } else {
                disabledStyle != null
            }
            if (restyle || animated != null) {
                resolved = style.copy()
                val scope = StyleScope(resolved)
                if (enabled) {
                    if (cx.isHovered(elementId)) hoverStyle?.invoke(scope)
                    if (cx.isFocused(elementId)) focusStyle?.invoke(scope)
                    if (cx.isActive(elementId)) activeStyle?.invoke(scope)
                } else {
                    disabledStyle?.invoke(scope)
                }
                animated?.forEachIndexed { index, animation ->
                    val value = cx.animate(elementId, index, animation.target, animation.durationMillis, animation.easing)
                    animation.apply(scope, value)
                }
            }
            val cascades = resolved.hasTextProperties
            if (cascades) cx.pushTextStyle(cx.textStyle.refine(resolved))
            val childNodes = ArrayList<LayoutNode>(children.size)
            for (child in children) childNodes.add(child.layout(cx))
            if (cascades) cx.popTextStyle()
            return LayoutNode(resolved, childNodes)
        } finally {
            cx.popId()
        }
    }

    override fun paint(origin: Point, cx: Window) {
        val s = node.style
        if (s.display == Display.None) return
        val bounds = boundsAt(origin, cx)
        paintedBounds = bounds
        cx.pushId(key ?: indexInParent)

        val layered = s.opacity < 1f
        if (layered) cx.scene.add(DrawOp.PushLayer(s.opacity))

        val radii = s.radii.clampTo(bounds.width, bounds.height)
        for (shadow in s.shadows) cx.scene.add(DrawOp.Shadow(bounds, radii, shadow))
        val hasBorder = !s.borderWidths.isZero && !s.borderColor.isTransparent
        if (s.background != null || hasBorder) {
            cx.scene.add(DrawOp.Quad(bounds, radii, s.background, s.borderWidths, s.borderColor))
        }

        val interactive = isInteractive
        if (interactive) cx.pushHitbox(elementId, bounds, this)

        val scrollsX = s.overflowX == Overflow.Scroll
        val scrollsY = s.overflowY == Overflow.Scroll
        val clips = s.overflowX != Overflow.Visible || s.overflowY != Overflow.Visible
        var scrollX = 0f
        var scrollY = 0f
        var state: ElementState? = null
        if (scrollsX || scrollsY) {
            state = cx.state(elementId)
            state.maxScrollX = if (scrollsX) max(0f, node.contentWidth - node.width) else 0f
            state.maxScrollY = if (scrollsY) max(0f, node.contentHeight - node.height) else 0f
            state.scrollX = state.scrollX.coerceIn(0f, state.maxScrollX)
            state.scrollY = state.scrollY.coerceIn(0f, state.maxScrollY)
            scrollX = cx.snap(state.scrollX)
            scrollY = cx.snap(state.scrollY)
        }
        if (clips) cx.pushClip(bounds.inset(s.borderWidths), radii.shrink(s.borderWidths))

        val childOrigin = Point(bounds.x - scrollX, bounds.y - scrollY)
        for (child in children) child.paint(childOrigin, cx)
        paintOverlay(bounds, cx)

        if (clips) cx.popClip()
        if (state != null && showScrollbars) paintScrollbars(bounds, state, s, cx)
        if (interactive) cx.popHitbox()
        if (layered) cx.scene.add(DrawOp.PopLayer)

        if (autoFocus) {
            val focusState = cx.state(elementId)
            if (focusState.slots["kpui.autofocus"] == null) {
                focusState.slots["kpui.autofocus"] = true
                cx.focus(elementId)
            }
        }
        cx.popId()
    }

    /** Hook for subclasses to draw on top of the children, inside the clip. */
    protected open fun paintOverlay(bounds: Rect, cx: Window) {}

    private fun paintScrollbars(bounds: Rect, state: ElementState, s: Style, cx: Window) {
        if (!cx.isHovered(elementId)) return
        val inner = bounds.inset(s.borderWidths)
        val thickness = 6f
        val inset = 2f
        val color = rgba(128, 128, 128, 0.55f)
        if (state.maxScrollY > 0f) {
            val track = inner.height - 2 * inset
            val thumb = max(24f, track * inner.height / (inner.height + state.maxScrollY))
            val offset = (track - thumb) * (state.scrollY / state.maxScrollY)
            cx.scene.add(
                DrawOp.Quad(
                    Rect(inner.right - thickness - inset, inner.y + inset + offset, thickness, thumb),
                    Corners.all(thickness / 2f), color,
                ),
            )
        }
        if (state.maxScrollX > 0f) {
            val track = inner.width - 2 * inset
            val thumb = max(24f, track * inner.width / (inner.width + state.maxScrollX))
            val offset = (track - thumb) * (state.scrollX / state.maxScrollX)
            cx.scene.add(
                DrawOp.Quad(
                    Rect(inner.x + inset + offset, inner.bottom - thickness - inset, thumb, thickness),
                    Corners.all(thickness / 2f), color,
                ),
            )
        }
    }
}
