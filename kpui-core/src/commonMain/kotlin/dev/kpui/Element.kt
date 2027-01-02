package dev.kpui

import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KClass

/**
 * A node of the UI tree. Elements are cheap objects that describe what a [View] shows: `render`
 * builds a new tree, and the window keeps it until the view renders again. In between it lays
 * the tree out and paints it as often as something only the window knows about changes (hover,
 * focus, scrolling, an animation). Anything that must outlive a render lives in a [View], or in
 * [ElementState] keyed by the element's [ElementId].
 */
abstract class Element {
    /** Layout box of this element; valid once [layout] ran. */
    lateinit var node: LayoutNode
        private set

    /** Whether [layout] ran, so that [node] can be read. */
    internal val isLaidOut: Boolean get() = ::node.isInitialized

    /** Whether the element keeps its siblings before it out of reach, see [Div.modal]. */
    internal open val coversWhatIsBefore: Boolean get() = false

    internal var indexInParent = 0

    /** The element this one was added to, so that adding it somewhere else can take it out. */
    internal var parent: Div? = null

    /**
     * A view inside this element has to be visited in the next frame (see `Window.markPath`).
     * Where the window lays out only what changed, it visits marked elements and leaves the
     * others as they are. Cleared when the element is visited.
     */
    internal var dirtyBelow = false

    /**
     * Creates or updates this element's layout subtree. Called before [paint], and again in
     * every later frame in which the element's view is laid out without being rendered.
     */
    fun layout(cx: Window): LayoutNode = buildLayout(cx).also { node = it }

    /**
     * Returns the layout node of this element. The same element can be asked more than once,
     * see [layout]. Return [keptNode] if it is still right: layout then leaves everything
     * below it as it is, which is what makes a frame cost only as much as changed in it.
     */
    protected abstract fun buildLayout(cx: Window): LayoutNode

    /** The node an earlier [layout] of this element returned, or `null` if this is the first. */
    protected val keptNode: LayoutNode? get() = if (::node.isInitialized) node else null

    /**
     * For an element whose style was changed after it was laid out, by the element that made
     * it and keeps it (a list's box for the rows out of sight): its node is laid out again,
     * and with it the boxes around.
     */
    internal fun restyled() {
        if (::node.isInitialized) node.invalidateLayout()
    }

    /**
     * Called when the view that made this element renders again: the element and everything
     * below it are about to be replaced. Hands the text layouts they kept back to [cache], see
     * [TextLayoutCache.remember]. Views embedded below keep their own elements and are left out.
     */
    internal open fun keepText(cache: TextLayoutCache) {}

    /** What `Kpui.staleReadCheck` calls this kind of element in a path, such as `div`. */
    internal open val kind: String get() = "element"

    /**
     * For `Kpui.staleReadCheck`: what this element, without its children, was built with, as
     * `name=value` entries that a second render of an unchanged view repeats. Lambdas are new
     * objects in every render, so only whether there is one goes in.
     */
    internal open fun describe(into: MutableList<String>) {}

    /** For `Kpui.staleReadCheck`: the children `render` gave this element, not those it makes itself. */
    internal open val renderedChildren: List<Element> get() = emptyList()

    /** Emits draw operations. [origin] is the parent's top-left corner, in the layout
     * coordinates its children are placed in; what paints follows the paint transforms of the
     * containers around it ([Div.pushChildTransform]), which every reader applies to this. */
    abstract fun paint(origin: Point, cx: Window)

    /**
     * [paint] with the origin as two numbers, which is how a box paints its children: a list
     * that scrolls paints every row from another place in every frame, and a [Point] for each
     * of them is most of what such a frame left behind. The elements that paint from numbers
     * say so here; any other, one of another module among them, is given its point.
     */
    internal open fun paintAt(originX: Float, originY: Float, cx: Window) = paint(Point(originX, originY), cx)

    /**
     * This element's border box as it paints, aligned to device pixels: [transformedBounds] of
     * where the layout puts it by [origin]. Every element that carries a style moves its paint
     * by what its [translate] says (a checkcast, not a lookup per frame: the few elements
     * without a style have nothing to move by).
     */
    protected fun boundsAt(origin: Point, cx: Window): Rect {
        // A box moves by its style as this frame resolved it, with what `animate` and `hover`
        // say, as its children do; the other elements have no style but their own.
        val s = if (this is Div) node.style else (this as? Styled)?.style
        return cx.transformedBounds(
            origin.x + node.x + (s?.translateX ?: 0f),
            origin.y + node.y + (s?.translateY ?: 0f),
            node.width,
            node.height,
        )
    }

    /**
     * Begins what the `opacity` and `rotate` of an element without children ask for, around
     * what it paints: a layer as a `div` makes one, turned around the middle of the element's
     * box. Returns what [endLook] ends it by. Nearly every element is opaque and upright, and
     * for those this is two comparisons.
     */
    internal fun beginLook(s: Style, originX: Float, originY: Float, cx: Window): Int {
        if (s.rotation != 0f) {
            val bounds = boundsAt(Point(originX, originY), cx)
            cx.pushTurn(s.opacity, bounds.x + bounds.width / 2f, bounds.y + bounds.height / 2f, s.rotation)
            return LOOK_TURNED
        }
        if (s.opacity < 1f) {
            cx.scene.pushLayer(s.opacity)
            return LOOK_LAYERED
        }
        return LOOK_PLAIN
    }

    /** Ends what [beginLook] began and returned as [look]. */
    internal fun endLook(look: Int, cx: Window) {
        if (look == LOOK_TURNED) cx.popTurn() else if (look == LOOK_LAYERED) cx.scene.popLayer()
    }
}

// Over how many pixels of scrolling an element with [Div.scrollAway] fades out: a title is gone
// before it reaches the clock in the status bar.
private const val AWAY = 28f

// What a `Div` knows of its own class, see `Div.isExactlyDiv`.
private const val UNKNOWN: Byte = 0
private const val EXACT: Byte = 1
private const val DERIVED: Byte = 2

// What [Element.beginLook] began.
private const val LOOK_PLAIN = 0
private const val LOOK_LAYERED = 1
private const val LOOK_TURNED = 2

/** An element that can have children. The builder functions (`div`, `text`, ...) extend this. */
@KpuiDsl
interface ParentElement {
    /**
     * Appends [element] and returns it; this is what the builder functions call. An element has
     * one parent: one that is a child of another element already is moved here, as a node of
     * the DOM is by `appendChild`.
     *
     * That is what lets a chain stand inside a block. In `div { div().child(text("Hi")) }` both
     * builders add what they make to the outer `div`, because that is what they do in a block,
     * and `child` then takes the text out of it again.
     */
    fun <E : Element> add(element: E): E
}

/**
 * Appends [element] and returns this element, for chains: `div().child(text("Hi")).child(icon)`.
 * Inside a block the builder functions add what they make themselves, so `text("Hi")` is enough
 * there.
 */
fun <P : ParentElement> P.child(element: Element): P = apply { add(element) }

/**
 * Embeds another view; its `render` result becomes a child of this element. The caller keeps
 * [view] and its state. To show views made from data, one per item, use the `child` that takes
 * a key: it keeps them for you and hands them their data.
 */
fun <P : ParentElement> P.child(view: View): P = apply { add(ViewElement(view)) }

/**
 * Embeds a view that the view being rendered owns: [create] makes it the first time [key]
 * comes up, and later renders that ask for [key] get the same instance, with its state.
 * [update] runs in every render and hands the child its data by assigning its `state`
 * properties, so the child renders again when, and only when, a value differs:
 *
 * ```
 * class MessageRow : View() {
 *     var message by state(Message.Empty)
 *     var expanded by state(false)          // the row's own state, kept across renders
 *     override fun render() = div { text(message.text); onClick { expanded = !expanded } }
 * }
 *
 * override fun render() = div {
 *     for (message in model.messages) child(message.id, ::MessageRow) { it.message = message }
 * }
 * ```
 *
 * A constructor argument or a plain field is read once and never updates; pass data through
 * [update] instead. A keyed view lives while a window shows it: one whose key a render leaves
 * out, or that leaves the visible part of a `uniformList`, is released (see [Entity.release]),
 * and the key makes a new one when it comes back. Keep a view in a field of the parent and
 * embed it with `child(view)` when its state must outlast that. Keys are compared with `equals`
 * and must be unique among the children of one view; a key that comes up with another type of
 * view gets a new one. Outside a window's frame (a test calling `render()` directly) every call
 * makes a new view.
 */
inline fun <P : ParentElement, reified V : View> P.child(
    key: Any,
    noinline create: () -> V,
    noinline update: (V) -> Unit = {},
): P = apply { add(keyedView(key, V::class, create, update)) }

/** The element for `child(key, create, update)`; not inline, so that it may use internals. */
@PublishedApi
internal fun <V : View> keyedView(key: Any, type: KClass<V>, create: () -> V, update: (V) -> Unit): ViewElement {
    val view = Kpui.windowDrawingHere()?.keyedChild(key, type, create, update) ?: create().also(update)
    return ViewElement(view).also { it.key = key }
}

/** Appends a [Text] showing [content]. */
fun <P : ParentElement> P.child(content: String): P = apply { add(Text(content)) }

/** Appends all [elements] in order and returns this element. */
fun <P : ParentElement> P.children(elements: Iterable<Element>): P = apply {
    for (element in elements) add(element)
}

/** Appends all [elements] in order and returns this element. */
fun <P : ParentElement> P.children(vararg elements: Element): P = apply {
    for (element in elements) add(element)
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

    /** The key of `child(key, create, update)` that made this element, if one did. */
    internal var key: Any? = null

    /** The elements the view showed in the last frame, for what walks them afterwards. */
    internal val shownContent: Element? get() = cache?.content

    internal override val coversWhatIsBefore: Boolean get() = shownContent?.coversWhatIsBefore == true

    // The view whose elements hold this one, and the slot of [cache] among the views embedded
    // in it, as of the last layout that visited this element. Kept here as well as in the cache
    // so that painting a long list of kept views need not fetch each cache to record its place.
    private var outerCache: ViewCache? = null
    private var slot = 0

    private fun noteSlot(cache: ViewCache) {
        val outer = cache.parentCache
        if (outerCache !== outer) outerCache = outer
        if (slot != cache.slot) slot = cache.slot
    }

    override val kind: String get() = "view " + (view::class.simpleName ?: "View")

    override fun buildLayout(cx: Window): LayoutNode {
        if (dirtyBelow) dirtyBelow = false
        // A second time in one frame: a list measures a row before it places it, a popover is
        // laid out again where it has less room. The view rendered or was taken in the first
        // time, and what came of that stands. Without this the second time would look like a
        // second place the view is shown at: it would render again, and the view around it
        // would be laid out in full in every frame from then on.
        val own = cache
        if (own != null && own.element === this && cx.laidOutInThisFrame(own)) {
            val node = own.node
            if (node != null) {
                cx.takeInAgain(own)
                noteSlot(own)
                return node
            }
        }
        val kept = cx.keptView(view)
        val content = kept?.content
        val laidOut = kept?.node
        if (kept != null && content != null && laidOut != null) {
            if (cache !== kept) cache = kept
            if (kept.element !== this) kept.element = this
            if (cx.reuseView(kept)) {
                noteSlot(kept)
                return laidOut
            }
            // The view need not render, but something only the window knows about changed in
            // it, or in a view inside it: the elements are laid out again, all of them or only
            // those on the way to what changed.
            cx.pushId(kept.id)
            cx.beginViewLayout(kept)
            var complete = false
            try {
                val again = content.layout(cx)
                kept.node = again
                complete = true
                noteSlot(kept)
                return again
            } finally {
                // An exception on the way leaves elements in a state nobody knows: the view
                // renders next time.
                if (!complete) kept.ready = false
                cx.endView(kept)
                cx.popId()
            }
        }
        val id = cx.pushId(view)
        try {
            val fresh = cx.beginView(id, view, this)
            cache = fresh
            try {
                val stats = cx.frameStats
                cx.inspector?.rendered(view)
                val rendered = if (stats == null) {
                    view.render()
                } else {
                    val started = cx.statsNanos()
                    view.render().also {
                        stats.renderNanos += cx.statsNanos() - started
                        stats.viewsRendered++
                        stats.renderedViews.add(view)
                    }
                }
                val stray = rendered.parent
                if (stray != null) {
                    // Leave the tree it went into as its own render built it, then say why.
                    stray.take(rendered)
                    rendered.parent = null
                    error(rootWithParent(view))
                }
                val laidOut = rendered.layout(cx)
                fresh.content = rendered
                fresh.node = laidOut
                fresh.ready = true
                noteSlot(fresh)
                return laidOut
            } finally {
                cx.endView(fresh)
            }
        } finally {
            cx.popId()
        }
    }

    override fun paint(origin: Point, cx: Window) = paintAt(origin.x, origin.y, cx)

    internal override fun paintAt(originX: Float, originY: Float, cx: Window) {
        val cache = cache ?: return
        if (cache.content == null) return
        // Where this view's part of the picture of the view around it begins, so that a later
        // frame can paint this view alone and copy the rest (Window.repaintAround).
        val outer = cx.paintingView
        if (outer == null) {
            paintView(cache, originX, originY, cx)
            return
        }
        val scene = cx.scene
        val ops = scene.size
        val floats = scene.floatCount
        val ints = scene.intCount
        val objects = scene.objectCount
        val boxes = cx.hitboxCount
        val clip = cx.clipRect
        val clips = cx.clipCount
        // A view out of sight is not recorded: a list of thousands of rows would write where
        // each of them lies in every frame it scrolls. If one of them changes, the view around
        // it paints in full instead of around it.
        // A pager or a zoom between the two views moves this one's paint: repainting it alone
        // from the place it is laid out at would leave that out, so the view around paints in
        // full when this one changes.
        if (cx.paintTransformDepth != outer.paintTransformDepth) outer.pictureLoose = true
        if (paintView(cache, originX, originY, cx)) return
        if (outer === outerCache && outer.holdsAt(slot, cache)) {
            cx.recordSlot(outer, slot, ops, floats, ints, objects, boxes, clip, clips, originX, originY)
        }
    }

    /**
     * Puts the view into the scene, from its cache where it can. Returns whether it was left out
     * of the scene as lying outside the clip.
     */
    private fun paintView(cache: ViewCache, originX: Float, originY: Float, cx: Window): Boolean {
        val content = cache.content ?: return false
        // A kept picture is placed where the view paints, not where it is laid out: a pager's
        // row or a zoom moves the view without laying it out again, and the picture follows.
        val x = cx.paintedX(originX + node.x)
        val y = cx.paintedY(originY + node.y)
        // A picture painted at another scale cannot be moved into place; under a zoom the
        // elements paint, and the picture they leave is not kept for a later frame.
        val scaled = cx.paintScale() != 1f
        // A kept picture is shown as it is, or one that is no longer whole is put together
        // again around what changed; never both.
        if (scaled) {
            // Painted in full below.
        } else if (cache.painted) {
            if (cx.replayView(cache, x, y)) return cx.replayedOutOfSight
        } else if (cx.repaintAround(cache, x, y)) {
            return false
        }
        // The view rendered or was laid out in this frame, or its box changed size or moved by
        // a fraction of a pixel: the elements are still right, what they painted is not.
        cx.pushId(cache.id)
        cx.beginViewPaint(cache)
        var complete = false
        try {
            content.paintAt(originX, originY, cx)
            complete = true
        } finally {
            cx.endViewPaint(cache, x, y, complete)
            if (scaled) cache.painted = false
            cx.popId()
        }
        return false
    }
}

/**
 * Why a view's root that is already a child of another element is refused: it would be in two
 * trees and drawn twice. `add` moves an element that has a parent, so a root gets one only by
 * being added before `render` returned it. Usually a builder did that, in a view declared as
 * `object : View()` inside a block: [View] carries no [KpuiDsl] marker (it would hide a view's
 * own members in its blocks), so the block's element stays an implicit receiver in the object's
 * `render`, and `div { }` there is the adding builder of that element. The other way is an
 * element kept from an earlier render, which [View.render] rules out by returning a fresh tree.
 */
private fun rootWithParent(view: View): String {
    val name = view::class.simpleName?.takeIf { it.isNotEmpty() && !it.startsWith("<") }
    val who = if (name != null) "The view $name" else "An anonymous view (object : View())"
    return "$who returned from render() an element that is already a child of another element. " +
        "render() must return a fresh element tree; this one would be in two trees and drawn " +
        "twice. The usual cause is a view declared as `object : View()` inside a builder block: " +
        "it still sees the block's element as an implicit receiver, so `div { }`, `text(...)` " +
        "and the other builders in its render add what they make to that outer element. Declare " +
        "the view as a class, or create the object in a function outside the block."
}

private class AnimatedStyle(
    val target: Float,
    val durationMillis: Int,
    val easing: Easing,
    val from: Float,
    val apply: StyleScope.(Float) -> Unit,
    /** Set for a value on a spring, which takes no notice of [durationMillis] and [easing]. */
    val spring: Spring? = null,
    val held: Boolean = false,
    val velocity: Float = 0f,
)

/**
 * The universal building block, as in GPUI: a box that lays out children with flexbox, paints
 * a background, border and shadows, clips or scrolls its content and reacts to input.
 *
 * Its functions return the element, so that they can be chained like the styling functions.
 * They return it as a [Div]: on a subclass such as [TextInput], call its own functions first.
 */
@KpuiDsl
open class Div : Element(), Styled, ParentElement {
    final override val style = Style()
    val children = ArrayList<Element>()

    private var key: Any? = null

    // Whether [key] stands for the element in its whole view ([movableId]).
    private var moves = false

    // Indices of the children that were marked (Element.dirtyBelow) since this element was
    // laid out: on a marked way, only they are visited, without looking at the others.
    private var dirtyChildren: IntArray? = null
    private var dirtyChildCount = 0

    /** The child at [index] was marked, see `Window.markPath`. */
    internal fun noteDirtyChild(index: Int) {
        var list = dirtyChildren
        if (list == null) {
            list = IntArray(4)
            dirtyChildren = list
        } else if (dirtyChildCount == list.size) {
            list = list.copyOf(dirtyChildCount * 2)
            dirtyChildren = list
        }
        list[dirtyChildCount++] = index
    }

    // Set when [clearChildren] made room for other children, until they are laid out: no mark
    // leads to them, and as many as before are not the same ones.
    private var childrenReplaced = false

    // What the last layout of this element worked out, for the next one to compare with.
    private var childNodes: ArrayList<LayoutNode>? = null
    private var laidOutWith: TextStyle? = null
    private var inheritedText: TextStyle? = null
    private var cascadedFrom: Style? = null
    private var cascadedText: TextStyle? = null
    private var animations: ArrayList<AnimatedStyle>? = null
    /** Set by [autoFocus]; a popover that opens moves focus to such an element in it first. */
    internal var autoFocus = false
    /** Set by [focusBeforeSiblings]. */
    internal var focusesBeforeSiblings = false
    private var revealsOnShow = false
        private set
    private var occluding = false

    // Set by [scrollAway].
    private var scrollsAway = false

    /** Set by [inert]: the element and what is in it take no input. */
    internal var isInert = false
        private set

    /** Set by [modal]: the siblings before this element are out of reach. */
    private var coversSiblings = false

    /** Set by [touchOutset], in logical pixels. */
    internal var touchOutsetX = 0f
        private set
    internal var touchOutsetY = 0f
        private set
    internal val hasTouchOutset: Boolean get() = touchOutsetX > 0f || touchOutsetY > 0f
    internal var showScrollbars = true
    internal var sticksToBottom = false
    private var scrollHandle: ScrollHandle? = null
    internal var focusHandle: FocusHandle? = null
        private set

    internal var enabled = true
    internal var focusable = false
    internal var keepsFocus = false
    internal var hoverStyle: (StyleScope.() -> Unit)? = null
    internal var filesOverStyle: (StyleScope.() -> Unit)? = null
    internal var activeStyle: (StyleScope.() -> Unit)? = null
    internal var focusStyle: (StyleScope.() -> Unit)? = null
    internal var focusVisibleStyle: (StyleScope.() -> Unit)? = null
    internal var focusWithinStyle: (StyleScope.() -> Unit)? = null
    internal var disabledStyle: (StyleScope.() -> Unit)? = null
    internal var clickHandler: ((ClickEvent) -> Unit)? = null
    internal var mouseDownHandler: ((MouseEvent) -> Unit)? = null
    internal var mouseUpHandler: ((MouseEvent) -> Unit)? = null
    internal var pressCancelHandler: (() -> Unit)? = null
    internal var mouseMoveHandler: ((MouseEvent) -> Unit)? = null
    internal var dragHandler: ((DragEvent) -> Unit)? = null
    internal var dragAxis = DragAxis.Both

    /**
     * Whether this element's drag ([onDrag]) comes before a list inside it that could scroll, for
     * a finger that moved by the given distance since its press: a sheet that rises before what
     * is in it scrolls. Without it the list scrolls as long as it can.
     */
    internal var dragsBeforeScroll: ((Window, Float, Float) -> Boolean)? = null
    internal var heldDragHandler: ((DragEvent) -> Unit)? = null
    internal var hoverHandler: ((Boolean) -> Unit)? = null
    internal var filesOverHandler: ((Boolean) -> Unit)? = null
    internal var scrollHandler: ((ScrollEvent) -> Unit)? = null
    internal var scrollFingers = true
    internal var keyDownHandler: ((KeyEvent) -> Unit)? = null
    internal var keyUpHandler: ((KeyEvent) -> Unit)? = null
    internal var textInputHandler: ((String) -> Unit)? = null
    internal var compositionHandler: ((CompositionEvent) -> Unit)? = null
    internal var caretBoundsProvider: (() -> Rect?)? = null
    internal var imeEditableValue: ImeEditable? = null
    internal var focusHandler: ((Boolean) -> Unit)? = null
    internal var sizeHandler: ((Size) -> Unit)? = null
    internal var backHandler: (() -> Unit)? = null
    internal var backProgressHandler: ((BackGestureEvent) -> Unit)? = null
    internal var contextMenuHandler: ((MouseEvent) -> Unit)? = null
    internal var fileDropHandler: ((FileDropEvent) -> Unit)? = null
    internal var closeRequestHandler: ((CloseRequestEvent) -> Unit)? = null
    internal var longPressHandler: ((MouseEvent) -> Unit)? = null
    internal var doubleTapHandler: ((MouseEvent) -> Unit)? = null
    internal var pinchHandler: ((PinchEvent) -> Unit)? = null
    internal var touchHandler: ((TouchEvent) -> Unit)? = null
    internal var isInputMethodArea = false
    internal var showsPopoverOnHover = false
    internal var excludesSystemGestures = false
    internal var keepsScreenOn = false
    internal var keepsClear = false

    /** Set by `provide`: the values this element's subtree sees, linked to those around it. */
    internal var provided: InheritedValues? = null

    /** Set on a popover's box and scrim, where pointer events stop bubbling (see `Window.pointerChain`). */
    internal var endsPointerChain = false

    /** What [role], [label] and the others said; `null` for the many elements that say nothing. */
    internal var semantics: SemanticsProps? = null

    private fun semanticsProps(): SemanticsProps = semantics ?: SemanticsProps().also { semantics = it }
    internal val shortcuts = ArrayList<Pair<Keystroke, () -> Unit>>()

    /** Keys this element takes from anywhere in the window, see [onAccessKey]; few elements have any. */
    internal var accessKeys: ArrayList<Pair<Keystroke, () -> Unit>>? = null
    internal var keyContexts: ArrayList<String>? = null
    internal var actionHandlers: ArrayList<ActionHandler>? = null

    /** Identity of this element in the current frame; available from [prepare] on. */
    protected lateinit var elementId: ElementId
        private set

    // The border box as of the last paint, as numbers: a box that scrolls has another one in
    // every frame, and few are ever asked for theirs. [paintedRect] is the same as an object,
    // made when someone asks.
    private var paintedLeft = 0f
    private var paintedTop = 0f
    private var paintedWidth = 0f
    private var paintedHeight = 0f
    private var paintedRect: Rect? = Rect.Zero

    /** Border box in window coordinates as of the last paint. */
    protected var paintedBounds: Rect
        get() = paintedRect ?: Rect(paintedLeft, paintedTop, paintedWidth, paintedHeight).also { paintedRect = it }
        private set(value) {
            paintedLeft = value.x
            paintedTop = value.y
            paintedWidth = value.width
            paintedHeight = value.height
            paintedRect = value
        }

    // Whether this is a `Div` itself and not an element made from it, which may paint in its
    // own way ([paint], [paintOverlay]): 0 until it is asked, then EXACT or DERIVED.
    private var exactness: Byte = 0

    private fun isExactlyDiv(): Boolean {
        var known = exactness
        if (known == UNKNOWN) {
            known = if (this::class == Div::class) EXACT else DERIVED
            exactness = known
        }
        return known == EXACT
    }

    /** What a [Popover] inside this element is placed against. */
    internal val anchorBounds: Rect get() = paintedBounds

    /** [elementId], or `null` before the element was first laid out. */
    internal val idOrNull: ElementId? get() = if (::elementId.isInitialized) elementId else null

    /** The key given to [id], if one was. */
    internal val explicitKey: Any? get() = key

    override fun <E : Element> add(element: E): E {
        val from = element.parent
        if (from != null) {
            // The common case of a chain in a block: the builder has just added it here.
            val last = children.size - 1
            if (from === this && last >= 0 && children[last] === element) return element
            from.take(element)
        }
        element.parent = this
        element.indexInParent = children.size
        children.add(element)
        return element
    }

    /** Removes [element] from the children, if it still is one, and renumbers those after it. */
    internal fun take(element: Element) {
        var at = children.size - 1
        while (at >= 0 && children[at] !== element) at--
        if (at < 0) return
        children.removeAt(at)
        for (i in at until children.size) children[i].indexInParent = i
    }

    /**
     * Removes all children. For subclasses that replace their children in [prepare]; clearing
     * [children] directly leaves the elements believing they still are in it.
     */
    protected fun clearChildren() {
        for (i in children.indices) children[i].parent = null
        children.clear()
        childrenReplaced = true
    }

    override fun keepText(cache: TextLayoutCache) {
        for (i in children.indices) children[i].keepText(cache)
    }

    override val kind: String get() = "div"

    override val renderedChildren: List<Element> get() = children

    /** What [id] set, for `Kpui.staleReadCheck` to name the element by. */
    internal val idKey: Any? get() = key

    override fun describe(into: MutableList<String>) {
        if (key != null) into.add("id=$key")
        into.add("style=$style")
        if (!enabled) into.add("enabled=false")
        if (focusable) into.add("focusable")
        if (autoFocus) into.add("autoFocus")
        if (focusesBeforeSiblings) into.add("focusBeforeSiblings")
        if (revealsOnShow) into.add("revealOnShow")
        if (occluding) into.add("occlude")
        if (scrollsAway) into.add("scrollAway")
        if (isInert) into.add("inert")
        if (coversSiblings) into.add("modal")
        if (hasTouchOutset) into.add("touchOutset=$touchOutsetX, $touchOutsetY")
        if (!showScrollbars) into.add("scrollbars=false")
        if (sticksToBottom) into.add("stickToBottom")
        if (scrollHandle != null) into.add("trackScroll")
        if (focusHandle != null) into.add("trackFocus")
        val values = provided
        if (values != null) into.add("provides ${values.key}=${values.value}")
        // What a refinement sets is known only by running it, on a style of its own.
        describeRefinement("hover", hoverStyle, into)
        describeRefinement("active", activeStyle, into)
        describeRefinement("filesOver", filesOverStyle, into)
        describeRefinement("focus", focusStyle, into)
        describeRefinement("focusVisible", focusVisibleStyle, into)
        describeRefinement("focusWithin", focusWithinStyle, into)
        describeRefinement("disabled", disabledStyle, into)
        animations?.forEach { into.add("animate(target=${it.target}, ${it.spring ?: "${it.durationMillis} ms"})") }
        if (shortcuts.isNotEmpty()) into.add("shortcuts=${shortcuts.size}")
        accessKeys?.let { into.add("accessKeys=${it.size}") }
        if (showsPopoverOnHover) into.add("popoverOnHover")
        // A context with a value is kept twice, as "mode" and "mode=insert"; shown once.
        keyContexts?.let { all -> into.add("keyContext=" + all.filter { name -> all.none { it.startsWith("$name=") } }.joinToString(" ")) }
        actionHandlers?.let { handlers -> into.add("onAction=" + handlers.joinToString(",") { it.type.simpleName.toString() }) }
        val handlers = listOf(
            "onClick" to clickHandler, "onMouseDown" to mouseDownHandler, "onMouseUp" to mouseUpHandler,
            "onPressCancel" to pressCancelHandler,
            "onMouseMove" to mouseMoveHandler, "onDrag" to dragHandler, "onDragAfterLongPress" to heldDragHandler,
            "onHover" to hoverHandler, "onFilesOver" to filesOverHandler, "onScroll" to scrollHandler,
            "onKeyDown" to keyDownHandler, "onKeyUp" to keyUpHandler, "onTextInput" to textInputHandler,
            "onComposition" to compositionHandler, "caretBounds" to caretBoundsProvider,
            "imeEditable" to imeEditableValue,
            "onFocus" to focusHandler, "onSizeChange" to sizeHandler, "onBack" to backHandler, "onBackProgress" to backProgressHandler,
            "onContextMenu" to contextMenuHandler, "onFileDrop" to fileDropHandler,
            "onCloseRequest" to closeRequestHandler,
            "onLongPress" to longPressHandler, "onDoubleTap" to doubleTapHandler, "onPinch" to pinchHandler,
            "onTouch" to touchHandler,
        )
        for ((name, handler) in handlers) if (handler != null) into.add(name)
        if (excludesSystemGestures) into.add("systemGestureExclusion")
        if (keepsScreenOn) into.add("keepScreenOn")
        if (keepsClear) into.add("keepClear")
        if (isInputMethodArea) into.add("inputMethodArea")
    }

    private fun describeRefinement(name: String, block: (StyleScope.() -> Unit)?, into: MutableList<String>) {
        if (block != null) into.add("$name=" + StyleScope(Style()).apply(block).style)
    }

    // -----------------------------------------------------------------------------------------
    // Identity and state
    // -----------------------------------------------------------------------------------------

    /**
     * Gives the element a stable identity among its siblings. Without it the position in the
     * parent is used, which is fine for static layouts; set an id on items of lists that can
     * reorder so scroll position, focus and animations follow the item.
     */
    fun id(key: Any): Div = apply {
        this.key = key
        moves = false
    }

    /**
     * Gives the element an identity in the whole view that builds it, not only among its
     * siblings: in another container, or in one more, it is still the same element. Its scroll
     * position, its caret and the focus go with it, and so do those of the elements in it. For
     * an arrangement that changes while it is shown:
     *
     * ```
     * fun Div.notes() = div { movableId("notes"); overflowYScroll(); ... }
     *
     * div { if (wide) { row(); notes(); preview() } else div { toolbar(); notes() } }
     * ```
     *
     * No two elements of one view may have the same [key] here. Otherwise it is as [id], which
     * is enough for what only changes its place among its siblings.
     */
    fun movableId(key: Any): Div = apply {
        this.key = key
        moves = true
    }

    fun enabled(value: Boolean): Div = apply { enabled = value }

    /** Lets the element take keyboard focus by click or Tab. */
    fun focusable(value: Boolean = true): Div = apply { focusable = value }

    /**
     * A press on this element, or on anything inside it, leaves focus where it is instead of
     * moving it there or taking it away: what a menu bar or a toolbar does, whose commands act
     * on the element that was focused before ([Window.focusBehindPopovers]).
     */
    fun keepFocus(value: Boolean = true): Div = apply { keepsFocus = value }

    /**
     * Focuses the element when it first appears. In a [popover] that takes focus, focus moves
     * to it when the popover opens, instead of to the first element that takes it.
     */
    fun autoFocus(): Div = apply { focusable = true; autoFocus = true }

    /**
     * What is in this element comes for the keyboard before what is in the elements beside it:
     * Tab reaches it first, and a [popover] that takes focus gives it to the first element here.
     * For an element that goes last into its parent because it lies over the others, as a bar
     * that floats over the content it heads.
     */
    fun focusBeforeSiblings(): Div = apply { focusesBeforeSiblings = true }

    /**
     * Connects [handle] to this element, so that code can give it keyboard focus and ask whether
     * it has it ([FocusHandle.focus], [FocusHandle.isFocused]); implies [focusable]. Where
     * [autoFocus] focuses an element once, when it appears, a handle focuses it whenever a
     * handler says so: the field of a panel that is asked for again, the editor when a tool
     * window closes.
     */
    fun trackFocus(handle: FocusHandle): Div = apply { focusable = true; focusHandle = handle }

    /**
     * For what lies over a scrolling content and belongs to its beginning, as the title of a page
     * over the list it heads: it goes up with the content as if it were the first thing in it,
     * fades out over its first 28 pixels and is gone, taking no input, until the content is
     * scrolled back to its top. The content is the scroll container painted before this element
     * whose visible part lies under it, in this view or another one; where none lies there, or
     * nothing is scrolled, the element stays as it is.
     */
    fun scrollAway(): Div = apply { scrollsAway = true }

    /** Makes the element catch pointer input even without any handler, shielding what is behind it. */
    fun occlude(): Div = apply { occluding = true }

    /**
     * Takes the element and everything inside it out of input while [value] is `true`; it is
     * still drawn. The pointer reaches what is behind it, Tab passes it by, focus inside it
     * goes, its back handlers and access keys are not asked and screen readers do not read it.
     * For what is on its way out: a panel that fades is still there for a moment, and a tap
     * then means what comes to light under it.
     *
     * ```
     * div {
     *     inert(!open)
     *     animate(if (open) 1f else 0f) { t -> if (t == 0f) hidden() else opacity(t) }
     * }
     * ```
     *
     * A press that began before still has its moves and its release, so a panel can become inert
     * while a finger drags it away; it is no click any more. A popover opened from inside keeps
     * its input. An element that should show that it cannot be used is not inert but not
     * [enabled].
     */
    fun inert(value: Boolean = true): Div = apply { isInert = value }

    /**
     * Says that this element covers the siblings that come before it, as a dialog, an opened
     * folder or a page over another one does that is no [popover]: they still show around it, but
     * cannot be used until it is gone. A screen reader does not read them, Tab does not stop in
     * them, and the element catches the pointer ([occlude]). Siblings after it lie above it and
     * stay in reach.
     *
     * ```
     * div {
     *     relative()
     *     homeScreen()
     *     if (open != null) div { absolute(); inset(0.px); modal(); folder(open) }
     * }
     * ```
     *
     * Focus stays where it is when the element appears: give what is to have it [autoFocus] or a
     * [FocusHandle]. A modal popover (`dialog`, `sheet`) does all this by itself, for the whole
     * window.
     */
    fun modal(value: Boolean = true): Div = apply {
        coversSiblings = value
        if (value) occluding = true
    }

    internal override val coversWhatIsBefore: Boolean
        get() = coversSiblings && !isInert && isLaidOut && node.style.display != Display.None

    /** The index of the first child that no other child covers ([modal]); 0 in nearly every element. */
    internal fun firstInReach(): Int {
        for (i in children.indices.reversed()) if (children[i].coversWhatIsBefore) return i
        return 0
    }

    /**
     * Lets the element take input [around] its box as well: a small icon is easier to hit, and
     * the gaps in a row of keys belong to the nearest key. Nothing moves and nothing is drawn
     * larger, and [MouseEvent.bounds] stays the box.
     *
     * ```
     * div {
     *     touchOutset(14.px)          // 20 pixels to see, 48 to hit
     *     onClick { close() }
     *     icon(CLOSE) { size(20.px) }
     * }
     * ```
     *
     * A point in the outsets of several elements goes to the one whose box is nearest. A box
     * beside the element keeps its own points; one behind it, such as the photo under a button,
     * gives them up. What clips the element (a scroll container) clips its outset. A mouse
     * finds the outset as a finger does, so `hover` styles show there too.
     */
    fun touchOutset(around: Px): Div = touchOutset(around, around)

    /** [touchOutset] with [horizontal] to the left and right, and [vertical] above and below. */
    fun touchOutset(horizontal: Px, vertical: Px): Div = apply {
        touchOutsetX = max(0f, horizontal.value)
        touchOutsetY = max(0f, vertical.value)
    }

    fun scrollbars(visible: Boolean): Div = apply { showScrollbars = visible }

    /**
     * Keeps a vertical scroll container (`overflowYScroll()`) at its end while it is there, as a
     * chat or a log does: it starts at the bottom, and while the last line is in view it stays in
     * view when content is added or the container gets shorter (a soft keyboard opening). Once
     * the user scrolls up it stays where it is, until scrolled back to the end.
     * [ScrollHandle.scrollToBottom] brings it back from code.
     */
    fun stickToBottom(stick: Boolean = true): Div = apply { sticksToBottom = stick }

    /** Connects [handle] to this scroll container, so that code can read and set its position. */
    fun trackScroll(handle: ScrollHandle): Div = apply { scrollHandle = handle }

    /**
     * Scrolls the containers around the element so that it shows when it first appears: the row
     * that is set in a long list, today in a year. It happens in the frame that shows the
     * element, so nothing is seen to move, and once for as long as the element is there. To go
     * to an element at another moment, see [ScrollHandle.reveal].
     */
    fun revealOnShow(value: Boolean = true): Div = apply { revealsOnShow = value }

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
    fun hover(block: StyleScope.() -> Unit): Div = apply { hoverStyle = chain(hoverStyle, block) }

    /**
     * Style overrides while files dragged out of another program are over the element and would
     * go to its [onFileDrop] if they were let go: `filesOver { bg(rgb(0xE8F0FE)) }`.
     * Only the element that would take them has it, not the ones around it. Repeated calls add up.
     */
    fun filesOver(block: StyleScope.() -> Unit): Div = apply { filesOverStyle = chain(filesOverStyle, block) }

    /** Style overrides while the element is pressed. */
    fun active(block: StyleScope.() -> Unit): Div = apply { activeStyle = chain(activeStyle, block) }

    /** Style overrides while the element has focus, however it got it. */
    fun focus(block: StyleScope.() -> Unit): Div = apply { focusStyle = chain(focusStyle, block) }

    /**
     * Style overrides while the element has focus that should be shown, like CSS's
     * `:focus-visible`: focus that came by keyboard or a key pressed since, not by a click or a
     * tap. The place for focus rings on elements that are not text fields.
     */
    fun focusVisible(block: StyleScope.() -> Unit): Div = apply { focusVisibleStyle = chain(focusVisibleStyle, block) }

    /**
     * Style overrides while the element or anything inside it has focus, like CSS's
     * `:focus-within`: a frame around a text field and its buttons shows with it that one types
     * there. [focus] and [focusVisible] of the element itself come after it.
     */
    fun focusWithin(block: StyleScope.() -> Unit): Div = apply { focusWithinStyle = chain(focusWithinStyle, block) }

    /** Style overrides while the element is disabled with `enabled(false)`. */
    fun whenDisabled(block: StyleScope.() -> Unit): Div = apply { disabledStyle = chain(disabledStyle, block) }

    /**
     * Animates part of the style. Whenever [target] differs from the value of the previous
     * frame, the value passed to [apply] glides there over [durationMillis]. A target that
     * changes again within 50 ms of its last change is taken at once, so that a value driven
     * continuously, as by a dragged slider, is followed instead of chased:
     *
     * ```
     * animate(if (open) 1f else 0f) { t -> opacity(t) }
     * ```
     *
     * What has faded to an opacity of 0 is still there: it takes the pointer, and a list in it
     * scrolls. Something that fades away and stays in the tree leaves the way free with
     * `animate(if (open) 1f else 0f) { t -> if (t == 0f) hidden() else opacity(t) }`.
     */
    fun animate(
        target: Float,
        durationMillis: Int = 150,
        easing: Easing = Easing.EaseOut,
        apply: StyleScope.(Float) -> Unit,
    ): Div = animate(target, durationMillis, easing, from = target, apply)

    /**
     * Like [animate], but an element that appears glides in: in the first frame that shows it,
     * the value starts at [from] instead of at [target]. For a panel that slides or fades in
     * when it is added to the tree:
     *
     * ```
     * if (open) div { animate(1f, 250, from = 0f) { t -> opacity(t); mt(((1 - t) * 40).px) } }
     * ```
     */
    fun animate(
        target: Float,
        durationMillis: Int = 150,
        easing: Easing = Easing.EaseOut,
        from: Float,
        apply: StyleScope.(Float) -> Unit,
    ): Div {
        val list = animations ?: ArrayList<AnimatedStyle>().also { animations = it }
        list.add(AnimatedStyle(target, durationMillis, easing, from, apply))
        return this
    }

    /**
     * Like [animate], but [spring] takes the value to its [target]: for what a finger drags and
     * lets go of. While a finger has it ([held]), the value is at [target] at once; let go of, it
     * goes on at [velocity], in the value's units a second, as [MouseEvent.velocityX] and
     * [MouseEvent.velocityY] say it for pixels:
     *
     * ```
     * onMouseUp { event -> dragging = false; speed = event.velocityY }
     * animate(if (dragging) pull else 0f, Spring(), held = dragging, velocity = speed) { y -> translate(0.px, y.px) }
     * ```
     *
     * [velocity] counts once, as the finger lets go. A [target] that changes later on finds the
     * value at rest, or on its way at a speed of its own, which it keeps.
     *
     * An element that appears starts at [from].
     */
    fun animate(
        target: Float,
        spring: Spring,
        held: Boolean = false,
        velocity: Float = 0f,
        from: Float = target,
        apply: StyleScope.(Float) -> Unit,
    ): Div {
        val list = animations ?: ArrayList<AnimatedStyle>().also { animations = it }
        list.add(AnimatedStyle(target, 0, Easing.Linear, from, apply, spring, held, velocity))
        return this
    }

    // -----------------------------------------------------------------------------------------
    // Input
    // -----------------------------------------------------------------------------------------

    fun onClick(handler: (ClickEvent) -> Unit): Div = apply { clickHandler = handler }
    fun onMouseDown(handler: (MouseEvent) -> Unit): Div = apply { mouseDownHandler = handler }
    fun onMouseUp(handler: (MouseEvent) -> Unit): Div = apply { mouseUpHandler = handler }

    /**
     * Called when a press that started on the element ends without a release: the touch became a
     * scroll, a pinch or the drag of another element ([onDrag]), a native view took it, or the
     * system cancelled it (Android's `ACTION_CANCEL`, for example when a widget under the finger
     * keeps the touch). No [onMouseUp] and no click follow. An element that follows a drag with [onMouseDown] and
     * [onMouseMove] puts its state back here, or it stays where the finger left it.
     */
    fun onPressCancel(handler: () -> Unit): Div = apply { pressCancelHandler = handler }

    /** Called while the pointer moves over the element, and during a drag that started on it. */
    fun onMouseMove(handler: (MouseEvent) -> Unit): Div = apply { mouseMoveHandler = handler }

    /**
     * Called while the element is dragged by a finger or by the mouse's left button, from
     * [GesturePhase.Start] to [GesturePhase.End]:
     *
     * ```
     * onDrag { drag ->
     *     when (drag.phase) {
     *         GesturePhase.Start -> from = position
     *         GesturePhase.Move -> position = from + drag.movedX
     *         GesturePhase.End -> if (drag.cancelled) position = from
     *     }
     * }
     * ```
     *
     * A press becomes a drag when the pointer has moved a little ([TouchSettings.slop] for a
     * finger) in the direction of [axis]; until then it can still be a click or a long press.
     * From there on it is this element's alone: nothing under the finger is clicked when it
     * lifts, no list scrolls, and focus stays where it is. The elements inside and around that
     * had the press hear [onPressCancel] and no [onMouseUp]. An element can therefore have
     * [onClick] and [onDrag].
     *
     * Of several elements around the press that could take it, the innermost does, and a list
     * counts as one of them: a dial in a list turns, a list in a panel that can be dragged
     * scrolls as long as it can. With an [axis] the other direction is left to them, so a row
     * pushed aside with [DragAxis.Horizontal] still scrolls its list up and down. A press that
     * an element inside takes with its own [onMouseDown] is that element's, as a slider's is
     * with the mouse.
     * [DragEvent.propagate] on the start leaves the drag to the elements around.
     */
    fun onDrag(axis: DragAxis = DragAxis.Both, handler: (DragEvent) -> Unit): Div = apply { dragHandler = handler; dragAxis = axis }

    /**
     * Like [onDrag], but a finger has to rest on the element first ([TouchSettings.longPressMillis]):
     * for what is picked up out of something that scrolls, a row to move, an icon, a selection to
     * draw. [GesturePhase.Start] comes when the time is up, before the finger has moved, with
     * the tick of a long press; [DragEvent.scrollAtEdges] there lets the list scroll along near
     * its edges. A finger that moves earlier scrolls the list or drags something
     * else, and one that lifts earlier clicks.
     *
     * A mouse has no long press: with it the drag begins as an [onDrag] in any direction does.
     * An element can have both, one to push a row aside, say, and one to pick it up; a mouse
     * then gets this one where the other's axis does not fit.
     *
     * It takes the place of [onLongPress] on the same element: a drag that ends where it began
     * ([DragEvent.movedX] and [DragEvent.movedY] are 0) was a long press and nothing more.
     */
    fun onDragAfterLongPress(handler: (DragEvent) -> Unit): Div = apply { heldDragHandler = handler }

    fun onHover(handler: (Boolean) -> Unit): Div = apply { hoverHandler = handler }
    /**
     * Called for the mouse wheel, a touchpad's scroll and, on a touch screen, a finger's drag
     * over the element and the fling after it: the element counts as scrollable, so a drag that
     * starts on it scrolls instead of reaching [onMouseMove]. For something that moves under the
     * finger but does something else on the wheel, such as a map that zooms, use the overload
     * with `fingers = false`.
     */
    fun onScrollWheel(handler: (ScrollEvent) -> Unit): Div = apply { scrollHandler = handler; scrollFingers = true }

    /**
     * Like the [onScrollWheel] without [fingers], but with [fingers] `false` only a wheel or a
     * touchpad reaches [handler]. A finger's drag that starts on the element stays a drag
     * ([onMouseDown], [onMouseMove] with `isDragging`, [onMouseUp] with its speed), or scrolls a
     * container around it, and the fling of a touch scroll passes the handler by.
     */
    fun onScrollWheel(fingers: Boolean, handler: (ScrollEvent) -> Unit): Div = apply { scrollHandler = handler; scrollFingers = fingers }

    /**
     * Called when a finger stays down on the element without moving (Android's long press
     * time, [TouchSettings.longPressMillis]). The press is then held: the finger's moves come
     * as a drag ([onMouseMove] with `isDragging`) and never scroll, and lifting it makes no
     * click. Call [MouseEvent.propagate] to leave it to the elements around, which then
     * behave as if there were no handler. A mouse has [onContextMenu] for the same purpose.
     */
    fun onLongPress(handler: (MouseEvent) -> Unit): Div = apply { longPressHandler = handler }

    /**
     * Called on the second tap of a finger's double tap, after its [onClick]: a viewer zooms.
     * A mouse's double click comes as clicks with `clickCount` 2, as a touch's second tap does.
     */
    fun onDoubleTap(handler: (MouseEvent) -> Unit): Div = apply { doubleTapHandler = handler }

    /**
     * Receives two fingers' zoom and pan over the element ([PinchEvent]); a pinch that no
     * element takes changes nothing, and the first finger goes on as it was.
     */
    fun onPinch(handler: (PinchEvent) -> Unit): Div = apply { pinchHandler = handler }

    /**
     * Takes the fingers that come down on the element one by one, as they are: down, every
     * move and up of each ([TouchEvent]), several at once, at the moment the host reports
     * them, with no gesture made of them. For a soft keyboard's keys (roadmap K15), where the
     * next key goes down before the last is up and a key acts in the frame its touch came in,
     * or a drawing pad.
     *
     * A finger the handler takes on [TouchPhase.Down] stays its own until it lifts, wherever it
     * moves, and no other element sees it: no click, no hover or active style, no scroll, long
     * press or pinch; [Window.touchDown] and its kin go to the window's gestures only for
     * fingers no such element took. A handler that calls [InputEvent.propagate] on
     * [TouchPhase.Down] passes the finger on to the next element out with [onTouch], and from
     * the outermost to the window's gestures, as if it had no handler. The mouse does not reach
     * it: add [onMouseDown] for the desktop, and [onClick] for screen readers, which click.
     */
    fun onTouch(handler: (TouchEvent) -> Unit): Div = apply { touchHandler = handler }

    /**
     * Marks the part of an input method's view that covers the app below it (roadmap K15): the
     * keys, not the room above them where a key's preview pops up. The host tells the system
     * the top of this part as the keyboard's height, so that the app is not pushed up by a
     * preview, and lets touches outside it through to the app (Android's `KpuiView.computeInsets`). Several marked elements cover their bounds together. Outside an input
     * method it changes nothing. See [Window.inputMethodArea].
     */
    fun inputMethodArea(): Div = apply { isInputMethodArea = true }

    /**
     * Called for a key pressed while the element, or one inside it that passed the key on, has
     * focus. A second call replaces the first handler. A [TextInput] keeps its own keys beside
     * the caller's, see [TextInput.onKeyDown].
     */
    open fun onKeyDown(handler: (KeyEvent) -> Unit): Div = apply { keyDownHandler = handler }
    fun onKeyUp(handler: (KeyEvent) -> Unit): Div = apply { keyUpHandler = handler }

    /** Receives typed characters while the element is focused; implies [focusable]. */
    fun onTextInput(handler: (String) -> Unit): Div = apply { textInputHandler = handler; focusable = true }

    /**
     * Receives what an input method composes while the element is focused, and its commit (see
     * [CompositionEvent]); implies [focusable]. An element with [onTextInput] only gets the
     * committed text, and the composition is not shown in it.
     */
    fun onComposition(handler: (CompositionEvent) -> Unit): Div = apply { compositionHandler = handler; focusable = true }

    /**
     * Tells input methods where the caret is while the element is focused, relative to the
     * element's top-left corner, so that they can show their candidate window next to it.
     * [provider] is asked when a host wants to know, see [Window.imeCursorRect].
     */
    fun caretBounds(provider: () -> Rect?): Div = apply { caretBoundsProvider = provider }

    /**
     * Lets input methods read and edit the element's text around the caret while it is
     * focused, as Android's keyboards do for suggestions and corrections (see [ImeEditable]).
     * Without it they only compose and commit through [onComposition], and delete with keys.
     */
    fun imeEditable(editable: ImeEditable): Div = apply { imeEditableValue = editable }

    /**
     * Called with `true` when the element takes keyboard focus and with `false` when it loses
     * it. A second call replaces the first handler; a [TextInput] calls the caller's after its
     * own, see [TextInput.onFocusChange].
     */
    open fun onFocusChange(handler: (Boolean) -> Unit): Div = apply { focusHandler = handler }

    /**
     * Hears how large the element is, in logical pixels: when it is first shown and whenever
     * layout gives it another size. Keep it in a `state` property to build something that
     * depends on the room there is, such as as many columns as fit or a picture that leaves its
     * handles room, or on what another element takes, such as the space a card covers:
     *
     * ```
     * var room by state(Size.Zero)
     * override fun render() = div {
     *     grow(); onSizeChange { room = it }
     *     if (room.width > 0f) chart(room)
     * }
     * ```
     *
     * [windowSize] is the whole window's, with the system's bars and the panels beside the
     * element. The size is known once the frame is laid out, so `render` first runs without it;
     * a state the handler changes is drawn before the frame is shown, and nobody sees the first
     * attempt. A handler should come to rest: one whose change gives its element another size
     * every time keeps the window drawing.
     *
     * It is the size of the box that layout made, border and padding included; `rotate`,
     * `translate` and a zoom around the element do not change it, and moving it says nothing. An
     * element that is hidden, or in a view scrolled out of sight, is heard of when it shows.
     */
    fun onSizeChange(handler: (Size) -> Unit): Div = apply { sizeHandler = handler }

    /**
     * Takes the system's back action while the element is shown: Android's back gesture or
     * button, a mouse's back button on the desktop. Of several elements with a handler, the one
     * painted last gets it, so a dialog or a detail page inside the screen wins over the screen.
     * Add it only while there is somewhere to go back to, e.g.
     * `if (model.selected != null) onBack { model.closeChat() }`: without one, back is the
     * platform's again, and on Android it closes the activity.
     */
    fun onBack(handler: () -> Unit): Div = apply { backHandler = handler }

    /**
     * Asks the platform to leave touches on the element to the app instead of taking them for
     * its own gestures: on Android, the back swipe from the left or right edge of the screen
     * under gesture navigation. For a strip along the edge that opens a drawer, or a slider that
     * reaches the edge. Android grants it for at most 200 dp of each edge's height; elsewhere
     * it changes nothing. See [WindowHost.setSystemGestureExclusion].
     */
    fun systemGestureExclusion(): Div = apply { excludesSystemGestures = true }

    /**
     * Keeps the screen from dimming and turning off while the element is shown: for a journey
     * on a map, slides being presented, a call, a recipe being cooked from. It holds as long as
     * the window paints the element; a screen below the top of a `navHost`, a hidden element
     * and an element the view no longer builds let the screen go dark again as the user set it.
     * Android keeps its window's screen on (`View.keepScreenOn`), the browser asks for a screen
     * wake lock; the JVM desktop and the native desktop leave it to the system for now. See
     * [WindowHost.setKeepScreenOn].
     */
    fun keepScreenOn(): Div = apply { keepsScreenOn = true }

    /**
     * Says that what floats ([floating], the components' snackbar) is to stay clear of this
     * element: a bar along an edge of the window, such as a screen's bottom bar, its tab bar, a
     * composer at the foot or a rail at a side. The window's room for floating things is what the
     * system's bars, a camera cutout and the on-screen keyboard leave ([SystemAppearance.safeArea]),
     * less every such element that lies along one of its edges, as Android's
     * `View.setPreferKeepClear` keeps its own floating windows off a part of the screen.
     *
     * An element wider than tall counts for the top or the bottom edge, a taller one for the left
     * or the right; it counts when it reaches that edge of the room, and elements that lie one on
     * another count together, so a row of tabs under a top bar does too. One that lies elsewhere,
     * in the middle of a screen, changes nothing. What counts is what the clips leave visible of
     * it, as painted in this frame: a bar that is hidden, on a screen below the top of a
     * `navHost` or scrolled away, keeps nothing clear. The components' `navigationBar` and
     * `topBar` say it themselves.
     */
    fun keepClear(): Div = apply { keepsClear = true }

    /**
     * Follows the system's back gesture while the user performs it (Android 14's predictive
     * back), so that the screen can move with the finger and show what is below before back
     * happens: [BackGesturePhase.Started], then [BackGesturePhase.Moved] as the finger goes,
     * and either [onBack] when the user lets go, or [BackGesturePhase.Cancelled] when they
     * take it back, after which the screen returns to where it was.
     *
     * Only an element with [onBack] hears it, and only the one that back would go to: the
     * one painted last, the same element for the whole gesture. While a popover is open that
     * back closes, the gesture is the popover's and no element hears it. The desktop and
     * Android before 14 send nothing; there back simply happens.
     */
    fun onBackProgress(handler: (BackGestureEvent) -> Unit): Div = apply { backProgressHandler = handler }

    /**
     * Asks for a context menu: a press of the right mouse button on the element, or Shift+F10
     * while it has focus (then [MouseEvent.position] is the element's centre). Open a menu at
     * the event's position, e.g. with `popover(open, onClose, at = position)`.
     */
    fun onContextMenu(handler: (MouseEvent) -> Unit): Div = apply { contextMenuHandler = handler }

    /**
     * Called with `true` when files that are dragged over the window come to where [onFileDrop]
     * of this element would take them, and with `false` when they leave, are let go or the drag
     * is given up; for a hint like "Drop to open". Where only the look changes, [filesOver] is
     * enough. Without [onFileDrop] it is never called.
     */
    fun onFilesOver(handler: (Boolean) -> Unit): Div = apply { filesOverHandler = handler }

    /**
     * Hears of files and folders that are dragged out of another program and let go over the
     * element: [FileDropEvent.files] are the files to read, [FileDropEvent.paths] the absolute
     * paths, which a browser does not tell. As with every event, the
     * innermost element under the pointer that has a handler takes it, so a handler on a
     * window's root takes whatever no pane inside it wants. While something is dragged over
     * the window, the host shows that it would be taken only where such an element is
     * ([Window.acceptsFiles]). The desktop hosts and the browser's send it; Android does not.
     */
    fun onFileDrop(handler: (FileDropEvent) -> Unit): Div = apply { fileDropHandler = handler }

    /**
     * Hears that the user asked for the window to close (its close button, Alt+F4), while the
     * element is shown. The window closes afterwards unless the handler calls
     * [CloseRequestEvent.keepOpen]: one that has to ask first ("Save changes?") keeps it open
     * and closes it itself with [Window.close] once that is settled. Where several elements
     * listen, the one painted last hears first, and the ones before it only if it let the
     * window go. Only a desktop's window is closed this way; a phone has [onBack].
     */
    fun onCloseRequest(handler: (CloseRequestEvent) -> Unit): Div = apply { closeRequestHandler = handler }

    // --- Semantics: what a screen reader is told (see Semantics.kt) --------------------------

    /**
     * What the element is to a screen reader. Without it, one that takes clicks is a button, a
     * text input a text field and a scroll container a scroll view; other elements are not
     * announced themselves, only the texts and elements inside them.
     */
    fun role(role: Role): Div = apply { semanticsProps().role = role }

    /**
     * What a screen reader reads for the element instead of the texts inside it: needed where
     * those say nothing, as on a button that shows only an icon.
     */
    fun label(text: String): Div = apply { semanticsProps().label = text }

    /** A value read after the label: "40 %" for a slider, "3 of 10" for a pager. */
    fun valueText(text: String): Div = apply { semanticsProps().valueText = text }

    /**
     * Where a slider or progress bar stands in [range], as a number: screen readers on the
     * desktop take a slider's value from it, and [valueText] says how it is read.
     */
    fun rangeValue(value: Float, range: ClosedFloatingPointRange<Float>): Div = apply {
        semanticsProps().range = RangeValue(value, range.start, range.endInclusive)
    }

    /** Whether a checkbox, switch or radio button is on, for a screen reader. */
    fun checked(value: Boolean): Div = apply { semanticsProps().checked = value }

    /** Whether a tab, a tree item or a list row is the chosen one, for a screen reader. */
    fun selected(value: Boolean): Div = apply { semanticsProps().selected = value }

    /** Whether a tree item's children show, for a screen reader; leave it out for an item without children. */
    fun expanded(value: Boolean): Div = apply { semanticsProps().expanded = value }

    /** How deep a tree item is, 1 for the top, for a screen reader. */
    fun level(value: Int): Div = apply { semanticsProps().level = value }

    /**
     * Has a screen reader tell the user when what the element shows changes, without the user
     * going there: a journey's card that moves on to the next stop, a status line that a
     * download updates, a count of search results. What is said is the element's text as a
     * whole ([SemanticsTree.spokenText]), when it changed from the last frame or the element
     * appeared. [mode] says whether it waits for the reader to finish ([LiveRegion.Polite]) or
     * cuts in ([LiveRegion.Assertive]). Android marks the node as a live region, the browser
     * says it through an ARIA live region, the native Linux desktop through AccessKit; the JVM
     * window has no way to say it yet. Keep it to things that change seldom: a clock that
     * ticks in a live region is read out every second.
     */
    fun liveRegion(mode: LiveRegion = LiveRegion.Polite): Div = apply { semanticsProps().live = mode }

    /**
     * The text an element that draws it itself shows, for a screen reader, as a [TextInput]'s
     * is told: the element becomes a text field whose characters, words and lines can be read
     * and whose caret is followed. [provider] runs only when a screen reader asks, after a
     * frame; see [AccessibilityText] for a text too long to give whole. With
     * [onAccessibilitySelect] the screen reader can move the caret, with
     * [onAccessibilitySetText] change the text.
     */
    fun accessibilityText(provider: AccessibilityTextScope.() -> AccessibilityText?): Div = apply {
        val props = semanticsProps()
        props.text = provider
        if (props.role == null) props.role = Role.TextField
    }

    /** Moves the caret or selects in the text of [accessibilityText], as a screen reader asks (offsets into that text). */
    fun onAccessibilitySelect(handler: (anchor: Int, focus: Int) -> Unit): Div = apply { semanticsProps().selectText = handler }

    /** Replaces the text of [accessibilityText] with what a screen reader gives, as dictation does. */
    fun onAccessibilitySetText(handler: (text: String) -> Unit): Div = apply { semanticsProps().setText = handler }

    /**
     * Runs [handler] when an assistive technology asks for [action], e.g. [AccessibilityAction.Increment]
     * on a slider. [AccessibilityAction.Default] defaults to the element's click handler.
     */
    fun onAccessibilityAction(action: AccessibilityAction, handler: () -> Unit): Div = apply {
        val props = semanticsProps()
        (props.actions ?: ArrayList<Pair<AccessibilityAction, () -> Unit>>(2).also { props.actions = it }).add(action to handler)
    }

    /** Whether a screen reader sees the element as one of its own, see [role]. */
    internal val isSemanticNode: Boolean
        get() = semantics != null || clickHandler != null || focusable || textInputHandler != null ||
            scrollsX || scrollsY || endsPointerChain

    /** Whether it takes input of its own, so that a screen reader has to reach it also inside a button. */
    internal val isControl: Boolean
        get() = clickHandler != null || scrollsX || scrollsY || semantics?.actions != null || semantics?.text != null ||
            (textInputHandler != null && (this as? TextInput)?.isReadOnly != true)

    internal val scrollsX: Boolean get() = style.overflowX == Overflow.Scroll
    internal val scrollsY: Boolean get() = style.overflowY == Overflow.Scroll

    /** The role an element has without [role]. */
    internal val impliedRole: Role
        get() = when {
            this is TextInput -> if (isReadOnly) Role.Text else Role.TextField
            clickHandler != null -> Role.Button
            scrollsX || scrollsY -> Role.ScrollView
            else -> Role.None
        }

    /**
     * Runs [action] when the key combination is pressed while this element or something inside
     * it has focus, e.g. `onKey("escape") { close() }`. On the root element it acts window-wide.
     *
     * A shortcut for a one-off key that belongs to this element alone. A command that a menu, a
     * command palette or a user's keymap should reach too is an [Action]: handle it with
     * [onAction] and bind its keys in a [Keymap].
     */
    fun onKey(keystroke: String, action: () -> Unit): Div {
        shortcuts.add(Keystroke.parse(keystroke) to action)
        return this
    }

    /**
     * Runs [action] when the key combination is pressed anywhere in the window and nothing
     * that has focus, nor a key binding, used it: the Alt+F that opens a menu bar's "File"
     * while the caret is in the text, F10, a button's Alt+letter in a form. The element only
     * has to be on screen, not in focus; while a modal popover is open, elements behind it get
     * none. A key that types into the focused text field is never an access key.
     *
     * [onKey] is for keys that belong to the element while focus is in it; a command with a
     * place in menus and keymaps is an [Action].
     */
    fun onAccessKey(keystroke: String, action: () -> Unit): Div {
        val keys = accessKeys ?: ArrayList<Pair<Keystroke, () -> Unit>>(1).also { accessKeys = it }
        keys.add(Keystroke.parse(keystroke) to action)
        return this
    }

    /**
     * Gives the element a key context: bindings of a [Keymap] made for [name] apply while this
     * element or something inside it has focus, as `"ctrl-g"` to `GoToLine` in `"Editor"`. An
     * element can have several; repeated calls add up. A keymap can also ask for several at
     * once or for one that is missing (`"Editor && !ReadOnly"`), so say what is so now:
     * `if (readOnly) keyContext("ReadOnly")`.
     */
    fun keyContext(name: String): Div {
        require(isKeyContextWord(name)) { "A key context is one word without any of ! & | ( ) > =, not '$name'" }
        val contexts = keyContexts ?: ArrayList<String>(1).also { keyContexts = it }
        if (name !in contexts) contexts.add(name)
        return this
    }

    /**
     * Gives the element the key context [name] with a [value], for what has more than two
     * states: `keyContext("mode", "insert")` is what a keymap's `"mode == insert"` and
     * `"mode != normal"` ask for, and a plain `"mode"` holds too.
     */
    fun keyContext(name: String, value: String): Div {
        require(isKeyContextWord(value)) { "A key context's value is one word without any of ! & | ( ) > =, not '$value'" }
        keyContext(name)
        keyContexts!!.add("$name=$value")
        return this
    }

    /**
     * Handles actions of type [A] (or of its subtypes) that reach this element: sent by a key
     * bound in a [Keymap], by [Window.dispatch], a menu or a palette, while this element or
     * something inside it has focus. Without focus, actions go to the root element.
     *
     * ```
     * onAction<Save> { model.save() }
     * onAction<GoToLine> { editor.goTo(it.line) }
     * ```
     *
     * The handler consumes the action unless it calls [ActionEvent.propagate].
     */
    inline fun <reified A : Action> onAction(noinline handler: ActionEvent.(A) -> Unit): Div =
        onAction(A::class, handler)

    /** [onAction] with the type given as a value, for code that has the class at hand. */
    fun <A : Action> onAction(type: KClass<A>, handler: ActionEvent.(A) -> Unit): Div {
        val handlers = actionHandlers ?: ArrayList<ActionHandler>(1).also { actionHandlers = it }
        // Only called with an action of type A: the window checks with type.isInstance first.
        @Suppress("UNCHECKED_CAST")
        handlers.add(ActionHandler(type, handler as ActionEvent.(Action) -> Unit))
        return this
    }

    /** Scroll containers show their scrollbars on hover, so they need a frame when it changes. */
    internal val redrawsOnHover: Boolean
        get() = hoverStyle != null || showsPopoverOnHover ||
            style.overflowX == Overflow.Scroll || style.overflowY == Overflow.Scroll

    private val isInteractive: Boolean
        get() = clickHandler != null || mouseDownHandler != null || mouseUpHandler != null || pressCancelHandler != null ||
            mouseMoveHandler != null || dragHandler != null || heldDragHandler != null || hoverHandler != null || scrollHandler != null ||
            keyDownHandler != null || keyUpHandler != null || textInputHandler != null || compositionHandler != null ||
            focusHandler != null || backHandler != null || shortcuts.isNotEmpty() || accessKeys != null || focusable || occluding || !enabled ||
            contextMenuHandler != null || fileDropHandler != null || closeRequestHandler != null || showsPopoverOnHover ||
            longPressHandler != null || doubleTapHandler != null || pinchHandler != null || excludesSystemGestures ||
            keepsScreenOn || keepsClear || revealsOnShow || isInert ||
            touchHandler != null || isInputMethodArea ||
            keyContexts != null || actionHandlers != null ||
            hoverStyle != null || activeStyle != null || focusStyle != null || focusVisibleStyle != null ||
            focusWithinStyle != null ||
            style.cursor != null ||
            style.overflowX == Overflow.Scroll || style.overflowY == Overflow.Scroll ||
            semantics != null || this is PlatformView

    // -----------------------------------------------------------------------------------------
    // Layout and paint
    // -----------------------------------------------------------------------------------------

    /**
     * Hook for subclasses that build their content late, when [elementId] and with it the
     * element's state are known. Runs in every layout of this element, which can be more than
     * one (see [Element.layout]), before the children are laid out and with the text style and
     * inherited values they see: replace the children, do not add to them, and keep those that
     * are still right so that their layout is kept too.
     */
    protected open fun prepare(cx: Window) {}

    /** Whether [elementId] is from an earlier layout and still says where this element is. */
    private fun hasCurrentId(cx: Window): Boolean {
        if (!::elementId.isInitialized || elementId.parent !== cx.currentId) return false
        if (elementId.moves != moves) return false
        val own = key
        return if (own != null) elementId.key == own else (elementId.key as? Int) == indexInParent
    }

    override fun buildLayout(cx: Window): LayoutNode {
        if (dirtyBelow) dirtyBelow = false
        val own = key
        if (hasCurrentId(cx)) cx.pushId(elementId)
        else elementId = if (moves && own != null) cx.pushMovingId(own) else cx.pushId(own ?: indexInParent)
        val outerValues = cx.inherited
        val values = provided
        if (values != null) cx.inherited = values
        try {
            val previous = keptNode
            val inherited = cx.textStyle
            var resolved = style
            val animated = animations
            val restyle = if (enabled) {
                (hoverStyle != null && cx.isHovered(elementId)) ||
                    (filesOverStyle != null && cx.isFilesOver(elementId)) ||
                    (focusStyle != null && cx.isFocused(elementId)) ||
                    (focusVisibleStyle != null && cx.isFocusVisible(elementId)) ||
                    (focusWithinStyle != null && cx.isFocusWithin(elementId)) ||
                    (activeStyle != null && cx.isActive(elementId))
            } else {
                disabledStyle != null
            }
            if (restyle || animated != null) {
                resolved = style.copy()
                val scope = StyleScope(resolved)
                if (enabled) {
                    if (cx.isHovered(elementId)) hoverStyle?.invoke(scope)
                    if (focusWithinStyle != null && cx.isFocusWithin(elementId)) focusWithinStyle?.invoke(scope)
                    if (cx.isFocused(elementId)) focusStyle?.invoke(scope)
                    if (cx.isFocusVisible(elementId)) focusVisibleStyle?.invoke(scope)
                    if (cx.isActive(elementId)) activeStyle?.invoke(scope)
                    if (cx.isFilesOver(elementId)) filesOverStyle?.invoke(scope)
                } else {
                    disabledStyle?.invoke(scope)
                }
                animated?.forEachIndexed { index, animation ->
                    val spring = animation.spring
                    val value = if (spring != null) {
                        cx.animate(elementId, index, animation.target, spring, animation.held, animation.velocity, animation.from)
                    } else {
                        cx.animate(elementId, index, animation.target, animation.durationMillis, animation.easing, from = animation.from)
                    }
                    animation.apply(scope, value)
                }
            }
            // The same look as last time, computed again: the node made for it then still fits.
            if (previous != null && resolved !== style && resolved == previous.style) resolved = previous.style

            val cascades = resolved.hasTextProperties
            if (cascades) {
                // Children compare the style they inherit with the one of their last layout,
                // so they get the same object for as long as it says the same.
                var cascaded = cascadedText
                if (cascaded == null || inherited !== inheritedText || resolved !== cascadedFrom) {
                    val refined = inherited.refine(resolved)
                    if (cascaded == null || refined != cascaded) cascaded = refined
                    inheritedText = inherited
                    cascadedFrom = resolved
                    cascadedText = cascaded
                }
                cx.pushTextStyle(cascaded)
            }
            // After the text style: a list that measures rows here has to see what they will see.
            prepare(cx)

            val count = children.size
            var nodes = childNodes
            val sameCount = nodes != null && nodes.size == count
            if (nodes == null || !sameCount) nodes = ArrayList(count)
            // Only a view inside changed, and this element is as it was: the children that lead
            // to no change keep their nodes without being visited.
            val keeps = previous != null && sameCount && previous.style === resolved
            // Children that `prepare` has just put in (the rows of a list, the boxes for those
            // out of sight) are all visited: they may never have been laid out.
            val replaced = childrenReplaced
            if (replaced) childrenReplaced = false
            val onlyMarked = cx.partialWalk && keeps && inherited === laidOutWith && !replaced
            laidOutWith = inherited
            // Whether layout has to visit this node again: a child that kept its node has to be
            // laid out itself, or there are other children.
            var changed = !sameCount
            // The children that marks lead to, in the order they were marked; later marks (made
            // while this element is laid out) stay for the next frame.
            val marked = dirtyChildCount
            val visits = if (onlyMarked) marked else count
            for (k in 0 until visits) {
                val i = if (onlyMarked) dirtyChildren!![k] else k
                if (i >= count) continue
                val child = children[i]
                if (onlyMarked && !child.dirtyBelow) continue
                val childNode = child.layout(cx)
                if (!sameCount) {
                    nodes.add(childNode)
                } else if (nodes[i] !== childNode) {
                    val old = nodes[i]
                    nodes[i] = childNode
                    // A node this container already holds, at another place (the pages of a
                    // pager whose window moved by one), is no replacement: tried in the old
                    // one's place, it would take a position that its own new neighbour, tried
                    // in its place, reads afterwards. The container is laid out again instead.
                    if (keeps && previous.laidOut && childNode.parent !== previous) {
                        // Layout tries the new node in the old one's place before it lays out
                        // this one and its siblings again.
                        childNode.parent = previous
                        cx.nodeReplaced(previous, i, old)
                    } else {
                        changed = true
                    }
                } else if (!childNode.laidOut) {
                    changed = true
                }
            }
            if (marked > 0) {
                val list = dirtyChildren!!
                val total = dirtyChildCount
                list.copyInto(list, 0, marked, total)
                dirtyChildCount = total - marked
            }
            // Boxes run the way their text does; `Auto` decides per paragraph, so not for a box.
            val rtl = (if (cascades) cx.textStyle else inherited).direction == TextDirection.Rtl
            if (cascades) cx.popTextStyle()
            childNodes = nodes
            if (keeps) {
                // `nodes` is the list the node already has.
                if (changed || previous.rtl != rtl) {
                    previous.rtl = rtl
                    previous.invalidateLayout()
                }
                return previous
            }
            return LayoutNode(resolved, nodes).also { it.rtl = rtl }
        } finally {
            if (values != null) cx.inherited = outerValues
            cx.popId()
        }
    }

    override fun paint(origin: Point, cx: Window) = paintFrom(origin.x, origin.y, cx)

    // A class made from `Div` may paint in its own way, so it is asked as every element is.
    internal override fun paintAt(originX: Float, originY: Float, cx: Window) {
        if (isExactlyDiv()) paintFrom(originX, originY, cx) else paint(Point(originX, originY), cx)
    }

    private fun paintFrom(originX: Float, originY: Float, cx: Window) {
        val by = if (scrollsAway) cx.scrolledUnder(boundsAt(Point(originX, originY), cx)) else 0f
        when {
            by <= 0f -> paintBox(originX, originY, cx)
            by >= AWAY -> cx.keepStatesInside(elementId)
            else -> {
                cx.scene.pushLayer(1f - by / AWAY)
                paintBox(originX, originY - by, cx)
                cx.scene.popLayer()
            }
        }
    }

    // The box and everything in it. What it needs of its place are numbers, from the origin to
    // the children's: a box that scrolls is painted from another place in every frame, and an
    // object for its box and one for its children's origin were most of what scrolling a page
    // of text left behind. Only what asks for the box as a whole gets one ([paintedBounds]): a
    // clip, a scrollbar, a bar of the system it ends at, a class made from this one.
    private fun paintBox(originX: Float, originY: Float, cx: Window) {
        val s = node.style
        // Running from the right, the box is the mirror image of what its style says.
        val sides = if (node.rtl) mirrored(s) else s
        if (s.display == Display.None) {
            // Its content is not painted, but it is still there: it finds its scroll offsets
            // and the like again when it shows.
            cx.keepStatesInside(elementId)
            return
        }
        cx.keepsStatesInsideNoMore(elementId)
        // The same numbers as `boundsAt` gives: the corners made painted and put on device
        // pixels, the size what lies between them.
        val layoutX = originX + node.x + s.translateX
        val layoutY = originY + node.y + s.translateY
        val left = cx.transformedPointX(layoutX)
        val top = cx.transformedPointY(layoutY)
        val width = cx.transformedPointX(layoutX + node.width) - left
        val height = cx.transformedPointY(layoutY + node.height) - top
        if (left != paintedLeft || top != paintedTop || width != paintedWidth || height != paintedHeight) {
            paintedLeft = left
            paintedTop = top
            paintedWidth = width
            paintedHeight = height
            paintedRect = null
        }
        val bottom = top + height
        val sized = sizeHandler
        if (sized != null) cx.reportSize(elementId, node.width, node.height, sized)
        if (cx.inspector != null) cx.inspectBox(elementId, paintedBounds, if (key != null) "$kind #$key" else kind)
        cx.pushId(elementId)

        val turned = s.rotation != 0f
        val layered = !turned && s.opacity < 1f
        if (turned) {
            cx.pushTurn(s.opacity, left + width / 2f, top + height / 2f, s.rotation)
        } else if (layered) {
            cx.scene.pushLayer(s.opacity)
        }

        val radii = sides.radii.clampTo(width, height)
        val shadows = s.shadows
        val clips = s.overflowX != Overflow.Visible || s.overflowY != Overflow.Visible
        // What it fills goes on behind the system's bars where it ends at one; what it is, the
        // box that is laid out, pressed and scrolled, does not. `null` where it fills its box.
        val picture = s.backgroundImage
        val reaches = (s.background != null || picture != null || clips || shadows.isNotEmpty()) && cx.mayReachBars(width, height)
        val filled = if (reaches) cx.intoBars(paintedBounds, radii, sides.borderWidths).takeIf { it !== paintedRect } else null
        val filledX = filled?.x ?: left
        val filledY = filled?.y ?: top
        val filledWidth = filled?.width ?: width
        val filledHeight = filled?.height ?: height
        for (i in shadows.indices) cx.scene.shadow(filledX, filledY, filledWidth, filledHeight, radii, shadows[i])
        val hasBorder = !sides.borderWidths.isZero && !s.borderColor.isTransparent
        if (s.background != null || hasBorder) {
            cx.scene.quad(filledX, filledY, filledWidth, filledHeight, radii, s.background, sides.borderWidths, s.borderColor)
        }
        if (picture != null) paintImage(picture.image, (filled ?: paintedBounds).inset(sides.borderWidths), picture.fit, radii.shrink(sides.borderWidths), cx)

        val interactive = isInteractive
        if (interactive) cx.pushHitbox(elementId, left, top, width, height, this)

        val scrollsX = s.overflowX == Overflow.Scroll
        val scrollsY = s.overflowY == Overflow.Scroll
        var scrollX = 0f
        var scrollY = 0f
        var maxScrollY = 0f
        var state: ElementState? = null
        if (scrollsX || scrollsY) {
            state = cx.state(elementId)
            // Compared with the range of the last paint, which the offset was kept within. A new
            // state has neither, so a sticky container starts at its end.
            val wasAtBottom = state.offsetY >= state.rangeY - ScrollHandle.AT_END_SLOP
            state.maxScrollX = if (scrollsX) max(0f, node.contentWidth - node.width) else 0f
            state.rangeY = if (scrollsY) scrollRange() else 0.0
            // Offsets saved before the window was made again win over sticking to the end.
            val restoring = state.restoring && !placesOwnScroll
            if (sticksToBottom && wasAtBottom && !placesOwnScroll && !restoring) state.offsetY = state.rangeY
            scrollHandle?.attach(cx, elementId, state, this)
            if (restoring) state.continueRestore()
            state.scrollX = state.scrollX.coerceIn(0f, state.maxScrollX)
            state.offsetY = state.offsetY.coerceIn(0.0, state.rangeY)
            scrollX = cx.snap(state.scrollX)
            // From where the layout of the content begins, which for a long list is not its first row.
            val leftOut = leftOutAbove
            scrollY = cx.snap((state.offsetY - leftOut).toFloat())
            maxScrollY = (state.rangeY - leftOut).toFloat()
        }
        // Scrolled content goes on behind the bar at the foot, and ends at the others; what is in
        // a box that does not scroll may fill the place behind all of them.
        val foot = if (scrollsY) cx.scrolledBottom(paintedBounds, filled ?: paintedBounds) else bottom
        val underBar = foot > bottom
        var ground = Color.Transparent
        if (underBar) {
            ground = cx.scene.colorAt(left + width / 2f, (bottom + foot) / 2f)
            val inner = paintedBounds.inset(sides.borderWidths)
            cx.pushScrolledClip(Rect(inner.x, inner.y, inner.width, foot - inner.y))
        } else if (clips) {
            if (scrollsY && s.footFade > 0f) ground = cx.scene.colorAt(left + width / 2f, bottom - 1f)
            val open = when {
                scrollsX || scrollsY -> paintedBounds
                // The pages beside the one shown lie where the bars at the sides are.
                movesSideways -> Rect(left, filledY, width, filledHeight)
                else -> filled ?: paintedBounds
            }
            cx.pushClip(open.inset(sides.borderWidths), radii.shrink(sides.borderWidths))
        }

        // The children start where the layout put them, untransformed: each of them makes its
        // own box painted from this, so a chain of containers applies a transform once.
        val childX = originX + node.x + s.translateX - scrollX
        val childY = originY + node.y + s.translateY - scrollY
        // What is painted may read the values, as a `Canvas` that asks for the theme.
        val outerValues = cx.inherited
        val values = provided
        if (values != null) cx.inherited = values
        val transformed = pushChildTransform(childX, childY, cx)
        for (i in children.indices) children[i].paintAt(childX, childY, cx)
        if (transformed) cx.popPaintTransform()
        // A `Div` itself draws nothing on top; only a class made from it can.
        if (!isExactlyDiv()) paintOverlay(paintedBounds, cx)
        if (values != null) cx.inherited = outerValues
        if (underBar) {
            if (scrollY < maxScrollY) cx.fadeUnderBar(ground, left, bottom, width)
        } else if (scrollsY && s.footFade > 0f) {
            cx.fadeAtFoot(state!!, ground, paintedBounds, s.footFade, maxScrollY - scrollY)
        }

        if (clips) cx.popClip()
        // What is painted is what a press can grab: a scrollbar nobody sees takes no input.
        if (state != null) state.scrollbarsShown = showScrollbars && paintScrollbars(paintedBounds, state, s, cx)
        if (interactive) cx.popHitbox()
        if (turned) cx.popTurn() else if (layered) cx.scene.popLayer()

        // After the hitbox is in the frame: focus goes to an element of it.
        focusHandle?.attach(cx, elementId)
        if (autoFocus) {
            val focusState = cx.state(elementId)
            if (focusState.slots["kpui.autofocus"] == null) {
                focusState.slots["kpui.autofocus"] = true
                cx.focus(elementId)
            }
        }
        if (revealsOnShow) {
            val slots = cx.state(elementId).slots
            if (slots["kpui.revealed"] == null) {
                slots["kpui.revealed"] = true
                cx.scrollIntoView(elementId)
            }
        }
        cx.popId()
    }

    /**
     * Whether a subclass sets its scroll offset itself before it is painted, as a list that
     * keeps its position on an item does; [stickToBottom] is then its business too.
     */
    internal open val placesOwnScroll: Boolean get() = false

    /**
     * How much of the content above the first child the layout leaves out, in logical pixels. A
     * list lays out only the rows in view, and a million rows down a `Float` could not say where
     * they are to a pixel; so it lays them out near its top, and says here how far up that is.
     */
    internal open val leftOutAbove: Double get() = 0.0

    /** How far the content can be scrolled up, once it is laid out. */
    internal open fun scrollRange(): Double = max(0f, node.contentHeight - node.height).toDouble()

    /** Whether its content moves sideways behind its box, without scrolling, as a pager's pages do. */
    internal open val movesSideways: Boolean get() = false

    /**
     * Moves and scales what the children paint from where they are laid out, as a scroll
     * container's offset moves its content: an element whose content follows a gesture (a
     * pager's row of pages, a photo a pinch zooms) keeps the layout it had and paints it where
     * the gesture says, through [Window.pushPaintTransform]. Returns whether it pushed one, which
     * [paint] pops after the children. The children's hitboxes follow what is painted, so a
     * press lands where it is seen. What is painted at another scale is the content moved and
     * scaled as whole boxes; a text inside keeps its glyphs' size. ([childX], [childY]) is
     * where the children are laid out from, in the layout coordinates the transform is given
     * in; the transforms of the containers around apply after it.
     */
    internal open fun pushChildTransform(childX: Float, childY: Float, cx: Window): Boolean = false

    /** Hook for subclasses to draw on top of the children, inside the clip. */
    protected open fun paintOverlay(bounds: Rect, cx: Window) {}

    // The mirror image of the last style asked for, see [mirrored].
    private var mirroredFrom: Style? = null
    private var mirroredStyle: Style? = null

    /**
     * [s] with left and right swapped in what a box paints of its own sides: borders and
     * corners. Kept for as long as it is asked for the same style, so that painting a box from
     * the right allocates nothing in a frame that changed nothing.
     */
    private fun mirrored(s: Style): Style {
        val b = s.borderWidths
        val r = s.radii
        if (b.left == b.right && r.topLeft == r.topRight && r.bottomLeft == r.bottomRight) return s
        if (mirroredFrom === s) return mirroredStyle!!
        val look = s.copy(
            borderWidths = Edges(b.top, b.left, b.bottom, b.right),
            radii = Corners(r.topRight, r.topLeft, r.bottomLeft, r.bottomRight),
        )
        mirroredFrom = s
        mirroredStyle = look
        return look
    }

    /** Draws the scrollbars while the pointer is over the element or one is dragged; returns whether it did. */
    private fun paintScrollbars(bounds: Rect, state: ElementState, s: Style, cx: Window): Boolean {
        val dragging = cx.isDraggingScrollbar(elementId)
        if (!dragging && !cx.isHovered(elementId)) return false
        if (state.maxScrollX <= 0f && state.maxScrollY <= 0f) return false
        val inner = bounds.inset((if (node.rtl) mirrored(s) else s).borderWidths)
        val thickness = Scrollbar.THICKNESS
        val inset = Scrollbar.INSET
        val color = if (dragging) rgba(128, 128, 128, 0.8f) else rgba(128, 128, 128, 0.55f)
        if (state.maxScrollY > 0f) {
            val track = inner.height - 2 * inset
            val thumb = Scrollbar.thumbLength(track, inner.height, state.maxScrollY)
            val offset = Scrollbar.thumbOffset(track, thumb, state.scrollY, state.maxScrollY)
            cx.scene.quad(
                Rect(inner.right - thickness - inset, inner.y + inset + offset, thickness, thumb),
                Corners.all(thickness / 2f), color,
            )
        }
        if (state.maxScrollX > 0f) {
            val track = inner.width - 2 * inset
            val thumb = Scrollbar.thumbLength(track, inner.width, state.maxScrollX)
            val offset = Scrollbar.thumbOffset(track, thumb, state.scrollX, state.maxScrollX)
            cx.scene.quad(
                Rect(inner.x + inset + offset, inner.bottom - thickness - inset, thumb, thickness),
                Corners.all(thickness / 2f), color,
            )
        }
        return true
    }
}

/**
 * Where the scrollbars of a scroll container are, along one axis. Painting and the window's
 * handling of presses on them (dragging the thumb, paging on the track) both ask here, so that
 * what can be grabbed is exactly what is drawn.
 */
internal object Scrollbar {
    /** Thickness of a bar, in logical pixels. */
    const val THICKNESS = 6f

    /** Space between a bar and the edges of the container's padding box. */
    const val INSET = 2f

    /** Width of the strip along the edge in which a press goes to the bar: the bar and its insets. */
    const val GRIP = THICKNESS + 2 * INSET

    private const val MIN_THUMB = 24f

    /** Length of the thumb on a [track] for a [viewport] that can scroll by [maxScroll]. */
    fun thumbLength(track: Float, viewport: Float, maxScroll: Float): Float =
        min(track, max(MIN_THUMB, track * viewport / (viewport + maxScroll)))

    /** Distance of the thumb from the start of the track at [scroll]. */
    fun thumbOffset(track: Float, thumb: Float, scroll: Float, maxScroll: Float): Float =
        if (maxScroll <= 0f || track <= thumb) 0f else (track - thumb) * (scroll / maxScroll)

    /** The scroll offset that puts the thumb [offset] from the start of the track; the inverse of [thumbOffset]. */
    fun scrollFor(offset: Float, track: Float, thumb: Float, maxScroll: Double): Double =
        if (track <= thumb) 0.0 else (offset / (track - thumb) * maxScroll).coerceIn(0.0, maxScroll)
}
