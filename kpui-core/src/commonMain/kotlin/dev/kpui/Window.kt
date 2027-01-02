package dev.kpui

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.reflect.KClass
import kotlin.time.TimeSource
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a [Window] needs from the platform it lives on. Implemented by the desktop and Android hosts. */
@ExperimentalKpuiApi
interface WindowHost {
    val textSystem: TextSystem

    /**
     * Whether the renderer that shows this window draws triangles by their depths
     * ([Scene.triangles]), so that the nearest shows at each pixel whatever their order.
     * `scene3d` spares itself some work then ([Scene3DScope.mendOverlaps]).
     */
    val hasDepthBuffer: Boolean get() = false

    /** Schedule a call to [Window.draw] soon. Must be callable from any thread. */
    fun requestFrame()

    /**
     * Schedule a call to [Window.draw] in about [delayMillis] milliseconds, also while an earlier
     * one is still to come: the window asks once for a time.
     */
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

    /**
     * The UI started or stopped taking the system's back action: the first element with
     * [Div.onBack] was painted, or the last one is gone. Android takes the back gesture only
     * meanwhile, so that otherwise back closes the activity, with the system's animation.
     */
    fun setHandlesBack(handles: Boolean) {}

    /**
     * Where the system should leave touches to the app instead of taking them for its own
     * gestures, in logical pixels: the visible boxes of the elements with
     * [Div.systemGestureExclusion], after a frame that changed them. Android excludes them from
     * its back gesture; the desktop and the tests have no such gestures and ignore it.
     */
    fun setSystemGestureExclusion(areas: List<Rect>) {}

    /**
     * The window started or stopped showing an element with [Div.keepScreenOn]
     * ([Window.keepsScreenOn]). Android sets `View.keepScreenOn` on its view, the browser holds
     * a screen wake lock meanwhile; the JVM desktop, the native desktop and the tests ignore it.
     */
    fun setKeepScreenOn(on: Boolean) {}

    /**
     * Closes the window, without asking anyone ([Window.close]). The desktop's hosts do; a
     * host whose window is not its own to close (an Android view, a browser's canvas, the
     * tests) ignores it.
     */
    fun closeWindow() {}

    /**
     * Plays [kind] as the platform's touch feedback ([Window.performHaptic]). Android maps it
     * to `View.performHapticFeedback`, a native program on a Linux phone asks feedbackd; the
     * desktop and the tests have none and ignore it.
     */
    fun performHaptic(kind: Haptic) {}

    /**
     * Where the [PlatformView]s are, after a frame that moved, showed or hid one, in paint order
     * (see [Window.platformViews]). A host with native views places each at its box, clipped to
     * [PlatformViewBox.visible], and hides those that are not [PlatformViewBox.shown] or not
     * in the list. The desktop and the tests have none, and ignore it.
     */
    fun placePlatformViews(boxes: List<PlatformViewBox>) {}

    /**
     * The press that the native view [key] shares with the window ([Window.mouseDown] with
     * `sharedWith`) is the window's from now on, because an element held it
     * ([Window.holdPress]): the native view gets a cancel and no more of it.
     */
    fun takePlatformPress(key: Any) {}

    /**
     * Answers [request] by calling [answer] once, on the UI thread, with a value of the
     * request's answer type: at once, or when the user is done with the system's dialog. A host
     * that does not know the request answers [PlatformRequest.fallback], as this default does.
     * [Window.ask] sends one request at a time.
     */
    fun ask(request: PlatformRequest<*>, answer: (Any?) -> Unit) {
        answer(request.fallback)
    }

    var clipboardText: String?

    /**
     * Whether the clipboard holds a picture rather than text, for a field that takes pictures
     * ([TextInput.onPastePicture]). Asked while such a field shows "Paste", so it does not read
     * the picture. `false` by default, where a host pastes text alone.
     */
    val clipboardHasPicture: Boolean get() = false

    /** The clipboard's picture when [clipboardHasPicture], or `null`. */
    fun clipboardPicture(): PickedFile? = null
}

/**
 * Identity of an element across frames: the chain of keys from the root down to the element.
 * A key is the value passed to `id(...)`, or the element's position among its siblings. One given
 * with [Div.movableId] counts from the view the element is in, whatever containers are between.
 */
class ElementId internal constructor(val parent: ElementId?, val key: Any, internal val moves: Boolean = false) {
    // What the identity counts from: the element around it, or for one that moves the view it is in.
    private val home: ElementId? = if (moves) viewAround(parent) else parent

    /** Whether it or an element around it moves: then an equal id can stand for another place. */
    internal val isInMoving: Boolean = moves || parent?.isInMoving == true

    private val hash: Int = (home?.hash ?: 17) * 31 + key.hashCode() + (if (moves) 1 else 0)

    override fun hashCode(): Int = hash

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ElementId || other.hash != hash) return false
        return moves == other.moves && key == other.key && home == other.home
    }

    /** Whether the equal [other] has the same elements around it: not when one of them moved in between. */
    internal fun isPlacedAs(other: ElementId): Boolean {
        if (!isInMoving) return true
        var a: ElementId? = this
        var b: ElementId? = other
        while (a !== b) {
            if (a == null || b == null || a.key != b.key) return false
            a = a.parent
            b = b.parent
        }
        return true
    }

    override fun toString(): String = (parent?.toString()?.plus("/") ?: "") + key

    internal companion object {
        /** The view whose tree [id] is in. */
        fun viewAround(id: ElementId?): ElementId? {
            var around = id
            while (around != null && around.key !is View) around = around.parent
            return around
        }
    }
}

/** State that survives while an element with the same [ElementId] keeps being rendered. */
class ElementState internal constructor() {
    /** Scroll offsets of a scroll container. After assigning one, call [Window.invalidate] with the element's id. */
    var scrollX = 0f
    var scrollY: Float
        get() = offsetY.toFloat()
        set(value) { offsetY = value.toDouble() }
    internal var maxScrollX = 0f
    internal val maxScrollY: Float get() = rangeY.toFloat()

    // [scrollY] and [maxScrollY] as they are. A list of a million rows is taller than 2^24
    // pixels, from where on a `Float` has no room for parts of a pixel, and soon not for single
    // ones: a finger's or a touchpad's small steps would be rounded away.
    internal var offsetY = 0.0
    internal var rangeY = 0.0

    // How far a step of the wheel still has to go (Window.scrollInFrames); 0 at rest.
    // As exact as the offset it is added to, or a step to the end would not end there.
    internal var glideX = 0f
    internal var glideY = 0.0

    /** Whether the scrollbars were drawn in the last paint, and so can be grabbed. */
    internal var scrollbarsShown = false
    internal var lastFrame = 0L

    // The gradient a container's content fades out behind at its foot, and into which colour (Window.fadeAtFoot).
    internal var footVeil: LinearGradient? = null
    internal var footGround = Color.Transparent

    // The size that Div.onSizeChange was told last; NaN before the first time.
    internal var toldWidth = Float.NaN
    internal var toldHeight = Float.NaN

    // Set on the state of a hidden element: the states of the elements inside it live as long
    // as it does, although they are not shown (see keepStatesInside).
    internal var holdsInside = false

    /**
     * The view cache whose elements used this state last. While it is kept as it is, its
     * elements are not visited, and their state lives on without being asked for.
     */
    internal var owner: Any? = null

    /** The id it was last asked for with, which knows the elements around it now if one of them moved. */
    internal var id: ElementId? = null

    /**
     * Free-form storage for custom elements and components. A change that should show needs
     * [Window.invalidate] with the element's id, like a change of the scroll offsets.
     */
    val slots = HashMap<Any, Any?>()

    private var dropped: ArrayList<() -> Unit>? = null

    /**
     * Runs [block] once, when this state is dropped: its element is no longer shown and no
     * kept view holds it, or the window is disposed. An element that started work for itself
     * (loading a picture) stops it here.
     */
    fun onDrop(block: () -> Unit) {
        (dropped ?: ArrayList<() -> Unit>().also { dropped = it }).add(block)
    }

    // What Window.restoreState brought back for this element and the element has not used
    // yet. The scroll offsets to go back to (NaN for none, infinity for the end) stay wanted
    // until the content is long enough for them, since it often arrives after the first frame,
    // or until something else scrolls: the offsets the last restoring paint left are compared.
    internal var restoreX = Float.NaN
    internal var restoreY = Float.NaN
    internal var restoredX = 0f
    internal var restoredY = 0f

    // What a VirtualList saved of itself, for the list to take once it has items.
    internal var restoredList: SavedState? = null

    internal val restoring: Boolean get() = !restoreX.isNaN() || !restoreY.isNaN()

    // Moves the offsets as far towards the wanted ones as the content allows; called by a
    // scroll container while painted, after it knows its range.
    internal fun continueRestore() {
        if (!restoreX.isNaN()) {
            if (scrollX != restoredX) {
                restoreX = Float.NaN
            } else {
                scrollX = min(restoreX, maxScrollX)
                restoredX = scrollX
                if (scrollX >= restoreX || (restoreX == Float.POSITIVE_INFINITY && maxScrollX > 0f)) restoreX = Float.NaN
            }
        }
        if (!restoreY.isNaN()) {
            if (scrollY != restoredY) {
                restoreY = Float.NaN
            } else {
                scrollY = min(restoreY, maxScrollY)
                restoredY = scrollY
                if (scrollY >= restoreY || (restoreY == Float.POSITIVE_INFINITY && maxScrollY > 0f)) restoreY = Float.NaN
            }
        }
    }

    // What of this state is worth keeping across the window being made again, or null: where
    // a scroll container or a list is.
    internal fun save(): SavedState? {
        val list = saveListState(this) ?: restoredList
        if (list != null) return list
        // Offsets still wanted from an earlier restore are kept as they are. At the end is kept
        // as the end, which may lie further once the content is back.
        val x = if (!restoreX.isNaN()) restoreX else if (scrollX > 0f && scrollX >= maxScrollX - ScrollHandle.AT_END_SLOP) Float.POSITIVE_INFINITY else scrollX
        val y = if (!restoreY.isNaN()) restoreY else if (offsetY > 0.0 && offsetY >= rangeY - ScrollHandle.AT_END_SLOP) Float.POSITIVE_INFINITY else scrollY
        if (x == 0f && y == 0f) return null
        val out = SavedState()
        if (x != 0f) out.putFloat("x", x)
        if (y != 0f) out.putFloat("y", y)
        return out
    }

    // Takes what save wrote, for this state's element to use when it is painted next.
    internal fun restoreFrom(saved: SavedState) {
        saved.getFloat("x")?.let { restoreX = it; restoredX = scrollX }
        saved.getFloat("y")?.let { restoreY = it; restoredY = scrollY }
        if (isListState(saved)) restoredList = saved
    }

    internal fun drop() {
        val blocks = dropped ?: return
        dropped = null
        for (block in blocks) block()
    }

    inline fun <reified T : Any> slot(key: Any, create: () -> T): T {
        val existing = slots[key]
        if (existing is T) return existing
        return create().also { slots[key] = it }
    }
}

/** A time for `Window.wakeView` that every frame has reached: the next one drawn, whenever it comes. */
internal const val WAKE_WHEN_DRAWN = 1L

/** How far above the system's buttons scrolled content begins to go pale, in logical pixels. */
internal const val BAR_FADE_RISE = 16f

/** The part of the bar's height from which nothing of the content shows: where the buttons' signs begin. */
internal const val BAR_FADE_CLOSED = 0.28f

// A frame comes with the screen's next refresh after the time asked for: half a refresh of a
// fast screen (120 Hz) earlier, so that it is the refresh nearest that time.
internal const val WAKE_EARLY_NANOS = 4_000_000L

// A host's timer counts in whole milliseconds and may fire a moment before its time, so the
// frame asked for a view can come just before the time the view waits for. That frame is the
// one: taken as too early, nothing would ask for another, and the canvas would stand still
// until a frame came for something else.
internal const val WAKE_SLACK_NANOS = 2_000_000L

private const val NANOS_PER_SECOND = 1_000_000_000.0

// A time for "no frame is waited for" that is more than any step before every time of the clock,
// and far enough from the ends of a Long to be subtracted from one.
private const val LONG_AGO = Long.MIN_VALUE / 2

/**
 * The frames a second to ask a screen for whose picture changes every [paceNanos]
 * ([Window.paceNanos]): one that a screen at 60 Hz shows evenly, 30, 20, 15, 12 or 10. 0 for
 * any other, which is left to the system. 24 a second, above all, go evenly only into a faster
 * screen: asked for, they could make it refresh more often than it would have.
 */
internal fun steadyFrameRate(paceNanos: Long): Int {
    val refreshes = ((paceNanos * 60 + 500_000_000L) / 1_000_000_000L).toInt()
    // Once a second or so (a clock's hand) is no rate, but a picture that stands.
    if (refreshes !in 2..6) return 0
    val even = refreshes * 1_000_000_000L / 60
    return if (abs(paceNanos - even) <= WAKE_SLACK_NANOS) 60 / refreshes else 0
}

fun interface Easing {
    fun transform(t: Float): Float

    companion object {
        val Linear = Easing { it }
        val EaseOut = Easing { 1f - (1f - it) * (1f - it) * (1f - it) }

        /** Slow at first and faster towards the end: for what leaves. [EaseOut] run backwards. */
        val EaseIn = Easing { it * it * it }
        val EaseInOut = Easing { if (it < 0.5f) 4f * it * it * it else 1f - 4f * (1f - it) * (1f - it) * (1f - it) }
    }
}

private class Animation(var value: Float) {
    var from = value
    var to = value
    var startNanos = 0L

    /** When the target last changed with a glide (a duration above 0); [Long.MIN_VALUE] for none. */
    var glidedAtNanos = Long.MIN_VALUE

    /** The value on a [Spring], once one moves it; [value] and [to] follow it. */
    var spring: SpringGlide? = null

    /** Whether a finger had the value in the last frame, see [Window.animate] with a [Spring]. */
    var held = false
}

// How wide and high a box is at least whose background goes on behind a system bar, in logical
// pixels: a divider or a thin progress bar next to it does not colour the bar.
private const val BAR_NEIGHBOUR = 8f

// Below the first luminance a bar's signs are light whatever the app said, above the second dark.
// White and black signs are equally legible at 0.18; white ones look right on a strong colour
// up to about the second, a blue sky for one, so there the app's word counts.
internal const val DARK_BELOW = 0.18f
internal const val LIGHT_ABOVE = 0.45f

/** The luminance of a ground from which on dark signs are the more legible ones, if nobody says. */
internal const val DARK_OR_LIGHT = (DARK_BELOW + LIGHT_ABOVE) / 2f

/** From which alpha on a colour behind a system bar decides about the bar's signs: 0.8. */
private const val NEARLY_OPAQUE = 204

/**
 * A target that changes again this soon after its last glide is taken at once: a value that
 * something drives continuously, as a dragged slider does, is followed, not chased.
 */
private const val FOLLOW_NANOS = 50_000_000L

// The parts of Window.saveState: what the savers kept, and the elements' state by path.
private const val SAVED_KEPT = "kept"
private const val SAVED_ELEMENTS = "elements"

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

    /**
     * The window's size and size class as state, for views ([windowSize], [windowSizeClass])
     * and handlers. Updated at the start of every frame.
     */
    val info = WindowInfo()

    /** Time of the frame being drawn, from a monotonic clock. */
    var frameTimeNanos = 0L
        private set

    /**
     * The most frames a second this window draws while something in it keeps moving (a list
     * that scrolls, an animation, a pointer that drags), or 0, the default, for as many as the
     * screen shows. An app lowers it to spare the battery, for example while the system saves
     * power: a frame not drawn costs nothing.
     *
     * Only frames that follow one another are held back, to steps of a second divided by the
     * rate. The first frame after a pause comes at once, and so does the frame after a key,
     * typed text or a button that is pressed or let go: what the user does shows as soon as
     * without a limit, also in the middle of an animation. The windows of the desktop follow it
     * (JVM and Kotlin/Native); Android and the browser draw in the screen's own step.
     */
    @Volatile
    var maxFrameRate: Float = 0f
        set(value) {
            require(value >= 0f) { "A frame rate cannot be negative: $value" }
            field = value
        }

    // When the next frame of a window with a [maxFrameRate] may start, by [nowNanos].
    private var frameDueNanos = LONG_AGO

    /**
     * How long a host waits before it draws the frame it was asked for, in nanoseconds: 0
     * without a [maxFrameRate], after a pause and after input, the rest of the step otherwise.
     * A host asks on the thread that draws, each time it is about to draw for a request, since
     * input in between ends the wait; the frames it draws for its own reasons (a window that is
     * resized or uncovered) need not ask.
     */
    @ExperimentalKpuiApi
    fun frameWaitNanos(): Long {
        val rate = maxFrameRate
        if (rate <= 0f) return 0L
        // Never longer than a step, whatever the rate was when the last frame was drawn.
        return (frameDueNanos - nowNanos()).coerceIn(0L, (NANOS_PER_SECOND / rate).toLong())
    }

    // What the user did shows in the next frame, wherever the steps of [maxFrameRate] are.
    private fun showAtOnce() {
        frameDueNanos = LONG_AGO
    }

    // Puts the frame being drawn on the steps of [maxFrameRate].
    private fun paceFrame() {
        val rate = maxFrameRate
        if (rate <= 0f) return
        val now = nowNanos()
        val every = (NANOS_PER_SECOND / rate).toLong()
        val due = frameDueNanos
        // A frame that comes within a step of its time keeps the steps, so that a timer which
        // is a little late does not make the window slower than asked. One that comes later
        // (a pause) or earlier (input, a frame of the host's own) starts them anew.
        frameDueNanos = (if (now >= due && now - due < every) due else now) + every
    }

    /** Text attributes the root starts with; elements refine them with `textColor`, `textSize`, ... */
    var defaultTextStyle = TextStyle()
        set(value) { field = value; requestFrame() }

    /**
     * Whether the content behind this window's system bars is dark, as its root said with
     * [reportContentBehindBars]; `null` until it did. The Android host applies it.
     */
    var contentIsDark: Boolean? = null
        internal set

    /** [contentIsDark] behind the bar with the system's buttons, which may lie on other ground. */
    internal var contentIsDarkBehindButtons: Boolean? = null

    /** The colour of the content behind this window's system bars, see [contentIsDark]. */
    var contentColor: Color? = null
        internal set

    /** Whether that is only what the page's theme says, and not the last word ([reportPageBehindBars]). */
    internal var contentIsPage = true

    // What a host saw in the pixels behind each bar, where the scene does not tell.
    private val seenBehindStatusBar = SeenGround()
    private val seenBehindButtons = SeenGround()

    // The values this window gives the views it shows (see Inherited); replaced as a whole.
    @Volatile private var ownInherited: InheritedValues? = null

    /**
     * The value of [key] that the views of this window see unless an element around them
     * provides another: what was assigned here, or the default.
     */
    operator fun <T> get(key: Inherited<T>): T = key.valueIn(ownInherited)

    /**
     * Gives every view of this window [value] for [key], unless an element around a view
     * provides another (see [Inherited]). The views under it render again in the next frame.
     * Call it on the UI thread.
     */
    operator fun <T> set(key: Inherited<T>, value: T) {
        ownInherited = InheritedValues(key, value, ownInherited?.without(key))
        scheduleFrame()
    }

    val text = TextLayoutCache(host.textSystem)

    /** The paths `icon(svgPath)` parsed in this window, see [SvgPathCache]. */
    internal val svgPaths = SvgPathCache()

    val scene = Scene()

    /** See [WindowHost.hasDepthBuffer]. */
    internal val hasDepthBuffer: Boolean get() = host.hasDepthBuffer
    private val layoutEngine = LayoutEngine()

    // Children of kept containers that got another node since the last layout pass, see
    // LayoutEngine.compute; each pass (the tree's, each popover's) takes those of its elements.
    internal val replacedNodes = ReplacedNodes()

    // Kept like the elements of any view that does not render again.
    private val rootElement = ViewElement(root)

    // The root's layout node of the last frame, which contentHeight measures again.
    private var rootNode: LayoutNode? = null

    private val clock = TimeSource.Monotonic.markNow()
    private var frame = 0L
    private var animating = false
    private var disposed = false

    /** Whether [dispose] was called: nothing is drawn in it any more. */
    internal val isDisposed: Boolean get() = disposed

    // Whether the entities this window shows know it, see [detach].
    private var attached = true

    // Tree-walk state, valid during layout and paint.
    internal var currentId: ElementId? = null
        private set
    private val textStyles = ArrayList<TextStyle>()

    /**
     * The inherited values where the tree is being built or walked: the window's own, then
     * those of the `provide` elements around the current place. Set by elements as they lay
     * out and paint their children, and by `provide` while its block runs.
     */
    internal var inherited: InheritedValues? = null

    // The last of textStyles, asked for by every view in every frame: a field, not a list call.
    private var currentTextStyle = defaultTextStyle
    private val clips = ArrayList<Rect>()

    // The last of clips, or null: asked for by every cached view that is painted.
    private var currentClip: Rect? = null
    private var currentHitbox = -1

    // Interaction state, carried from frame to frame. The hitboxes are those of the frame
    // painted last, or of the one being painted as far as it got.
    internal val hitboxes = HitboxList()
    private val states = HashMap<ElementId, ElementState>()

    // How many states hold the states inside them (hidden elements); none spares the drop of
    // unused states its walk up each id.
    private var statesHolders = 0
    private var mouse: Point? = null
    private var hovered: Set<ElementId> = emptySet()

    // Where files of another program are dragged over the window, and who would take them there.
    private var filesAt: Point? = null
    private var filesOver: ElementId? = null

    /** The innermost element under the pointer, or `null`: what tells a pointer that moved on from one that rests. */
    internal var pointerOn: ElementId? = null
        private set

    /**
     * The anchors of the popovers that [Popover.show] or [Popover.hide] hold against the
     * pointer: they are painted again when the pointer moves on, to let go.
     */
    internal val heldPopovers = ArrayList<ElementId>()
    private var pressed: List<ElementId> = emptyList()
    // Set by holdPress: the press stays a drag and never becomes a scroll.
    private var pressHeld = false
    // Whether an element claimed the press (claimPress): it then makes no click.
    private var pressClaimed = false
    // Where the press began, and the innermost element whose onMouseDown took it: elements
    // around that one do not drag with it.
    private var pressX = 0f
    private var pressY = 0f
    private var pressTaker: ElementId? = null
    // Whether the press moved far enough to be a drag, the element that has it ([Div.onDrag]),
    // and where the pointer was at that element's last event.
    private var dragDecided = false
    private var dragging: ElementId? = null
    // Which of the element's two handlers has the drag, and what drags it.
    private var dragHeld = false
    private var dragPointer = PointerKind.Mouse
    private var dragX = 0f
    private var dragY = 0f
    // For a drag that scrolls at the edges (DragEvent.scrollAtEdges): how near, the containers
    // around its element, innermost first, how far they went, and when they were moved last.
    private var dragZone = 0f
    private var dragScrollers: List<ElementId> = emptyList()
    private var dragScrolledX = 0f
    private var dragScrolledY = 0f
    private var dragScrollNanos = -1L
    // How far the element itself went with them since the last frame painted it.
    private var dragShiftX = 0f
    private var dragShiftY = 0f
    private var dragModifiers = Modifiers.None
    // The platform view that shares the press, which then makes no click, and whether an
    // element took it from that view (holdPress).
    private var platformPress: Any? = null
    private var platformPressTaken = false
    private var active: Set<ElementId> = emptySet()
    private var cursor = Cursor.Default

    var focused: ElementId? = null
        private set

    /**
     * Whether this is the window the user works in: the one that has the system's keyboard
     * focus. In a window that is not, nothing is typed, so a text field shows no caret, a
     * terminal's cursor is the hollow box of one without the focus, and neither wakes the
     * window twice a second to blink. Which element has the focus stays as it is, and so does
     * a selection.
     *
     * `true` until the host says otherwise with [setWindowActive]; views read it with
     * [windowActive].
     */
    var isWindowActive = true
        private set

    // Whether the focus should be shown, as a browser's `:focus-visible`: it came by keyboard or
    // by `focus(id)`, or a key was pressed since, not by a click or a tap.
    private var focusVisible = false

    // Where focus was when the frame's elements began to paint: one of them may take it while
    // it is painted ([Div.autoFocus], a [FocusHandle]), and a popover that opens with it wants
    // to know where focus was before.
    private var focusBeforePaint: ElementId? = null

    // The handle of the element that has focus, if it has one: set when focus moves, and after
    // each frame, in which another element may have come to the same id.
    private var focusedHandle: FocusHandle? = null

    /**
     * How often focus went to an element, however it got there. A [FocusHandle] that waits for
     * its element to be painted compares it: a request older than the last move is dropped.
     */
    internal var focusClaims = 0
        private set

    // A touch moves focus when the finger lifts, so that one that turns into a scroll leaves it
    // (and a soft keyboard) where it was. `pendingFocus` is the target; `null` there blurs.
    private var focusPending = false
    private var pendingFocus: ElementId? = null

    // Whether the finger went further than a tap's since then.
    private var touchDragged = false

    // A touch outside open popovers closes them when the finger lifts, not when it lands: a touch
    // the platform takes back (Android's back gesture starts as one at the window's edge) must
    // close nothing, or that gesture's back goes one step too far. Where the finger landed.
    private var outsidePress: Point? = null

    // What to scroll into view once the frame is painted, see scrollIntoView. One request at a
    // time: a later one is the more specific (a caret after the focus that moved to its field).
    private var revealId: ElementId? = null
    private var revealRect: Rect? = null

    // What the host was last told by setHandlesBack and setSystemGestureExclusion.
    private var reportedBack = false
    private var reportedExclusions: List<Rect> = emptyList()
    private var reportedScreenOn = false

    // The platform views of the frame painted last, and what the host was last told of them.
    private var placedViews: List<PlatformViewBox> = emptyList()
    private var reportedViews: List<PlatformViewBox> = emptyList()

    // What the focused element last asked to have in view, to bring back when the window shrinks.
    private var focusRevealRect: Rect? = null
    private var lastSafeArea = Edges.Zero

    // Where the system's bars begin in the frame being drawn, on device pixels ([intoBars]), and
    // whether they, or the window's edges, are elsewhere than in the frame before: what was
    // painted up to them is painted again then.
    private var barTop = 0f
    private var barRight = 0f
    private var barBottom = 0f
    private var barLeft = 0f
    private var barsMoved = false

    /**
     * Whether [SystemAppearance.safeArea] is about this window. Not so for a host's window over
     * an activity (a status bar of kpui's own): it lies elsewhere than the edges it names.
     */
    internal var hasSystemBars = true

    // The scroll container one of whose scrollbars is pressed, along which axis, whether the
    // press is on the thumb (else on the track) and where on the thumb it landed.
    private var scrollbarPress: ElementId? = null
    private var dragVertical = false
    private var draggingThumb = false
    private var dragGrab = 0f

    // View caching, see ViewCache. `epoch` moves on when no cache may be used any more.
    private val viewCaches = HashMap<ElementId, ViewCache>()
    private val replacedCaches = ArrayList<ViewCache>()
    private var currentView: ViewCache? = null

    // Caches whose view a full layout of the view around them left out; released at the end of
    // the frame unless taken in again.
    private val goneCaches = ArrayList<ViewCache>()

    /** True while the elements of [currentView] are visited only where a mark leads, see ViewCache. */
    internal var partialWalk = false

    // Entities that changed since the last frame; any thread adds, the frame takes them over.
    // A list under a lock of its own: a set would run the entities' hashCode, the caller's
    // code, inside the lock. Past a limit (a window that is not drawn for a long time) the
    // frame looks at every cache instead.
    private val changedLock = ThreadLock()
    private var changedEntities = ArrayList<Entity>()
    private var takenEntities = ArrayList<Entity>()
    private var changedOverflow = false

    // The caches that read `state` of an entity, to find from a change what it affects: a
    // ViewCache, or Readers for an entity that several views read.
    private val dependents = HashMap<Entity, Any>()

    // Views with more than one cache in this window; a change of one is looked for in all.
    private val multiShown = HashSet<View>()

    // Caches of views that are not cacheable, visited in every frame.
    private val uncachedCaches = ArrayList<ViewCache>()

    // The view whose `update` block of `child(key, ...)` runs, see keyedChild.
    private var updating: View? = null

    // Set while a view renders a second time for Kpui.staleReadCheck.
    private var checking: StaleReadProbe? = null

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
    private var matchedKeptValues: InheritedValues? = null
    private var matchedCurrentValues: InheritedValues? = null
    private var epoch = 0
    private var bounds = Rect.Zero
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
            frameStats = if (value != null || inspector != null) frameStats ?: FrameStats() else null
        }

    /** Non-null exactly while [onFrameStats] is set or the inspector is on; elements add their share during layout. */
    internal var frameStats: FrameStats? = null
        private set

    /** Set while the inspector is on; everything it needs is recorded only then. */
    internal var inspector: Inspector? = null
        private set

    /**
     * Whether this window shows its inspector: an outline and the size of the box under the
     * pointer, which views rendered or were laid out in the last frame that did anything and
     * why, a timeline of the frames' render, layout and paint times, and what 3D scenes cost
     * ([PaintScope.scene3d]: their time, and how many triangles were worked out and sorted
     * again). Meant for debugging;
     * toggle it with [ToggleInspector] bound to a key, or here.
     *
     * While it is off it costs nothing beyond a check in a few places. While it is on, every view
     * paints again in every frame instead of replaying what it painted, so that the inspector
     * knows where each box is, the frames are timed, and the pointer moving draws a frame.
     */
    @ExperimentalKpuiApi
    var inspecting: Boolean
        get() = inspector != null
        set(value) {
            if (value == (inspector != null)) return
            inspector = if (value) Inspector() else null
            @OptIn(InternalKpuiApi::class)
            frameStats = if (value || onFrameStats != null) frameStats ?: FrameStats() else null
            scheduleFrame()
        }

    init {
        Kpui.register(this)
    }

    fun nowNanos(): Long = if (testNanos >= 0L) testNanos else clock.elapsedNow().inWholeNanoseconds

    /**
     * The monotonic clock [FrameStats] are taken with. Unlike [nowNanos] it is never simulated:
     * a headless window that sets the time for animations and timeouts still measures how long
     * its frames take.
     */
    internal fun statsNanos(): Long = clock.elapsedNow().inWholeNanoseconds

    /**
     * Asks the host for a frame. Unchanged views are reused in it; to have a view rendered
     * again, call [Entity.notify] on it or [refresh]. An element that calls this while it is
     * laid out or painted is laid out and painted again in that frame, like after [invalidate].
     */
    fun requestFrame() {
        currentView?.let { markStale(it) }
        scheduleFrame()
    }

    /** Like [requestFrame] in about [delayMillis] milliseconds, e.g. for a blinking caret. */
    fun requestFrameAfter(delayMillis: Long) {
        currentView?.let { markStale(it) }
        if (!disposed) host.requestFrameAfter(delayMillis)
    }

    /** Ask for another frame right after this one; used while something is animating. */
    fun requestAnimationFrame() {
        currentView?.let { markStale(it) }
        animating = true
    }

    // The views with a canvas that moves by itself more slowly than frames come, or that lay
    // out of sight when it painted (PaintScope.nextFrame): each is painted again by the first
    // frame at or after its ViewCache.wakeNanos. Between those frames such a view is as any
    // other that did not change, shown from its kept picture.
    private val waking = ArrayList<ViewCache>()

    // The time the host was last asked to draw a frame at for them.
    private var wakeAskedNanos = Long.MAX_VALUE

    // How often a view was marked for the next frame ([markPath]) or a frame set out to render
    // or lay out everything, and how many of those marks were for a canvas whose time had come
    // ([wakeViews]). Such a canvas draws something else and nothing more: its view's elements,
    // their places and their states are those of the frame before. So a frame that began with
    // no other mark since the frame before ([frameChanges] is the same) shows a screen reader
    // what that one showed, and the semantics are not built again for it: a drawing that moves
    // by itself (clouds, a clock's hand) would have them built for each of its frames.
    private var marks = 0L
    private var wakeMarks = 0L
    private var frameChanges = 0L

    /**
     * Has the view being painted painted again in the first frame at or after [atNanos], or in
     * the next frame, whatever asks for it, with [WAKE_WHEN_DRAWN]; the earliest of what its
     * canvases ask for counts. A canvas that moves on [everyNanos] after each of its frames says
     * so, which makes the window's [paceNanos].
     */
    internal fun wakeView(atNanos: Long, everyNanos: Long = 0L) {
        val cache = currentView
        if (cache == null) {
            // Outside any view there is no picture kept: every frame paints it.
            if (atNanos != WAKE_WHEN_DRAWN && !disposed) host.requestFrameAfter(max(0L, (atNanos - nowNanos()) / 1_000_000L))
            return
        }
        if (cache.wakeNanos == 0L || atNanos < cache.wakeNanos) {
            cache.wakeNanos = atNanos
            cache.wakeEveryNanos = everyNanos
        }
        if (!cache.waking) {
            cache.waking = true
            waking.add(cache)
        }
    }

    /**
     * The time between two refreshes while the screen refreshes less often for this window
     * ([CalmScreen]), 0 otherwise; the host says so before each frame.
     */
    internal var calmRefreshNanos = 0L

    /** [wakeView] with the screen's refresh nearest the time [millis] after this frame. */
    internal fun wakeViewAfter(millis: Long) {
        val every = millis * 1_000_000L
        // With 33 ms from one refresh to the next, a timer a few milliseconds before the one meant
        // often comes too late for it, and the picture stands still for two: halfway is safe.
        val early = max(WAKE_EARLY_NANOS, min(calmRefreshNanos, every) / 2)
        wakeView(max(WAKE_WHEN_DRAWN + 1, frameTimeNanos + every - early), every)
    }

    /** Marks the views whose time to paint again has come ([wakeView]); at the start of a frame. */
    private fun wakeViews() {
        var kept = 0
        for (i in waking.indices) {
            val cache = waking[i]
            val at = cache.wakeNanos
            if (at == 0L || !cache.registered) {
                // Painted since without asking again, replaced by a new render, or gone.
                cache.waking = false
                cache.wakeNanos = 0L
            } else if (at <= frameTimeNanos + WAKE_SLACK_NANOS) {
                cache.waking = false
                cache.wakeNanos = 0L
                markStale(cache)
                wakeMarks++
            } else {
                waking[kept++] = cache
            }
        }
        while (waking.size > kept) waking.removeAt(waking.lastIndex)
    }

    /** Asks the host for the frame the earliest of the [waking] views waits for; at the end of a frame. */
    private fun askForWake() {
        var next = Long.MAX_VALUE
        for (i in waking.indices) {
            val at = waking[i].wakeNanos
            if (at > frameTimeNanos && at < next) next = at
        }
        if (next == Long.MAX_VALUE) return
        // Asked for already, unless that frame has come. So a host must not drop a later time while
        // an earlier one waits: it is not asked for again.
        if (next >= wakeAskedNanos && wakeAskedNanos > frameTimeNanos + WAKE_SLACK_NANOS) return
        wakeAskedNanos = next
        // Whole milliseconds, rounded up: a timer that fires early brings a frame too soon.
        if (!disposed) host.requestFrameAfter(max(0L, (next - nowNanos() + 999_999L) / 1_000_000L))
    }

    /**
     * How far apart the frames come from here on, as far as the window knows: the shortest time
     * a canvas that moves by itself asks for ([PaintScope.nextFrame] with a time), while nothing
     * else moves. 0 when a frame is wanted as soon as there can be one, when something changed
     * in this one (a finger on a list draws frame after frame that way), and when none is
     * asked for. A host whose screen can refresh more slowly tells it this ([steadyFrameRate]).
     */
    internal var paceNanos = 0L
        private set

    /** Works out [paceNanos]; at the end of a frame. */
    private fun findPace() {
        var every = 0L
        if (changedNanos == 0L && askedNanos == 0L) for (i in waking.indices) {
            val cache = waking[i]
            if (cache.wakeNanos <= frameTimeNanos) continue
            // One that did not say how fast it is may be the fastest.
            if (cache.wakeEveryNanos == 0L) { every = 0L; break }
            if (every == 0L || cache.wakeEveryNanos < every) every = cache.wakeEveryNanos
        }
        paceNanos = every
    }

    /** Whether any of the box at ([x], [y]) in layout coordinates shows, inside the clip being painted in. */
    internal fun inSight(x: Float, y: Float, width: Float, height: Float): Boolean {
        val area = currentClip ?: bounds
        val k = paintScale()
        val left = paintedX(x)
        val top = paintedY(y)
        return top < area.bottom && top + height * k > area.top && left < area.right && left + width * k > area.left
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
        if (cache != null) markStale(cache) else refreshRequested = true
        scheduleFrame()
    }

    /** Has the kept elements of [cache] laid out and painted again, see [invalidate]. */
    private fun markStale(cache: ViewCache) {
        cache.stale = true
        markPath(cache)
    }

    /**
     * Marks the way from [cache] to the root, so that the next frame visits [cache]: its element
     * and the elements around it in the view that embeds it, that view's cache, its element and
     * so on. Where a mark is found, the rest of the way has one already.
     */
    internal fun markPath(cache: ViewCache) {
        marks++
        var current = cache
        while (true) {
            var element: Element? = current.element ?: return
            while (element != null && !element.dirtyBelow) {
                element.dirtyBelow = true
                val parent = element.parent
                parent?.noteDirtyChild(element.indexInParent)
                element = parent
            }
            val outer = current.parentCache ?: return
            if (outer.pathDirty) return
            outer.pathDirty = true
            current = outer
        }
    }

    /** Records that [cache] read `state` of [entity], to find it again when [entity] changes. */
    internal fun addDependent(entity: Entity, cache: ViewCache) {
        val known = dependents[entity]
        when {
            known == null -> dependents[entity] = cache
            known is ViewCache -> {
                // A cache that another took the place of is about to go: the new one replaces it.
                if (!known.registered) dependents[entity] = cache
                else if (known !== cache) dependents[entity] = Readers(known, cache)
            }
            else -> (known as Readers).add(cache)
        }
    }

    internal fun removeDependent(entity: Entity, cache: ViewCache) {
        val known = dependents[entity] ?: return
        if (known === cache) {
            dependents.remove(entity)
        } else if (known is Readers) {
            known.remove(cache)
            if (known.size == 1) dependents[entity] = known[0]
        }
    }

    /** Marks the caches that a change of the entities since the last frame affects. */
    private fun markChanges() {
        changedLock.lock()
        val changed: ArrayList<Entity>
        val overflow: Boolean
        try {
            changed = changedEntities
            changedEntities = takenEntities
            takenEntities = changed
            overflow = changedOverflow
            changedOverflow = false
        } finally {
            changedLock.unlock()
        }
        if (overflow) {
            for (cache in viewCaches.values) if (cache.registered && !cache.isCurrent()) markPath(cache)
        }
        for (k in changed.indices) {
            val entity = changed[k]
            if (entity is View) {
                if (entity in multiShown) {
                    var count = 0
                    for (cache in viewCaches.values) if (cache.view === entity) { markPath(cache); count++ }
                    if (count < 2) multiShown.remove(entity)
                } else {
                    val cache = entity.cache
                    if (cache != null && cache.window === this && cache.registered) markPath(cache)
                }
            }
            when (val readers = dependents[entity]) {
                null -> {}
                is ViewCache -> markPath(readers)
                else -> {
                    val list = readers as Readers
                    for (i in 0 until list.size) markPath(list[i])
                }
            }
        }
        changed.clear()
        var i = 0
        while (i < uncachedCaches.size) {
            val cache = uncachedCaches[i]
            if (cache.registered) {
                markPath(cache)
                i++
            } else {
                uncachedCaches.removeAt(i)
            }
        }
    }

    /** Asks the host for a frame without touching any view; safe from any thread. */
    internal fun scheduleFrame() {
        if (askedNanos == 0L) askedNanos = max(1L, nowNanos())
        if (tellingSizes && drawingThread === currentThread()) {
            changedBySizes = true
            return
        }
        if (!disposed) host.requestFrame()
    }

    // Div.onSizeChange: whom the frame being drawn has to tell which size, and whether their
    // handlers, which run between two passes of [draw], changed something this window shows.
    private val sizeHandlers = ArrayList<(Size) -> Unit>()
    private val sizesToTell = ArrayList<Size>()
    private var tellingSizes = false
    private var changedBySizes = false

    /** Notes that [handler] hears of the size of the element [id], which is being painted, if it is new. */
    internal fun reportSize(id: ElementId, width: Float, height: Float, handler: (Size) -> Unit) {
        val state = state(id)
        if (state.toldWidth == width && state.toldHeight == height) return
        state.toldWidth = width
        state.toldHeight = height
        sizeHandlers.add(handler)
        sizesToTell.add(Size(width, height))
    }

    /** Runs the handlers noted by [reportSize]; returns whether there is something to draw again. */
    private fun tellSizes(): Boolean {
        if (sizeHandlers.isEmpty()) return false
        val handlers = sizeHandlers.toList()
        val sizes = sizesToTell.toList()
        sizeHandlers.clear()
        sizesToTell.clear()
        changedBySizes = false
        tellingSizes = true
        try {
            for (i in handlers.indices) handlers[i](sizes[i])
        } finally {
            tellingSizes = false
        }
        return changedBySizes
    }

    /** Has the frame that is being painted drawn again before it shows, with [id] laid out anew. */
    internal fun drawAgain(id: ElementId) {
        sizeHandlers.add { invalidate(id) }
        sizesToTell.add(Size(0f, 0f))
    }

    // The handles of lists that show other items than those told to the views that read them.
    private val listsToTell = ArrayList<ListHandle>()

    /** Notes that [handle]'s list, which is being painted, shows other items than before. */
    internal fun reportList(handle: ListHandle) {
        if (handle !in listsToTell) listsToTell.add(handle)
    }

    // After the frame, and not before it shows as sizes are: a list that is flung comes to other
    // items in most frames, and drawing each of them twice would cost more than a number that is
    // a frame late.
    private fun tellLists() {
        if (listsToTell.isEmpty()) return
        val handles = listsToTell.toList()
        listsToTell.clear()
        for (handle in handles) handle.tell()
    }

    // When the first frame since the last one was asked for ([scheduleFrame]): the time of the
    // change that frame shows, such as a popover closing. 0 for none.
    @Volatile private var askedNanos = 0L

    // [askedNanos] as the frame being drawn took it, or 0.
    private var changedNanos = 0L

    /** Called by [Entity.notify] for every window that shows the entity. */
    internal fun notified(entity: Entity) {
        // Recorded in any case: the next frame marks the way to the views that show the entity
        // or read it (markChanges), and nothing else would find them.
        changedLock.lock()
        try {
            val changed = changedEntities
            if (changedOverflow) {
                // Every cache is looked at anyway.
            } else if (changed.size >= MAX_CHANGED_ENTITIES) {
                changedOverflow = true
                changed.clear()
            } else if (changed.isEmpty() || changed[changed.size - 1] !== entity) {
                changed.add(entity)
            }
        } finally {
            changedLock.unlock()
        }
        // Updated at the start of a frame, whose views then see it: no frame more for that.
        if (info.owns(entity) && drawingThread === currentThread()) return
        // A child view that its owner's render hands new data is laid out later in this very
        // frame, and renders then; another frame would find nothing to do. Not so for the
        // stale-read check, which comes after the frame.
        if (entity === updating && checking == null && drawingThread === currentThread()) return
        scheduleFrame()
    }

    var clipboardText: String?
        get() = host.clipboardText
        set(value) { host.clipboardText = value }

    /**
     * Puts [text] on the clipboard and has [justCopied] answer `true` for [key] in the next moment,
     * so that a button can say that it worked:
     *
     * ```
     * button(if (justCopied(link)) "Copied" else "Copy link") { onClick { it.window.copy(link) } }
     * ```
     *
     * [key] is the text itself unless it is given: give one where the same text can be copied in
     * two places.
     */
    fun copy(text: String, key: Any = text) {
        clipboardText = text
        info.copied(key)
        copiedUntilNanos = COPIED_NOW
    }

    /** Until when [copy]'s last key is told: [COPIED_NOW] until the first frame after it, 0 for no longer. */
    private var copiedUntilNanos = 0L

    private fun forgetCopied(timeNanos: Long) {
        // The time counts from the frame that shows it, whichever clock the host draws by.
        if (copiedUntilNanos == COPIED_NOW) copiedUntilNanos = timeNanos + COPIED_NANOS
        val left = copiedUntilNanos - timeNanos
        if (left > 0L) {
            host.requestFrameAfter((left + 999_999L) / 1_000_000L)
        } else {
            copiedUntilNanos = 0L
            info.copied(null)
        }
    }

    /** Whether the clipboard holds a picture rather than text, where the platform can tell. */
    val clipboardHasPicture: Boolean get() = host.clipboardHasPicture

    /**
     * The picture on the clipboard, or `null` when it holds none ([clipboardHasPicture]). A text
     * field that takes pictures ([TextInput.onPastePicture]) asks for it by itself; this is for a
     * paste button of the app's own.
     */
    fun clipboardPicture(): PickedFile? = if (host.clipboardHasPicture) host.clipboardPicture() else null

    // -----------------------------------------------------------------------------------------
    // Saved state: what survives the platform dropping the window and making it again
    // -----------------------------------------------------------------------------------------

    // The savers by key, in the order they came; and what restoreState brought for keys that
    // have no saver yet, which the saver gets when it comes.
    private val savers = LinkedHashMap<String, StateSaver>()
    private var savedForSavers: SavedState? = null

    // What restoreState brought for elements, by their path (savePath), until an element with
    // that path shows; null once none is left.
    private var savedElements: HashMap<String, SavedState>? = null

    /**
     * Keeps what [saver] saves under [key] in [saveState], and gives it back to the saver in
     * [restoreState]: a model's screens, a choice it made that lives nowhere else. When the
     * state was restored before the saver came (a host that restores before the app registers),
     * it gets it now. Another saver with the same key takes its place.
     */
    fun keepState(key: String, saver: StateSaver) {
        savers[key] = saver
        val waiting = savedForSavers ?: return
        val saved = waiting.getState(key) ?: return
        waiting.remove(key)
        if (waiting.isEmpty) savedForSavers = null
        saver.restore(saved)
    }

    /** Stops keeping what the saver under [key] saves; see [keepState]. */
    fun forgetState(key: String) {
        savers.remove(key)
    }

    /**
     * What the window would need to look as it does now after the platform dropped it and
     * made it again: what every saver of [keepState] saves, and where the scroll containers and
     * lists are scrolled to. A host keeps it, as text with [SavedState.encode], and hands it to
     * [restoreState] of the new window; on Android `KpuiView` does both by itself.
     *
     * An element's state is kept under the chain of its keys, with each view in it as its
     * class's name: only where every key is a string, a number, a boolean, a character or an
     * enum entry, and where no other element has the same chain (two views of one class side by
     * side), since it must find its element again in a window with new views.
     */
    fun saveState(): SavedState {
        val kept = SavedState()
        for ((key, saver) in savers) {
            val state = SavedState()
            saver.save(state)
            kept.putState(key, state)
        }
        savedForSavers?.let { waiting -> for (key in waiting.keys) if (key !in savers) kept.putState(key, waiting.getState(key)!!) }

        val elements = SavedState()
        // Every path is looked at, also of states with nothing to save: one of two elements
        // with the same path could take the other's state.
        val seen = HashSet<String>()
        val ambiguous = HashSet<String>()
        for ((id, state) in states) {
            val path = savePath(id) ?: continue
            if (!seen.add(path)) ambiguous.add(path)
            state.save()?.let { elements.putState(path, it) }
        }
        for (path in ambiguous) elements.remove(path)
        // What was restored for an element that has not shown since, such as one on a screen
        // below the top, waits on.
        savedElements?.let { waiting -> for ((path, saved) in waiting) if (path !in elements.keys && path !in ambiguous) elements.putState(path, saved) }

        val out = SavedState()
        out.putState(SAVED_KEPT, kept)
        out.putState(SAVED_ELEMENTS, elements)
        return out
    }

    /**
     * Puts back what [saveState] saved, in a window made again: each saver of [keepState] gets
     * its part, now or when it is registered, and each element its scroll offsets once it shows
     * with the same chain of keys. Best called before the first frame, but a later call works:
     * elements shown already take their part at once. Call it on the UI thread.
     */
    fun restoreState(saved: SavedState) {
        saved.getState(SAVED_KEPT)?.let { kept ->
            for (key in kept.keys) {
                val part = kept.getState(key) ?: continue
                val saver = savers[key]
                if (saver != null) {
                    saver.restore(part)
                } else {
                    (savedForSavers ?: SavedState().also { savedForSavers = it }).putState(key, part)
                }
            }
        }
        val elements = saved.getState(SAVED_ELEMENTS)
        if (elements != null && !elements.isEmpty) {
            val waiting = savedElements ?: HashMap<String, SavedState>().also { savedElements = it }
            for (path in elements.keys) elements.getState(path)?.let { waiting[path] = it }
            for ((id, state) in states) {
                adoptSaved(id, state)
                if (savedElements == null) break
            }
        }
        refresh()
    }

    // Hands [state] what was saved for an element with [id]'s path, if anything.
    private fun adoptSaved(id: ElementId, state: ElementState) {
        val waiting = savedElements ?: return
        val path = savePath(id) ?: return
        val saved = waiting.remove(path) ?: return
        if (waiting.isEmpty()) savedElements = null
        state.restoreFrom(saved)
    }

    // The chain of [id]'s keys as text that a window made again gives the same element: null
    // when a key is one that is not the same there (an object of the app's, a lambda).
    private fun savePath(id: ElementId): String? {
        val out = StringBuilder()
        return if (appendPath(out, id)) out.toString() else null
    }

    private fun appendPath(out: StringBuilder, id: ElementId): Boolean {
        // One that moves is found again wherever in its view it is by then.
        val parent = if (id.moves) ElementId.viewAround(id.parent) else id.parent
        if (parent != null) {
            if (!appendPath(out, parent)) return false
            out.append('/')
        }
        if (id.moves) out.append('m')
        when (val key = id.key) {
            is String -> {
                out.append('s')
                for (c in key) {
                    if (c == '/' || c == '\\') out.append('\\')
                    out.append(c)
                }
            }
            is Int -> out.append('i').append(key)
            is Long -> out.append('l').append(key)
            is Boolean -> out.append('b').append(key)
            is Char -> out.append('c').append(key)
            is Enum<*> -> out.append('e').append(key.name)
            is View -> out.append('v').append(key::class.simpleName ?: return false)
            else -> return false
        }
        return true
    }

    /**
     * The screen let go of what this window is drawn in, and it may never come back: nothing
     * that outlives the window holds on to it any more. Hosts that are not told about the end
     * of a window call this, so that the window, its views and all they keep can be collected.
     * It keeps everything it has, and no change draws it until [attach].
     */
    internal fun detach() {
        if (!attached) return
        attached = false
        if (disposed) return
        Kpui.unregister(this)
        for (cache in viewCaches.values) cache.letGo()
    }

    /** Takes back what [detach] let go of. All views render again: nobody told the window what changed. */
    internal fun attach() {
        if (attached) return
        attached = true
        if (disposed) return
        for (cache in viewCaches.values) cache.takeHold()
        Kpui.register(this)
        refresh()
    }

    fun dispose() {
        disposed = true
        Kpui.unregister(this)
        for (cache in viewCaches.values) {
            cache.registered = false
            cache.release()
        }
        viewCaches.clear()
        for (state in states.values) state.drop()
        states.clear()
        statesHolders = 0
        // Only there after a frame that threw before it got to release them.
        for (i in replacedCaches.indices) replacedCaches[i].release()
        replacedCaches.clear()
        goneCaches.clear()
        dependents.clear()
        multiShown.clear()
        uncachedCaches.clear()
        // The pictures of popovers on their way out hold on to text layouts and images.
        transitions.clear()
        heldPopovers.clear()
        leaving.clear()
    }

    // -----------------------------------------------------------------------------------------
    // Frame
    // -----------------------------------------------------------------------------------------

    /**
     * Produces the scene for a window of the given size in logical pixels. Pass [timeNanos]
     * only to get deterministic animations, e.g. in tests.
     */
    fun draw(width: Float, height: Float, scale: Float = 1f, timeNanos: Long = nowNanos()): Scene {
        if (!attached && !disposed) {
            // Drawn into a picture while it is on no screen: a frame claims entities as it goes.
            attach()
            try {
                return draw(width, height, scale, timeNanos)
            } finally {
                detach()
            }
        }
        paceFrame()
        // Its handlers run like those of a key, before the frame.
        finishSequenceInTime()
        // So do a long press whose time has come and the next step of a fling.
        touch.beforeFrame(timeNanos)
        scrollAtEdges(timeNanos)
        glideBeforeFrame(timeNanos)
        drawingThread = currentThread()
        try {
            var scene = drawFrame(width, height, scale, timeNanos)
            dragShiftX = 0f
            dragShiftY = 0f
            // What depends on an element's size is drawn before the frame shows, too. A change may
            // give other elements another size; what does not come to rest goes on in later frames.
            var attempts = 0
            while (tellSizes()) {
                if (attempts++ == MAX_SIZE_REDRAWS) {
                    host.requestFrame()
                    break
                }
                scene = drawFrame(width, height, scale, timeNanos)
            }
            // Scrolling something into view needs where everything is, which is known once the
            // frame is painted. Showing that frame first would flash the old position, so the
            // frame is drawn again; only the views of the containers that scrolled do any work.
            val shown = if (revealId != null && reveal()) drawFrame(width, height, scale, timeNanos) else scene
            if (tellSizes()) host.requestFrame()
            tellLists()
            reportSemantics()
            val handles = handlesBack
            if (handles != reportedBack) {
                reportedBack = handles
                host.setHandlesBack(handles)
            }
            // Looked for only while there are such elements: a frame without them costs nothing.
            if (hitboxes.gestureExclusions > 0 || reportedExclusions.isNotEmpty()) {
                val areas = hitboxes.gestureExclusionAreas()
                if (areas != reportedExclusions) {
                    reportedExclusions = areas
                    host.setSystemGestureExclusion(areas)
                }
            }
            val screenOn = hitboxes.screenOnHolders > 0
            if (screenOn != reportedScreenOn) {
                reportedScreenOn = screenOn
                host.setKeepScreenOn(screenOn)
            }
            if (placedViews != reportedViews) {
                reportedViews = placedViews
                host.placePlatformViews(placedViews)
            }
            return shown
        } finally {
            currentView = null
            drawingThread = null
        }
    }

    private fun drawFrame(width: Float, height: Float, scale: Float, timeNanos: Long): Scene {
        // Pixel snapping depends on the scale, so a change of it leaves nothing to reuse. A new
        // size does not: layout asks the kept nodes again, and views that read the size
        // ([windowSize], [windowSizeClass]) depend on [info], which changes with it.
        val resized = width != this.width || height != this.height
        val rescaled = scale != this.scale
        if (resized) bounds = Rect(0f, 0f, width, height)
        info.update(width, height, scale, Kpui.breakpoints)
        if (copiedUntilNanos != 0L) forgetCopied(timeNanos)
        // Less room than before, by a smaller window or more system UI over it (the soft keyboard
        // opening): what has focus may have gone out of view, and comes back.
        val area = SystemAppearance.safeArea
        if (revealId == null && (width < this.width || height < this.height || covers(area, lastSafeArea))) {
            revealFocused()
        }
        val hadBars = lastSafeArea != Edges.Zero
        barsMoved = area != lastSafeArea || resized && hadBars
        lastSafeArea = area
        val fontScale = SystemAppearance.fontScale
        if (fontScale != text.fontScale) {
            // Every text changes size, and kept views hold layouts made at the old one.
            text.changeFontScale(fontScale)
            refreshRequested = true
        }
        if (refreshRequested) {
            refreshRequested = false
            epoch++
            marks++
        } else if (rescaled) {
            epoch++
            marks++
        }
        if (resized) marks++
        this.width = width
        this.height = height
        this.scale = scale
        layoutEngine.pixel = 1f / scale
        barTop = snap(area.top)
        barRight = snap(width - area.right)
        barBottom = snap(height - area.bottom)
        barLeft = snap(area.left)
        frameTimeNanos = timeNanos
        changedNanos = askedNanos
        askedNanos = 0L
        frame++
        animating = false
        if (waking.isNotEmpty()) wakeViews()
        markChanges()
        frameChanges = marks - wakeMarks
        val stats = frameStats
        val started = if (stats != null) statsNanos() else 0L
        stats?.reset()

        scene.clear()
        inspector?.beginFrame()
        currentId = null
        currentHitbox = -1
        enterView(null)
        partialWalk = false
        clips.clear()
        currentClip = null
        // A paint that threw inside a pager or a zoom left its transform pushed.
        paintDepth = 0
        turnDepth = 0
        textStyles.clear()
        textStyles.add(defaultTextStyle)
        currentTextStyle = defaultTextStyle
        inherited = ownInherited

        replacedNodes.clear()
        val node = rootElement.layout(this)
        rootNode = node
        layoutEngine.compute(node, width, height, replacedNodes)
        replacedNodes.clear()
        val laidOut = if (stats != null) statsNanos() else 0L

        hitboxes.clear()
        deferred.clear()
        focusBeforePaint = focused
        rootElement.paint(Point.Zero, this)
        val open = paintPopovers()
        // Before the inspector's overlay, which is not part of the UI.
        placedViews = scene.findPlatformViews(bounds)
        val painted = if (stats != null) statsNanos() else 0L
        dropUnusedViews()
        val inspecting = inspector
        if (inspecting != null) {
            // Every cache left is shown, whether this frame visited it or not.
            inspecting.viewsShown(frame, viewCaches.size)
            inspecting.paint(this, mouse, layoutEngine)
        }

        updatePopovers(open)
        updateHover()
        updateFilesOver()
        keepFocusOnWhatIsShown()
        dropUnusedStates()
        text.endFrame()
        val staleReadCheck = Kpui.staleReadCheck
        if (staleReadCheck != null) checkStaleReads(staleReadCheck)
        if (animating) requestFrame()
        if (waking.isNotEmpty()) askForWake()
        findPace()
        if (stats != null) {
            // Views render while the layout tree is built, so their time is taken out of layout.
            stats.layoutNanos = laidOut - started - stats.renderNanos
            stats.paintNanos = painted - laidOut
            stats.totalNanos = statsNanos() - started
            stats.drawOps = scene.size
            @OptIn(InternalKpuiApi::class)
            onFrameStats?.invoke(stats)
            inspector?.endFrame(stats)
        }
        return scene
    }

    // -----------------------------------------------------------------------------------------
    // API for elements, valid during layout and paint
    // -----------------------------------------------------------------------------------------

    fun pushId(key: Any): ElementId = ElementId(currentId, key).also { currentId = it }

    /** [pushId] for an element that keeps its identity wherever in its view it is ([Div.movableId]). */
    internal fun pushMovingId(key: Any): ElementId = ElementId(currentId, key, moves = true).also { currentId = it }

    /** A kept [container] got another node than [old] at [index]; layout checks whether it fits. */
    internal fun nodeReplaced(container: LayoutNode, index: Int, old: LayoutNode) {
        replacedNodes.add(container, index, old)
    }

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

    /** Whether files are dragged over [id] that it would take, see [Div.filesOver]. */
    fun isFilesOver(id: ElementId): Boolean = id == filesOver
    fun isFocused(id: ElementId): Boolean = id == focused

    /**
     * Whether [id] has focus that should be shown, like a browser's `:focus-visible`: focus that
     * came by keyboard or by [focus], or after a key was pressed, and not by a click or a tap.
     */
    fun isFocusVisible(id: ElementId): Boolean = focusVisible && id == focused

    /** How tall [node] is at [width] when its content decides; for elements that measure children while laid out. */
    internal fun measureHeight(node: LayoutNode, width: Float): Float = layoutEngine.measureHeight(node, width)

    /**
     * Keeps the element state of everything inside [id] for as long as [id] is shown, although
     * those elements are not laid out or painted: a hidden element ([hidden]) holds the scroll
     * offsets, carets and list memory of its content, which finds them again when it shows.
     */
    internal fun keepStatesInside(id: ElementId) {
        val state = state(id)
        if (!state.holdsInside) {
            state.holdsInside = true
            statesHolders++
        }
    }

    /**
     * [id] is painted, so it is no longer hidden: the states of what was inside it while it was
     * live and die by their own use again. Without this an element that was hidden once (a page
     * that slid in, say) would keep the state of everything that was ever inside it, and a field
     * there that asks for the focus when it appears would get it only the first time.
     */
    internal fun keepsStatesInsideNoMore(id: ElementId) {
        // Nothing to look up in most windows: none of their elements is hidden.
        if (statesHolders == 0) return
        val state = states[id] ?: return
        if (state.holdsInside) {
            state.holdsInside = false
            statesHolders--
        }
    }

    internal fun stateOrNull(id: ElementId): ElementState? = states[id]

    fun state(id: ElementId): ElementState {
        var state = states[id]
        if (state == null) {
            state = ElementState()
            states[id] = state
            if (savedElements != null) adoptSaved(id, state)
        }
        state.lastFrame = frame
        state.id = id
        val view = currentView
        if (view != null) state.owner = view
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

    // What a zoom container being painted moves and scales its content by, innermost last, kept
    // as composed triples of scale, x and y: what an element paints is mapped by the topmost
    // one. Paint only: the elements' layout stays as it is, and hitboxes follow, since they are
    // registered from the boxes painted.
    private var paintTransforms = FloatArray(9)
    private var paintDepth = 0

    /**
     * Moves and scales what the children paint: a point [p] of their layout lands at
     * `scale * p + (tx, ty)` in the layout of the container that pushes it, and from there goes
     * through what the containers around it apply. The inner transform is applied first, so a
     * container's numbers are its own and do not depend on where it stands (a zoom's pivot is
     * the middle of its box in the layout, whatever pager or zoom is around it). See
     * [transformedBounds].
     */
    internal fun pushPaintTransform(scale: Float, tx: Float, ty: Float) {
        val at = paintDepth * 3
        if (at + 3 > paintTransforms.size) paintTransforms = paintTransforms.copyOf(max(9, paintTransforms.size * 2))
        if (paintDepth == 0) {
            paintTransforms[at] = scale
            paintTransforms[at + 1] = tx
            paintTransforms[at + 2] = ty
        } else {
            val outerScale = paintTransforms[at - 3]
            paintTransforms[at] = outerScale * scale
            paintTransforms[at + 1] = outerScale * tx + paintTransforms[at - 2]
            paintTransforms[at + 2] = outerScale * ty + paintTransforms[at - 1]
        }
        paintDepth++
    }

    /** Ends the innermost [pushPaintTransform]. */
    internal fun popPaintTransform() {
        paintDepth--
    }

    /**
     * The box an element at ([x], [y]) of the size given paints at: what the zoom containers
     * around it make of it, snapped to device pixels as paint is. What is drawn and what a
     * press can grab stay together, since hitboxes are registered from the box painted.
     */
    internal fun transformedBounds(x: Float, y: Float, width: Float, height: Float): Rect {
        if (paintDepth == 0) return snap(x, y, width, height)
        val at = (paintDepth - 1) * 3
        val scale = paintTransforms[at]
        val left = snap(scale * x + paintTransforms[at + 1])
        val top = snap(scale * y + paintTransforms[at + 2])
        return Rect(left, top, snap(scale * (x + width) + paintTransforms[at + 1]) - left, snap(scale * (y + height) + paintTransforms[at + 2]) - top)
    }

    /**
     * Where a point of the layout paints, snapped: the layout coordinate a paint is given
     * ([Element.paint]'s origin plus the element's own position) made painted by the transforms
     * of the containers around it. A text under a paint transform moves with it; its glyphs'
     * size stays the layout's.
     */
    internal fun transformedPointX(x: Float): Float {
        if (paintDepth == 0) return snap(x)
        val at = (paintDepth - 1) * 3
        return snap(paintTransforms[at] * x + paintTransforms[at + 1])
    }

    internal fun transformedPointY(y: Float): Float {
        if (paintDepth == 0) return snap(y)
        val at = (paintDepth - 1) * 3
        return snap(paintTransforms[at] * y + paintTransforms[at + 2])
    }

    /**
     * The scale the innermost [pushPaintTransform] composes onto the layout, the whole chain of
     * the containers being painted inside; 1 without one. A paint that has already transformed
     * points adds only its own local offsets scaled by this to them.
     */
    internal fun paintScale(): Float =
        if (paintDepth == 0) 1f else paintTransforms[(paintDepth - 1) * 3]

    /**
     * Where a layout point paints, not snapped: what a kept view's picture is placed by, so that
     * a view inside a pager's row moves with it when the row's transform changes.
     */
    internal fun paintedX(x: Float): Float =
        if (paintDepth == 0) x else paintTransforms[(paintDepth - 1) * 3] * x + paintTransforms[(paintDepth - 1) * 3 + 1]

    internal fun paintedY(y: Float): Float =
        if (paintDepth == 0) y else paintTransforms[(paintDepth - 1) * 3] * y + paintTransforms[(paintDepth - 1) * 3 + 2]

    /** How many paint transforms are pushed; a view notes it to see whether one lies between it and a view inside. */
    internal val paintTransformDepth: Int get() = paintDepth

    // -----------------------------------------------------------------------------------------
    // Behind the system's bars
    // -----------------------------------------------------------------------------------------

    /**
     * The box that an element with its box at [bounds] fills with its background: a side that
     * ends where a system bar begins ([SystemAppearance.safeArea]) goes on behind the bar, to
     * the edge of the window. The bars so look like what is next to them, an app's header or
     * the tabs at its foot, without any of them knowing of the bars.
     *
     * Not a side with a border or a round corner, which is drawn to be seen as an edge; not a
     * line (a divider, a thin progress bar), whose colour is not that of the place; and not
     * what a clip keeps out of the bar, or what scrolls: a row that comes by the edge would
     * otherwise fill the bar for a moment ([pushScrolledClip]).
     */
    /**
     * Whether a box of this size could end at one of the system's bars at all, so that
     * [intoBars] has something to look at. Asked first by a box that is painted: nearly every
     * window has no bars or the box is a small one, and then its numbers need not become a [Rect].
     */
    internal fun mayReachBars(width: Float, height: Float): Boolean =
        lastSafeArea !== Edges.Zero && hasSystemBars && turnDepth == 0 && width >= BAR_NEIGHBOUR && height >= BAR_NEIGHBOUR

    internal fun intoBars(bounds: Rect, radii: Corners, borders: Edges): Rect {
        val area = lastSafeArea
        if (!mayReachBars(bounds.width, bounds.height)) return bounds
        val clip = currentClip
        val near = 0.5f / scale
        var left = bounds.left
        var top = bounds.top
        var right = bounds.right
        var bottom = bounds.bottom
        var changed = false
        if (area.top > 0f && abs(top - barTop) < near && borders.top == 0f && radii.topLeft == 0f && radii.topRight == 0f && (clip == null || clip.top < barTop - near)) {
            top = 0f
            changed = true
        }
        if (area.bottom > 0f && abs(bottom - barBottom) < near && borders.bottom == 0f && radii.bottomLeft == 0f && radii.bottomRight == 0f && (clip == null || reachesFoot(clip))) {
            bottom = height
            changed = true
        }
        if (area.left > 0f && abs(left - barLeft) < near && borders.left == 0f && radii.topLeft == 0f && radii.bottomLeft == 0f && (clip == null || clip.left < barLeft - near)) {
            left = 0f
            changed = true
        }
        if (area.right > 0f && abs(right - barRight) < near && borders.right == 0f && radii.topRight == 0f && radii.bottomRight == 0f && (clip == null || clip.right > barRight + near)) {
            right = width
            changed = true
        }
        return if (changed) Rect(left, top, right - left, bottom - top) else bounds
    }

    // Whether the place behind a bar at the window's foot is open to what [clip] holds; the clip
    // of scrolled content ends a hair above it (pushScrolledClip).
    private fun reachesFoot(clip: Rect): Boolean = clip.bottom > height - 0.125f / scale

    /**
     * How far down a list with its box at [bounds] shows what it scrolls, where its background
     * reaches down to [filled]: behind the bar at the window's foot, so that nothing is cut off
     * above the system's buttons. It still scrolls as if it ended at the bar, which leaves its
     * last item clear of them. Not behind the keyboard, which covers everything there.
     */
    internal fun scrolledBottom(bounds: Rect, filled: Rect): Float =
        if (filled.bottom > bounds.bottom && filled.bottom == height && roomUnderBar > 0f) height else bounds.bottom

    /**
     * How much more of its rows than its own box holds a list that ends at the bar at the
     * window's foot shows ([scrolledBottom]); lists that build only what is seen build as much.
     */
    internal val roomUnderBar: Float
        get() = if (hasSystemBars && SystemAppearance.keyboardHeight == 0f) lastSafeArea.bottom else 0f

    /**
     * The clip of scrolled content that goes on behind the bar at the window's foot. What is
     * drawn is cut at [bounds]; the clip that is known inside ends a quarter of a pixel
     * earlier, which tells [intoBars] and [replayView] that this is scrolled: rows draw no
     * background into the bar and keep their pictures as they move.
     */
    internal fun pushScrolledClip(bounds: Rect) {
        scene.pushClip(bounds)
        val known = Rect(bounds.x, bounds.y, bounds.width, bounds.height - 0.25f / scale)
        val clip = currentClip?.intersect(known) ?: known
        clips.add(clip)
        currentClip = clip
    }

    /**
     * Lets scrolled content fade out into [ground], the colour behind it, where the system's
     * buttons are: from [BAR_FADE_RISE] above [top], the bar's upper edge, to nothing but
     * [ground] where the buttons' signs begin, a good quarter into the bar. A fade that began
     * at the bar and never closed left half-cut lines to read right at the buttons and a
     * ghost of them behind the signs. Where there are no buttons, only the line that one
     * swipes along, content shows to the edge as it is.
     */
    internal fun fadeUnderBar(ground: Color, x: Float, top: Float, width: Float) {
        if (ground.alpha < 0xFF || !SystemAppearance.barHasButtons) return
        val bar = height - top
        if (bar <= 0f) return
        val rise = min(BAR_FADE_RISE, top)
        val whole = rise + bar
        // Kept: a list draws it in every frame while it scrolls.
        val veil = veil?.takeIf { ground == veilGround && whole == veilHeight } ?: linearGradient(
            90f,
            0f to ground.withAlpha(0f),
            rise / whole to ground.withAlpha(if (rise > 0f) 0.55f else 0f),
            (rise + bar * BAR_FADE_CLOSED) / whole to ground,
            1f to ground,
        ).also { veil = it; veilGround = ground; veilHeight = whole }
        scene.quad(Rect(x, top - rise, width, whole), Corners.Zero, veil)
    }

    /**
     * Lets what a container at [bounds] scrolls fade out into [ground], the colour behind it, over
     * the last [height] of it ([fadeFoot]). [left] is how much of the content is still below: where
     * that is less the fade is no higher, so that it is closed at the foot as long as something is
     * cut there, and shrinks away as the last row comes up instead of going at once.
     */
    internal fun fadeAtFoot(state: ElementState, ground: Color, bounds: Rect, height: Float, left: Float) {
        if (ground.alpha < 0xFF || left <= 0f) return
        val high = min(min(height, left), bounds.height / 2f)
        // Kept: a list draws it in every frame while it scrolls.
        val veil = state.footVeil?.takeIf { ground == state.footGround } ?: linearGradient(
            90f,
            0f to ground.withAlpha(0f),
            0.5f to ground.withAlpha(0.55f),
            1f to ground,
        ).also { state.footVeil = it; state.footGround = ground }
        scene.quad(Rect(bounds.x, bounds.bottom - high, bounds.width, high), Corners.Zero, veil)
    }

    private var veilHeight = 0f
    private var veil: LinearGradient? = null
    private var veilGround = Color.Transparent

    /**
     * Whether a picture kept of a view may be wrong now that the view is ([dx], [dy]) from
     * where it was painted: something in it may have come to a system bar or left it
     * ([intoBars]). What a clip keeps out of the bars, a list's rows above all, never does.
     */
    private fun movedAlongBars(dx: Float, dy: Float, newClip: Boolean): Boolean {
        val area = lastSafeArea
        if (area === Edges.Zero || !hasSystemBars) return false
        if (dx == 0f && dy == 0f && !newClip) return false
        val clip = currentClip ?: return newClip || dy != 0f && area.vertical > 0f || dx != 0f && area.horizontal > 0f
        val near = 0.5f / scale
        if ((dy != 0f || newClip) && area.vertical > 0f && (clip.top < barTop - near || reachesFoot(clip))) return true
        return (dx != 0f || newClip) && area.horizontal > 0f && (clip.left < barLeft - near || clip.right > barRight + near)
    }

    /**
     * Whether what the last frame drew behind the status bar is dark, so that its signs should
     * be light: from the colours in the scene, and where those do not say (a picture, a 3D
     * scene, the wallpaper) or lie in the middle, from [contentIsDark]. `null` if nobody said.
     */
    internal fun isDarkBehindStatusBar(drawn: Color = lookBehindStatusBar()): Boolean? =
        saidBehindStatusBar().let { isDark(drawn, it, seenBehindStatusBar.on(it)) }

    /**
     * What the last frame drew behind the status bar's signs, one colour between those at its two
     * ends; not opaque where the scene does not tell ([Scene.colorAt]) or no bar is there.
     */
    internal fun lookBehindStatusBar(): Color {
        if (barTop <= 0f) return Color.Transparent
        val y = barTop / 2f
        return between(scene.colorAt(width * 0.12f, y), scene.colorAt(width * 0.88f, y))
    }

    /**
     * The colour for a status bar that lies over this window and is to look like it: the one
     * [drawn] there, else the one that was seen there or that the content reported. Not opaque
     * where nobody knows, `null` for a window that does not reach behind the bar.
     */
    internal fun statusBarGround(drawn: Color = lookBehindStatusBar()): Color? = when {
        barTop <= 0f -> null
        drawn.alpha == 0xFF -> drawn
        else -> seenBehindStatusBar.on(saidBehindStatusBar()).color?.takeIf { contentIsPage } ?: contentColor ?: SystemAppearance.windowColor ?: Color.Transparent
    }

    /** [isDarkBehindStatusBar] for the bar with the system's buttons, at the foot or at a side. */
    internal fun isDarkBehindNavigationBar(drawn: Color = lookBehindButtons()): Boolean? =
        saidBehindButtons().let { isDark(drawn, it, seenBehindButtons.on(it)) }

    private fun saidBehindStatusBar(): Boolean? = contentIsDark ?: SystemAppearance.contentIsDark

    private fun saidBehindButtons(): Boolean? = contentIsDarkBehindButtons ?: saidBehindStatusBar()

    /** [lookBehindStatusBar] for the bar with the system's buttons. */
    internal fun lookBehindButtons(): Color {
        val bar = buttonsPlace() ?: return Color.Transparent
        if (bar.height > bar.width) {
            val x = bar.x + bar.width / 2f
            return between(scene.colorAt(x, height * 0.2f), scene.colorAt(x, height * 0.8f))
        }
        val y = height - min(bar.height / 2f, 12f)
        return between(scene.colorAt(width * 0.2f, y), scene.colorAt(width * 0.8f, y))
    }

    // The keyboard is part of the safe area; the bar is at the foot of it, or at a side and
    // nothing but the keyboard is at the foot.
    private fun buttonsPlace(): Rect? = when {
        barBottom + SystemAppearance.keyboardHeight < height - 0.5f -> Rect(0f, barBottom, width, height - barBottom)
        barRight < width -> Rect(barRight, 0f, width - barRight, height)
        barLeft > 0f -> Rect(0f, 0f, barLeft, height)
        else -> null
    }

    /**
     * Where a host is to look at the pixels behind the status bar ([sawBehindStatusBar]), as the
     * last frame [drawn] there does not tell its colour and the content has not said it either;
     * `null` where that is known.
     */
    internal fun unknownBehindStatusBar(drawn: Color = lookBehindStatusBar()): Rect? =
        if (barTop > 0f && seenBehindStatusBar.on(saidBehindStatusBar()).isWanted(drawn)) Rect(0f, 0f, width, barTop) else null

    /** [unknownBehindStatusBar] for the bar with the system's buttons. */
    internal fun unknownBehindButtons(drawn: Color = lookBehindButtons()): Rect? =
        if (seenBehindButtons.on(saidBehindButtons()).isWanted(drawn)) buttonsPlace() else null

    private fun SeenGround.isWanted(drawn: Color): Boolean {
        if (contentIsPage && !tells(drawn)) return true
        see(if (contentIsPage) drawn else null)
        return false
    }

    /** The host saw [color] behind the status bar, or `null` where the window is not opaque; whether that is news. */
    internal fun sawBehindStatusBar(color: Color?): Boolean = seenBehindStatusBar.see(color)

    /** [sawBehindStatusBar] for the bar with the system's buttons. */
    internal fun sawBehindButtons(color: Color?): Boolean = seenBehindButtons.see(color)

    // Text and pictures that shine through a veil this thick change nothing about its signs.
    private fun tells(ground: Color): Boolean = ground.alpha >= NEARLY_OPAQUE

    private fun isDark(ground: Color, said: Boolean?, seen: SeenGround): Boolean? {
        if (!tells(ground)) return if (contentIsPage) seen.isDark ?: said else said
        val light = ground.luminance()
        return when {
            light < DARK_BELOW -> true
            light > LIGHT_ABOVE -> false
            else -> said ?: (light < DARK_OR_LIGHT)
        }
    }

    // Halfway between two colours of the scene, and not opaque where one of them is not known.
    private fun between(first: Color, second: Color): Color = when {
        first == second || !tells(first) -> first
        !tells(second) -> second
        else -> first.mix(second, 0.5f)
    }

    /**
     * What the last frame drew at the window's foot, for a host whose system has a strip under
     * it: a colour that is not opaque where the scene does not tell ([Scene.colorAt]).
     */
    internal fun colorAtFoot(): Color = scene.colorAt(width / 2f, height - 1f)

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

    // How many turned layers are being painted in ([pushTurn]).
    private var turnDepth = 0

    /**
     * Begins a layer of the given [opacity] that is drawn turned by [degrees], clockwise,
     * around ([pivotX], [pivotY]), until [popTurn]. What is painted in it keeps the place its
     * layout gives it, in the scene and for its hitboxes; the scene's layer turns what is
     * drawn, and the hitboxes are told of the turn, so that a pointer finds them where they
     * are drawn ([HitboxList.beginTurn]).
     *
     * The clip changes with it: inside, it is the upright box around what the clip outside
     * leaves, turned back. It is not drawn with, the layer is drawn through the clips around
     * it; it only decides what is left out as out of sight, and errs on the side of painting.
     */
    internal fun pushTurn(opacity: Float, pivotX: Float, pivotY: Float, degrees: Float) {
        scene.pushLayer(opacity, 1f, pivotX, pivotY, degrees)
        val radians = degrees * (PI / 180.0)
        val cos = cos(radians).toFloat()
        val sin = sin(radians).toFloat()
        val outer = currentClip
        hitboxes.beginTurn(pivotX, pivotY, cos, sin, outer)
        // Turned back around the pivot: the same box as turned forth, mirrored, so its size.
        val area = outer ?: bounds
        val cx = area.x + area.width / 2f - pivotX
        val cy = area.y + area.height / 2f - pivotY
        val reachX = (area.width * abs(cos) + area.height * abs(sin)) / 2f
        val reachY = (area.width * abs(sin) + area.height * abs(cos)) / 2f
        val middleX = pivotX + cx * cos + cy * sin
        val middleY = pivotY + cy * cos - cx * sin
        val inner = Rect(middleX - reachX, middleY - reachY, 2f * reachX, 2f * reachY)
        clips.add(inner)
        currentClip = inner
        turnDepth++
        looseAround()
    }

    /** Ends the innermost [pushTurn]. */
    internal fun popTurn() {
        turnDepth--
        clips.removeAt(clips.lastIndex)
        currentClip = if (clips.isEmpty()) null else clips[clips.lastIndex]
        hitboxes.endTurn()
        scene.popLayer()
    }

    /**
     * The views being painted have a turn in their pictures from here on. Such a picture is
     * shown whole or painted anew, never put together around a view inside it that changed
     * ([repaintAround]): where its hitboxes lie in a turn is kept for the whole of it only.
     */
    private fun looseAround() {
        var view = currentView
        while (view != null) {
            view.pictureLoose = true
            view = view.outer
        }
    }

    /** Whether a turned layer is being painted in. */
    internal val isTurned: Boolean get() = turnDepth > 0

    internal fun pushHitbox(id: ElementId, x: Float, y: Float, width: Float, height: Float, element: Div) {
        currentHitbox = hitboxes.add(id, element, x, y, width, height, currentClip, currentHitbox, clips.size)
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
     * not animate in when they first appear. A target that changes again within 50 ms of its
     * last change is taken at once, so that a value driven continuously (a progress bar that
     * follows a dragged slider) keeps up instead of trailing behind.
     */
    fun animate(
        id: ElementId,
        key: Any,
        target: Float,
        durationMillis: Int = 150,
        easing: Easing = Easing.EaseOut,
    ): Float = animate(id, key, target, durationMillis, easing, from = target)

    /**
     * Like [animate], but the first call for a given [id] and [key] starts at [from] and moves
     * towards [target] from there, so that an element glides in when it appears.
     */
    fun animate(
        id: ElementId,
        key: Any,
        target: Float,
        durationMillis: Int = 150,
        easing: Easing = Easing.EaseOut,
        from: Float,
    ): Float {
        val animation = state(id).slot(key) { Animation(from) }
        if (animation.to != target) {
            val follow = durationMillis > 0 && animation.glidedAtNanos != Long.MIN_VALUE &&
                frameTimeNanos - animation.glidedAtNanos < FOLLOW_NANOS
            // A change without a glide is the caller moving the value itself (a finger that
            // drags a panel); the glide that follows it, when the finger lifts, stays a glide.
            animation.glidedAtNanos = if (durationMillis > 0) frameTimeNanos else Long.MIN_VALUE
            animation.from = if (follow) target else animation.value
            animation.to = target
            animation.startNanos = frameTimeNanos
            if (follow) animation.value = target
        }
        if (animation.value != animation.to) {
            val elapsed = (frameTimeNanos - animation.startNanos) / 1_000_000f
            val t = if (durationMillis <= 0) 1f else (elapsed / durationMillis).coerceIn(0f, 1f)
            animation.value =
                if (t >= 1f) animation.to
                else animation.from + (animation.to - animation.from) * easing.transform(t)
            if (animation.value != animation.to) requestAnimationFrame()
        }
        // A spring that moved it before starts over from here, and from rest.
        animation.spring?.rest(animation.value, frameTimeNanos)
        animation.held = false
        return animation.value
    }

    /**
     * Moves a value to [target] on [spring] and returns where it is in this frame. Where a
     * finger has the value ([held]) it is at [target] at once; when the finger lets go, it goes
     * on at [velocity], in the value's units a second. A target that changes while the value is
     * on its way keeps the value's own speed, whatever [velocity] says: that is the finger's,
     * and counts once.
     *
     * The first call for a given [id] and [key] starts at [from]. When the system asks for no
     * motion at all ([MotionPreference.None]), the value is at its target at once.
     */
    fun animate(
        id: ElementId,
        key: Any,
        target: Float,
        spring: Spring,
        held: Boolean = false,
        velocity: Float = 0f,
        from: Float = target,
    ): Float {
        val animation = state(id).slot(key) { Animation(from) }
        val glide = animation.spring ?: SpringGlide(animation.value).also { animation.spring = it }
        if (held || SystemAppearance.motion == MotionPreference.None) {
            glide.rest(target, frameTimeNanos)
        } else {
            if (glide.target != target || (animation.held && glide.value != target)) {
                val since = movingSince(glide)
                glide.step(since)
                glide.go(target, spring, if (animation.held) velocity else glide.speed, since)
            }
            glide.step(frameTimeNanos)
            if (glide.moving) requestAnimationFrame()
        }
        animation.held = held
        animation.value = glide.value
        animation.from = glide.value
        animation.to = glide.target
        return glide.value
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
        // What an update block reads of the child it updates is no input of the owner's render.
        if (entity !== view.view && entity !== updating) view.dependOn(entity)
    }

    /**
     * The view that the view whose elements are being built owns under [key] (see
     * `child(key, create, update)`), made by [create] if it has none of [type] yet, after
     * [update] handed it its data. `null` if no view of this window is being built.
     */
    internal fun <V : View> keyedChild(key: Any, type: KClass<V>, create: () -> V, update: (V) -> Unit): V? {
        val owner = currentView?.view ?: return null
        val found = owner.keyedChild(key)
        @Suppress("UNCHECKED_CAST")
        val view = if (found != null && type.isInstance(found)) found as V else create()
        val probe = checking
        if (probe != null && view !== found) {
            // A second render for the stale-read check keeps nothing. A key that is new now
            // is a difference anyway, which comparing the elements finds.
            view.release()
            return view
        }
        if (probe == null && view !== found) owner.adopt(key, view)
        val before = view.version
        val outer = updating
        updating = view
        try {
            update(view)
        } finally {
            updating = outer
        }
        if (probe != null && view.version !== before) probe.changed(view, key)
        return view
    }

    /**
     * Renders every view that was reused in this frame a second time and reports those whose
     * elements differ from the ones kept, see [Kpui.staleReadCheck].
     */
    private fun checkStaleReads(report: (StaleRead) -> Unit) {
        // Every cache in the map is shown; those that did not render in this frame were reused,
        // whether they were visited or not.
        val reused = ArrayList<ViewCache>()
        for (cache in viewCaches.values) {
            if (cache.renderedFrame != frame && cache.ready && !cache.staleReported && cache.view.cacheable) {
                reused.add(cache)
            }
        }
        for (cache in reused) {
            val kept = cache.content ?: continue
            // State that changed on another thread since the frame looked asked for a frame;
            // that the view shows the old value until then is no stale read.
            if (!cache.isCurrent()) continue
            val probe = StaleReadProbe(cache.view)
            enterView(cache)
            checking = probe
            inherited = cache.inherited
            val again = try {
                cache.view.render()
            } catch (e: Exception) {
                probe.threw(e)
                null
            } finally {
                checking = null
                inherited = null
                enterView(null)
            }
            if (!cache.isCurrent()) continue
            val stale = probe.found ?: (if (again != null) probe.compare(kept, again) else null) ?: continue
            cache.staleReported = true
            report(stale)
        }
    }

    /**
     * The cache of [view] as a child of the current element while the elements in it still
     * stand: neither the view nor anything it read changed since it rendered. `null` means the
     * view has to render. Call it before pushing the view's id.
     */
    internal fun keptView(view: View): ViewCache? {
        // A view without a cache anywhere is new, which is every view of a first frame.
        var cache = view.cache ?: return renders("it is new")
        if (cache.window !== this || !sameId(cache.parentId, currentId)) {
            // The view is shown a second time, here or in another window.
            cache = viewCaches[ElementId(currentId, view)] ?: return renders("it is new here")
            // Its elements know what was around them, for keys and focus to go outwards.
            if (!sameId(cache.parentId, currentId)) return renders("it moved with an element around it")
        }
        // Used in this frame already: the view is shown twice under the same element. The two
        // share an id but need elements and layout nodes of their own, so the second one renders.
        // A mark can reach only one of them, so the view around them is always laid out in full.
        if (cache.lastFrame == frame) {
            currentView?.showsTwice = true
            return renders("it is shown twice here")
        }
        if (cache.view !== view) return renders("it is new")
        if (cache.epoch != epoch) return renders("everything renders again (refresh, scale, font size)")
        if (!cache.isCurrent()) return renders(cache.whyNotCurrent())
        // Its `render` may have read a value that is different here now.
        if (!sameValues(cache.inherited, inherited)) return renders("an inherited value around it changed")
        return cache
    }

    /**
     * Whether [cache] was rendered or taken in earlier in this frame and is still what its view
     * shows: then an element that is laid out once more has its layout already.
     */
    internal fun laidOutInThisFrame(cache: ViewCache): Boolean =
        cache.lastFrame == frame && cache.registered && cache.window === this && cache.isCurrent()

    /**
     * Lists [cache], which is laid out a second time in this frame ([laidOutInThisFrame]), among
     * the views of the one around it once more: after those placed before it, which is the
     * order they paint in and the picture is taken apart by. A list measures its rows in
     * another order than it places them in.
     */
    internal fun takeInAgain(cache: ViewCache) {
        val outer = currentView ?: return
        if (partialWalk) takeIn(cache) else outer.addChild(cache)
    }

    /** `null` for [keptView], saying why to the inspector if it is on. */
    private fun renders(why: String): ViewCache? {
        inspector?.renderReason = why
        return null
    }

    /**
     * Whether the layout nodes in [cache] can be used as they are: the view is current (which
     * [keptView] found), nothing only the window knows about changed in it, and no mark leads
     * into it, so nothing inside it changed either. Then nothing in it is visited; the cache
     * only takes its place in the view around it. If not, the kept elements are laid out again,
     * between [beginViewLayout] and [endView].
     */
    internal fun reuseView(cache: ViewCache): Boolean {
        if (!sameTextStyle(cache.textStyle, textStyle)) return layOutAgain(cache, "the text style around it changed")
        if (cache.stale) return layOutAgain(cache, "hover, focus, scrolling or time changed in it")
        if (cache.pathDirty) return layOutAgain(cache, "a view inside it changed")
        cache.lastFrame = frame
        takeIn(cache)
        return true
    }

    /** Lists [cache] among the views embedded in the one whose elements are being laid out. */
    private fun takeIn(cache: ViewCache) {
        val outer = currentView ?: return
        // On a marked way through a view, what is not visited stays listed where it was, and
        // so does what is: only a full layout lists the embedded views anew. What is visited
        // paints again; the rest of the picture is copied around it.
        if (partialWalk && outer.holds(cache)) {
            outer.addDirtySlot(cache.slot)
            return
        }
        // Listed anew on a marked way: the slots no longer follow the picture.
        if (partialWalk) outer.canRepaintAround = false
        outer.addChild(cache)
    }

    /** `false` for [reuseView], telling the inspector if it is on. */
    private fun layOutAgain(cache: ViewCache, why: String): Boolean {
        inspector?.laidOut(cache.view, why)
        return false
    }

    /** For the inspector: a box that is painted, with the view it belongs to. */
    internal fun inspectBox(id: ElementId?, bounds: Rect, label: String) {
        val inspecting = inspector ?: return
        if (!inspecting.recording) return
        val view = currentView?.view
        inspecting.boxes.add(Inspector.Box(id, bounds, label, view?.let { it::class.simpleName }))
    }

    /**
     * Starts laying out the elements [cache] keeps; everything up to [endView] is attributed to
     * it. If only a view inside it changed (it is not stale and inherits the same text style),
     * its elements are visited only where the marks lead, see [partialWalk].
     */
    internal fun beginViewLayout(cache: ViewCache) {
        val partial = !cache.stale && !cache.showsTwice && sameTextStyle(cache.textStyle, textStyle)
        cache.dirtyCount = 0
        if (partial) {
            cache.pathDirty = false
            // The picture stays to be copied from; it is no longer one that can be shown as it is.
            cache.canRepaintAround = cache.painted
            cache.painted = false
        } else {
            cache.canRepaintAround = false
            cache.beginLayout(frame)
            cache.textStyle = textStyle
        }
        cache.lastFrame = frame
        takeIn(cache)
        cache.outer = currentView
        cache.outerPartial = partialWalk
        partialWalk = partial
        enterView(cache)
    }

    private fun sameId(kept: ElementId?, current: ElementId?): Boolean {
        if (kept === current || (kept === matchedKept && current === matchedCurrent)) return true
        if (kept != current) return false
        if (kept != null && current != null && !kept.isPlacedAs(current)) return false
        matchedKept = kept
        matchedCurrent = current
        return true
    }

    private fun sameValues(kept: InheritedValues?, current: InheritedValues?): Boolean {
        if (kept === current || (kept === matchedKeptValues && current === matchedCurrentValues)) return true
        if (!sameInherited(kept, current)) return false
        matchedKeptValues = kept
        matchedCurrentValues = current
        return true
    }

    private fun sameTextStyle(kept: TextStyle, current: TextStyle): Boolean {
        if (kept === current || (kept === matchedKeptStyle && current === matchedCurrentStyle)) return true
        if (kept != current) return false
        matchedKeptStyle = kept
        matchedCurrentStyle = current
        return true
    }

    /**
     * Starts a new cache for [view], shown by [element]; everything up to [endView] is
     * attributed to it.
     */
    internal fun beginView(id: ElementId, view: View, element: ViewElement): ViewCache {
        val cache = ViewCache(this, view, id, epoch, textStyle)
        cache.inherited = inherited
        cache.element = element
        // The entities of the cache this replaces are released at the end of the frame, after
        // the new one took hold of them, so they do not lose and regain the window in between.
        val replaced = viewCaches.put(id, cache)
        if (replaced != null) {
            // Most of the text in the elements that go is in those that come as well.
            replaced.content?.keepText(text)
            replaced.registered = false
            replacedCaches.add(replaced)
            // One used earlier in this frame still paints what it was used for, so its buffers
            // stay with it.
            if (replaced.lastFrame != frame) cache.takeBuffersOf(replaced)
        }
        val other = view.cache
        if (other != null && other !== replaced && other.registered && other.window === this) {
            // A second place in this window: a change of the view has to find both.
            multiShown.add(view)
        }
        view.cache = cache
        view.retainedBy(this)
        cache.lastFrame = frame
        cache.renderedFrame = frame
        cache.fullFrame = frame
        if (!view.cacheable) uncachedCaches.add(cache)
        val outer = currentView
        if (outer != null) {
            // On a marked way, the view that rendered again takes the place of its old cache.
            if (partialWalk && replaced != null && outer.holds(replaced)) {
                outer.replaceChild(replaced, cache)
                outer.addDirtySlot(cache.slot)
            } else {
                if (partialWalk) outer.canRepaintAround = false
                outer.addChild(cache)
            }
        }
        cache.outer = outer
        cache.outerPartial = partialWalk
        partialWalk = false
        enterView(cache)
        return cache
    }

    internal fun endView(cache: ViewCache) {
        cache.endLayout(goneCaches)
        partialWalk = cache.outerPartial
        enterView(cache.outer)
        // Not kept: the outer cache is replaced sooner or later, and this would hold on to it.
        cache.outer = null
    }

    /** Whether the box of [node] at ([x], [y]) lies outside the current clip (or the window). */
    private fun outsideClip(node: LayoutNode?, x: Float, y: Float): Boolean {
        if (node == null) return false
        val area = currentClip ?: bounds
        return y > area.bottom || y + node.height < area.top || x > area.right || x + node.width < area.left
    }

    /**
     * Whether nothing of [area] can be seen where painting is now: it lies outside the clip, or
     * outside the window. An element that moves by itself asks this before it asks for its
     * next frame, and calls [paintAgainWithTheNextFrame] instead while it is `true`.
     */
    internal fun outOfSight(area: Rect): Boolean {
        val seen = currentClip ?: bounds
        return area.y >= seen.bottom || area.bottom <= seen.y || area.x >= seen.right || area.right <= seen.x
    }

    /**
     * Has the view that is being painted paint its elements again in the next frame, without
     * asking for that frame: whenever something else brings one (a scroll, above all), the
     * element is asked again and can see whether it came into sight. Until then it costs nothing.
     */
    internal fun paintAgainWithTheNextFrame() {
        currentView?.let { markStale(it) }
    }

    internal fun beginViewPaint(cache: ViewCache) {
        // Its canvases say again when they want the next frame.
        cache.wakeNanos = 0L
        cache.pictureMap?.newPicture()
        cache.pictureLoose = false
        cache.dirtyCount = 0
        cache.canRepaintAround = false
        cache.outer = currentView
        cache.opStart = scene.size
        cache.floatStart = scene.floatCount
        cache.intStart = scene.intCount
        cache.objectStart = scene.objectCount
        cache.hitboxStart = hitboxes.size
        cache.turnStart = hitboxes.turnCount
        cache.deferredStart = deferred.size
        cache.clipDepth = clips.size
        cache.painted = false
        cache.paintTransformDepth = paintDepth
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
        // A view paints all of its elements wherever it lies; replayView leaves out a kept one
        // outside the clip. A picture taken while views outside painted their elements holds
        // what nobody sees, and repaintAround would copy it on and on: it is not used for that.
        if (outer != null && !outer.pictureLoose && outsideClip(cache.node, x, y)) outer.pictureLoose = true

        if (hitboxes.size > cache.hitboxStart || cache.hitboxes != null) {
            val boxes = cache.hitboxes ?: HitboxList().also { cache.hitboxes = it }
            boxes.assign(hitboxes, cache.hitboxStart, cache.clipDepth, cache.turnStart)
        }
        cache.hitboxX = x
        cache.hitboxY = y
        cache.clip = currentClip
        keepPopovers(cache, x, y)
        cache.paintedPass = cache.node?.layoutPass ?: 0
        cache.painted = true
    }

    /** Keeps the popovers the view deferred while it painted, to defer them again in [replayView]. */
    private fun keepPopovers(cache: ViewCache, x: Float, y: Float) {
        if (deferred.size == cache.deferredStart && cache.popovers == null) return
        val kept = cache.popovers ?: ArrayList<KeptPopover>().also { cache.popovers = it }
        kept.clear()
        val viewClip = currentClip
        for (i in cache.deferredStart until deferred.size) {
            val entry = deferred[i]
            val anchor = entry.anchor
            val absolute = entry.popover.at != null
            val clip = entry.clip
            kept.add(
                KeptPopover(
                    popover = entry.popover,
                    anchor = if (absolute) anchor else Rect(anchor.x - x, anchor.y - y, anchor.width, anchor.height),
                    absolute = absolute,
                    parentInView = if (entry.parentHitbox >= cache.hitboxStart) entry.parentHitbox - cache.hitboxStart else -1,
                    ownClip = if (clip == null || clip == viewClip) null else Rect(clip.x - x, clip.y - y, clip.width, clip.height),
                ),
            )
        }
    }

    // What `ViewElement.paint` notes before a view paints, to record afterwards where its part of
    // the picture of the view around it lies; and the view whose picture is being taken.
    internal val paintingView: ViewCache? get() = currentView
    internal val hitboxCount: Int get() = hitboxes.size
    internal val clipCount: Int get() = clips.size
    internal val clipRect: Rect? get() = currentClip

    /**
     * Records in the picture map of [outer] where the view at [slot] put its part of the
     * picture: from the given counts of the scene and the hitbox list to the present ones,
     * painted from [origin] under [clip], with [clipCount] clips around it.
     */
    internal fun recordSlot(
        outer: ViewCache, slot: Int,
        ops: Int, floats: Int, ints: Int, objects: Int, boxes: Int,
        clip: Rect?, clipCount: Int, originX: Float, originY: Float,
    ) {
        val map = outer.pictureMap ?: PictureMap().also { outer.pictureMap = it }
        val s = scene
        map.record(
            slot, clipCount - outer.clipDepth, clip, originX, originY,
            ops - outer.opStart, s.size - outer.opStart,
            floats - outer.floatStart, s.floatCount - outer.floatStart,
            ints - outer.intStart, s.intCount - outer.intStart,
            objects - outer.objectStart, s.objectCount - outer.objectStart,
            boxes - outer.hitboxStart, hitboxes.size - outer.hitboxStart,
        )
    }

    // Scratch memory of repaintAround, one for each depth: a view repainted around may itself be
    // repainted around a view inside it while the call for the view around it still needs its
    // own ranges and segments (a video's controls inside the viewer inside the gallery, G3).
    private val repaintScratch = ArrayList<RepaintScratch>()
    private var repaintDepth = 0

    /**
     * What one [repaintAround] keeps while it works: the old ranges of the slots it repaints,
     * the changes of their lengths, and how hitbox indices of the old picture map to the new one.
     */
    private class RepaintScratch {
        var oldRanges = IntArray(0)
        val lengthChange = IntArray(PictureMap.KINDS)
        var segmentStarts = IntArray(0)
        var segmentShifts = IntArray(0)
        var segmentCount = 0
        var segmentBase = 0
        val newHitboxIndex = HitboxList.IndexMap { old ->
            var shift = 0
            for (i in segmentCount - 1 downTo 0) {
                if (old >= segmentStarts[i]) {
                    shift = segmentShifts[i]
                    break
                }
            }
            segmentBase + old + shift
        }
    }

    /**
     * Paints [cache], whose box is at ([x], [y]), from its last picture where only views inside
     * it changed: those paint again, in the places and with the clips and hitboxes around them
     * that they had, and the parts of the picture between them are copied as they are. The
     * views in between are not visited at all, which is what makes one changed row of a long
     * list cost about what the row costs. Returns `false` if the picture cannot be reused this
     * way (it moved, its geometry changed, a changed view is not in it); the caller then
     * paints the elements.
     */
    internal fun repaintAround(cache: ViewCache, x: Float, y: Float): Boolean {
        val scratch = if (repaintDepth < repaintScratch.size) {
            repaintScratch[repaintDepth]
        } else {
            RepaintScratch().also { repaintScratch.add(it) }
        }
        repaintDepth++
        try {
            return repaintAround(cache, x, y, scratch)
        } finally {
            repaintDepth--
        }
    }

    private fun repaintAround(cache: ViewCache, x: Float, y: Float, s: RepaintScratch): Boolean {
        val count = cache.dirtyCount
        if (barsMoved) return false
        if (!cache.canRepaintAround || count == 0 || cache.pictureLoose) return false
        // The inspector learns where boxes are from their paint, as in replayView.
        if (inspector != null) return false
        // Popovers deferred by the views in between would have to be deferred again from the
        // copied part; the few views that have open ones paint in full instead.
        if (!cache.popovers.isNullOrEmpty()) return false
        val map = cache.pictureMap ?: return false
        if (!map.inOrder) return false
        val children = cache.children ?: return false
        if (cache.paintedPass != cache.node?.layoutPass) return false
        if (x != cache.opsX || y != cache.opsY || x != cache.hitboxX || y != cache.hitboxY) return false
        val clip = currentClip
        if (clip != cache.opsClip || clip != cache.clip || clips.size != cache.clipDepth) return false
        val oldOps = cache.ops ?: Scene()
        val oldBoxes = cache.hitboxes ?: HitboxList()

        // In the order of the picture, each once; and where each was, before anything moves.
        val slots = cache.dirtySlots ?: return false
        slots.sort(0, count)
        var unique = 0
        for (i in 0 until count) if (unique == 0 || slots[unique - 1] != slots[i]) slots[unique++] = slots[i]
        if (s.oldRanges.size < unique * 2 * PictureMap.KINDS) s.oldRanges = IntArray(unique * 2 * PictureMap.KINDS)
        for (i in 0 until unique) {
            val slot = slots[i]
            if (slot >= cache.childCount || !map.isRecorded(slot)) return false
            // A clip of this view's own around the view was recorded as what the clips around
            // this view left of it. Once the picture has moved under those, that is not known.
            if (map.depth(slot) > 0 && map.movedSince(slot)) return false
            val child = children[slot] ?: return false
            if (child.element == null) return false
            for (kind in 0 until PictureMap.KINDS) {
                s.oldRanges[(i * PictureMap.KINDS + kind) * 2] = map.start(slot, kind)
                s.oldRanges[(i * PictureMap.KINDS + kind) * 2 + 1] = map.end(slot, kind)
            }
            // The hitbox the view's own ones hang from is found through the first of them.
            if (s.oldRanges[(i * PictureMap.KINDS + PictureMap.HITBOXES) * 2] >=
                s.oldRanges[(i * PictureMap.KINDS + PictureMap.HITBOXES) * 2 + 1]
            ) {
                return false
            }
        }

        val outerParent = currentHitbox
        cache.outer = currentView
        cache.opStart = scene.size
        cache.floatStart = scene.floatCount
        cache.intStart = scene.intCount
        cache.objectStart = scene.objectCount
        cache.hitboxStart = hitboxes.size
        cache.turnStart = hitboxes.turnCount
        cache.deferredStart = deferred.size
        // What was left out of the picture stays left out; nothing moved.
        enterView(cache)
        if (s.segmentStarts.size < unique + 1) {
            s.segmentStarts = IntArray(unique + 1)
            s.segmentShifts = IntArray(unique + 1)
        }
        s.segmentCount = 0
        s.segmentBase = cache.hitboxStart
        var op = 0
        var float = 0
        var int = 0
        var obj = 0
        var box = 0
        var boxShift = 0
        // Whether a view that painted again added more or fewer hitboxes than before; until one
        // does, an index into the old picture is one into the new one, plus where it begins.
        var boxesMoved = false
        var complete = false
        try {
            for (i in 0 until unique) {
                val slot = slots[i]
                val at = i * PictureMap.KINDS * 2
                // The part of the picture before this view.
                scene.appendRange(
                    oldOps,
                    op, s.oldRanges[at + PictureMap.OPS * 2],
                    float, s.oldRanges[at + PictureMap.FLOATS * 2],
                    int, s.oldRanges[at + PictureMap.INTS * 2],
                    obj, s.oldRanges[at + PictureMap.OBJECTS * 2],
                )
                val boxStart = s.oldRanges[at + PictureMap.HITBOXES * 2]
                s.segmentStarts[s.segmentCount] = box
                s.segmentShifts[s.segmentCount] = boxShift
                s.segmentCount++
                hitboxes.appendRange(oldBoxes, box, boxStart, outerParent, clips.size, s.segmentBase, boxesMoved, s.newHitboxIndex)

                // The view itself, with what was around it when it painted last.
                val newOps = scene.size
                val newFloats = scene.floatCount
                val newInts = scene.intCount
                val newObjects = scene.objectCount
                val newBoxes = hitboxes.size
                val parent = oldBoxes.parents[boxStart]
                val savedHitbox = currentHitbox
                val savedClip = currentClip
                currentHitbox = if (parent < 0) outerParent else s.newHitboxIndex.map(parent)
                val depth = map.depth(slot)
                val childClip = map.clip(slot)
                for (d in 0 until depth) clips.add(childClip ?: Rect.Zero)
                if (depth > 0) currentClip = childClip
                try {
                    children[slot]!!.element!!.paint(Point(map.originX(slot), map.originY(slot)), this)
                } finally {
                    for (d in 0 until depth) clips.removeAt(clips.lastIndex)
                    currentClip = savedClip
                    currentHitbox = savedHitbox
                }
                s.lengthChange[PictureMap.OPS] = (scene.size - newOps) - (s.oldRanges[at + 1] - s.oldRanges[at])
                s.lengthChange[PictureMap.FLOATS] = (scene.floatCount - newFloats) - (s.oldRanges[at + 3] - s.oldRanges[at + 2])
                s.lengthChange[PictureMap.INTS] = (scene.intCount - newInts) - (s.oldRanges[at + 5] - s.oldRanges[at + 4])
                s.lengthChange[PictureMap.OBJECTS] = (scene.objectCount - newObjects) - (s.oldRanges[at + 7] - s.oldRanges[at + 6])
                val boxChange = (hitboxes.size - newBoxes) - (s.oldRanges[at + 9] - s.oldRanges[at + 8])
                s.lengthChange[PictureMap.HITBOXES] = boxChange
                map.shiftAfter(slot, s.lengthChange)
                boxShift += boxChange
                if (boxChange != 0) boxesMoved = true

                op = s.oldRanges[at + PictureMap.OPS * 2 + 1]
                float = s.oldRanges[at + PictureMap.FLOATS * 2 + 1]
                int = s.oldRanges[at + PictureMap.INTS * 2 + 1]
                obj = s.oldRanges[at + PictureMap.OBJECTS * 2 + 1]
                box = s.oldRanges[at + PictureMap.HITBOXES * 2 + 1]
            }
            // The part after the last one.
            scene.appendRange(oldOps, op, oldOps.size, float, oldOps.floatCount, int, oldOps.intCount, obj, oldOps.objectCount)
            s.segmentStarts[s.segmentCount] = box
            s.segmentShifts[s.segmentCount] = boxShift
            s.segmentCount++
            hitboxes.appendRange(oldBoxes, box, oldBoxes.size, outerParent, clips.size, s.segmentBase, boxesMoved, s.newHitboxIndex)
            complete = true
        } finally {
            s.segmentCount = 0
            cache.dirtyCount = 0
            cache.canRepaintAround = false
            endViewPaint(cache, x, y, complete)
            // A picture that threw part-way is gone; the next frame paints the view in full.
            if (!complete) cache.painted = false
        }
        return true
    }

    /**
     * Whether the last [replayView] that returned `true` left the view out of the scene, as
     * lying outside the clip. Read right after it, before anything else paints.
     */
    internal var replayedOutOfSight = false

    /**
     * Paints a reused view from its cache, with its box now at ([x], [y]). Returns `false` if
     * the cache cannot stand in for painting the elements; the caller then paints them.
     */
    internal fun replayView(cache: ViewCache, x: Float, y: Float): Boolean {
        // The inspector learns where boxes are from their paint.
        if (inspector != null) return false
        if (barsMoved || !cache.painted || cache.paintedPass != cache.node?.layoutPass) return false
        val opsDx = x - cache.opsX
        val opsDy = y - cache.opsY
        val boxDx = x - cache.hitboxX
        val boxDy = y - cache.hitboxY
        // Elements snap their edges to device pixels one by one. Moving what they drew gives
        // the same pixels only if it moves by whole pixels.
        if (!wholePixels(opsDx) || !wholePixels(opsDy) || !wholePixels(boxDx) || !wholePixels(boxDy)) return false
        val clip = currentClip
        if (movedAlongBars(opsDx, opsDy, clip != cache.clip)) return false
        val boxes = cache.hitboxes
        val boxesMoved = boxDx != 0f || boxDy != 0f || clip != cache.clip
        // What a clip of the view's own leaves visible of a hitbox cannot be worked out here.
        if (boxesMoved && boxes != null && boxes.hasOwnClips) return false
        val popovers = cache.popovers
        if (boxesMoved && popovers != null && popovers.any { it.ownClip != null }) return false
        // Where a popover hangs from something turned is worked out as it is painted.
        if (turnDepth > 0 && !popovers.isNullOrEmpty()) return false
        if (boxes != null && boxes.turnCount > 0) looseAround()

        // What lies outside the clip draws nothing, so it does not go into the scene at all.
        val visible = cache.drawsInto(clip ?: bounds, opsDx, opsDy)
        // A picture that lacks views which were outside the clip cannot be shown anywhere else:
        // the elements paint, and each view inside is looked at on its own.
        if (visible && cache.partial && (opsDx != 0f || opsDy != 0f || clip != cache.opsClip)) return false
        val capturing = currentView
        if (visible) {
            if (opsDx != 0f || opsDy != 0f) {
                cache.translateOps(opsDx, opsDy, scale)
                // The views in the picture moved with it: one of them that changes later is
                // painted into it from where it is then (repaintAround).
                cache.pictureMap?.moved(opsDx, opsDy)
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

        val firstBox = hitboxes.size
        if (boxes != null) {
            if (boxesMoved) {
                boxes.move(boxDx, boxDy, clip)
                cache.hitboxX = x
                cache.hitboxY = y
                cache.clip = clip
            }
            hitboxes.append(boxes, currentHitbox, clips.size)
        }
        if (popovers != null) {
            for (kept in popovers) {
                val a = kept.anchor
                val anchor = if (kept.absolute) a else Rect(x + a.x, y + a.y, a.width, a.height)
                val own = kept.ownClip
                val anchorClip = if (own == null) clip else Rect(x + own.x, y + own.y, own.width, own.height)
                val parent = if (kept.parentInView >= 0 && boxes != null) firstBox + kept.parentInView else currentHitbox
                deferred.add(DeferredPopover(kept.popover, anchor, parent, anchorClip))
            }
        }
        replayedOutOfSight = !visible
        return true
    }

    private fun wholePixels(distance: Float): Boolean {
        if (distance == 0f) return true
        val pixels = distance * scale
        return abs(pixels - pixels.roundToInt()) < 0.001f
    }

    /**
     * Forgets the views that left the window in this frame: those whose view rendered again,
     * those that a full layout of the view around them left out, and what was inside either
     * that no other view took in. Views that were merely not visited stay; nothing is asked of
     * the caches that nothing changed in.
     */
    private fun dropUnusedViews() {
        for (i in replacedCaches.indices) {
            val replaced = replacedCaches[i]
            replaced.release()
            replaced.forEachOwnChild { dropTree(it) }
        }
        replacedCaches.clear()
        for (i in goneCaches.indices) {
            val gone = goneCaches[i]
            // Taken in again since, by the view it was in or by another one.
            if (gone.parentCache?.holds(gone) == true) continue
            dropTree(gone)
        }
        goneCaches.clear()
        enterView(null)
        hasUncachedViews = uncachedCaches.isNotEmpty()
    }

    /** Forgets [cache] and the views inside it that still count it as their place. */
    private fun dropTree(cache: ViewCache) {
        if (!cache.registered) return
        cache.registered = false
        if (viewCaches[cache.id] === cache) viewCaches.remove(cache.id)
        cache.release()
        cache.forEachOwnChild { dropTree(it) }
    }

    /**
     * Drops element state that no element uses any more. State that was not asked for in the
     * last two frames goes, unless the view whose elements used it was not laid out in full
     * since: its elements were not visited, but they are still there. State inside a hidden
     * element that is still shown stays too ([keepStatesInside]).
     */
    private fun dropUnusedStates() {
        val entries = states.entries.iterator()
        while (entries.hasNext()) {
            val entry = entries.next()
            val state = entry.value
            if (isInUse(state)) continue
            if (statesHolders > 0 && heldInside(state.id ?: entry.key)) {
                // Only the state waits there, not the view whose elements used it last: that
                // one was dropped with all its elements, and a state that named it would keep
                // them for as long as the hidden element lives (a launcher's closed drawer kept
                // a copy of its pages for every return to the home screen).
                val owner = state.owner as ViewCache?
                if (owner != null && !owner.registered) state.owner = null
                continue
            }
            entries.remove()
            if (state.holdsInside) statesHolders--
            state.drop()
        }
    }

    /** How many element states still name a view the window dropped; none after a frame, for tests. */
    internal fun statesOfDroppedViews(): Int {
        var count = 0
        for (state in states.values) if ((state.owner as ViewCache?)?.registered == false) count++
        return count
    }

    private fun isInUse(state: ElementState): Boolean {
        if (state.lastFrame >= frame - 1) return true
        val owner = state.owner as ViewCache?
        return owner != null && owner.registered && owner.fullFrame <= state.lastFrame
    }

    /** The number of the frame being drawn, or of the last one. */
    internal val frameNumber: Long get() = frame

    /**
     * Whether what an element with [state] painted in the frame [painted] is still what the
     * window shows: it was the last frame, or the view around the element was only drawn again
     * from what it kept since.
     */
    internal fun stillShows(state: ElementState, painted: Long): Boolean {
        if (isDisposed) return false
        if (painted >= frame - 1) return true
        val owner = state.owner as ViewCache?
        return owner != null && owner.registered && owner.fullFrame <= painted
    }

    // Whether a hidden element around [id] that is still in use holds its state. One that went
    // in this same pass is no longer in the map, so what it held goes with it.
    private fun heldInside(id: ElementId): Boolean {
        var outer = id.parent
        while (outer != null) {
            val state = states[outer]
            if (state != null && state.holdsInside && isInUse(state)) return true
            outer = outer.parent
        }
        return false
    }

    // -----------------------------------------------------------------------------------------
    // Focus
    // -----------------------------------------------------------------------------------------

    /** Focuses [id], shows that it has focus and scrolls it into view. */
    fun focus(id: ElementId) {
        setFocus(id, visible = true)
        revealFocused()
    }

    /** Takes the focus from the element that has it. */
    fun blur() {
        val left = focused ?: return
        // A popover beside the element (a field's "Paste", a completion) goes with it as a rule,
        // and must not give the focus back then.
        for (open in openPopovers) if (!isInside(left, open.id)) open.restoreFocus = null
        setFocus(null, visible = false)
    }

    /**
     * Whether the element with [id] in the frame painted last is the one [handle] was given to:
     * focus can go to it, and it is not another element that came to the same place since.
     */
    internal fun tracksFocus(id: ElementId, handle: FocusHandle): Boolean = elementOf(id)?.focusHandle === handle

    /** Whether focus is on [id] or on an element inside it. */
    internal fun isFocusWithin(id: ElementId): Boolean {
        val current = focused ?: return false
        return isInside(current, id)
    }

    /**
     * Scrolls the focused element into view, or what it last asked to have in view (a text
     * input's caret), see [scrollIntoView]. The window does it itself when focus moves by Tab or
     * [focus], and when it gets smaller or [SystemAppearance.safeArea] grows, as when a soft
     * keyboard opens; a host calls it when room for the UI shrank in another way.
     */
    fun revealFocused() {
        val id = focused ?: return
        scrollIntoView(id, focusRevealRect)
    }

    /**
     * After a frame: focus cannot stay on an element that is gone. One that code holds by a
     * [FocusHandle] may only have moved, to another id (another key, another parent): focus
     * goes with the handle then, as in GPUI, where the handle is what has focus.
     */
    private fun keepFocusOnWhatIsShown() {
        val id = focused
        if (id == null) {
            focusedHandle = null
            return
        }
        val index = hitboxes.indexOf(id)
        if (index >= 0 && !hitboxes.isInert(index)) {
            // An equal id, but one that knows the elements around it now, if it moved.
            if (id.isInMoving) focused = hitboxes.ids[index]
            focusedHandle = hitboxes.elements[index]?.focusHandle
            return
        }
        val handle = focusedHandle
        val moved = handle?.shownId(this)
        if (moved != null) setFocus(moved, visible = focusVisible) else setFocus(null, visible = false)
        focusedHandle = if (moved != null) handle else null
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
        // A sequence of keys belongs to where it was typed.
        pendingKeys.clear()
        focusVisible = visible
        val previous = focused
        focused = id
        // Losing focus claims nothing: a handle that waits for its element still gets it.
        if (id != null) focusClaims++
        focusRevealRect = null
        // Focus styles and carets are part of what the views of both elements painted.
        previous?.let { invalidateAround(it) }
        id?.let { invalidateAround(it) }
        previous?.let { elementOf(it) }?.focusHandler?.invoke(false)
        val target = id?.let { elementOf(it) }
        focusedHandle = target?.focusHandle
        target?.focusHandler?.invoke(true)
        host.setTextInputActive(target?.textInputHandler != null)
        requestFrame()
    }

    /** [invalidate] for [id] and the elements around it that look different with focus inside, which other views may have painted. */
    private fun invalidateAround(id: ElementId) {
        invalidate(id)
        var around = id.parent
        while (around != null) {
            if (elementOf(around)?.focusWithinStyle != null) invalidate(around)
            around = around.parent
        }
    }

    /**
     * For hosts: the window got ([active]) or lost the system's keyboard focus, see
     * [isWindowActive]. A host that cannot tell never calls it, and its window counts as active.
     */
    fun setWindowActive(active: Boolean) {
        if (active == isWindowActive) return
        isWindowActive = active
        info.update(active)
        // The caret is part of what the view of the focused element painted.
        focused?.let { invalidate(it) }
    }

    /** Moves focus to the next focusable element, as Tab does; inside an open popover, to the next one in it. */
    fun focusNext() = moveFocus(forward = true)

    /** Moves focus to the previous focusable element, as Shift+Tab does. */
    fun focusPrevious() = moveFocus(forward = false)

    // Puts what lies in a [Div.focusBeforeSiblings] of [ids], which are in the order they were
    // painted in, before what lies beside it.
    private fun orderForFocus(ids: ArrayList<ElementId>) {
        for (i in ids.indices) {
            val id = ids[i]
            var around: Div? = elementOf(id)?.let { it as? Div ?: it.parent }
            while (around != null && !around.focusesBeforeSiblings) around = around.parent
            val leading = around?.idOrNull ?: continue
            val parent = leading.parent ?: continue
            val at = ids.indexOfFirst { isInside(it, parent) && !isInside(it, leading) }
            if (at in 0 until i) {
                ids.removeAt(i)
                ids.add(at, id)
            }
        }
    }

    private fun moveFocus(forward: Boolean) {
        val candidates = ArrayList<ElementId>()
        // A modal popover, or one that has focus, keeps it.
        val trap = focusTrap()
        val covered = coveredElements(trap?.popover?.box ?: rootElement)
        val first = trap?.boxFirst ?: 0
        val end = trap?.boxEnd ?: hitboxes.size
        // How many candidates were painted before the focused element, when it is none itself.
        var before = -1
        for (i in first until end) {
            val element = hitboxes.elements[i] ?: continue
            val id = hitboxes.ids[i] ?: continue
            if (id == focused) before = candidates.size
            if (covered != null && element in covered) continue
            // Text that only shows takes focus by a click, to select, but Tab passes it by.
            if (element.focusable && element.enabled && (element as? TextInput)?.isReadOnly != true && !hitboxes.isInert(i)) candidates.add(id)
        }
        // The popover's box holds focus only when nothing in it can.
        if (trap != null && candidates.size > 1) {
            val box = candidates.indexOf(trap.boxId)
            if (box >= 0) {
                candidates.removeAt(box)
                if (box < before) before--
            }
        }
        if (candidates.isEmpty()) return
        // The one painted before the focused element stays the one before it in the new order.
        val previous = if (before > 0) candidates[before - 1] else null
        orderForFocus(candidates)
        if (previous != null) before = candidates.indexOf(previous) + 1
        val index = candidates.indexOfFirst { it == focused }
        val next = when {
            // Focus is on something Tab does not stop at (text that only shows, which a click
            // focused, or an element disabled since): Tab goes on from where it is, not from
            // the window's first element.
            index < 0 && before >= 0 -> if (forward) before % candidates.size else (before - 1 + candidates.size) % candidates.size
            index < 0 -> if (forward) 0 else candidates.lastIndex
            forward -> (index + 1) % candidates.size
            else -> (index - 1 + candidates.size) % candidates.size
        }
        setFocus(candidates[next], visible = true)
        revealFocused()
    }

    /** The elements under [root] that lie behind one with [Div.modal]; `null` when there is none, as nearly always. */
    private fun coveredElements(root: Element): Set<Div>? {
        var covered: HashSet<Div>? = null
        fun visit(element: Element, behind: Boolean) {
            when (element) {
                is ViewElement -> element.shownContent?.let { visit(it, behind) }
                is Div -> {
                    if (behind) (covered ?: HashSet<Div>().also { covered = it }).add(element)
                    val first = element.firstInReach()
                    for (i in element.children.indices) visit(element.children[i], behind || i < first)
                }
            }
        }
        visit(root, behind = false)
        return covered
    }

    // -----------------------------------------------------------------------------------------
    // Popovers
    // -----------------------------------------------------------------------------------------

    // Popovers deferred in this frame, painted after the tree in this order (see Popover).
    private val deferred = ArrayList<DeferredPopover>()

    // The popovers open in the frame painted last, the topmost last.
    private var openPopovers: List<OpenPopover> = emptyList()

    /** Where lookups walk the elements: the tree, then the open popovers, as they are painted. */
    internal val lookupRoots: List<Element> get() = listOf<Element>(rootElement) + openPopovers.map { it.popover.box }

    // Popovers that a press outside closed: focus stays where the press put it.
    private val closedByPress = HashSet<ElementId>()

    /** Whether a popover is open in the frame painted last; what [floating] adds does not count. */
    val hasOpenPopover: Boolean get() = openPopovers.any { it.popover.placement != Placement.Floating }

    /** Called by a [Popover] while it is painted: it goes into the overlay pass of this frame. */
    internal fun deferPopover(popover: Popover, anchor: Rect) {
        if (turnDepth > 0) {
            // A popover is painted after the tree, upright: it hangs from the upright box
            // around its turned anchor. The clip around the turns is in that box already.
            deferred.add(DeferredPopover(popover, hitboxes.toWindow(hitboxes.openTurn, anchor), currentHitbox, null))
            return
        }
        deferred.add(DeferredPopover(popover, anchor, currentHitbox, currentClip))
    }

    // The floating boxes among the popovers deferred in this frame, for [floatsFirst].
    private val deferredFloats = ArrayList<DeferredPopover>()

    // The visible boxes of the elements that keep clear ([Div.keepClear]), four numbers each,
    // for [floatingRoom].
    private var keepClearRects = FloatArray(0)

    /** Moves the floating boxes to the front of what was deferred, so that popovers paint over them. */
    private fun floatsFirst() {
        var any = false
        for (k in deferred.indices) if (deferred[k].popover.placement == Placement.Floating) { any = true; break }
        if (!any) return
        deferredFloats.clear()
        for (k in deferred.indices) if (deferred[k].popover.placement == Placement.Floating) deferredFloats.add(deferred[k])
        for (k in deferred.indices) if (deferred[k].popover.placement != Placement.Floating) deferredFloats.add(deferred[k])
        deferred.clear()
        deferred.addAll(deferredFloats)
        deferredFloats.clear()
    }

    /**
     * How far down the scroll container is scrolled that this frame painted last under the middle
     * of [box] ([Div.scrollAway]); 0 where there is none.
     */
    internal fun scrolledUnder(box: Rect): Float {
        // When only a view inside this one scrolls, its picture is not to be copied around that
        // view: the element that asks has moved too.
        currentView?.pictureLoose = true
        val x = box.x + box.width / 2f
        val y = box.y + box.height / 2f
        for (k in hitboxes.size - 1 downTo 0) {
            if (hitboxes.elements[k]?.style?.overflowY != Overflow.Scroll) continue
            val seen = hitboxes.windowVisibleBounds(k)
            if (x < seen.left || x >= seen.right || y < seen.top || y >= seen.bottom) continue
            return snap(states[hitboxes.ids[k]!!]?.scrollY ?: 0f)
        }
        return 0f
    }

    /**
     * The window's room for floating things ([floating]) in this frame: the window less the
     * system's bars and the keyboard ([SystemAppearance.safeArea]), less every element that keeps
     * clear ([Div.keepClear]) along one of its edges. An element wider than tall counts for the
     * top or the bottom, a taller one for a side; one that reaches the room's edge moves it,
     * which may bring the next one to that edge, so the elements are gone through until none
     * moves it any more.
     */
    internal fun floatingRoom(): Rect {
        val safe = if (hasSystemBars) SystemAppearance.safeArea else Edges.Zero
        var top = safe.top
        var bottom = height - safe.bottom
        var left = safe.left
        var right = width - safe.right
        var count = 0
        for (k in 0 until hitboxes.size) {
            if (hitboxes.elements[k]?.keepsClear != true) continue
            val box = hitboxes.windowVisibleBounds(k)
            if (box.width <= 0f || box.height <= 0f) continue
            if (keepClearRects.size < (count + 1) * 4) keepClearRects = keepClearRects.copyOf(max(8, keepClearRects.size * 2))
            keepClearRects[count * 4] = box.left
            keepClearRects[count * 4 + 1] = box.top
            keepClearRects[count * 4 + 2] = box.right
            keepClearRects[count * 4 + 3] = box.bottom
            count++
        }
        val r = keepClearRects
        // Each pass moves an edge or ends; bars that lie one on another take a pass each.
        var moved = count > 0
        var passes = 0
        while (moved && passes++ <= count) {
            moved = false
            for (k in 0 until count) {
                val l = r[k * 4]
                val t = r[k * 4 + 1]
                val rr = r[k * 4 + 2]
                val b = r[k * 4 + 3]
                if (rr - l >= b - t) {
                    if (b >= bottom - KEEP_CLEAR_SLACK && t < bottom) {
                        bottom = t
                        moved = true
                    } else if (t <= top + KEEP_CLEAR_SLACK && b > top) {
                        top = b
                        moved = true
                    }
                } else if (l <= left + KEEP_CLEAR_SLACK && rr > left) {
                    left = rr
                    moved = true
                } else if (rr >= right - KEEP_CLEAR_SLACK && l < right) {
                    right = l
                    moved = true
                }
            }
        }
        return Rect(left, top, max(0f, right - left), max(0f, bottom - top))
    }

    // The way in and out of every popover that is open or going out and has a motion, by the
    // popover's id; and those going out, in the order they were open in, which they keep.
    private val transitions = HashMap<ElementId, PopoverTransition>()
    private val leaving = ArrayList<PopoverTransition>()

    // Which side of its anchor each popover placed beside one went to in this frame: `true`
    // for the right.
    private val popoverSides = HashMap<ElementId, Boolean>()

    /**
     * The operations of the scene that show popovers on their way out. They are a picture of
     * what was there: nothing in them takes input, and [find] leaves them out.
     */
    internal var leavingOpsStart = 0
        private set
    internal var leavingOpsEnd = 0
        private set

    /**
     * Lays out and paints the popovers deferred in this frame after the tree, so that they are
     * above it and their hitboxes come first; popovers inside popovers come after their parents.
     * Each hangs from the hitbox around its anchor, so focus and events go on from it there.
     * Those that closed since the last frame are painted on their way out, above the open ones.
     */
    private fun paintPopovers(): List<OpenPopover> {
        leavingOpsStart = 0
        leavingOpsEnd = 0
        if (deferred.isEmpty()) {
            if (transitions.isNotEmpty()) paintLeavingPopovers()
            return emptyList()
        }
        val open = ArrayList<OpenPopover>(deferred.size)
        if (popoverSides.isNotEmpty()) popoverSides.clear()
        val window = Rect(0f, 0f, width, height)
        val safe = SystemAppearance.safeArea
        val margin = POPOVER_MARGIN
        val anchored = Rect(
            safe.left + margin, safe.top + margin,
            max(0f, width - safe.horizontal - 2 * margin), max(0f, height - safe.vertical - 2 * margin),
        )
        val sheet = Rect(0f, safe.top + margin, width, max(0f, height - safe.top - margin))
        val preference = SystemAppearance.motion
        // What floats lies below every popover: a dialog's scrim covers a snackbar.
        floatsFirst()
        var room: Rect? = null
        // Grows while popovers inside popovers are deferred.
        var i = 0
        while (i < deferred.size) {
            val entry = deferred[i++]
            if (!entry.visible) continue
            val popover = entry.popover
            val id = popover.id ?: continue
            val floats = popover.placement == Placement.Floating
            currentId = id
            currentHitbox = entry.parentHitbox
            pushTextStyle(popover.inheritedText)
            inherited = popover.inheritedValues
            try {
                val area = when (popover.placement) {
                    Placement.Bottom -> sheet
                    Placement.Start, Placement.Fill -> window
                    // Worked out once, from the tree's hitboxes: those of popovers are not bars.
                    Placement.Floating -> room ?: floatingRoom().also { room = it }
                    else -> anchored
                }
                // A popover beside an entry of a popover that is itself beside its anchor goes on
                // the way that one went: a submenu that turned left for lack of room does not
                // have its own submenu fold back over the menu it came from.
                var placement = popover.placement
                val beside = placement == Placement.RightStart || placement == Placement.LeftStart
                if (beside) {
                    var around = id.parent
                    while (around != null) {
                        val right = popoverSides[around]
                        if (right != null) {
                            placement = if (right) Placement.RightStart else Placement.LeftStart
                            break
                        }
                        around = around.parent
                    }
                }
                var node = popover.layoutBox(this, area, layoutEngine, area.height)
                var placed = if (floats) {
                    Rect(area.x + node.x, area.y + node.y, node.width, node.height)
                } else {
                    placePopover(placement, entry.anchor, node.width, node.height, area, window, popover.gap)
                }
                if (!floats && placed.height < node.height - 0.5f) {
                    node = popover.layoutBox(this, area, layoutEngine, placed.height)
                    placed = placePopover(placement, entry.anchor, node.width, node.height, area, window, popover.gap)
                }
                if (beside) popoverSides[id] = placed.x >= entry.anchor.x
                // A sheet moves with a finger that pulls it down (a drawer to the left), and
                // every popover with a motion is on its way in for its first frames; a scrim
                // fades with either. Laid out first, so that the box's size is known.
                val slide = popover.slideSize(node)
                val pulled = popover.sheetOffset(this)
                var shiftX = if (popover.sideways) -pulled else 0f
                var shiftY = if (popover.sideways) 0f else pulled
                var shown = 1f
                // How far the motion has the picture from where the box is.
                var movedX = 0f
                var movedY = 0f
                val transition = enterPopover(id, popover, preference)
                if (transition != null) {
                    aimPopover(transition, placement, entry.anchor, placed, node)
                    shown = transition.shown
                    // By whole device pixels, as pictures move.
                    movedX = wholePixel(transition.awayX * (1f - shown))
                    movedY = wholePixel(transition.awayY * (1f - shown))
                    if (!transition.fades) {
                        // What slides in from an edge is where it is seen, hitboxes and all: a
                        // press where a sheet has not arrived yet is not one on its buttons.
                        shiftX += movedX
                        shiftY += movedY
                        movedX = 0f
                        movedY = 0f
                    }
                }
                popover.fadeScrim(shown * popover.pulledScrim(pulled, slide))
                // The scrim belongs to nothing below it: hovering it hovers nothing there.
                currentHitbox = -1
                popover.layoutScrim(this, layoutEngine)?.paint(Point.Zero, this)
                currentHitbox = entry.parentHitbox
                val boxFirst = hitboxes.size
                val fading = transition != null && transition.fades && shown < 1f
                if (transition != null && fading && transition.grows) {
                    // With the box where a finger pulled it to, if one did.
                    transition.originX += shiftX
                    transition.originY += shiftY
                    scene.pushLayer(shown, transition.size, transition.originX, transition.originY)
                } else if (fading) {
                    scene.pushLayer(shown)
                }
                val opStart = scene.size
                val floatStart = scene.floatCount
                val intStart = scene.intCount
                val objectStart = scene.objectCount
                popover.box.paint(Point(placed.x - node.x + shiftX, placed.y - node.y + shiftY), this)
                if (transition != null) {
                    // What it drew is what goes out, should it be closed in the next frame:
                    // then there are no elements to paint any more.
                    if (transition.outMillis > 0) {
                        transition.picture.assign(scene, opStart, floatStart, intStart, objectStart)
                        transition.pictured = true
                        transition.shiftX = shiftX
                        transition.shiftY = shiftY
                        transition.scrim = popover.scrimFill
                    } else if (transition.pictured) {
                        transition.picture.clear()
                        transition.pictured = false
                    }
                    // What fades travels a few pixels at most: its hitboxes are in place from
                    // the first frame, where a press is meant for them, and only the picture
                    // moves. The views in it have taken their own pictures by now, in place.
                    if (movedX != 0f || movedY != 0f) scene.translate(movedX, movedY, scale, opStart, floatStart)
                }
                if (fading) scene.popLayer()
                val boxId = popover.box.idOrNull ?: continue
                val anchorId = popover.parent?.idOrNull?.takeIf { hitboxes.indexOf(it) in 0 until boxFirst }
                open.add(OpenPopover(id, popover, boxId, anchorId, boxFirst, hitboxes.size, restoreFocus = null))
            } finally {
                popTextStyle()
                inherited = ownInherited
                currentId = null
                currentHitbox = -1
            }
        }
        if (transitions.isNotEmpty()) paintLeavingPopovers()
        return open
    }

    /**
     * The transition of the open popover [id] in this frame, moved on by the time since the
     * last one; `null` if it has no motion. One that was on its way out turns back.
     */
    private fun enterPopover(id: ElementId, popover: Popover, preference: MotionPreference): PopoverTransition? {
        val motion = popover.motion
        var inMillis = motion.inMillis
        var outMillis = motion.outMillis
        var kind = motion.kind
        if (preference == MotionPreference.None) {
            inMillis = 0
            outMillis = 0
        } else if (preference == MotionPreference.Reduced) {
            kind = PopoverMotion.FADE
            inMillis = min(inMillis, REDUCED_MOTION_MILLIS)
            outMillis = min(outMillis, REDUCED_MOTION_MILLIS)
        }
        var transition = transitions[id]
        if (transition == null) {
            if (inMillis <= 0 && outMillis <= 0) return null
            transition = PopoverTransition(id)
            transitions[id] = transition
            // What is open in the window's first frame comes with the window. Anything else is
            // a frame's time on its way in the frame it opens in, which is not spent on nothing.
            transition.progress = if (inMillis <= 0 || frame <= 1L) 1f else min(1f, FIRST_FRAME_MILLIS / inMillis)
        } else {
            if (transition.leaving) {
                transition.leaving = false
                leaving.remove(transition)
            }
            if (transition.progress < 1f) {
                val elapsed = (frameTimeNanos - transition.lastNanos) / 1_000_000f
                transition.progress = if (inMillis <= 0) 1f else min(1f, transition.progress + elapsed / inMillis)
            }
        }
        if (transition.progress < 1f) {
            animating = true
            // What slides has its elements in another place in the next frame, though no view
            // changed: a screen reader would keep those of a frame on the way.
            if (kind == PopoverMotion.SLIDE) marks++
        }
        transition.lastNanos = frameTimeNanos
        transition.frame = frame
        transition.outMillis = outMillis
        transition.kind = kind
        transition.distance = motion.distance
        transition.from = motion.from
        transition.letGo = false
        transition.glide.rest(0f, frameTimeNanos)
        return transition
    }

    /**
     * Sets where the popover of [transition] comes from and goes to, now that it is [placed]:
     * out of the side of its anchor it ended up on, or the edge of the window it lies along.
     */
    private fun aimPopover(transition: PopoverTransition, placement: Placement, anchor: Rect, placed: Rect, node: LayoutNode) {
        val slides = transition.kind == PopoverMotion.SLIDE
        var x = 0f
        var y = 0f
        var size = node.height
        when (placement) {
            Placement.Center, Placement.Bottom, Placement.Fill -> y = 1f
            // Out of the edge it is nearer to: a snackbar rises, a box at the top comes down.
            Placement.Floating -> y = if (placed.y + node.height / 2f >= height / 2f) 1f else -1f
            Placement.Top -> {
                y = if (slides) -1f else 1f
                size += placed.y
            }
            Placement.Start -> {
                x = -1f
                size = node.width
            }
            Placement.RightStart, Placement.LeftStart -> {
                x = if (placed.x >= anchor.right) -1f else 1f
                size = node.width
            }
            else -> y = if (placed.y >= anchor.bottom) -1f else 1f
        }
        val distance = when (transition.kind) {
            PopoverMotion.SLIDE -> size
            PopoverMotion.SHIFT -> transition.distance
            else -> 0f
        }
        transition.awayX = x * distance
        transition.awayY = y * distance
        if (transition.kind != PopoverMotion.GROW) return
        // What grows does so out of the side that faces its anchor, at the point nearest the
        // anchor's middle, or around its own middle where it hangs from none.
        val middleX = placed.x + node.width / 2f
        val middleY = placed.y + node.height / 2f
        when (placement) {
            Placement.Center, Placement.Fill -> {
                transition.originX = middleX
                transition.originY = middleY
            }
            Placement.Top -> {
                transition.originX = middleX
                transition.originY = placed.y
            }
            Placement.Bottom -> {
                transition.originX = middleX
                transition.originY = placed.y + node.height
            }
            Placement.Floating -> {
                transition.originX = middleX
                transition.originY = if (middleY >= height / 2f) placed.y + node.height else placed.y
            }
            Placement.Start -> {
                transition.originX = placed.x
                transition.originY = middleY
            }
            Placement.RightStart, Placement.LeftStart -> {
                transition.originX = if (placed.x >= anchor.right) placed.x else placed.x + node.width
                transition.originY = (anchor.y + anchor.height / 2f).coerceIn(placed.y, placed.y + node.height)
            }
            else -> {
                transition.originX = (anchor.x + anchor.width / 2f).coerceIn(placed.x, placed.x + node.width)
                transition.originY = if (placed.y >= anchor.bottom) placed.y else placed.y + node.height
            }
        }
    }

    /**
     * Sends the popovers that were open in the last frame and are not in this one on their way
     * out, and paints those on it: the picture of their last frame, moving and fading, without
     * hitboxes. So nothing in them can be pressed, a modal one's scrim takes nothing, focus is
     * back where it was, and nobody is asked to close them again.
     */
    private fun paintLeavingPopovers() {
        for (k in openPopovers.indices) {
            val transition = transitions[openPopovers[k].id] ?: continue
            if (transition.frame == frame || transition.leaving) continue
            // No motion where there is nothing to show it with or on: no way out, no picture, a
            // native view in it (which the host would have to keep), or its view left with it.
            if (transition.outMillis <= 0 || !transition.pictured || transition.progress <= 0f ||
                transition.picture.has(Scene.PLATFORM_VIEW) || !viewStays(transition.id)
            ) {
                forgetPopover(transition)
                continue
            }
            transition.leaving = true
            // Its way out starts when it was closed, not when it was last painted open: a window
            // draws nothing while a popover rests (on a phone, under a mouse that keeps still),
            // so that can be seconds before. Without a time for the close, the frame it closes
            // in counts one frame's time at most, as on the way in.
            val closed = changedNanos
            transition.lastNanos = max(
                transition.lastNanos,
                if (closed in 1L..frameTimeNanos) closed else frameTimeNanos - FIRST_FRAME_NANOS,
            )
            // A sheet that a finger pulled away goes on from where the finger had it, and as
            // fast as the finger was, on a spring that looks as quick as its own way out.
            val away = abs(transition.awayX) + abs(transition.awayY)
            if (transition.kind == PopoverMotion.SLIDE && away > 0f) {
                val gone = ((abs(transition.shiftX) + abs(transition.shiftY)) / away).coerceIn(0f, 1f)
                transition.progress = 1f - cbrt(gone)
                if (transition.letGo) {
                    transition.glide.rest(gone, transition.lastNanos)
                    transition.glide.go(1f, Spring(transition.outMillis * 4 / 3), transition.speed, transition.lastNanos)
                }
            }
            leaving.add(transition)
        }
        if (leaving.isEmpty()) return
        leavingOpsStart = scene.size
        var k = 0
        while (k < leaving.size) {
            val transition = leaving[k]
            val elapsed = (frameTimeNanos - transition.lastNanos) / 1_000_000f
            transition.lastNanos = frameTimeNanos
            if (transition.glide.moving) {
                transition.glide.step(frameTimeNanos)
                transition.progress = 1f - cbrt(max(0f, transition.glide.value))
            } else {
                transition.progress -= elapsed / transition.outMillis
            }
            if (transition.progress <= 0f) {
                leaving.removeAt(k)
                forgetPopover(transition)
                continue
            }
            k++
            val shown = transition.shown
            val scrim = transition.scrim
            // In the frame it closes in no time has passed yet, and nothing has faded.
            val whole = shown >= 1f
            if (scrim != null) {
                if (!whole) scene.pushLayer(shown)
                scene.fill(0f, 0f, width, height, scrim)
                if (!whole) scene.popLayer()
            }
            val x = wholePixel(transition.awayX * (1f - shown))
            val y = wholePixel(transition.awayY * (1f - shown))
            if (x != transition.shiftX || y != transition.shiftY) {
                transition.picture.translate(x - transition.shiftX, y - transition.shiftY, scale)
                transition.shiftX = x
                transition.shiftY = y
            }
            val fading = transition.fades && !whole
            if (fading) {
                if (transition.grows) {
                    scene.pushLayer(shown, transition.size, transition.originX, transition.originY)
                } else {
                    scene.pushLayer(shown)
                }
            }
            scene.append(transition.picture)
            if (fading) scene.popLayer()
            animating = true
        }
        leavingOpsEnd = scene.size
    }

    private fun forgetPopover(transition: PopoverTransition) {
        transitions.remove(transition.id)
        // The picture holds on to text layouts and images.
        transition.picture.clear()
        transition.pictured = false
    }

    /** Whether the view around the element [id] is still in the window after this frame's layout. */
    private fun viewStays(id: ElementId): Boolean {
        var current: ElementId? = id
        var cache: ViewCache? = null
        while (current != null && cache == null) {
            if (current.key is View) cache = viewCaches[current] ?: return false
            current = current.parent
        }
        // As [dropUnusedViews] will find it: replaced without being taken in again, or left out.
        while (cache != null) {
            if (!cache.registered) return false
            val outer = cache.parentCache
            if (outer?.holds(cache) != true && goneCaches.contains(cache)) return false
            cache = outer
        }
        return true
    }

    private fun wholePixel(distance: Float): Float = (distance * scale).roundToInt() / scale

    /**
     * Called when a finger lets go of a sheet to close it, at [speed] in the sheet's own sizes a
     * second: its way out starts where the finger had it, and as fast as the finger was.
     */
    internal fun popoverLetGo(id: ElementId, speed: Float) {
        val transition = transitions[id] ?: return
        transition.letGo = true
        transition.speed = speed
    }

    /**
     * Since when what sets out in this frame is on its way: since the last frame that moved
     * [glide], or it would stand still for one as the finger lifts. While nothing moves there may
     * have been none for long; then a frame's time counts.
     */
    internal fun movingSince(glide: SpringGlide): Long = max(glide.nanos, frameTimeNanos - FIRST_FRAME_NANOS)

    /**
     * After a frame: focus moves into popovers that opened and returns from those that closed,
     * to where it was when they opened, unless a press outside closed them or it is elsewhere.
     */
    private fun updatePopovers(open: List<OpenPopover>) {
        val before = openPopovers
        openPopovers = open
        if (before.isEmpty() && open.isEmpty()) {
            closedByPress.clear()
            return
        }
        for (old in before) {
            if (open.any { it.id == old.id }) continue
            val current = focused
            if (old.id !in closedByPress && (current == null || isInside(current, old.id))) {
                setFocus(old.restoreFocus?.takeIf { hitboxes.indexOf(it) >= 0 }, visible = focusVisible)
            }
        }
        closedByPress.clear()
        for (new in open) {
            val old = before.firstOrNull { it.id == new.id }
            if (old != null) new.restoreFocus = old.restoreFocus
            // One that shows by itself takes focus when it was asked to ([Popover.show]), which
            // can be after the pointer opened it.
            val asked = new.popover.takesFocusNow(this)
            if (old != null && !asked) continue
            if (!new.popover.takesFocus && !asked) {
                // Focus that a press puts into it later goes back to its anchor, if that takes it.
                new.restoreFocus = new.anchorId?.takeIf { elementOf(it)?.focusable == true }
                continue
            }
            val current = focused
            if (old == null && current != null && isInside(current, new.id)) {
                // An element in it took focus while it was painted, by [Div.autoFocus] or a
                // [FocusHandle]: it keeps it, and focus returns to where it was before the frame.
                new.restoreFocus = focusBeforePaint
                continue
            }
            new.restoreFocus = focused
            // An element in it that asks for focus ([Div.autoFocus]), as a select's menu has
            // the chosen option, before the first one that takes it.
            var target: ElementId? = null
            val takers = ArrayList<ElementId>()
            for (k in new.boxFirst until new.boxEnd) {
                val element = hitboxes.elements[k] ?: continue
                val id = hitboxes.ids[k] ?: continue
                if (id != new.boxId && element.focusable && element.enabled && !hitboxes.isInert(k)) {
                    takers.add(id)
                    if (element.autoFocus) {
                        target = id
                        break
                    }
                }
            }
            if (target == null) {
                orderForFocus(takers)
                target = takers.firstOrNull()
            }
            setFocus(target ?: new.boxId, visible = focusVisible)
        }
    }

    private fun isInside(id: ElementId, ancestor: ElementId): Boolean {
        var current: ElementId? = id
        while (current != null) {
            if (current == ancestor) return true
            current = current.parent
        }
        return false
    }

    /** The topmost open popover that keeps focus inside: a modal one, or one that has focus. */
    private fun focusTrap(): OpenPopover? {
        val current = focused
        for (k in openPopovers.indices.reversed()) {
            val open = openPopovers[k]
            // What floats holds no focus: Tab goes on from its button to the rest of the window.
            if (open.popover.placement == Placement.Floating) continue
            if (open.popover.modal || (current != null && isInside(current, open.id))) return open
        }
        return null
    }

    /** Asks the popovers that a press at [point] is outside of to close, innermost first. */
    private fun closePopoversOutside(point: Point) {
        // Through popovers: a press in a submenu is inside the menu it hangs from.
        val chain = hoverChainAt(point)
        // A press that keeps focus (a menu bar's title) lets it return to where it was.
        val keepsFocus = chain.any { it.element.keepsFocus }
        for (k in openPopovers.indices.reversed()) {
            val open = openPopovers[k]
            val popover = open.popover
            if (!popover.dismissible) continue
            // A press on the anchor is left to it: a button that toggles the popover would
            // otherwise open it again right after it closed. A modal popover covers its anchor.
            val inside = chain.any { it.id == open.boxId || (!popover.modal && it.id == open.anchorId) }
            if (inside) continue
            if (!keepsFocus) closedByPress.add(open.id)
            popover.onClose()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Semantics (roadmap M8)
    // -----------------------------------------------------------------------------------------

    // Ids of the elements in the last tree built, and the elements behind them; an element that
    // is in no tree any more loses its id, one that comes back gets a new one.
    private var semanticIds = HashMap<ElementId, Int>()
    private var semanticElements = HashMap<Int, ElementId>()
    private var building: HashMap<ElementId, Int>? = null
    private var nextSemanticId = 1
    private var builtSemantics: SemanticsTree? = null

    // [frameChanges] of the frame [builtSemantics] was built for, and of the one whose tree
    // [onSemanticsChanged] heard about last: while it is the same, so is the tree.
    private var builtSemanticsChanges = -1L
    private var reportedChanges = -1L
    private var reportedSemantics: SemanticsTree? = null

    // What each live region said last, by its node's id: one that a dialog covered for a while
    // speaks again only if it changed meanwhile.
    private val liveSaid = HashMap<Int, String>()

    /**
     * Called after every frame with what changed for a screen reader, while it is set: a host
     * sets it once an assistive technology is on, and passes the changes on (on Android as
     * accessibility events). The window builds the semantics of each frame only while this is
     * set or [semantics] is asked for.
     */
    var onSemanticsChanged: ((SemanticsUpdate) -> Unit)? = null
        set(value) {
            field = value
            reportedSemantics = null
            liveSaid.clear()
        }

    /**
     * What a screen reader is told about the frame painted last: the elements that have a
     * [Div.role] or take input, with their labels, values and bounds, and the texts around
     * them, in reading order, without what lies behind a modal popover or an element with
     * [Div.modal]. Built when asked, once for a frame and those after it in which
     * nothing but a canvas that moves by itself ([PaintScope.nextFrame]) was painted again.
     */
    fun semantics(): SemanticsTree {
        val built = builtSemantics
        if (built != null && builtSemanticsChanges == frameChanges) return built
        val ids = HashMap<ElementId, Int>()
        building = ids
        val tree = try {
            SemanticsBuilder(this).build(
                rootElement, openPopovers.map { it.popover.box },
                firstInReach = openPopovers.indexOfLast { it.popover.modal },
            )
        } finally {
            building = null
        }
        semanticIds = ids
        val elements = HashMap<Int, ElementId>(ids.size * 2)
        for ((elementId, id) in ids) elements[id] = elementId
        semanticElements = elements
        builtSemantics = tree
        builtSemanticsChanges = frameChanges
        return tree
    }

    /** Tells [onSemanticsChanged] what differs from the tree it heard about last. */
    private fun reportSemantics() {
        val listener = onSemanticsChanged ?: return
        val before = reportedSemantics
        // Nothing but a canvas of its own motion was painted again: the tree is the one told.
        if (before != null && reportedChanges == frameChanges) return
        val tree = semantics()
        reportedSemantics = tree
        reportedChanges = frameChanges
        if (before == null) {
            for (node in tree.nodes) if (node.liveRegion != null) liveSaid[node.id] = tree.spokenText(node.id)
            listener(SemanticsUpdate(tree.nodes.map { it.id }, structure = true))
            return
        }
        var live: ArrayList<Int>? = null
        val changed = ArrayList<Int>()
        var structure = before.roots != tree.roots || before.nodes.size != tree.nodes.size
        for (node in tree.nodes) {
            val old = before.node(node.id)
            if (old == null) {
                structure = true
                changed.add(node.id)
                continue
            }
            if (old.parent != node.parent || old.childIds != node.childIds) structure = true
            if (!old.sameContentAs(node) || old.bounds != node.bounds || old.visibleBounds != node.visibleBounds) changed.add(node.id)
        }
        // A live region speaks when its text as a whole changed, which can be a text deep inside
        // it, or when it appeared with something to say.
        if (liveSaid.isNotEmpty()) liveSaid.keys.retainAll { tree.node(it)?.liveRegion != null || it in tree.behind }
        for (node in tree.nodes) {
            if (node.liveRegion == null) continue
            val said = tree.spokenText(node.id)
            val earlier = liveSaid.put(node.id, said) ?: ""
            if (said.isNotEmpty() && said != earlier) (live ?: ArrayList<Int>().also { live = it }).add(node.id)
        }
        val speaks = live ?: emptyList()
        if (changed.isNotEmpty() || structure || speaks.isNotEmpty()) listener(SemanticsUpdate(changed, structure, speaks))
    }

    /** The element that [node], of the tree built last, stands for. */
    internal fun elementIdOf(node: SemanticsNode): ElementId? = semanticElements[node.id]

    /** The id of [id] in the tree being built: the one it had, or a new one. */
    internal fun semanticsId(id: ElementId): Int {
        val ids = building!!
        ids[id]?.let { return it }
        val known = semanticIds[id] ?: nextSemanticId++
        ids[id] = known
        return known
    }

    internal val windowBounds: Rect get() = bounds

    internal fun hitboxBounds(id: ElementId): Rect? {
        val index = hitboxes.indexOf(id)
        return if (index < 0) null else hitboxes.bounds(index)
    }

    internal fun visibleHitboxBounds(id: ElementId): Rect? {
        val index = hitboxes.indexOf(id)
        return if (index < 0) null else hitboxes.visibleBounds(index)
    }

    /**
     * [rect], given as the element [id] has its box, where it is in the window: itself, or the
     * upright box around it once the turns the element was painted in ([pushTurn]) are applied.
     */
    internal fun inWindow(id: ElementId, rect: Rect): Rect {
        if (hitboxes.turnCount == 0) return rect
        val index = hitboxes.indexOf(id)
        return if (index < 0) rect else hitboxes.toWindow(hitboxes.turnOf(index), rect)
    }

    /** [point] as it is for the hitbox at [index]: itself, or brought back through the turns that hitbox was painted in. */
    private fun pointFor(index: Int, point: Point): Point {
        if (hitboxes.turnCount == 0) return point
        val turn = hitboxes.turnOf(index)
        if (turn < 0) return point
        hitboxes.toLocal(turn, point.x, point.y, clipped = false)
        return Point(hitboxes.mappedX, hitboxes.mappedY)
    }

    internal fun scrollStateOf(id: ElementId): ElementState? = states[id]

    /** The element behind the node [id] of the last [semantics], if it is still shown. */
    private fun semanticElement(id: Int): Pair<ElementId, Div>? {
        val elementId = semanticElements[id] ?: return null
        // Behind something modal it is out of reach, as it is for the pointer.
        if (builtSemantics?.behind?.contains(id) == true) return null
        val element = elementOf(elementId) ?: return null
        return elementId to element
    }

    /**
     * Does what an assistive technology asks of the node [id] of [semantics]: presses it, steps
     * a slider, scrolls a container, closes a popover. Returns whether something took it. Call
     * it on the UI thread.
     */
    fun performAccessibilityAction(id: Int, action: AccessibilityAction): Boolean {
        val (elementId, element) = semanticElement(id) ?: return false
        if (!element.enabled) return false
        val own = element.semantics?.handler(action)
        if (own != null) {
            own()
            return true
        }
        val index = hitboxes.indexOf(elementId)
        val bounds = hitboxes.bounds(index)
        return when (action) {
            AccessibilityAction.Default -> {
                val click = element.clickHandler ?: return false
                val event = MouseEvent(bounds.center, MouseButton.Left, Modifiers.None)
                event.bounds = bounds
                event.window = this
                click(event)
                true
            }
            AccessibilityAction.ScrollForward, AccessibilityAction.ScrollBackward -> {
                val visible = hitboxes.visibleBounds(index)
                val sign = if (action == AccessibilityAction.ScrollForward) 1f else -1f
                // The pointer is looked up where the element is drawn.
                val center = hitboxes.windowVisibleBounds(index).center
                if (element.scrollsY) {
                    scroll(center.x, center.y, 0f, sign * visible.height * PAGE_FRACTION)
                } else {
                    scroll(center.x, center.y, sign * visible.width * PAGE_FRACTION, 0f)
                }
            }
            AccessibilityAction.Dismiss -> {
                val open = openPopovers.lastOrNull { it.boxId == elementId } ?: return false
                open.popover.onClose()
                true
            }
            else -> false
        }
    }

    /**
     * Scrolls the containers around the node [id] of [semantics] so that it is in view, as a
     * screen reader asks for the element it moves to; whether the node is known.
     */
    fun showAccessibilityNode(id: Int): Boolean {
        val tree = semantics()
        var node = tree.node(id) ?: return false
        val target = node.bounds
        // A loose text has no hitbox of its own: the node around it scrolls to where it lies.
        while (true) {
            val elementId = semanticElements[node.id]
            if (elementId != null && hitboxes.indexOf(elementId) >= 0) {
                val box = hitboxes.bounds(hitboxes.indexOf(elementId))
                val rect = Rect(target.x - box.x, target.y - box.y, target.width, target.height)
                if (node.id == id) scrollIntoView(elementId, rect) else scrollContentIntoView(elementId, rect)
                return true
            }
            node = tree.node(node.parent) ?: return false
        }
    }

    /** Moves focus to the node [id] of [semantics], as a screen reader's focus does; whether it could. */
    fun focusAccessibilityNode(id: Int): Boolean {
        val (elementId, element) = semanticElement(id) ?: return false
        if (!element.focusable || !element.enabled) return false
        focus(elementId)
        return true
    }

    /**
     * Replaces the text of the text field [id] of [semantics], as dictation does: a [TextInput]'s,
     * or that of an element with [Div.onAccessibilitySetText]; whether it is one.
     */
    fun setTextFromAccessibility(id: Int, text: String): Boolean {
        val (_, element) = semanticElement(id) ?: return false
        val own = element.semantics?.setText
        if (own != null && element !is TextInput) {
            if (!element.enabled) return false
            own(text)
            return true
        }
        val input = element as? TextInput ?: return false
        if (!input.enabled || input.isReadOnly) return false
        input.replaceText(text)
        return true
    }

    /**
     * Selects from [anchor] to [focus] in the text field [id] of [semantics] (UTF-16 offsets, a
     * caret when they are equal), as a screen reader moves the caret; whether it is one.
     */
    fun setTextSelectionFromAccessibility(id: Int, anchor: Int, focus: Int): Boolean {
        val (_, element) = semanticElement(id) ?: return false
        val own = element.semantics?.selectText
        if (own != null && element !is TextInput) {
            if (!element.enabled) return false
            own(anchor, focus)
            return true
        }
        val input = element as? TextInput ?: return false
        if (!input.enabled) return false
        input.selectFromAccessibility(anchor, focus)
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Back
    // -----------------------------------------------------------------------------------------

    /**
     * The [PlatformView]s of the frame painted last, in paint order: where each is, how much
     * of it shows and whether something covers it. The host hears of a change through
     * [WindowHost.placePlatformViews].
     */
    val platformViews: List<PlatformViewBox> get() = placedViews

    /**
     * The key of the [PlatformView] that a press at ([x], [y]) reaches, if it is shown there and
     * no element painted later takes presses at that point; `null` otherwise. A host that has
     * a native view for it hands the press to that view and passes the key to [mouseDown].
     */
    fun platformViewAt(x: Float, y: Float): Any? {
        if (placedViews.isEmpty()) return null
        val index = hitboxes.indexAt(x, y)
        if (index < 0) return null
        val element = hitboxes.elements[index] as? PlatformView ?: return null
        val point = Point(x, y)
        for (box in placedViews) if (box.key == element.key && box.shown && box.visible.contains(point)) return box.key
        return null
    }

    /**
     * Whether an element with [Div.onBack] was painted in the last frame, or a popover is open
     * that back closes, so that [back] goes somewhere.
     */
    val handlesBack: Boolean get() = lastBackHandler() >= 0 || openPopovers.any { it.popover.dismissible }

    /**
     * Whether the last frame painted an element with [Div.keepScreenOn], which the host was
     * told of ([WindowHost.setKeepScreenOn]).
     */
    val keepsScreenOn: Boolean get() = reportedScreenOn

    // The element that follows the back gesture in progress (Div.onBackProgress), by id: the
    // gesture usually renders its view again, which makes a new element under the same id.
    private var backGestureTarget: ElementId? = null

    /**
     * The system's back action, sent by the host: runs the [Div.onBack] handler that was painted
     * last and returns `true`, or returns `false` when no element takes it and the host should do
     * what back does on its platform. Plain Escape that no element used comes here too.
     * It ends a back gesture that [backStarted] began.
     */
    fun back(): Boolean {
        backGestureTarget = null
        // Back closes what is open on top first: a sheet, a dialog, a menu.
        val top = openPopovers.lastOrNull { it.popover.dismissible }
        if (top != null) {
            top.popover.onClose()
            return true
        }
        val index = lastBackHandler()
        if (index < 0) return false
        hitboxes.elements[index]!!.backHandler!!()
        return true
    }

    /**
     * The system's back gesture began, sent by a host that shows back before it happens
     * (Android 14's predictive back): the element that [back] would go to now hears it through
     * [Div.onBackProgress], up to [back] or [backCancelled]. Nothing hears it while a popover
     * is open that back closes.
     */
    fun backStarted(progress: Float, edge: BackEdge) {
        backGestureTarget = null
        if (openPopovers.any { it.popover.dismissible }) return
        val index = lastBackHandler()
        if (index < 0) return
        backGestureTarget = hitboxes.ids[index]
        sendBackGesture(BackGesturePhase.Started, progress, edge)
    }

    /** The back gesture that [backStarted] began went on, to [progress] from 0 to 1. */
    fun backProgressed(progress: Float, edge: BackEdge) {
        sendBackGesture(BackGesturePhase.Moved, progress, edge)
    }

    /** The user took back the gesture that [backStarted] began: back does not happen. */
    fun backCancelled() {
        sendBackGesture(BackGesturePhase.Cancelled, 0f, BackEdge.None)
        backGestureTarget = null
    }

    private fun sendBackGesture(phase: BackGesturePhase, progress: Float, edge: BackEdge) {
        val element = elementOf(backGestureTarget ?: return) ?: return
        val handler = element.backProgressHandler ?: return
        handler(BackGestureEvent(phase, progress.coerceIn(0f, 1f), edge))
    }

    /** Index of the hitbox of the [Div.onBack] painted last, or -1. */
    /**
     * The user asked for the window to close, sent by the host before it closes it: every
     * [Div.onCloseRequest] hears of it, the one painted last first, until one keeps the window
     * open. Returns whether the window may close; a host that gets `false` leaves it open.
     */
    fun closeRequested(): Boolean {
        if (disposed) return true
        val event = CloseRequestEvent()
        event.window = this
        for (i in hitboxes.size - 1 downTo 0) {
            val handler = hitboxes.elements[i]?.closeRequestHandler ?: continue
            event.bounds = hitboxes.hitbox(i).bounds
            handler(event)
            if (event.isKeptOpen) return false
        }
        return true
    }

    /**
     * Closes the window, as its close button does but without asking [Div.onCloseRequest]:
     * what a handler that kept the window open calls once it may go. Where the window is not
     * the host's to close (Android, the browser) nothing happens.
     */
    fun close() {
        if (!disposed) host.closeWindow()
    }

    private fun lastBackHandler(): Int {
        if (hitboxes.backHandlers == 0) return -1
        for (i in hitboxes.size - 1 downTo 0) if (hitboxes.elements[i]?.backHandler != null && !hitboxes.isInert(i)) return i
        return -1
    }

    /**
     * Has the platform confirm what a finger did with a short vibration of [kind] (roadmap K4):
     * a key of a keyboard, a drop, a refusal. The window plays [Haptic.LongPress] itself when a
     * long press is taken, and a pager plays [Haptic.Tick] when a release snaps it to another
     * page. Where there is nothing to feel (the desktop, the tests) it does nothing; on Android
     * it follows the user's setting for touch feedback.
     */
    fun performHaptic(kind: Haptic) {
        if (!disposed) host.performHaptic(kind)
    }

    // -----------------------------------------------------------------------------------------
    // Asking the platform
    // -----------------------------------------------------------------------------------------

    // Android shows one permission dialog at a time and refuses a second request while one is
    // open, so the window asks one question after the other.
    private val asking = Mutex()

    /**
     * Asks the platform [request] and suspends until it answers: a permission, a role, an
     * activity's result (see [PlatformRequest]). Requests of the same window wait for each
     * other. If the calling coroutine is cancelled meanwhile, the answer is dropped; the
     * system's dialog, once shown, stays until the user closes it.
     */
    suspend fun <A> ask(request: PlatformRequest<A>): A = asking.withLock {
        suspendCancellableCoroutine { continuation ->
            var answered = false
            host.ask(request) { value ->
                if (answered) return@ask
                answered = true
                @Suppress("UNCHECKED_CAST")
                if (continuation.isActive) continuation.resume(value as A)
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // Scrolling into view
    // -----------------------------------------------------------------------------------------

    /**
     * Scrolls the scroll containers around the element [id] as little as needed to show [rect],
     * given relative to the element's top-left corner, or the whole element if [rect] is `null`,
     * with a small margin around it. Inner containers scroll first; what does not fit is
     * aligned at its start.
     *
     * It takes effect after the next paint, with the positions of that frame, which is then drawn
     * again; called while a frame is drawn, in that frame. See [revealFocused] for when the
     * window does it itself. A text input asks for its caret when it moves.
     */
    fun scrollIntoView(id: ElementId, rect: Rect? = null) {
        revealId = id
        revealRect = rect
        revealInside = false
        if (id == focused) focusRevealRect = rect
        if (drawingThread == null) scheduleFrame()
    }

    /**
     * Like [scrollIntoView], for [rect] inside the content of the scroll container [id], which
     * scrolls itself as well as the containers around it: a loose text a screen reader moves to.
     */
    internal fun scrollContentIntoView(id: ElementId, rect: Rect) {
        scrollIntoView(id, rect)
        revealInside = true
    }

    // Whether the pending reveal starts at the target itself, see scrollContentIntoView.
    private var revealInside = false

    /** Carries out the pending [scrollIntoView]; returns whether anything scrolled. */
    private fun reveal(): Boolean {
        val id = revealId ?: return false
        val rect = revealRect
        val inside = revealInside
        revealId = null
        revealRect = null
        revealInside = false
        val index = hitboxes.indexOf(id)
        if (index < 0) return false
        val box = hitboxes.bounds(index)
        var left = box.x + (rect?.x ?: 0f)
        var top = box.y + (rect?.y ?: 0f)
        var right = left + (rect?.width ?: box.width) + REVEAL_MARGIN
        var bottom = top + (rect?.height ?: box.height) + REVEAL_MARGIN
        left -= REVEAL_MARGIN
        top -= REVEAL_MARGIN
        var scrolled = false
        // Scroll containers have hitboxes, so they are all on the chain of hitboxes above it;
        // with [revealInside] the target scrolls its own content too.
        var current = if (inside) index else hitboxes.parents[index]
        while (current >= 0) {
            val element = hitboxes.elements[current]!!
            val style = element.node.style
            val scrollsX = style.overflowX == Overflow.Scroll
            val scrollsY = style.overflowY == Overflow.Scroll
            val containerId = hitboxes.ids[current]!!
            val state = if (scrollsX || scrollsY) states[containerId] else null
            if (state != null) {
                val viewport = hitboxes.bounds(current).inset(style.borderWidths).inset(style.coveredEdges)
                val byY = if (scrollsY) scrollBy(state, vertical = true, revealDelta(top, bottom, viewport.top, viewport.bottom)) else 0f
                val byX = if (scrollsX) scrollBy(state, vertical = false, revealDelta(left, right, viewport.left, viewport.right)) else 0f
                // The target moves with the content, and the next container out reveals it there.
                top -= byY
                bottom -= byY
                left -= byX
                right -= byX
                if (byX != 0f || byY != 0f) {
                    invalidate(containerId)
                    scrolled = true
                }
            }
            // A popover is painted over the window, not in the containers around its anchor:
            // scrolling those would move the anchor, and the popover with it, out of view.
            if (element.endsPointerChain) break
            current = hitboxes.parents[current]
        }
        return scrolled
    }

    /** Scrolls [state] by [delta] along one axis, within its range; returns how far it moved. */
    private fun scrollBy(state: ElementState, vertical: Boolean, delta: Float): Float {
        if (delta == 0f) return 0f
        return scrollTo(state, vertical, (if (vertical) state.offsetY else state.scrollX.toDouble()) + delta)
    }

    /** Scrolls [state] to [offset] along one axis, within its range; returns how far it moved. */
    private fun scrollTo(state: ElementState, vertical: Boolean, offset: Double): Float {
        // What a step of the wheel had left would lead away from there again.
        if (vertical) {
            val before = state.offsetY
            state.offsetY = offset.coerceIn(0.0, state.rangeY)
            state.glideY = 0.0
            return (state.offsetY - before).toFloat()
        }
        val before = state.scrollX
        state.scrollX = offset.toFloat().coerceIn(0f, state.maxScrollX)
        state.glideX = 0f
        return state.scrollX - before
    }

    /** Whether [now] covers more of the window than [before] at any edge. */
    private fun covers(now: Edges, before: Edges): Boolean =
        now.top > before.top || now.right > before.right || now.bottom > before.bottom || now.left > before.left

    // -----------------------------------------------------------------------------------------
    // Scrollbars
    // -----------------------------------------------------------------------------------------

    /** Whether the thumb of a scrollbar of [id] is being dragged; it is drawn darker then. */
    internal fun isDraggingScrollbar(id: ElementId): Boolean = draggingThumb && scrollbarPress == id

    /**
     * A press on a scrollbar that is shown: on the thumb it starts a drag, on the track it scrolls
     * a page towards the press. Returns `false` if [point] is on no scrollbar.
     */
    private fun pressScrollbar(at: Point): Boolean {
        var index = hitboxes.indexAt(at.x, at.y)
        while (index >= 0) {
            val id = hitboxes.ids[index]!!
            val state = states[id]
            if (state != null && state.scrollbarsShown) {
                val point = pointFor(index, at)
                val style = hitboxes.elements[index]!!.node.style
                val inner = hitboxes.bounds(index).inset(style.borderWidths)
                val onVertical = state.maxScrollY > 0f && style.overflowY == Overflow.Scroll &&
                    point.x >= inner.right - Scrollbar.GRIP && point.x < inner.right &&
                    point.y >= inner.top && point.y < inner.bottom
                if (onVertical) return pressBar(id, state, vertical = true, point.y, inner.top, inner.height)
                val onHorizontal = state.maxScrollX > 0f && style.overflowX == Overflow.Scroll &&
                    point.y >= inner.bottom - Scrollbar.GRIP && point.y < inner.bottom &&
                    point.x >= inner.left && point.x < inner.right
                if (onHorizontal) return pressBar(id, state, vertical = false, point.x, inner.left, inner.width)
            }
            index = hitboxes.parents[index]
        }
        return false
    }

    private fun pressBar(id: ElementId, state: ElementState, vertical: Boolean, at: Float, start: Float, extent: Float): Boolean {
        val track = extent - 2 * Scrollbar.INSET
        val max = if (vertical) state.maxScrollY else state.maxScrollX
        val scroll = if (vertical) state.scrollY else state.scrollX
        val thumb = Scrollbar.thumbLength(track, extent, max)
        val thumbStart = start + Scrollbar.INSET + Scrollbar.thumbOffset(track, thumb, scroll, max)
        // The press is the scrollbar's until the button comes up, also on the track: the release
        // must not reach the content.
        scrollbarPress = id
        dragVertical = vertical
        draggingThumb = at >= thumbStart && at < thumbStart + thumb
        dragGrab = at - thumbStart
        if (!draggingThumb) scrollBy(state, vertical, if (at < thumbStart) -extent else extent)
        invalidate(id)
        return true
    }

    /** Moves the dragged thumb so that the point where it was grabbed is at [point]. */
    private fun dragScrollbar(id: ElementId, at: Point) {
        if (!draggingThumb) return
        val index = hitboxes.indexOf(id)
        val state = states[id]
        if (index < 0 || state == null) {
            endScrollbarDrag()
            return
        }
        val point = pointFor(index, at)
        val inner = hitboxes.bounds(index).inset(hitboxes.elements[index]!!.node.style.borderWidths)
        val vertical = dragVertical
        val start = if (vertical) inner.top else inner.left
        val extent = if (vertical) inner.height else inner.width
        val max = if (vertical) state.maxScrollY else state.maxScrollX
        val track = extent - 2 * Scrollbar.INSET
        val thumb = Scrollbar.thumbLength(track, extent, max)
        val offset = (if (vertical) point.y else point.x) - dragGrab - start - Scrollbar.INSET
        val target = Scrollbar.scrollFor(offset, track, thumb, if (vertical) state.rangeY else max.toDouble())
        if (scrollTo(state, vertical, target) != 0f) invalidate(id)
    }

    private fun endScrollbarDrag() {
        val id = scrollbarPress ?: return
        scrollbarPress = null
        draggingThumb = false
        // The thumb goes back to its colour, or away if the pointer left the container.
        invalidate(id)
    }

    // -----------------------------------------------------------------------------------------
    // Input, called by the host
    // -----------------------------------------------------------------------------------------

    /** Hitboxes under [point], innermost first, followed by its interactive ancestors. */
    private fun chainAt(point: Point): List<Hitbox> = pointerChain(chainFrom(hitboxes.indexAt(point.x, point.y)))

    /**
     * [chain] up to a popover's box or scrim: presses, clicks and the wheel stay inside a
     * popover, so a press on a menu's separator does not reach the button it hangs from.
     * Keys, actions and hover go on to the anchor.
     */
    private fun pointerChain(chain: List<Hitbox>): List<Hitbox> {
        for (i in chain.indices) if (chain[i].element.endsPointerChain && i < chain.size - 1) return chain.subList(0, i + 1)
        return chain
    }

    /** Like [chainAt], through popovers to their anchors, for hover. */
    private fun hoverChainAt(point: Point): List<Hitbox> = chainFrom(hitboxes.indexAt(point.x, point.y))

    private fun chainOf(id: ElementId?): List<Hitbox> =
        if (id == null) emptyList() else chainFrom(hitboxes.indexOf(id))

    /**
     * Says where [event] is handled next: in the box of [hitbox]. An element painted turned
     * ([rotate]) gets the pointer, and a wheel's, a pinch's or a fling's distance, as they are
     * for it, before the turn, so that they go with its box; the elements around it get them
     * as the host gave them.
     */
    private fun place(event: InputEvent, hitbox: Hitbox) {
        event.bounds = hitbox.bounds
        val turn = hitbox.turn
        var given = event.windowPoint
        if (turn < 0 && given == null) return
        if (given == null) {
            given = event.point ?: return
            event.windowPoint = given
            when (event) {
                is ScrollEvent -> { event.windowDistanceX = event.deltaX; event.windowDistanceY = event.deltaY }
                is PinchEvent -> { event.windowDistanceX = event.panX; event.windowDistanceY = event.panY }
                is MouseEvent -> { event.windowDistanceX = event.velocityX; event.windowDistanceY = event.velocityY }
                else -> {}
            }
        }
        hitboxes.toLocal(turn, given.x, given.y, clipped = false)
        event.point = if (turn < 0) given else Point(hitboxes.mappedX, hitboxes.mappedY)
        if (event.windowDistanceX.isNaN()) return
        hitboxes.toLocalDistance(turn, event.windowDistanceX, event.windowDistanceY)
        when (event) {
            is ScrollEvent -> { event.deltaX = hitboxes.mappedX; event.deltaY = hitboxes.mappedY }
            is PinchEvent -> { event.panX = hitboxes.mappedX; event.panY = hitboxes.mappedY }
            is MouseEvent -> { event.velocityX = hitboxes.mappedX; event.velocityY = hitboxes.mappedY }
            else -> {}
        }
    }

    private inline fun <E : InputEvent> bubble(chain: List<Hitbox>, event: E, handler: (Div) -> ((E) -> Unit)?): Boolean =
        taker(chain, event, handler) != null

    /** Hands [event] up [chain]; the element that took it (or that is disabled, and ends the way), `null` for none. */
    private inline fun <E : InputEvent> taker(chain: List<Hitbox>, event: E, handler: (Div) -> ((E) -> Unit)?): Hitbox? {
        for (hitbox in chain) {
            val element = hitbox.element
            if (!element.enabled) return hitbox
            val callback = handler(element) ?: continue
            place(event, hitbox)
            event.window = this
            event.propagating = false
            callback(event)
            if (!event.propagating) return hitbox
        }
        return null
    }

    // The hitboxes under the pointer as [updateHover] last found them, topmost first. Nearly
    // every frame finds the same ones: comparing them with these takes no list and no set,
    // which a frame with the pointer over the window made each time before.
    private var hoverChain = arrayOfNulls<ElementId>(8)
    private var hoverCount = 0

    /** Whether the hitbox at [top] and its interactive ancestors are those of [hoverChain]. */
    private fun hoverIsAsBefore(top: Int): Boolean {
        var index = top
        var n = 0
        while (index >= 0) {
            if (n >= hoverCount || hitboxes.ids[index] != hoverChain[n]) return false
            n++
            index = hitboxes.parents[index]
        }
        return n == hoverCount
    }

    private fun updateHover() {
        val point = mouse
        val top = if (point == null) -1 else hitboxes.indexAt(point.x, point.y)
        if (!hoverIsAsBefore(top)) hoverChanged(chainFrom(top))
        var wanted = Cursor.Default
        var index = top
        while (index >= 0) {
            val element = hitboxes.elements[index]!!
            val own = if (element.enabled) element.style.cursor else Cursor.Default
            if (own != null) {
                wanted = own
                break
            }
            index = hitboxes.parents[index]
        }
        if (wanted != cursor) {
            cursor = wanted
            host.setCursor(wanted)
        }
    }

    private fun hoverChanged(chain: List<Hitbox>) {
        if (chain.size > hoverChain.size) hoverChain = arrayOfNulls(chain.size * 2)
        hoverChain.fill(null, 0, hoverCount)
        for (i in chain.indices) hoverChain[i] = chain[i].id
        hoverCount = chain.size
        val now = HashSet<ElementId>(chain.size)
        for (hitbox in chain) now.add(hitbox.id)
        val on = chain.firstOrNull()?.id
        if (on != pointerOn) {
            // A popover that a key opened or closed over the pointer's wish hears of the move.
            pointerOn = on
            for (k in heldPopovers.indices.reversed()) {
                val id = heldPopovers[k]
                // Its menu may be gone since.
                if (hitboxes.indexOf(id) < 0) heldPopovers.removeAt(k) else invalidate(id)
            }
        }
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
    }

    fun mouseMove(x: Float, y: Float, modifiers: Modifiers = Modifiers.None) {
        val point = Point(x, y)
        mouse = point
        endWheelLatch(x, y)
        updateHover()
        // The overlay follows the pointer.
        if (inspector != null) scheduleFrame()
        val dragged = scrollbarPress
        if (dragged != null) {
            dragScrollbar(dragged, point)
            return
        }
        if (dragging != null) {
            sendDrag(GesturePhase.Move, x, y, modifiers)
            return
        }
        val chain = if (pressed.isNotEmpty()) pressed.mapNotNull { hitbox(it) } else chainAt(point)
        if (pressed.isNotEmpty() && beginDrag(chain, x, y, modifiers)) return
        bubble(chain, MouseEvent(point, MouseButton.Left, modifiers, isDragging = pressed.isNotEmpty(), pointer = pointerKind)) { it.mouseMoveHandler }
    }

    /**
     * Gives a press that has just moved far enough to the innermost element of [chain] that
     * drags that way ([Div.onDrag]); `true` when one took it. That is asked once a press: one
     * that began up a list does not become a swipe because it bends later.
     */
    private fun beginDrag(chain: List<Hitbox>, x: Float, y: Float, modifiers: Modifiers): Boolean {
        if (dragDecided || pressClaimed) return false
        val dx = x - pressX
        val dy = y - pressY
        if (hypot(dx, dy) <= dragSlop(pointerKind)) return false
        dragDecided = true
        for (hitbox in chain) {
            val element = hitbox.element
            if (!element.enabled) return false
            val plain = element.dragHandler != null && dragFits(hitbox, dx, dy)
            // Only a finger has a long press to wait for.
            val held = !plain && element.heldDragHandler != null && pointerKind != PointerKind.Touch
            if ((plain || held) && startDrag(hitbox, held, modifiers)) {
                // The handler, or one that let go, may have ended the press.
                if (dragging != null) sendDrag(GesturePhase.Move, x, y, modifiers)
                return true
            }
            if (hitbox.id == pressTaker) return false
        }
        return false
    }

    /**
     * Gives a press that the element [from] made a gesture of its own ([claimPress]) to what is
     * around it: the innermost element there that drags the way the pointer just went, by
     * ([dx], [dy]), has it as its drag ([Div.onDrag]) from here on, begun at ([x], [y]), where
     * the pointer is now. A photo that is zoomed and panned to its edge gives the press to the
     * pager that way. `false` when nothing around takes it; [from] then keeps the press.
     */
    internal fun handPressOver(from: ElementId, x: Float, y: Float, dx: Float, dy: Float, modifiers: Modifiers = Modifiers.None): Boolean {
        if (pressed.isEmpty() || dragging != null) return false
        var inside = true
        for (id in pressed) {
            if (inside) {
                if (id == from) inside = false
                continue
            }
            val hitbox = hitbox(id) ?: continue
            val element = hitbox.element
            if (!element.enabled) return false
            if (element.dragHandler != null && dragFits(hitbox, dx, dy)) {
                val pressedX = pressX
                val pressedY = pressY
                // The drag counts its way from where it takes over, not from where the finger went down.
                pressX = x
                pressY = y
                if (startDrag(hitbox, held = false, modifiers)) {
                    dragDecided = true
                    return true
                }
                pressX = pressedX
                pressY = pressedY
            }
            if (id == pressTaker) return false
        }
        return false
    }

    /** How far a press of [pointer] moves until it is a drag ([Div.onDrag]), in logical pixels. */
    internal fun dragSlop(pointer: PointerKind): Float = if (pointer == PointerKind.Touch) touchSettings.slop else MOUSE_DRAG_SLOP

    /**
     * Begins the drag of the element of [hitbox] where it was pressed, with its handler for a
     * drag after a long press if [held]; `false` when the element passes it on.
     */
    private fun startDrag(hitbox: Hitbox, held: Boolean, modifiers: Modifiers): Boolean {
        val element = hitbox.element
        val handler = (if (held) element.heldDragHandler else element.dragHandler) ?: return false
        dragPointer = pointerKind
        dragScrolledX = 0f
        dragScrolledY = 0f
        dragShiftX = 0f
        dragShiftY = 0f
        val event = dragEvent(hitbox, GesturePhase.Start, pressX, pressY, 0f, 0f, 0f, 0f, false, modifiers)
        handler(event)
        // The handler may have ended the press itself, by closing what it is in.
        if (pressed.isEmpty()) return true
        if (event.propagating) return false
        dragging = hitbox.id
        dragHeld = held
        dragX = pressX
        dragY = pressY
        dragZone = event.edgeZone
        dragScrollNanos = -1L
        dragScrollers = if (dragZone <= 0f) emptyList() else pointerChain(chainFrom(hitboxes.indexOf(hitbox.id)))
            .filter { it.turn < 0 && (it.element.style.overflowX == Overflow.Scroll || it.element.style.overflowY == Overflow.Scroll) }
            .map { it.id }
        claimPress()
        leavePressTo(hitbox.id)
        return true
    }

    /**
     * Scrolls what the dragged element lies in while the pointer is near its edge, and tells the
     * drag; before each frame. See [DragEvent.scrollAtEdges].
     */
    private fun scrollAtEdges(timeNanos: Long) {
        if (dragging == null || dragScrollers.isEmpty()) return
        val before = dragScrollNanos
        dragScrollNanos = -1L
        // Moved a little by a finger that rests is not a wish to go anywhere.
        if (hypot(dragX - pressX, dragY - pressY) <= touchSettings.slop) return
        // The first frame near an edge starts the clock.
        val seconds = if (before < 0) 0f else ((timeNanos - before) / 1e9f).coerceIn(0f, 0.05f)
        var goesX = false
        var goesY = false
        for (id in dragScrollers) {
            val hitbox = hitbox(id) ?: continue
            val state = states[id] ?: continue
            val style = hitbox.element.style
            val bounds = hitbox.bounds
            if (!goesX && style.overflowX == Overflow.Scroll) {
                val pull = edgePull(dragX - bounds.left, bounds.width)
                if (pull < 0f && state.scrollX > 0f || pull > 0f && state.scrollX < state.maxScrollX) {
                    goesX = true
                    val by = scrollBy(state, false, pull * EDGE_SPEED * seconds)
                    if (by != 0f) passedUnderDrag(id, by, 0f)
                }
            }
            if (!goesY && style.overflowY == Overflow.Scroll) {
                val pull = edgePull(dragY - bounds.top, bounds.height)
                if (pull < 0f && state.offsetY > 0.0 || pull > 0f && state.offsetY < state.rangeY) {
                    goesY = true
                    val by = scrollBy(state, true, pull * EDGE_SPEED * seconds)
                    if (by != 0f) passedUnderDrag(id, 0f, by)
                }
            }
        }
        if (!goesX && !goesY) return
        dragScrollNanos = timeNanos
        // Before the frame, where a request for an animation frame would be forgotten.
        scheduleFrame()
        if (seconds > 0f) sendDrag(GesturePhase.Move, dragX, dragY, dragModifiers)
    }

    /** The container [id] around the dragged element, or that element itself, scrolled by ([dx], [dy]). */
    private fun passedUnderDrag(id: ElementId, dx: Float, dy: Float) {
        invalidate(id)
        dragScrolledX += dx
        dragScrolledY += dy
        if (id != dragging) {
            dragShiftX += dx
            dragShiftY += dy
        }
    }

    /** How strongly a pointer at [at] in a box of [size] pulls at its nearer edge: -1 at the first, 1 at the last, 0 away from both. */
    private fun edgePull(at: Float, size: Float): Float {
        // In a low box the middle has to stay free of it.
        val zone = min(dragZone, size / 4)
        val into = when {
            zone <= 0f -> 0f
            at < zone -> (at - zone) / zone
            at > size - zone -> (at - size + zone) / zone
            else -> 0f
        }.coerceIn(-1f, 1f)
        // Slow at first, to stop at the place that comes into view.
        return into * abs(into)
    }

    /**
     * The press is the drag of [element] from here on, and of nothing else: the other elements
     * that had it let go, as they do when a list scrolls. Otherwise a pager around the element
     * would take the speed of its release for a flick of its own.
     */
    private fun leavePressTo(element: ElementId) {
        val others = pressed.filter { it != element }
        pressed = listOf(element)
        for (id in active) if (id != element && elementOf(id)?.activeStyle != null) invalidate(id)
        active = setOf(element)
        requestFrame()
        for (id in others) elementOf(id)?.pressCancelHandler?.invoke()
    }

    /** `true` while an element's drag ([Div.onDrag]) has the press. */
    internal val isDragging: Boolean get() = dragging != null

    /** Tells the element that is dragged about the pointer at ([x], [y]); nobody, if it is not shown any more. */
    private fun sendDrag(
        phase: GesturePhase,
        x: Float,
        y: Float,
        modifiers: Modifiers = Modifiers.None,
        velocityX: Float = 0f,
        velocityY: Float = 0f,
        cancelled: Boolean = false,
    ) {
        val dx = x - dragX
        val dy = y - dragY
        dragModifiers = modifiers
        dragX = x
        dragY = y
        val hitbox = hitbox(dragging ?: return) ?: return
        val handler = (if (dragHeld) hitbox.element.heldDragHandler else hitbox.element.dragHandler) ?: return
        handler(dragEvent(hitbox, phase, x, y, dx, dy, velocityX, velocityY, cancelled, modifiers))
    }

    /** A [DragEvent] for the element of [hitbox], with everything as it is for an element painted turned. */
    private fun dragEvent(
        hitbox: Hitbox, phase: GesturePhase, x: Float, y: Float, dx: Float, dy: Float,
        velocityX: Float, velocityY: Float, cancelled: Boolean, modifiers: Modifiers,
    ): DragEvent {
        val turn = hitbox.turn
        hitboxes.toLocal(turn, x, y, clipped = false)
        val position = if (turn < 0) Point(x, y) else Point(hitboxes.mappedX, hitboxes.mappedY)
        val step = turned(turn, dx, dy)
        val moved = turned(turn, x - pressX, y - pressY)
        val speed = turned(turn, velocityX, velocityY)
        val event = DragEvent(phase, position, step.x, step.y, moved.x, moved.y, speed.x, speed.y, cancelled, dragPointer, modifiers)
        val at = hitbox.bounds
        event.bounds = if (dragShiftX == 0f && dragShiftY == 0f) at else Rect(at.x - dragShiftX, at.y - dragShiftY, at.width, at.height)
        event.window = this
        val scrolled = turned(turn, dragScrolledX, dragScrolledY)
        event.scrolledX = scrolled.x
        event.scrolledY = scrolled.y
        return event
    }

    /** Whether a pointer that moved by ([dx], [dy]) went the way the element of [hitbox] drags, along its own axes. */
    private fun dragFits(hitbox: Hitbox, dx: Float, dy: Float): Boolean {
        val moved = turned(hitbox.turn, dx, dy)
        return hitbox.element.dragAxis.fits(moved.x, moved.y)
    }

    private fun turned(turn: Int, dx: Float, dy: Float): Point {
        if (turn < 0) return Point(dx, dy)
        hitboxes.toLocalDistance(turn, dx, dy)
        return Point(hitboxes.mappedX, hitboxes.mappedY)
    }

    fun mouseExit() {
        mouse = null
        if (inspector != null) scheduleFrame()
        updateHover()
    }

    /**
     * A button went down at ([x], [y]). The left one moves focus to the focusable element there,
     * or takes it away. With [touch], that happens in [mouseUp] instead, and not at all if the
     * host calls [cancelPress] first because the touch became a scroll.
     *
     * [sharedWith] is the key of a [PlatformView] whose native view took the press too (see
     * [platformViewAt]): the elements here see it, but it moves no focus and makes no click,
     * and [holdPress] takes it from the native view.
     */
    fun mouseDown(
        x: Float,
        y: Float,
        button: MouseButton = MouseButton.Left,
        modifiers: Modifiers = Modifiers.None,
        clickCount: Int = 1,
        touch: Boolean = false,
        sharedWith: Any? = null,
    ) {
        showAtOnce()
        val point = Point(x, y)
        mouse = point
        // A press starts something new; a fling still running belongs to the last gesture.
        scrollLatch = null
        // What is pressed must not move away under the pointer.
        stopGliding()
        updateHover()
        outsidePress = null
        if (openPopovers.isNotEmpty()) {
            if (touch) outsidePress = point else closePopoversOutside(point)
        }
        // The scrollbars are drawn over the content and take the press before it.
        if (button == MouseButton.Left && pressScrollbar(point)) return
        val chain = chainAt(point)
        if (button == MouseButton.Left) {
            pressed = chain.map { it.id }
            pressHeld = false
            pressX = x
            pressY = y
            pressTaker = null
            dragDecided = false
            platformPress = sharedWith
            platformPressTaken = false
            active = pressed.toSet()
            for (hitbox in chain) if (hitbox.element.activeStyle != null) invalidate(hitbox.id)
            // A press on a native view is that view's to focus.
            if (sharedWith == null && chain.none { it.element.keepsFocus }) {
                val target = chain.firstOrNull { it.element.focusable && it.element.enabled }?.id
                focusPending = touch
                touchDragged = false
                pendingFocus = if (touch) target else null
                if (!touch) setFocus(target, visible = false)
            } else if (sharedWith == null && composition != null && chain.none { it.id == focused }) {
                // A button that leaves focus in the field (send, a toolbar) acts on its value,
                // which has what is composed only once it is inserted. Soft keyboards compose
                // every word while it is typed.
                endComposition()
            }
        }
        val kind = if (touch) PointerKind.Touch else pointerKind
        val taker = taker(chain, MouseEvent(point, button, modifiers, clickCount, pointer = kind)) { it.mouseDownHandler }
        if (button == MouseButton.Left) pressTaker = taker?.id
        if (button == MouseButton.Right) bubble(chain, MouseEvent(point, button, modifiers, clickCount, pointer = kind)) { it.contextMenuHandler }
    }

    fun mouseUp(
        x: Float,
        y: Float,
        button: MouseButton = MouseButton.Left,
        modifiers: Modifiers = Modifiers.None,
        clickCount: Int = 1,
    ) {
        showAtOnce()
        val point = Point(x, y)
        mouse = point
        if (button == MouseButton.Left) touchLifted()
        if (button == MouseButton.Left && scrollbarPress != null) {
            endScrollbarDrag()
            updateHover()
            return
        }
        if (button == MouseButton.Left && focusPending) {
            focusPending = false
            val tapped = pendingFocus
            if (touchDragged && chainAt(point).none { it.id == tapped }) {
                // The finger went somewhere else: a swipe over free space beside a text field is
                // no tap there and leaves its keyboard open, as a scroll does. One that slipped
                // a little on what it pressed still means that.
            } else if (tapped != null && tapped == focused) {
                // The user closed the soft keyboard and the field kept focus: a tap asks for it again,
                // as on a native text field.
                if (elementOf(tapped)?.textInputHandler != null) host.setTextInputActive(true)
            } else {
                setFocus(tapped, visible = false)
            }
            pendingFocus = null
        }
        if (button == MouseButton.Left && dragging != null) {
            sendDrag(GesturePhase.End, x, y, modifiers, releaseVelocityX, releaseVelocityY)
            dragging = null
        }
        val wasPressed = pressed
        val releaseChain = if (wasPressed.isNotEmpty()) wasPressed.mapNotNull { hitbox(it) } else chainAt(point)
        val dragged = button == MouseButton.Left && wasPressed.isNotEmpty() && dragDecided
        val release = MouseEvent(point, button, modifiers, clickCount, isDragging = dragged, pointer = pointerKind)
        release.velocityX = releaseVelocityX
        release.velocityY = releaseVelocityY
        bubble(releaseChain, release) { it.mouseUpHandler }
        if (button == MouseButton.Left) {
            // A press that a native view had is its click, not one of the elements around it,
            // and a long press is not a click either.
            if (platformPress == null && !clickSuppressed && !pressClaimed) {
                val pressedSet = wasPressed.toSet()
                val clickChain = chainAt(point).filter { it.id in pressedSet }
                bubble(clickChain, MouseEvent(point, button, modifiers, clickCount, pointer = pointerKind)) { it.clickHandler }
            }
            releasePress()
        }
        updateHover()
    }

    /**
     * Forgets the current press without producing a click or, for a touch, moving focus. Hosts
     * call this when a touch turns into a scroll gesture.
     */
    fun cancelPress() {
        endScrollbarDrag()
        focusPending = false
        pendingFocus = null
        val wasPressed = pressed
        if (dragging != null) {
            sendDrag(GesturePhase.End, dragX, dragY, cancelled = true)
            dragging = null
        }
        releasePress()
        // The elements that had the press hear that it ended, innermost first, as a release
        // would bubble: without it a gesture they follow would stay half done.
        for (id in wasPressed) elementOf(id)?.pressCancelHandler?.invoke()
    }

    /**
     * Keeps the press in progress from turning into a scroll. Until the finger lifts, [canScroll]
     * answers `false`, so a touch host goes on sending its moves as a drag ([mouseMove] with
     * `isDragging`) even over a list that could scroll. An element calls it when the press has
     * become a gesture of its own: a long press that picks an item up to drag it out of a list.
     * A press shared with a [PlatformView] is taken from its native view
     * ([WindowHost.takePlatformPress]). Does nothing when no press is in progress.
     */
    fun holdPress() {
        if (pressed.isEmpty()) return
        pressHeld = true
        val key = platformPress
        if (key != null && !platformPressTaken) {
            platformPressTaken = true
            host.takePlatformPress(key)
        }
    }

    /**
     * Holds the press ([holdPress]) and takes its click away: an element's own gesture (a sheet
     * dragged down) has it, and what is under the finger when it lifts was not tapped. As when a
     * list scrolls, a finger then leaves focus, and with it the soft keyboard, where it is. For
     * gestures built from [Div.onMouseMove]; [Div.onDrag] does it by itself.
     */
    fun claimPress() {
        if (pressed.isEmpty()) return
        holdPress()
        focusPending = false
        pendingFocus = null
        pressClaimed = true
    }

    private fun releasePress() {
        pressClaimed = false
        pressHeld = false
        platformPress = null
        platformPressTaken = false
        dragging = null
        dragScrollers = emptyList()
        pressTaker = null
        pressed = emptyList()
        if (active.isNotEmpty()) {
            for (id in active) if (elementOf(id)?.activeStyle != null) invalidate(id)
            active = emptySet()
            requestFrame()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Touch (roadmap I4)
    // -----------------------------------------------------------------------------------------

    /** How this window tells touch gestures apart; a host sets its platform's values. */
    val touchSettings = TouchSettings()

    private val touch = TouchRecognizer(this)

    // What the pointer events in progress come from, for [MouseEvent.pointer].
    private var pointerKind = PointerKind.Mouse

    // Set while a long press ends: its lift is no click.
    private var clickSuppressed = false

    // The finger's speed while a touch's drag ends, for [MouseEvent.velocityX] of its mouseUp.
    private var releaseVelocityX = 0f
    private var releaseVelocityY = 0f

    /** Runs [block] (a touch's [mouseUp]) with the speed the finger lifted at. */
    internal inline fun withReleaseVelocity(vx: Float, vy: Float, block: () -> Unit) {
        releaseVelocityX = vx
        releaseVelocityY = vy
        try {
            block()
        } finally {
            releaseVelocityX = 0f
            releaseVelocityY = 0f
        }
    }

    /**
     * A finger [pointerId] touched the screen at ([x], [y]) at [timeMillis] (any clock of the
     * host's, the same for all its touches). The window works out the gesture from here on, as
     * [TouchRecognizer] says: a tap is a click, a drag moves what it pressed, a drag over a
     * list scrolls it and flings when the finger lifts fast, a finger that stays is a long
     * press ([Div.onLongPress]), two taps are a double tap ([Div.onDoubleTap]) and a second
     * finger a pinch ([Div.onPinch]). Elements see the touch as pointer events with
     * [PointerKind.Touch], so what works with a mouse works with a finger. A finger that comes
     * down on an element with [Div.onTouch] goes to that element alone, as it is, and takes no
     * part in the gestures: several of them can be down at once.
     *
     * [sharedWith] is the key of a [PlatformView] whose native view took the touch too, see
     * [mouseDown].
     */
    fun touchDown(pointerId: Int, x: Float, y: Float, timeMillis: Long, sharedWith: Any? = null) {
        showAtOnce()
        // An element with onTouch takes the finger as it is (K15), before any gesture sees it.
        if (takeFinger(pointerId, x, y, timeMillis)) return
        touch.down(pointerId, x, y, timeMillis, sharedWith)
    }

    /** Finger [pointerId] moved to ([x], [y]); see [touchDown]. */
    fun touchMove(pointerId: Int, x: Float, y: Float, timeMillis: Long) {
        if (fingers.isNotEmpty() && sendToFinger(pointerId, x, y, TouchPhase.Move, timeMillis)) return
        touch.move(pointerId, x, y, timeMillis)
    }

    /** Finger [pointerId] left the screen at ([x], [y]); see [touchDown]. */
    fun touchUp(pointerId: Int, x: Float, y: Float, timeMillis: Long) {
        showAtOnce()
        if (fingers.isNotEmpty() && sendToFinger(pointerId, x, y, TouchPhase.Up, timeMillis)) return
        touch.up(pointerId, x, y, timeMillis)
    }

    /** The system took the touch in progress (a gesture of its own): it ends without effect. */
    fun touchCancel() {
        if (fingers.isNotEmpty()) {
            for (id in fingers.keys.toList()) {
                val finger = fingers[id] ?: continue
                sendToFinger(id, finger.x, finger.y, TouchPhase.Cancel, finger.time)
            }
        }
        touch.cancel()
    }

    /** A finger an element took with [Div.onTouch]: the element, and where the finger was last. */
    private class Finger(val id: ElementId, val element: Div, var x: Float, var y: Float, var time: Long)

    // The fingers that elements took with onTouch, by the host's pointer id.
    private val fingers = HashMap<Int, Finger>()

    /** Offers a finger that came down to the elements under it with [Div.onTouch]; `true` when one took it. */
    private fun takeFinger(pointerId: Int, x: Float, y: Float, time: Long): Boolean {
        val point = Point(x, y)
        val chain = chainAt(point)
        for (hitbox in chain) {
            val element = hitbox.element
            val handler = element.touchHandler ?: continue
            if (!element.enabled) return false
            val event = TouchEvent(pointerId, point, TouchPhase.Down, time)
            place(event, hitbox)
            event.window = this
            handler(event)
            if (!event.propagating) {
                fingers[pointerId] = Finger(hitbox.id, element, x, y, time)
                return true
            }
        }
        return false
    }

    /** Hands a step of a finger an element took to that element; `false` for a finger it does not hold. */
    private fun sendToFinger(pointerId: Int, x: Float, y: Float, phase: TouchPhase, time: Long): Boolean {
        val finger = fingers[pointerId] ?: return false
        finger.x = x; finger.y = y; finger.time = time
        if (phase == TouchPhase.Up || phase == TouchPhase.Cancel) fingers.remove(pointerId)
        // The element as the last frame painted it: a view rendered again since the finger came
        // down has a new handler, which sees the state it was rendered with.
        val current = hitbox(finger.id)
        val element = current?.element ?: finger.element
        val handler = element.touchHandler ?: finger.element.touchHandler ?: return true
        val event = TouchEvent(pointerId, Point(x, y), phase, time)
        if (current != null) place(event, current)
        event.window = this
        handler(event)
        return true
    }

    /**
     * The part of the window that elements marked with [Div.inputMethodArea] cover, as the last
     * frame painted them (the smallest rectangle around them all), or `null` when none is
     * shown. An input method's host reports it to the system as the part of the keyboard that
     * covers the app (roadmap K15).
     */
    fun inputMethodArea(): Rect? = hitboxes.inputMethodArea()

    /**
     * How tall the content of the window would be at [width] if it decided its own height, as
     * the last frame laid it out; `NaN` before the first frame. A host whose window takes the
     * height of its content, as an input method's view does (roadmap K15), measures with it.
     */
    fun contentHeight(width: Float): Float {
        val node = rootNode ?: return Float.NaN
        return layoutEngine.measureHeight(node, width)
    }

    /**
     * Whether the touch in progress scrolls: a host that sits in scrolling containers of its
     * own (an Android view inside a `ScrollView`) keeps the touch from them then.
     */
    val isTouchScrolling: Boolean get() = touch.scrolling

    /** Whether a fling is moving a list; it stops with the next touch. */
    val isFlinging: Boolean get() = touch.flinging

    internal inline fun <T> asTouch(block: () -> T): T {
        val before = pointerKind
        pointerKind = PointerKind.Touch
        try {
            return block()
        } finally {
            pointerKind = before
        }
    }

    internal fun mouseUpWithoutClick(x: Float, y: Float, clickCount: Int) {
        clickSuppressed = true
        try {
            mouseUp(x, y, clickCount = clickCount)
        } finally {
            clickSuppressed = false
        }
    }

    /** The finger lifted: the popovers it landed outside of close (see [outsidePress]). */
    internal fun touchLifted() {
        val point = outsidePress ?: return
        outsidePress = null
        if (openPopovers.isNotEmpty()) closePopoversOutside(point)
    }

    /** The platform took the touch back: it closes nothing. */
    internal fun touchTakenBack() {
        outsidePress = null
    }

    /** The touch became a scroll: what it pressed lets go, and a native view that shared it loses it. */
    internal fun touchBecameScroll() {
        val key = platformPress
        cancelPress()
        mouseExit()
        if (key != null) host.takePlatformPress(key)
    }

    /** The touch went too far for a tap and scrolls nothing: see [touchDragged]. */
    internal fun touchBecameDrag() {
        touchDragged = true
    }

    internal fun wantsLongPress(x: Float, y: Float): Boolean =
        chainAt(Point(x, y)).any { it.element.longPressHandler != null || it.element.heldDragHandler != null }

    /** Gives the long press to the pressed elements; `true` when one took it. */
    internal fun dispatchLongPress(x: Float, y: Float): Boolean {
        if (pressed.isEmpty()) return false
        val chain = pressed.mapNotNull { hitbox(it) }
        val event = MouseEvent(Point(x, y), pointer = PointerKind.Touch)
        for (hitbox in chain) {
            val element = hitbox.element
            if (!element.enabled) return false
            if (element.heldDragHandler != null) {
                if (!pressClaimed && startDrag(hitbox, held = true, Modifiers.None)) return true
                continue
            }
            val handler = element.longPressHandler ?: continue
            place(event, hitbox)
            event.window = this
            event.propagating = false
            handler(event)
            if (!event.propagating) return true
        }
        return false
    }

    internal fun dispatchDoubleTap(x: Float, y: Float) {
        val point = Point(x, y)
        bubble(chainAt(point), MouseEvent(point, clickCount = 2, pointer = PointerKind.Touch)) { it.doubleTapHandler }
    }

    /** The innermost element with [Div.onPinch] at this point and those around it; none where nothing pinches. */
    internal fun pinchedAt(x: Float, y: Float): List<ElementId> {
        val chain = chainAt(Point(x, y))
        val first = chain.indexOfFirst { it.element.pinchHandler != null }
        return if (first < 0) emptyList() else chain.subList(first, chain.size).map { it.id }
    }

    /** Hands a step of a pinch to the elements [pinched], as the last frame painted them. */
    internal fun dispatchPinch(pinched: List<ElementId>, event: PinchEvent) {
        bubble(pinched.mapNotNull { hitbox(it) }, event) { it.pinchHandler }
    }

    /**
     * Whether files let go at this point would find an element with [Div.onFileDrop]: what a
     * host that cannot tell the window of the drag ([dragFiles]) asks, to show the pointer that
     * says so.
     */
    fun acceptsFiles(x: Float, y: Float): Boolean = fileTakerAt(Point(x, y)) != null

    private fun fileTakerAt(point: Point): Hitbox? {
        for (hitbox in chainAt(point)) {
            if (!hitbox.element.enabled) return null
            if (hitbox.element.fileDropHandler != null) return hitbox
        }
        return null
    }

    /**
     * Files and folders of another program are dragged over the window and are at this point
     * now: the element that would take them shows it ([Div.filesOver], [Div.onFilesOver]).
     * Returns whether one would, for the pointer the host shows. [dropFiles] or
     * [dragFilesExit] ends it.
     */
    fun dragFiles(x: Float, y: Float): Boolean {
        filesAt = Point(x, y)
        updateFilesOver()
        return filesOver != null
    }

    /** The files that were dragged over the window ([dragFiles]) left it, or the drag was given up. */
    fun dragFilesExit() {
        filesAt = null
        updateFilesOver()
    }

    // After every frame as well: what is under the files can change while they rest.
    private fun updateFilesOver() {
        val at = filesAt
        if (at == null && filesOver == null) return
        val taker = at?.let { fileTakerAt(it) }
        val before = filesOver
        if (taker?.id == before) return
        filesOver = taker?.id
        if (before != null) elementOf(before)?.let { element ->
            if (element.filesOverStyle != null) invalidate(before)
            element.filesOverHandler?.invoke(false)
        }
        if (taker != null) {
            if (taker.element.filesOverStyle != null) invalidate(taker.id)
            taker.element.filesOverHandler?.invoke(true)
        }
    }

    /**
     * Files and folders, dragged out of another program, were let go at this point: the
     * innermost element there with [Div.onFileDrop] hears of them. Returns `false` if none
     * took them, and where nothing was dropped. [paths] are absolute paths of the machine's files,
     * none where the platform does not tell them; [files] are the files to be read
     * ([FileDropEvent.files]).
     */
    fun dropFiles(
        x: Float,
        y: Float,
        paths: List<String>,
        modifiers: Modifiers = Modifiers.None,
        files: List<PickedFile> = emptyList(),
    ): Boolean {
        dragFilesExit()
        if (paths.isEmpty() && files.isEmpty()) return false
        val point = Point(x, y)
        // The pointer was the other program's while it dragged; from here on it is ours again.
        mouseMove(x, y, modifiers)
        return bubble(chainAt(point), FileDropEvent(point, paths.toList(), modifiers, files.toList())) { it.fileDropHandler }
    }

    /**
     * Scrolls whatever is under the pointer. Returns `false` if nothing could scroll.
     *
     * A scroll gesture stays with the container that took its first step, as on every platform:
     * when a page scrolls a list under the pointer, the list does not take over the rest of the
     * gesture. Once that container is at its end, what is left goes to the containers around it.
     * A wheel gesture ends after a pause of half a second or when the pointer moves; one
     * with [touch] (a finger's drag and the fling after it) ends with the next press. A [Pager]
     * keeps only what goes sideways: fingers on a touchpad drift, and a gesture that began so
     * would not reach the list on the page.
     */
    fun scroll(
        x: Float,
        y: Float,
        deltaX: Float,
        deltaY: Float,
        modifiers: Modifiers = Modifiers.None,
        touch: Boolean = false,
    ): Boolean = scroll(ScrollEvent(Point(x, y), deltaX, deltaY, modifiers), touch, inFrames = false)

    /**
     * Like [scroll], for a wheel that turns in whole notches: a container goes the way over the
     * next frames, fast at first, instead of jumping there at once. A touchpad whose system tells
     * it in notches as well (X11's, and so AWT's on Wayland) scrolls smoothly this way. A handler
     * gets the whole distance at once, as it may count steps.
     */
    internal fun scrollInFrames(x: Float, y: Float, deltaX: Float, deltaY: Float, modifiers: Modifiers = Modifiers.None): Boolean =
        scroll(ScrollEvent(Point(x, y), deltaX, deltaY, modifiers), touch = false, inFrames = true)

    private fun scroll(event: ScrollEvent, touch: Boolean, inFrames: Boolean): Boolean {
        val point = event.position
        val now = nowNanos()
        val latched = scrollLatch?.let { id ->
            val alive = if (scrollLatchTouch) touch else !touch && now - scrollLatchNanos < WHEEL_LATCH_MILLIS * 1_000_000L
            if (alive) hitboxes.indexOf(id) else -1
        }?.takeUnless { it >= 0 && hitboxes.elements[it] is Pager && abs(event.deltaY) >= abs(event.deltaX) } ?: -1
        scrollLatchNanos = now
        if (latched >= 0) {
            event.takenBy = scrollLatch
            for (hitbox in pointerChain(chainFrom(latched))) if (scrollOne(hitbox, event, touch, inFrames)) return true
            return false
        }
        scrollLatch = null
        for (hitbox in chainAt(point)) {
            if (scrollOne(hitbox, event, touch, inFrames)) {
                scrollLatch = hitbox.id
                scrollLatchTouch = touch
                scrollLatchX = point.x
                scrollLatchY = point.y
                return true
            }
        }
        return false
    }

    /** Gives [event] to [hitbox]'s wheel handler or scrolls it; `true` if that took the event. */
    private fun scrollOne(hitbox: Hitbox, event: ScrollEvent, touch: Boolean, inFrames: Boolean): Boolean {
        val element = hitbox.element
        // A handler that takes only wheels lets a finger's scroll pass on to the containers around.
        val handler = element.scrollHandler?.takeIf { !touch || element.scrollFingers }
        // Also for the container's own scrolling below: a turned one scrolls along its own axes.
        place(event, hitbox)
        if (handler != null) {
            event.window = this
            event.propagating = false
            handler(event)
            if (!event.propagating) return true
        }
        val scrollsX = element.style.overflowX == Overflow.Scroll
        val scrollsY = element.style.overflowY == Overflow.Scroll
        if (!scrollsX && !scrollsY) return false
        val state = states[hitbox.id] ?: return false
        // From where the last step of the wheel is on its way to, so that none of it is lost.
        val oldX = state.scrollX + state.glideX
        val oldY = state.offsetY + state.glideY
        val newX = if (scrollsX) (oldX + event.deltaX).coerceIn(0f, state.maxScrollX) else state.scrollX
        val newY = if (scrollsY) (oldY + event.deltaY).coerceIn(0.0, state.rangeY) else state.offsetY
        if (newX == oldX && newY == oldY) return false
        // What is carried over the list learns at once what went by under it.
        val underDrag = dragging != null && hitbox.id in dragScrollers
        if (inFrames && !underDrag) {
            glide(hitbox.id, state, newX - state.scrollX, newY - state.offsetY)
            return true
        }
        if (gliding == hitbox.id) stopGliding()
        val byX = newX - state.scrollX
        val byY = (newY - state.offsetY).toFloat()
        state.scrollX = newX
        state.offsetY = newY
        invalidate(hitbox.id)
        if (underDrag) {
            // The wheel turned while something is carried over the list.
            passedUnderDrag(hitbox.id, byX, byY)
            sendDrag(GesturePhase.Move, dragX, dragY, dragModifiers)
        }
        return true
    }

    // The container that is on its way to where the wheel turned it, how far is in its state.
    private var gliding: ElementId? = null
    private var glideNanos = -1L

    private fun glide(id: ElementId, state: ElementState, x: Float, y: Double) {
        if (gliding != id) {
            finishGliding()
            gliding = id
            glideNanos = -1L
        }
        state.glideX = x
        state.glideY = y
        requestFrame()
    }

    /** Goes on with a step of the wheel before the frame [timeNanos] is laid out. */
    private fun glideBeforeFrame(timeNanos: Long) {
        val id = gliding ?: return
        val state = states[id]
        if (state == null || state.glideX == 0f && state.glideY == 0.0) {
            gliding = null
            return
        }
        // The first frame goes the way of one, however soon or late after the wheel it comes: a
        // window at rest may take a while for it.
        val millis = if (glideNanos < 0) GLIDE_START_MILLIS else max(0L, timeNanos - glideNanos) / 1_000_000f
        glideNanos = timeNanos
        val share = 1f - exp(-millis / GLIDE_MILLIS)
        val x = if (abs(state.glideX) <= GLIDE_END) state.glideX else state.glideX * share
        val y = if (abs(state.glideY) <= GLIDE_END) state.glideY else state.glideY * share
        // A list knows better how long it is once more of it was shown: its end may be nearer now.
        state.scrollX = (state.scrollX + x).coerceIn(0f, state.maxScrollX)
        state.offsetY = (state.offsetY + y).coerceIn(0.0, state.rangeY)
        state.glideX -= x
        state.glideY -= y
        invalidate(id)
        if (state.glideX == 0f && state.glideY == 0.0) gliding = null else requestFrame()
    }

    // Another container is scrolled now: this one is where it was going at once.
    private fun finishGliding() {
        val id = gliding ?: return
        states[id]?.let { state ->
            state.scrollX = (state.scrollX + state.glideX).coerceIn(0f, state.maxScrollX)
            state.offsetY = (state.offsetY + state.glideY).coerceIn(0.0, state.rangeY)
            invalidate(id)
        }
        stopGliding()
    }

    private fun stopGliding() {
        val id = gliding ?: return
        gliding = null
        states[id]?.let { state ->
            state.glideX = 0f
            state.glideY = 0.0
        }
    }

    /** Ends a wheel gesture when the pointer moves away from where it started; see [scroll]. */
    private fun endWheelLatch(x: Float, y: Float) {
        if (scrollLatch == null || scrollLatchTouch) return
        if (abs(x - scrollLatchX) > LATCH_MOVE_SLOP || abs(y - scrollLatchY) > LATCH_MOVE_SLOP) scrollLatch = null
    }

    /**
     * Whether a scroll by the given delta at this point would move anything; used for touch
     * gestures. Always `false` while a press is held ([holdPress]), and for a press that an
     * element inside the container takes as a drag ([Div.onDrag]).
     */
    fun canScroll(x: Float, y: Float, deltaX: Float, deltaY: Float): Boolean {
        if (pressHeld) return false
        // An element that would take the press as a drag comes before the containers around it.
        var mayDrag = pressed.isNotEmpty() && !dragDecided
        val chain = chainAt(Point(x, y))
        for (index in chain.indices) {
            val hitbox = chain[index]
            val element = hitbox.element
            if (mayDrag && element.enabled && element.dragHandler != null && dragFits(hitbox, deltaX, deltaY)) return false
            if (!element.enabled || hitbox.id == pressTaker) mayDrag = false
            if (element.scrollHandler != null && element.scrollFingers) return true
            val state = states[hitbox.id] ?: continue
            val scrolls = (element.style.overflowX == Overflow.Scroll && deltaX != 0f &&
                (state.scrollX + deltaX).coerceIn(0f, state.maxScrollX) != state.scrollX) ||
                (element.style.overflowY == Overflow.Scroll && deltaY != 0f &&
                    (state.offsetY + deltaY).coerceIn(0.0, state.rangeY) != state.offsetY)
            // A sheet around the list that can still rise takes the finger first.
            if (scrolls) return !(mayDrag && dragsFirstAround(chain, index, deltaX, deltaY))
        }
        return false
    }

    /**
     * Whether an element around the one at [index] of [chain] takes a press that would scroll
     * by ([deltaX], [deltaY]) as its drag before that scrolls ([Div.dragsBeforeScroll]).
     */
    private fun dragsFirstAround(chain: List<Hitbox>, index: Int, deltaX: Float, deltaY: Float): Boolean {
        for (k in index + 1 until chain.size) {
            val hitbox = chain[k]
            val element = hitbox.element
            if (!element.enabled) return false
            val first = element.dragsBeforeScroll
            // A scroll counts the way the content goes, a drag the way the finger does.
            if (first != null && element.dragHandler != null && dragFits(hitbox, deltaX, deltaY) && first(this, -deltaX, -deltaY)) return true
            if (hitbox.id == pressTaker) return false
        }
        return false
    }

    /**
     * Returns `true` if an element, a key binding ([keymap], [Kpui.keymap]) or a default action
     * (Tab, Enter/Space on a clickable) used the key, or if it started or continued a key
     * sequence. [text] is what the key types, for [KeyEvent.text]; it is not typed into a field,
     * which [textInput] does.
     */
    fun keyDown(key: String, modifiers: Modifiers = Modifiers.None, isRepeat: Boolean = false, text: String? = null): Boolean {
        // A key that is held comes about as often as the frames of a low [maxFrameRate] anyway.
        if (!isRepeat) showAtOnce()
        // A key that reaches the window was not taken by an input method: what follows is typed.
        echo = null
        val event = KeyEvent(key, modifiers, isRepeat, text)
        // Someone using the keyboard needs to see where the keys go, whatever focused it.
        focused?.let { setFocus(it, visible = true) }
        val chain = keyChain()
        if (pendingKeys.isNotEmpty()) {
            if (nowNanos() < pendingDeadline) return continueSequence(chain, event)
            finishSequence(chain)
        }
        return dispatchKey(chain, event, startSequences = true, fromLevel = 0)
    }

    // -----------------------------------------------------------------------------------------
    // Key bindings and actions
    // -----------------------------------------------------------------------------------------

    /**
     * Bindings of this window alone. They count as added after those of [Kpui.keymap], so they
     * override them; see [Keymap] for how a binding is chosen.
     */
    val keymap = Keymap()

    // A key sequence in progress, such as the "ctrl-k" of "ctrl-k ctrl-s": the keys typed so
    // far, the level of the key chain whose binding started it, and when it is given up.
    private val pendingKeys = ArrayList<KeyEvent>()
    private var pendingLevel = 0
    private var pendingDeadline = 0L

    // Set by tests that need time to pass at once; -1 reads the monotonic clock.
    internal var testNanos = -1L

    // The container the scroll gesture in progress belongs to, see [scroll]: whether a finger
    // drives it, when its last step came and where the pointer was when it began.
    private var scrollLatch: ElementId? = null
    private var scrollLatchTouch = false
    private var scrollLatchNanos = 0L
    private var scrollLatchX = 0f
    private var scrollLatchY = 0f

    /**
     * Where keys and actions go: the focused element and its interactive ancestors, innermost
     * first, or the root element alone (whose hitbox has no parent) when nothing has focus.
     */
    private fun keyChain(from: ElementId? = focused): List<Hitbox> {
        val focusChain = chainOf(from)
        if (focusChain.isNotEmpty()) return focusChain
        for (i in 0 until hitboxes.size) if (hitboxes.parents[i] < 0) return listOf(hitboxes.hitbox(i))
        return emptyList()
    }

    /** How far along [chain] keys get: a disabled element stops them, with the elements around it. */
    private fun reachOf(chain: List<Hitbox>): Int {
        for (i in chain.indices) if (!chain[i].element.enabled) return i
        return chain.size
    }

    /** The bindings that match [typed] on [chain], in the order they get their turn. */
    private fun matchKeys(chain: List<Hitbox>, typed: List<KeyEvent>, longer: Boolean): List<KeyMatch> {
        val reach = reachOf(chain)
        val contexts = keyContextsOf(chain)
        return matchBindings(keymaps, typed, longer, rootLevel(chain, reach)) { it.level(contexts, reach) }
    }

    /** Where bindings without a context get their turn: at the outermost element, if keys get there. */
    private fun rootLevel(chain: List<Hitbox>, reach: Int): Int = if (reach == chain.size) maxOf(0, reach - 1) else -1

    /** The key contexts of each element of [chain], for the conditions of bindings to ask. */
    private fun keyContextsOf(chain: List<Hitbox>): List<List<String>?> = chain.map { it.element.keyContexts }

    private val keymaps: Array<Keymap> get() = arrayOf(Kpui.keymap, keymap)

    /**
     * Walks [chain] from [fromLevel] on with a single key: at each element its [Div.onKey]
     * shortcuts, the bindings whose context is there (at the outermost element also those
     * without a context), its [Div.onKeyDown]; then the defaults. With [startSequences], a
     * binding of several keys that starts with this one holds it as the start of a sequence.
     */
    private fun dispatchKey(chain: List<Hitbox>, event: KeyEvent, startSequences: Boolean, fromLevel: Int): Boolean {
        val reach = reachOf(chain)
        val matches = if (keyBelongsToFocus(event)) emptyList() else matchKeys(chain, listOf(event), longer = startSequences)
        var next = 0
        var bound = true
        for (level in fromLevel..reach) {
            val hitbox = if (level < chain.size) chain[level] else null
            if (hitbox != null) {
                // A disabled element: the key goes no further.
                if (level == reach) break
                val shortcut = hitbox.element.shortcuts.firstOrNull { it.first.matches(event) }
                if (shortcut != null) {
                    shortcut.second()
                    return true
                }
            }
            while (next < matches.size && matches[next].level < level) next++
            var longest = false
            val complete = ArrayList<Action>()
            while (next < matches.size && matches[next].level == level) {
                val match = matches[next++]
                if (!bound) continue
                val action = match.binding.action
                if (!match.complete) {
                    if (action != null) longest = true
                } else if (action == null) {
                    bound = false
                } else {
                    complete.add(action)
                }
            }
            if (longest) {
                startSequence(event, level)
                return true
            }
            for (action in complete) if (dispatchAction(chain, action)) return true
            if (hitbox == null) continue
            val handler = hitbox.element.keyDownHandler ?: continue
            event.bounds = hitbox.bounds
            event.window = this
            event.propagating = false
            handler(event)
            if (!event.propagating) return true
        }
        if (!keyBelongsToFocus(event) && accessKey(event)) return true
        val key = event.key
        val modifiers = event.modifiers
        val plain = !modifiers.primary && !modifiers.alt && !modifiers.shift
        // Escape that no element used is back, as on the desktop the mouse's back button is: it
        // closes the popover on top, else goes to the [Div.onBack] painted last. A text field
        // or a list that has a meaning for Escape handles it first and keeps it.
        if (key == Keys.Escape && plain && back()) return true
        if (key == "f10" && modifiers.shift && !modifiers.primary && !modifiers.alt) {
            val chain = chainOf(focused)
            // In the window, where the element is drawn; a turned element gets it back as its own.
            val center = chain.firstOrNull()?.let { hitboxes.toWindow(it.turn, it.bounds).center }
            if (center != null && bubble(chain, MouseEvent(center, MouseButton.Right, modifiers)) { it.contextMenuHandler }) return true
        }
        val target = chainOf(focused).firstOrNull()
        if (target != null && target.element.enabled && (key == Keys.Enter || key == Keys.Space) &&
            !modifiers.primary && !modifiers.alt
        ) {
            val click = target.element.clickHandler
            // Where text is typed, as in an editor that also takes clicks, a space is text.
            val types = key == Keys.Space && target.element.textInputHandler != null
            if (click != null && !types) {
                val clickEvent = MouseEvent(target.bounds.center, MouseButton.Left, modifiers)
                clickEvent.bounds = target.bounds
                clickEvent.window = this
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

    /**
     * Gives [event] to the first element painted in the last frame that asked for it with
     * [Div.onAccessKey], wherever focus is. Under a modal popover only what is inside it
     * counts: nothing behind a dialog can be used, by a key as little as by a press.
     */
    private fun accessKey(event: KeyEvent): Boolean {
        var first = 0
        for (k in openPopovers.indices.reversed()) {
            val open = openPopovers[k]
            if (!open.popover.modal) continue
            // Popovers inside a modal one come after it, as everything painted later does.
            first = open.boxFirst
            break
        }
        for (i in first until hitboxes.size) {
            val element = hitboxes.elements[i] ?: continue
            val keys = element.accessKeys ?: continue
            if (!element.enabled || hitboxes.isInert(i)) continue
            for (k in keys.indices) {
                if (!keys[k].first.matches(event)) continue
                // What the key opens shows where the next keys go.
                focusVisible = true
                keys[k].second()
                return true
            }
        }
        return false
    }

    /**
     * Whether the focused element uses [event] by itself, so that no binding takes it: a key
     * that types into a text field (a character or Space, without Ctrl, Cmd or Alt), Enter or
     * Space on something clickable. A binding of such a key applies everywhere else.
     */
    private fun keyBelongsToFocus(event: KeyEvent): Boolean {
        val element = elementOf(focused ?: return false) ?: return false
        val modifiers = event.modifiers
        if (!element.enabled || modifiers.primary || modifiers.alt) return false
        val key = event.key
        if (element.clickHandler != null && (key == Keys.Enter || key == Keys.Space)) return true
        return (element.textInputHandler != null || element.compositionHandler != null) &&
            (key.length == 1 || key == Keys.Space)
    }

    private fun startSequence(event: KeyEvent, level: Int) {
        pendingKeys.clear()
        pendingKeys.add(event)
        pendingLevel = level
        waitForNextKey()
    }

    private fun waitForNextKey() {
        pendingDeadline = nowNanos() + KEY_SEQUENCE_TIMEOUT_MILLIS * 1_000_000L
        // The frame finishes the sequence if no key comes; see draw.
        if (!disposed) host.requestFrameAfter(KEY_SEQUENCE_TIMEOUT_MILLIS)
    }

    /** The next key of a sequence: completes it, keeps it going, or ends it as not a sequence after all. */
    private fun continueSequence(chain: List<Hitbox>, event: KeyEvent): Boolean {
        val typed = ArrayList<KeyEvent>(pendingKeys.size + 1)
        typed.addAll(pendingKeys)
        typed.add(event)
        val matches = if (keyBelongsToFocus(event)) emptyList() else matchKeys(chain, typed, longer = true)
        var longer = false
        val complete = ArrayList<Action>()
        for (match in matches) {
            val action = match.binding.action
            if (!match.complete) {
                if (action != null) longer = true
            } else if (action == null) {
                break
            } else {
                complete.add(action)
            }
        }
        if (longer) {
            pendingKeys.add(event)
            waitForNextKey()
            return true
        }
        for (action in complete) {
            if (dispatchAction(chain, action)) {
                pendingKeys.clear()
                return true
            }
        }
        // No binding goes on like this: the keys so far were single keys, and this one may start a sequence.
        replayPendingKeys(chain)
        return dispatchKey(chain, event, startSequences = true, fromLevel = 0)
    }

    /**
     * Ends the sequence in progress when no key came in time: a binding of exactly the keys
     * typed gets them, as when "ctrl-k" and "ctrl-k ctrl-s" are both bound and only "ctrl-k" was
     * typed; otherwise they go on as single keys.
     */
    private fun finishSequence(chain: List<Hitbox>) {
        if (pendingKeys.size > 1) {
            for (match in matchKeys(chain, pendingKeys, longer = false)) {
                val action = match.binding.action ?: break
                if (dispatchAction(chain, action)) {
                    pendingKeys.clear()
                    return
                }
            }
        }
        replayPendingKeys(chain)
    }

    /** Delivers the keys of a sequence that did not come about as single keys, where the first one stopped. */
    private fun replayPendingKeys(chain: List<Hitbox>) {
        val keys = pendingKeys.toList()
        val from = pendingLevel
        pendingKeys.clear()
        for (i in keys.indices) {
            dispatchKey(chain, keys[i], startSequences = false, fromLevel = if (i == 0) from else 0)
        }
    }

    /** Ends a sequence in progress whose time is up; called before every frame. */
    private fun finishSequenceInTime() {
        if (pendingKeys.isEmpty()) return
        val left = pendingDeadline - nowNanos()
        if (left <= 0L) {
            finishSequence(keyChain())
        } else if (!disposed) {
            // The host's timer came early.
            host.requestFrameAfter(left / 1_000_000L + 1)
        }
    }

    private fun dispatchAction(chain: List<Hitbox>, action: Action): Boolean {
        val event = ActionEvent(action)
        for (hitbox in chain) {
            val element = hitbox.element
            if (!element.enabled) return false
            val handlers = element.actionHandlers ?: continue
            for (handler in handlers) {
                if (!handler.type.isInstance(action)) continue
                event.bounds = hitbox.bounds
                event.window = this
                event.propagating = false
                handler.handler(event, action)
                if (!event.propagating) return true
            }
        }
        // The window's own, for when no element takes it.
        if (action === ToggleInspector) {
            inspecting = !inspecting
            return true
        }
        return false
    }

    /**
     * Sends [action] along the focus path, from the focused element to the root, as a key
     * bound to it would; without focus, to the root element. For menus, a command palette and
     * tests. Returns whether a handler took it (see [Div.onAction]).
     */
    fun dispatch(action: Action): Boolean = dispatchAction(keyChain(), action)

    /**
     * Sends [action] along the path from [from] to the root instead of from the focused
     * element; from the root element alone when [from] is `null`. A menu sends its actions
     * from [focusBehindPopovers], so that they reach what was focused before it opened.
     */
    fun dispatch(action: Action, from: ElementId?): Boolean = dispatchAction(keyChain(from), action)

    /**
     * Where focus was before the open popovers that hold it took it: the element a menu's or
     * a command palette's actions are meant for. While focus is inside a popover that moved it
     * there, this is where focus returns when the popover closes (and so on through popovers
     * inside popovers); otherwise it is the focused element. As of the last painted frame.
     */
    val focusBehindPopovers: ElementId?
        get() {
            var current = focused ?: return null
            for (k in openPopovers.indices.reversed()) {
                val open = openPopovers[k]
                if (!isInside(current, open.id)) continue
                current = open.restoreFocus ?: return null
            }
            return current
        }

    /**
     * The types of action that elements on the focus path handle, innermost first, each once:
     * what a command palette offers and what a menu shows enabled. As of the last painted frame.
     */
    fun availableActions(): List<KClass<out Action>> = availableActions(focused)

    /** [availableActions] on the path from [from] instead of from the focused element. */
    fun availableActions(from: ElementId?): List<KClass<out Action>> {
        val types = ArrayList<KClass<out Action>>()
        for (hitbox in keyChain(from)) {
            val element = hitbox.element
            if (!element.enabled) break
            val handlers = element.actionHandlers ?: continue
            for (handler in handlers) if (handler.type !in types) types.add(handler.type)
        }
        return types
    }

    /** Whether [dispatch] would find a handler for [action] now. */
    fun isActionAvailable(action: Action): Boolean = isActionAvailable(action, focused)

    /** Whether `dispatch(action, from)` would find a handler for [action] now. */
    fun isActionAvailable(action: Action, from: ElementId?): Boolean {
        for (hitbox in keyChain(from)) {
            val element = hitbox.element
            if (!element.enabled) return false
            val handlers = element.actionHandlers ?: continue
            for (handler in handlers) if (handler.type.isInstance(action)) return true
        }
        return false
    }

    /**
     * The keys that would send [action] with the current focus, the one that takes precedence
     * first: what a menu shows next to the entry. From [keymap] and [Kpui.keymap]; keys that an
     * unbinding or a binding nearer the focus takes for itself are left out.
     */
    fun keyBindingsFor(action: Action): List<KeySequence> = keyBindingsFor(action, focused)

    /** [keyBindingsFor] with focus on [from] instead of the focused element. */
    fun keyBindingsFor(action: Action, from: ElementId?): List<KeySequence> {
        val chain = keyChain(from)
        val reach = reachOf(chain)
        val root = rootLevel(chain, reach)
        // Every binding that applies, in the order bindings get their turn (see matchBindings).
        val applying = ArrayList<KeyMatch>()
        val maps = keymaps
        val contexts = keyContextsOf(chain)
        for (k in maps.indices.reversed()) {
            val bindings = maps[k].bindings
            for (i in bindings.indices.reversed()) {
                val binding = bindings[i]
                val condition = binding.condition
                val level = if (condition == null) root else condition.level(contexts, reach)
                if (level >= 0) applying.add(KeyMatch(binding, level, complete = true))
            }
        }
        applying.sortBy { it.level }
        // The first binding of each sequence of keys is the one those keys send.
        val decided = HashSet<String>()
        val result = ArrayList<KeySequence>()
        for (match in applying) {
            val keys = match.binding.keys
            if (decided.add(keys.toString()) && match.binding.action == action) result.add(keys)
        }
        return result
    }

    fun keyUp(key: String, modifiers: Modifiers = Modifiers.None): Boolean =
        bubble(chainOf(focused), KeyEvent(key, modifiers)) { it.keyUpHandler }

    /** Delivers typed text to the focused element. Returns `false` if nothing accepted it. */
    fun textInput(text: String): Boolean {
        showAtOnce()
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

    /**
     * Whether the focused element takes several lines of text, a [textArea]: there Enter breaks
     * the line, so a soft keyboard should offer a line break, not "done" or "send".
     */
    val acceptsMultiLineText: Boolean
        get() = focusedTextKind.let { it == TextKind.Prose || it == TextKind.Code }

    /**
     * What kind of text the focused element takes ([ImeEditable.textKind]), [TextKind.Line] for
     * one that takes text but does not say, and `null` when it takes none. Hosts pick the soft
     * keyboard's behaviour from it.
     */
    val focusedTextKind: TextKind?
        get() {
            val target = textTarget() ?: return null
            return target.element.imeEditableValue?.textKind ?: TextKind.Line
        }

    /**
     * Whether the focused field takes pictures ([TextInput.onPastePicture]). Hosts tell the soft
     * keyboard, which offers the pictures of its clipboard only then.
     */
    val acceptsPictures: Boolean
        get() = (textTarget()?.element as? TextInput)?.takesPictures == true

    /** Where the focused field is, for an event that comes from no pointer and no key. */
    internal fun textTargetBounds(): Rect = textTarget()?.bounds ?: Rect.Zero

    /** Gives [picture], which a soft keyboard sent, to the focused field; `false` when it takes none. */
    fun pastePicture(picture: PickedFile): Boolean {
        val field = textTarget()?.element as? TextInput ?: return false
        return field.takePicture(picture, this)
    }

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
            event.window = this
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
        showAtOnce()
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
        showAtOnce()
        if (composition == null && isEcho(text)) return true
        composition = null
        val target = textTarget() ?: return false
        compose(target, text, text.length, commit = true)
        return true
    }

    /** Ends the composition without inserting anything, as an empty [setComposition] does. */
    fun cancelComposition(): Boolean = setComposition("")

    /**
     * Inserts what is composed, as [commitComposition] does, and does nothing when nothing is.
     * Android's input methods say this (`finishComposingText`) whenever they let go of a word,
     * also when they composed nothing. The caret stays where it is in or beside the word. Hosts
     * call it, too, before a key that the input method let through: it edits the text with the
     * word in it, and does not replace the word.
     */
    fun finishComposition(): Boolean {
        if (composition == null) return textTarget() != null
        val before = imeTarget()?.imeText()
        if (!commitComposition()) return false
        if (before != null && before.compositionStart >= 0 && (before.selectionStart != before.compositionEnd || before.selectionEnd != before.compositionEnd)) {
            setImeSelection(before.offset + before.selectionStart, before.offset + before.selectionEnd)
        }
        return true
    }

    // The calls below edit the text of the focused field around the caret, as Android's input
    // methods do besides composing. They need the field's text, which a text input or another
    // element's [ImeEditable] gives ([imeText]); an element that only takes text gets keys
    // instead, or nothing. Positions are in the whole text, as input methods know them.

    /** What the focused element that takes text says it holds, for input methods to read and edit. */
    private fun imeTarget(): ImeEditable? = textTarget()?.element?.imeEditableValue

    /**
     * The focused text field as an input method reads it: its text, with what is composed in
     * place, the selection and the composition; `null` when the focused element takes no text
     * or does not say what it holds. Hosts hand it to input methods that ask for the text
     * around the caret, and tell them when it changes.
     */
    val imeText: ImeText?
        get() = imeTarget()?.imeText()

    /**
     * Selects from [start] to [end] in the focused field's text (offsets in the whole of it, see
     * [ImeText.offset]), as an input method may ask. A caret inside the composition moves the
     * input method's caret there; anywhere else, the composition is inserted first. Returns
     * `false` if the focused element does not say what text it holds.
     */
    fun setImeSelection(start: Int, end: Int): Boolean {
        val input = imeTarget() ?: return false
        val composed = composition
        if (composed != null) {
            val state = input.imeText()
            val at = start - state.offset
            if (start == end && state.compositionStart >= 0 && at in state.compositionStart..state.compositionEnd) {
                return setComposition(composed, at - state.compositionStart)
            }
            // Inserting what is composed leaves the text as it showed, so the offsets still hold.
            commitComposition()
        }
        input.imeSelect(start, end)
        return true
    }

    /**
     * Makes the text from [start] to [end] in the focused field's text what the input method composes,
     * without changing it: Android's keyboards do this with the word at the caret, to offer
     * other words for it. What was composed before is inserted first; an empty range only does
     * that. Returns `false` if the focused element does not say what text it holds.
     */
    fun setCompositionRange(start: Int, end: Int): Boolean {
        val input = imeTarget() ?: return false
        if (composition != null) commitComposition()
        echo = null
        if (start == end) return true
        composition = input.imeCompose(start, end).ifEmpty { null }
        return true
    }

    /**
     * Deletes [before] characters before the selection and [after] characters after it, or
     * around the composition while there is one, which stays; Android's keyboards delete this
     * way. Characters are UTF-16 code units, or whole code points when [codePoints] is set.
     * An element that only takes typed text gets as many Backspace and Delete keys. Returns
     * `false` if the focused element takes no text.
     */
    fun deleteSurroundingText(before: Int, after: Int, codePoints: Boolean = false): Boolean {
        val input = imeTarget()
        if (input == null) {
            if (textTarget() == null) return false
            // How much text there is, is not known here: an input method that clears a field
            // with "everything before and after" (Int.MAX_VALUE) gets as many keys as a long
            // text has characters, not two thousand million.
            repeat(before.coerceIn(0, MAX_DELETE_KEYS)) { keyDown(Keys.Backspace) }
            repeat(after.coerceIn(0, MAX_DELETE_KEYS)) { keyDown(Keys.Delete) }
            return true
        }
        echo = null
        var state = input.imeText()
        // A word that is marked beside the caret is no part of what is deleted around the caret.
        if (state.compositionStart >= 0 && (state.selectionEnd < state.compositionStart || state.selectionStart > state.compositionEnd)) {
            finishComposition()
            state = input.imeText()
        }
        val start = if (state.compositionStart >= 0) min(state.compositionStart, state.selectionStart) else state.selectionStart
        val end = if (state.compositionEnd >= 0) max(state.compositionEnd, state.selectionEnd) else state.selectionEnd
        val text = state.text
        var from = start
        var to = end
        // No more than there is: input methods clear a field with Int.MAX_VALUE each way, which
        // added to an offset would wrap around to "nothing after".
        val before = before.coerceIn(0, max(0, start))
        val after = after.coerceIn(0, max(0, text.length - end))
        if (codePoints) {
            repeat(before) { if (from > 0) from -= if (from >= 2 && text[from - 1].isLowSurrogate() && text[from - 2].isHighSurrogate()) 2 else 1 }
            repeat(after) { if (to < text.length) to += if (to + 1 < text.length && text[to].isHighSurrogate() && text[to + 1].isLowSurrogate()) 2 else 1 }
        } else {
            from = start - before
            to = end + after
        }
        input.imeDelete(start - from, to - end)
        return true
    }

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
     * Ends the composition without inserting it and has the host's input method forget it: the
     * element's owner put other text in place of what was composed.
     */
    internal fun dropComposition() {
        if (composition == null) return
        composition = null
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

        /**
         * How often a frame is drawn again before it shows for what [Div.onSizeChange] changed:
         * a size that depends on a size that depends on a size.
         */
        const val MAX_SIZE_REDRAWS = 3

        /**
         * The most Backspace or Delete keys [deleteSurroundingText] sends an element whose text
         * it cannot read, however many characters the input method asked for.
         */
        const val MAX_DELETE_KEYS = 4096

        /** How far a screen reader's "scroll forward" moves a container, in parts of what it shows. */
        const val PAGE_FRACTION = 0.8f

        /** Room a popover keeps from the window's edges, in logical pixels. */
        const val POPOVER_MARGIN = 8f

        /**
         * How far from an edge of the room for floating things an element that keeps clear may
         * end and still count as lying along it, in logical pixels: a bar laid out at a
         * fraction of a pixel, or rounded to device pixels, still does.
         */
        const val KEEP_CLEAR_SLACK = 1f

        /** How long a popover fades at most when the system asks for less motion, see [MotionPreference.Reduced]. */
        const val REDUCED_MOTION_MILLIS = 100

        /** How far on its way a popover is in the frame it opens or closes in: the time of a frame at 60 Hz. */
        const val FIRST_FRAME_MILLIS = 16f
        private const val FIRST_FRAME_NANOS = (FIRST_FRAME_MILLIS * 1_000_000f).toLong()

        /** How long a key sequence ("ctrl-k ctrl-s") waits for its next key, as in GPUI. */
        const val KEY_SEQUENCE_TIMEOUT_MILLIS = 1000L

        /** How long [justCopied] tells of a copy: long enough to read a word, over before the next look. */
        const val COPIED_NANOS = 1_600_000_000L

        /** Copied since the last frame, whose time says until when it is told. */
        const val COPIED_NOW = Long.MIN_VALUE

        /**
         * A pause between wheel steps after which the next one starts a new gesture: about how
         * long browsers keep a wheel gesture on one container.
         */
        const val WHEEL_LATCH_MILLIS = 500L

        /**
         * A step of the wheel goes about two thirds of what is left of its way in this time, and
         * is there after a seventh of a second; the last logical pixel is made at once.
         */
        const val GLIDE_MILLIS = 35f
        const val GLIDE_END = 1f
        const val GLIDE_START_MILLIS = 16f

        /** How far the pointer may drift during a wheel gesture before it ends it. */
        private const val LATCH_MOVE_SLOP = 6f

        /** How far a mouse may drift during a click before it drags ([Div.onDrag]). */
        private const val MOUSE_DRAG_SLOP = 3f

        /** How fast a drag at the edge of a list scrolls it, in logical pixels a second ([DragEvent.scrollAtEdges]). */
        private const val EDGE_SPEED = 1000f

        /** Changed entities a window keeps between two frames before it looks at every cache instead. */
        const val MAX_CHANGED_ENTITIES = 4096
    }
}


/**
 * The caches that read the `state` of an entity that several views read. A model that a thousand
 * rows read gains and loses its readers one at a time, as rows come and go: [add] and [remove]
 * take the same time however many there are, where a list would be searched each time, and the
 * frame goes through them by index, without an iterator.
 */
private class Readers(first: ViewCache, second: ViewCache) {
    private val caches = ArrayList<ViewCache>(4)

    // Where each cache is in `caches`; a ViewCache is equal to itself only.
    private val positions = HashMap<ViewCache, Int>()

    init {
        add(first)
        add(second)
    }

    val size: Int get() = caches.size

    operator fun get(index: Int): ViewCache = caches[index]

    fun add(cache: ViewCache) {
        if (cache in positions) return
        positions[cache] = caches.size
        caches.add(cache)
    }

    /** Takes [cache] out; the last one moves into its place, since their order means nothing. */
    fun remove(cache: ViewCache) {
        val at = positions.remove(cache) ?: return
        val last = caches.removeAt(caches.size - 1)
        if (last !== cache) {
            caches[at] = last
            positions[last] = at
        }
    }
}
