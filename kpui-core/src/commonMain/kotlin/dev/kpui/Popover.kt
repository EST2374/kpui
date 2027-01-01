package dev.kpui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where a [popover] goes. The first six put it below or above its anchor, aligned with the
 * anchor's start, centre or end; [RightStart] and [LeftStart] beside it, tops aligned, as a
 * submenu. A popover that does not fit on its side goes to the other one if it fits there, or
 * else to the side with more room, where it gets at most that room's height; along the other
 * axis it is shifted to stay inside the window. [Center], [Top] and [Bottom] ignore the
 * anchor: they are for dialogs, for a command palette or a search near the window's top edge
 * (centred, a little below it), and for sheets that slide up from a phone's bottom edge (full
 * width). [Start] ignores it too: a drawer along the window's left edge, the whole height; and
 * [Fill], a page over everything.
 */
enum class Placement {
    BelowStart, BelowCenter, BelowEnd,
    AboveStart, AboveCenter, AboveEnd,
    RightStart, LeftStart,
    Center, Top, Bottom,

    /** Along the window's left edge, as tall as the window: a drawer that slides in from it. */
    Start,

    /** Over the whole window, from edge to edge and under the system's bars: a page of its own. */
    Fill,

    /**
     * In the window's room for floating things, placed by the box's own insets as an
     * `absolute()` box is in its container: what the system's bars, the on-screen keyboard and
     * the elements that [Div.keepClear] leave. A snackbar, a floating button; see [floating].
     */
    Floating,
}

/**
 * How a [Popover] comes in when it opens and goes out when it closes. Nothing that pops up just
 * appears or vanishes (`docs/LOOK.md`, "Motion: nothing just pops up"), so every popover has
 * one; [Popover.motion] says which.
 *
 * The motion never holds up input: a popover takes presses and keys from its first frame, and
 * one on its way out takes none, so a press goes to what is below it. Closing a popover that is
 * still coming in turns it back from where it is, and so does opening one that is going out.
 * Coming in slows into place; going out is the same way backwards, so it speeds up as it leaves.
 * When the system asks for less motion ([SystemAppearance.motion]) every popover only fades,
 * or shows and hides at once.
 */
class PopoverMotion private constructor(
    /** How long coming in takes, in milliseconds; 0 shows the popover at once. */
    val inMillis: Int,
    /** How long going out takes, in milliseconds; 0 hides the popover at once. */
    val outMillis: Int,
    /** How far it travels while it fades, in logical pixels; 0 for all but [shift]. */
    val distance: Float,
    internal val kind: Int,
    /** The part of its size it grows from while it fades, for [grow]; 1 for the others. */
    val from: Float = 1f,
) {
    override fun equals(other: Any?): Boolean =
        other is PopoverMotion && other.kind == kind && other.inMillis == inMillis &&
            other.outMillis == outMillis && other.distance == distance && other.from == from

    override fun hashCode(): Int =
        (((kind * 31 + inMillis) * 31 + outMillis) * 31 + distance.hashCode()) * 31 + from.hashCode()

    override fun toString(): String = when (kind) {
        FADE -> if (inMillis == 0 && outMillis == 0) "PopoverMotion.None" else "PopoverMotion.fade($inMillis, $outMillis)"
        SHIFT -> "PopoverMotion.shift($inMillis, $outMillis, $distance)"
        GROW -> "PopoverMotion.grow($inMillis, $outMillis, $from)"
        else -> "PopoverMotion.slide($inMillis, $outMillis)"
    }

    /** The same motion with its durations multiplied by [factor]: 2 is half as fast, 0 is none. */
    fun scaled(factor: Float): PopoverMotion {
        val scale = max(0f, factor)
        val into = (inMillis * scale).roundToInt()
        val out = (outMillis * scale).roundToInt()
        return if (into == 0 && out == 0) None else PopoverMotion(into, out, distance, kind, from)
    }

    companion object {
        internal const val FADE = 0
        internal const val SHIFT = 1
        internal const val SLIDE = 2
        internal const val GROW = 3

        /** No motion: the popover is there in the frame it opens and gone in the frame it closes. */
        val None = PopoverMotion(0, 0, 0f, FADE)

        /** Fades in and out without moving: a tooltip. */
        fun fade(inMillis: Int, outMillis: Int): PopoverMotion = PopoverMotion(max(0, inMillis), max(0, outMillis), 0f, FADE)

        /**
         * Fades, and travels [distance] logical pixels into its place from where it belongs: a
         * popover below its anchor moves down out of it, one above (also one that was flipped
         * there) moves up, one beside it moves away from it, and one that hangs from no anchor
         * ([Placement.Center], [Placement.Top], [Placement.Bottom], [Placement.Fill]) rises
         * into place. Going out, it goes back the same way. A menu, a dialog.
         */
        fun shift(inMillis: Int, outMillis: Int, distance: Float): PopoverMotion =
            PopoverMotion(max(0, inMillis), max(0, outMillis), max(0f, distance), SHIFT)

        /**
         * Fades, and grows into its size from [from] of it (0.96 is 96 %) out of where it
         * belongs: the side that faces its anchor stays where it is, at the point nearest the
         * anchor's middle, so a menu unfolds from its button and a context menu from the point
         * that was pressed; one that hangs from no anchor grows around its middle
         * ([Placement.Center], [Placement.Fill]) or out of the window's edge it lies along. Going out, it
         * shrinks back the same way. Its box and what can be pressed in it are in place from
         * the first frame: only the picture grows. A dialog, a menu.
         *
         * A renderer that cannot draw a picture at another size lets it fade without growing.
         */
        fun grow(inMillis: Int, outMillis: Int, from: Float = 0.96f): PopoverMotion =
            PopoverMotion(max(0, inMillis), max(0, outMillis), 0f, GROW, from.coerceIn(0.5f, 1f))

        /**
         * Travels its own size without fading, from the window's edge it lies along
         * ([Placement.Bottom] and [Placement.Fill] from below, [Placement.Start] from the left, [Placement.Top] from
         * above) or else from its anchor's side; the scrim of a modal one fades with the
         * distance. A sheet, a drawer.
         */
        fun slide(inMillis: Int, outMillis: Int): PopoverMotion = PopoverMotion(max(0, inMillis), max(0, outMillis), 0f, SLIDE)

        // What a popover does that was not told: see [Popover.motion].
        internal val Sheet = slide(250, 200)
        internal val Anchored = shift(150, 100, 6f)
        internal val Hover = fade(100, 75)
    }
}

/**
 * Content that is laid out and painted above everything else in the window, placed against an
 * anchor: the element it was added to, or a point. Menus, tooltips, dialogs and sheets are
 * popovers (see `kpui-components`). Make one with [popover] or [popoverOnHover]; the block
 * styles and fills [box].
 *
 * The popover takes no room where it is added. The window paints it after the whole tree, so
 * it is not cut off by scroll containers around its anchor, and its hitboxes come first for
 * input. For focus and for events that bubble it is still inside its anchor: keys and actions
 * go on from it to the anchor and the elements around it.
 */
class Popover internal constructor(
    internal val open: Boolean,
    internal val onClose: () -> Unit,
    /** Where the popover goes relative to its anchor. */
    val placement: Placement,
    internal val at: Point?,
    internal val modal: Boolean,
    internal val scrimColor: Color?,
    internal val takesFocus: Boolean,
    internal val dismissible: Boolean,
    internal val gap: Float,
    internal val hoverDelayMillis: Long,
    /** How long a popover that shows on hover stays after the pointer left it and its anchor. */
    internal val lingerMillis: Long,
) : Element() {
    /** The box that is shown: give it a background, padding and children in the builder's block. */
    val box: Div = Div().id("box").occlude().also {
        it.endsPointerChain = true
        if (takesFocus) it.focusable()
        // Taller than the room it gets, the box shrinks to it, and its content can scroll. Set
        // here, before the builder's block, which may change it.
        it.style.shrink = 1f
        it.style.minHeight = Px(0f)
        if (placement == Placement.Fill) {
            it.style.width = Fraction(1f)
            it.style.height = Fraction(1f)
        }
        // Placed by its own insets in the room, as an absolute box is in its container.
        if (placement == Placement.Floating) it.style.position = Position.Absolute
    }

    private val scrim: Div? = if (modal) {
        Div().id("scrim").apply {
            style.width = Fraction(1f)
            style.height = Fraction(1f)
            if (scrimColor != null) style.background = scrimColor
            occlude()
            endsPointerChain = true
        }
    } else {
        null
    }

    init {
        // A sheet follows a finger that drags it down and closes past a part of its height, as
        // the phone's sheets do; let go before, it glides back. A drawer the same way, to the
        // left. Only one that may be closed.
        if (slides && modal && dismissible) {
            box.onMouseDown { event ->
                pullOf(event.window)?.let {
                    it.downY = event.position.y
                    it.downX = event.position.x
                    it.dragging = false
                }
                event.propagate()
            }
            box.onMouseMove { event -> dragSheet(event) }
            box.onMouseUp { event -> releaseSheet(event) }
        }
    }

    internal var id: ElementId? = null
        private set
    private var key: Any? = null

    /** The scrim's colour as the scene takes it, for the window to paint while the popover goes out. */
    internal val scrimFill: Fill? = if (modal) scrimColor else null

    private var chosenMotion: PopoverMotion? = null

    /**
     * How the popover comes in and goes out. One that was not told slides when it is a modal
     * [Placement.Bottom] or [Placement.Start] popover (a sheet, a drawer), fades when it shows
     * on hover, and otherwise fades while it travels a few pixels out of its anchor's side.
     */
    internal val motion: PopoverMotion
        get() = chosenMotion ?: when {
            slides && modal -> PopoverMotion.Sheet
            hoverDelayMillis >= 0 -> PopoverMotion.Hover
            else -> PopoverMotion.Anchored
        }

    /**
     * Says how the popover comes in when it opens and goes out when it closes, see
     * [PopoverMotion]; [PopoverMotion.None] for one that is simply there and gone. The
     * components pick theirs from the theme.
     */
    fun motion(motion: PopoverMotion): Popover = apply { chosenMotion = motion }

    // A sheet slides along the vertical axis, a drawer along the horizontal one.
    private val slides: Boolean get() = placement == Placement.Bottom || placement == Placement.Start
    internal val sideways: Boolean get() = placement == Placement.Start

    /** The text style where the popover was added, which its content inherits. */
    internal var inheritedText = TextStyle()
        private set

    /** The [Inherited] values where the popover was added, which its content sees as well. */
    internal var inheritedValues: InheritedValues? = null
        private set

    // The node the box got from the wrapper last, and the wrapper made for it.
    private var wrapped: LayoutNode? = null
    private var wrapper: LayoutNode? = null
    private var wrapperPlacement: Placement? = null

    /**
     * Where the anchor is, in window coordinates, asked when the popover is painted with the
     * bounds of the element it was added to: for an anchor inside that element that is known
     * only once it has painted, such as a text field's caret. `null` from it hides the popover
     * for that frame. See [anchorIn].
     */
    internal var anchorAt: ((Rect) -> Rect?)? = null

    /** Whether the popover shows now; for [popoverOnHover], decided while it is painted. */
    internal var showing = false
        private set

    /**
     * Whether the popover showed in the frame painted last. For a [popover] that is what its
     * caller said; for one that shows by itself ([popoverOnHover]) it is what the pointer, the
     * time and [show] made of it, which a handler cannot know otherwise.
     */
    val isShowing: Boolean get() = showing

    /**
     * Opens a popover that shows by itself ([popoverOnHover]) now, without the pointer, as a
     * key or a press on a menu's entry opens its submenu. With [focus], focus moves to the
     * first element in it that takes it, and comes back when the popover closes. It stays
     * until [hide], or until the pointer moves on to something outside it and its anchor.
     * Does nothing for a [popover], which its caller opens and closes.
     */
    fun show(window: Window, focus: Boolean = false) {
        if (hoverDelayMillis < 0) return
        val anchorId = parent?.idOrNull ?: return
        val held = window.state(anchorId).slot(HELD) { HeldPopover() }
        held.open = true
        held.hidden = false
        held.focus = focus
        held.pointerOn = window.pointerOn
        if (anchorId !in window.heldPopovers) window.heldPopovers.add(anchorId)
        window.invalidate(anchorId)
    }

    /**
     * Closes a popover that shows by itself ([popoverOnHover]) now, whether [show] or the
     * pointer opened it. A pointer that still rests where it was does not open it again; one
     * that moves does, as before.
     */
    fun hide(window: Window) {
        if (hoverDelayMillis < 0) return
        val anchorId = parent?.idOrNull ?: return
        val held = window.state(anchorId).slot(HELD) { HeldPopover() }
        held.open = false
        held.hidden = true
        held.focus = false
        held.pointerOn = window.pointerOn
        if (anchorId !in window.heldPopovers) window.heldPopovers.add(anchorId)
        window.invalidate(anchorId)
    }

    /** Whether [show] asked for focus since this was last asked: the window moves it once. */
    internal fun takesFocusNow(cx: Window): Boolean {
        if (hoverDelayMillis < 0) return false
        val anchorId = parent?.idOrNull ?: return false
        val held = cx.stateOrNull(anchorId)?.slots?.get(HELD) as? HeldPopover ?: return false
        val asked = held.focus
        held.focus = false
        return asked
    }

    /** Gives the popover a stable identity among its siblings, like [Div.id]. */
    fun id(key: Any): Popover = apply { this.key = key }

    /**
     * Anchors the popover to a rectangle inside the element it was added to, found each time
     * it is painted: [rect] gets that element's bounds and returns the anchor's, both in window
     * coordinates, or `null` to hide the popover in that frame. For anchors that move without
     * the view rendering again, such as a caret in text that scrolls: the handles of a touch
     * selection hang from it. It takes the place of the element's bounds and of `at`.
     */
    fun anchorIn(rect: (bounds: Rect) -> Rect?): Popover = apply { anchorAt = rect }

    override val kind: String get() = "popover"

    override val renderedChildren: List<Element> get() = if (open || hoverDelayMillis >= 0) listOf(box) else emptyList()

    override fun describe(into: MutableList<String>) {
        into.add("open=$open")
        into.add("placement=$placement")
        if (at != null) into.add("at=$at")
        if (modal) into.add("modal, scrim=$scrimColor")
        if (!takesFocus) into.add("takesFocus=false")
        if (!dismissible) into.add("dismissible=false")
        into.add("gap=$gap")
        if (hoverDelayMillis >= 0) into.add("onHover=$hoverDelayMillis ms")
    }

    override fun keepText(cache: TextLayoutCache) = box.keepText(cache)

    override fun buildLayout(cx: Window): LayoutNode {
        val parentId = cx.currentId
        val own = key ?: indexInParent
        val kept = id
        if (kept == null || kept.parent !== parentId || kept.key != own) id = ElementId(parentId, own)
        inheritedText = cx.textStyle
        inheritedValues = cx.inherited
        // In its parent's layout the popover is nothing: out of the flow, without size.
        return keptNode ?: LayoutNode(Style(position = Position.Absolute, width = Px(0f), height = Px(0f)))
    }

    override fun paint(origin: Point, cx: Window) {
        val anchor = parent ?: return
        showing = if (hoverDelayMillis >= 0) hoverOpen(anchor, cx) else open
        if (!showing) return
        val dynamic = anchorAt
        if (dynamic != null) {
            val rect = dynamic(anchor.anchorBounds)
            if (rect == null) showing = false else cx.deferPopover(this, rect)
            return
        }
        val point = at
        cx.deferPopover(this, if (point != null) Rect(point.x, point.y, 0f, 0f) else anchor.anchorBounds)
    }

    /**
     * Open after the pointer has rested on [anchor] for the delay, for [lingerMillis] after it
     * left, and while [show] holds it open; asks for the frame that changes it.
     */
    private fun hoverOpen(anchor: Div, cx: Window): Boolean {
        val anchorId = anchor.idOrNull ?: return false
        val state = cx.state(anchorId)
        val hovered = cx.isHovered(anchorId)
        // [0] since when the pointer rests here, [1] when it was last seen open under the pointer.
        val since = state.slot("kpui.hoverSince") { LongArray(2) }
        val held = state.slots[HELD] as? HeldPopover
        if (held != null && (held.open || held.hidden)) {
            // What a key opened or closed stays so while the pointer rests where it was; a
            // pointer that moves has its say again. One that left the window moved nowhere: a
            // lifted finger does that right after the tap that opened a submenu.
            val moved = cx.pointerOn != held.pointerOn && cx.pointerOn != null
            if (held.open) {
                if (hovered || !moved) {
                    if (hovered) held.pointerOn = cx.pointerOn
                    since[1] = max(1L, cx.frameTimeNanos)
                    return true
                }
                held.open = false
            } else {
                if (!moved) {
                    since[0] = 0L
                    since[1] = 0L
                    return false
                }
                held.hidden = false
            }
            cx.heldPopovers.remove(anchorId)
        }
        if (!hovered) {
            since[0] = 0L
            val last = since[1]
            if (lingerMillis > 0 && last != 0L) {
                val gone = (cx.frameTimeNanos - last) / 1_000_000L
                if (gone < lingerMillis) {
                    cx.requestFrameAfter(lingerMillis - gone)
                    return true
                }
            }
            since[1] = 0L
            return false
        }
        if (since[0] == 0L) since[0] = max(1L, cx.frameTimeNanos)
        val elapsed = (cx.frameTimeNanos - since[0]) / 1_000_000L
        // One that lingers when the pointer comes back is open, without a second wait.
        if (elapsed >= hoverDelayMillis || since[1] != 0L) {
            since[1] = max(1L, cx.frameTimeNanos)
            return true
        }
        cx.requestFrameAfter(hoverDelayMillis - elapsed)
        return false
    }

    /** Lays out the box (and the scrim) within [area], for the window's overlay pass. */
    internal fun layoutBox(cx: Window, area: Rect, engine: LayoutEngine, maxHeight: Float): LayoutNode {
        val boxNode = box.layout(cx)
        var root = wrapper
        if (root == null || wrapped !== boxNode || wrapperPlacement != placement) {
            val style = Style(display = Display.Flex, direction = FlexDirection.Column)
            // A sheet spans the window's width and a drawer its height; everything else is as
            // large as its content.
            if (sideways) style.direction = FlexDirection.Row
            if (sideways || placement == Placement.Fill || placement == Placement.Floating) style.height = Fraction(1f)
            if (placement == Placement.Fill || placement == Placement.Floating) style.width = Fraction(1f)
            style.alignItems = if (placement == Placement.Bottom || sideways) Align.Stretch else Align.Start
            root = LayoutNode(style, listOf(boxNode))
            wrapper = root
            wrapped = boxNode
            wrapperPlacement = placement
        } else if (!boxNode.laidOut) {
            // Something in the box changed (hover on an item): the wrapper, which would keep its
            // answer for the same question, has to ask again, as a Div does for its children.
            root.invalidateLayout()
        }
        engine.compute(root, area.width, maxHeight, cx.replacedNodes)
        cx.replacedNodes.clear()
        return boxNode
    }

    private fun pullOf(window: Window): SheetPull? {
        val id = box.idOrNull ?: return null
        return window.state(id).slot("kpui.sheetPull") { SheetPull() }
    }

    private fun dragSheet(event: MouseEvent) {
        val id = box.idOrNull
        val pull = pullOf(event.window)
        if (!event.isDragging || id == null || pull == null) return event.propagate()
        // How far towards its edge: down for a sheet, left for a drawer.
        val moved = if (sideways) pull.downX - event.position.x else event.position.y - pull.downY
        if (!pull.dragging) {
            if (moved < SHEET_SLOP) return event.propagate()
            // From here the press is the sheet's: no list inside scrolls, no button clicks.
            pull.dragging = true
            if (sideways) pull.downX -= SHEET_SLOP else pull.downY += SHEET_SLOP
            event.window.claimPress()
            // Caught on its way back, it goes on from where it is.
            if (pull.letGo || pull.settle.moving) {
                if (sideways) pull.downX += pull.settle.value else pull.downY -= pull.settle.value
            }
        }
        pull.offset = max(0f, if (sideways) pull.downX - event.position.x else event.position.y - pull.downY)
        pull.letGo = false
        pull.settle.rest(0f, 0L)
        event.window.invalidate(id)
    }

    private fun releaseSheet(event: MouseEvent) {
        val id = box.idOrNull
        val pull = pullOf(event.window)
        if (id == null || pull == null || !pull.dragging) return event.propagate()
        pull.dragging = false
        val size = if (sideways) event.bounds.width else event.bounds.height
        val speed = if (sideways) -event.velocityX else event.velocityY
        // A flick decides by its direction, a slow release by how far the sheet came.
        if (speed > SHEET_FLING || (pull.offset > size * SHEET_CLOSE && speed > -SHEET_FLING)) {
            // It goes on from under the finger, as fast as the finger was.
            val own = this.id
            if (own != null && size > 0f) event.window.popoverLetGo(own, speed / size)
            pull.offset = 0f
            onClose()
        } else {
            pull.settle.rest(pull.offset, event.window.frameTimeNanos)
            pull.letGo = true
            pull.speed = speed
            pull.offset = 0f
        }
        event.window.invalidate(id)
    }

    /**
     * How far a sheet is pulled down (a drawer left) in this frame: where the finger has it, or
     * on its glide back. 0 for anything else.
     */
    internal fun sheetOffset(cx: Window): Float {
        if (!slides) return 0f
        val id = box.idOrNull ?: return 0f
        val pull = cx.state(id).slots["kpui.sheetPull"] as? SheetPull ?: return 0f
        val settle = pull.settle
        if (pull.letGo) {
            pull.letGo = false
            settle.go(0f, SHEET_SETTLE, pull.speed, cx.movingSince(settle))
        }
        if (!settle.moving) return pull.offset
        settle.step(cx.frameTimeNanos)
        if (settle.moving) cx.invalidate(id)
        return max(0f, settle.value)
    }

    /** The size along which the box slides, for a sheet's pull and the motion of [PopoverMotion.slide]. */
    internal fun slideSize(node: LayoutNode): Float = if (sideways) node.width else node.height

    /** How much of its scrim shows for a box [size] tall (a drawer wide) that a finger [pulled] away by that much. */
    internal fun pulledScrim(pulled: Float, size: Float): Float =
        if (pulled > 0f && size > 0f) (1f - pulled / size).coerceIn(0f, 1f) else 1f

    /** Shows the scrim fainter while the popover comes in or a finger pulls its sheet away. */
    internal fun fadeScrim(opacity: Float) {
        val scrim = scrim ?: return
        scrim.style.opacity = opacity
    }

    internal fun layoutScrim(cx: Window, engine: LayoutEngine): Div? {
        val scrim = scrim ?: return null
        engine.compute(scrim.layout(cx), cx.width, cx.height, cx.replacedNodes)
        cx.replacedNodes.clear()
        return scrim
    }
}

/**
 * Adds a popover to this element, which is its anchor, and shows it while [open] is true:
 *
 * ```
 * button("Sort") {
 *     onClick { sortOpen = !sortOpen }
 *     popover(sortOpen, onClose = { sortOpen = false }) {
 *         bg(white); rounded(8.px); shadowMd(); p(4.px)
 *         for (option in options) div { text(option.label); onClick { sort(option) } }
 *     }
 * }
 * ```
 *
 * Like an input, a popover is controlled: [onClose] asks to close it, and the caller sets
 * [open] to false. The window calls it for Escape and for a press outside the popover and its
 * anchor (for a finger, when it lifts), when [dismissible]. The popover is always added, open
 * or not, so the elements after it keep their place among their siblings.
 *
 * - [at] anchors it to a point in window coordinates instead, such as where a context menu was
 *   asked for.
 * - [takesFocus]: when it opens, focus moves to the first focusable element in it (or the box),
 *   Tab stays inside it, and when it closes focus returns to where it was before.
 * - [modal]: a scrim of [scrimColor] (transparent by default) covers the window below the
 *   popover and takes every press there, so nothing behind it can be used; Tab stays inside.
 * - [gap] is the distance from the anchor, in logical pixels.
 * - A modal [Placement.Bottom] popover (a sheet) that is [dismissible] follows a finger or the
 *   mouse dragging it down, and calls [onClose] when let go past a quarter of its height or
 *   flicked down; let go before, it glides back. The box's `onMouseDown`, `onMouseMove` and
 *   `onMouseUp` do this: setting them in [block] replaces it.
 */
fun ParentElement.popover(
    open: Boolean,
    onClose: () -> Unit,
    placement: Placement = Placement.BelowStart,
    at: Point? = null,
    modal: Boolean = false,
    scrimColor: Color? = null,
    takesFocus: Boolean = true,
    dismissible: Boolean = true,
    gap: Float = 4f,
    block: Div.() -> Unit,
): Popover = add(dev.kpui.popover(open, onClose, placement, at, modal, scrimColor, takesFocus, dismissible, gap, block))

/** Makes a [popover] without adding it anywhere; add it to its anchor. */
fun popover(
    open: Boolean,
    onClose: () -> Unit,
    placement: Placement = Placement.BelowStart,
    at: Point? = null,
    modal: Boolean = false,
    scrimColor: Color? = null,
    takesFocus: Boolean = true,
    dismissible: Boolean = true,
    gap: Float = 4f,
    block: Div.() -> Unit,
): Popover {
    val popover = Popover(open, onClose, placement, at, modal, scrimColor, takesFocus, dismissible, gap, -1L, 0L)
    // A closed popover builds nothing.
    if (open) popover.box.apply(block)
    return popover
}

/**
 * Adds a popover that shows while the pointer rests on this element, after [delayMillis]: a
 * tooltip or a preview card. It takes no focus and closes when the pointer leaves the element
 * (it stays while the pointer is over the popover itself), or [lingerMillis] later: time to
 * cross the gap to it, or a corner of what is beside it. Touch screens have no pointer that
 * rests, so it does not show there.
 *
 * A handler can open and close it too, with [Popover.show] and [Popover.hide]: a key on a
 * menu's entry opens its submenu, which is such a popover.
 */
fun Div.popoverOnHover(
    delayMillis: Long = 500,
    placement: Placement = Placement.AboveCenter,
    gap: Float = 6f,
    lingerMillis: Long = 0,
    block: Div.() -> Unit,
): Popover {
    showsPopoverOnHover = true
    val popover = Popover(
        open = false, onClose = {}, placement = placement, at = null, modal = false, scrimColor = null,
        takesFocus = false, dismissible = false, gap = gap, hoverDelayMillis = max(0L, delayMillis),
        lingerMillis = max(0L, lingerMillis),
    )
    popover.box.apply(block)
    return add(popover)
}

/**
 * Adds a box that floats over the window, clear of what lies along its edges: a snackbar, a
 * floating button, a bar of actions for a selection. The window places it in its room for
 * floating things, which is the window less what the system's bars, a camera cutout and the
 * on-screen keyboard cover ([SystemAppearance.safeArea]) and less every bar along an edge that
 * says [Div.keepClear], as a screen's bottom bar, its tabs and a composer at the foot do. In
 * that room the box is placed by its own insets, as an `absolute()` box is in its container:
 *
 * ```
 * model.copied?.let { count ->
 *     floating { left(16.px); right(16.px); bottom(16.px); bg(dark); p(12.px); text("$count files copied") }
 * }
 * ```
 *
 * So it needs no number for the height of a bar or of the keyboard, and stays above them as
 * they come and go. It shows while it is in the tree, so the model decides when it comes and
 * goes; it comes in and goes out with a short motion ([Popover.motion]). It is painted above
 * the tree and below the open popovers, a dialog's scrim covers it, and its hitboxes come before
 * the tree's: a press on it does not reach what is below. It takes no focus and nothing closes
 * it; Tab reaches what in it takes focus after the rest of the window. For focus and for events
 * that bubble it is still inside the element it was added to, as a popover is.
 *
 * It is a [Popover] that is always open, with [Placement.Floating]. Where the element it is
 * added to is hidden by a clip (scrolled out of view), it does not show.
 */
fun ParentElement.floating(block: Div.() -> Unit): Popover = add(dev.kpui.floating(block))

/** Makes a [floating] box without adding it anywhere; add it where it belongs. */
fun floating(block: Div.() -> Unit): Popover {
    val popover = Popover(
        open = true, onClose = {}, placement = Placement.Floating, at = null, modal = false, scrimColor = null,
        takesFocus = false, dismissible = false, gap = 0f, hoverDelayMillis = -1L, lingerMillis = 0L,
    )
    popover.box.apply(block)
    return popover
}

/** The slot of an anchor's state that holds its [HeldPopover]. */
private const val HELD = "kpui.popoverHeld"

/** What [Popover.show] and [Popover.hide] leave for a popover that shows by itself. */
internal class HeldPopover {
    /** Shown without the pointer. */
    var open = false

    /** Closed although the pointer may rest on it. */
    var hidden = false

    /** Focus is to move into it in the frame it shows in. */
    var focus = false

    /** What the pointer was on when it was shown or hidden; either holds until that changes. */
    var pointerOn: ElementId? = null
}

/** What the window keeps of a popover that is to be painted in this frame's overlay pass. */
internal class DeferredPopover(
    val popover: Popover,
    val anchor: Rect,
    val parentHitbox: Int,
    /** The clip around the anchor; a popover whose anchor it hides is kept but not shown. */
    val clip: Rect?,
) {
    val visible: Boolean = clip == null ||
        (anchor.right >= clip.left && anchor.left <= clip.right && anchor.bottom >= clip.top && anchor.top <= clip.bottom)
}

/** What a view's cache keeps of the popovers its elements deferred, to defer them again when it is reused. */
internal class KeptPopover(
    val popover: Popover,
    /** The anchor relative to the view's box, or in window coordinates when [absolute]. */
    val anchor: Rect,
    val absolute: Boolean,
    /** The hitbox to hang it from, counted from the view's first; -1 for the one around the view. */
    val parentInView: Int,
    /** A clip inside the view that applied to the anchor, relative to the view's box; `null` if none. */
    val ownClip: Rect?,
)

/** A popover that is open in the frame painted last, for input, focus and closing. */
internal class OpenPopover(
    val id: ElementId,
    val popover: Popover,
    val boxId: ElementId,
    /** The element it is attached to, if that has a hitbox. */
    val anchorId: ElementId?,
    /** The range of hitboxes of the box and what is inside it (not nested popovers). */
    val boxFirst: Int,
    val boxEnd: Int,
    /** Where focus was when it opened, to return it there. */
    var restoreFocus: ElementId?,
)

/**
 * What the window keeps of a popover's way in and out ([PopoverMotion]), from the frame it
 * opens in to the end of its way out.
 */
internal class PopoverTransition(val id: ElementId) {
    /**
     * How far in it is, from 0 to 1, moving evenly with time; what shows of it is [shown]. One
     * number for both ways is what lets either turn into the other where it stands.
     */
    var progress = 0f
    var lastNanos = 0L

    /** The frame it was last painted in as an open popover. */
    var frame = 0L

    /** On its way out: the popover is closed, and the window paints [picture]. */
    var leaving = false

    // The motion as of the last frame it was open in, with what the system asks for applied.
    var outMillis = 0
    var kind = PopoverMotion.FADE
    var distance = 0f
    var from = 1f

    /** The point of the window that stays where it is while the picture grows ([PopoverMotion.grow]). */
    var originX = 0f
    var originY = 0f

    /** Where the box is, relative to its place, when nothing of it shows. */
    var awayX = 0f
    var awayY = 0f

    /** What the box drew in the last frame it was open in, ([shiftX], [shiftY]) from its place. */
    val picture = Scene()
    var pictured = false
    var shiftX = 0f
    var shiftY = 0f

    /** The scrim to fade out with it, if it is modal. */
    var scrim: Fill? = null

    /**
     * What a finger let go of to close leaves on [glide], from 0, all of it there, to 1, all of
     * it gone, at the finger's [speed] in its own sizes a second.
     */
    val glide = SpringGlide(0f)
    var letGo = false
    var speed = 0f

    val fades: Boolean get() = kind != PopoverMotion.SLIDE

    /** Whether the picture is drawn at another size than its own while it fades. */
    val grows: Boolean get() = kind == PopoverMotion.GROW && from < 1f

    /** How large the picture is drawn now, as a part of its size, where it [grows]. */
    val size: Float get() = from + (1f - from) * shown

    /**
     * How much of it shows at [progress]: fast at first and slowing into place on the way in
     * ([Easing.EaseOut]), and the same way backwards on the way out, where it speeds up as it
     * leaves ([Easing.EaseIn] of what is left).
     */
    val shown: Float
        get() {
            val left = 1f - progress
            return 1f - left * left * left
        }
}

/**
 * Where a box of [width] × [height] goes for [placement] against [anchor] within [area]: its
 * top-left corner and the height it may have, which is less than [height] when neither side
 * has room for all of it. [window] is the whole window, for [Placement.Bottom].
 */
internal fun placePopover(
    placement: Placement,
    anchor: Rect,
    width: Float,
    height: Float,
    area: Rect,
    window: Rect,
    gap: Float,
): Rect {
    fun clampX(x: Float) = x.coerceIn(area.left, max(area.left, area.right - width))
    fun clampY(y: Float, h: Float) = y.coerceIn(area.top, max(area.top, area.bottom - h))
    return when (placement) {
        Placement.Center -> {
            val h = min(height, area.height)
            Rect(clampX(area.x + (area.width - width) / 2f), clampY(area.y + (area.height - h) / 2f, h), width, h)
        }
        Placement.Top -> {
            // Below the top edge by a tenth of the room, as editors place their palettes; a box
            // too tall for that (a phone's full-screen search) moves up as far as it must.
            val top = max(area.y, min(area.y + min(POPOVER_TOP_OFFSET, area.height / 10f), area.bottom - height))
            val h = min(height, area.bottom - top)
            Rect(clampX(area.x + (area.width - width) / 2f), top, width, h)
        }
        Placement.Bottom -> {
            val h = min(height, window.bottom - area.top)
            Rect(window.x, window.bottom - h, width, h)
        }
        Placement.Start -> Rect(window.x, window.y, min(width, window.width), window.height)
        Placement.Fill -> window
        // Placed by the layout of its insets; the window does not ask.
        Placement.Floating -> Rect(area.x, area.y, width, height)
        Placement.RightStart, Placement.LeftStart -> {
            val right = area.right - (anchor.right + gap)
            val left = (anchor.left - gap) - area.left
            val preferRight = placement == Placement.RightStart
            val onRight = chooseSide(width, if (preferRight) right else left, if (preferRight) left else right) == preferRight
            val x = if (onRight) anchor.right + gap else anchor.left - gap - width
            val h = min(height, area.height)
            Rect(clampX(x), clampY(anchor.top, h), width, h)
        }
        else -> {
            val below = area.bottom - (anchor.bottom + gap)
            val above = (anchor.top - gap) - area.top
            val preferBelow = placement == Placement.BelowStart || placement == Placement.BelowCenter ||
                placement == Placement.BelowEnd
            val onBelow = chooseSide(height, if (preferBelow) below else above, if (preferBelow) above else below) == preferBelow
            val room = max(0f, if (onBelow) below else above)
            val h = min(height, room)
            val y = if (onBelow) anchor.bottom + gap else anchor.top - gap - h
            val x = when (placement) {
                Placement.BelowStart, Placement.AboveStart -> anchor.left
                Placement.BelowEnd, Placement.AboveEnd -> anchor.right - width
                else -> anchor.left + (anchor.width - width) / 2f
            }
            Rect(clampX(x), y, width, h)
        }
    }
}

/** Whether the preferred side wins: it fits, or the other side neither fits nor has more room. */
private fun chooseSide(size: Float, preferred: Float, other: Float): Boolean =
    size <= preferred || (size > other && preferred >= other)

/** How far below the window's top edge [Placement.Top] puts a popover at most, in logical pixels. */
private const val POPOVER_TOP_OFFSET = 80f

/** A sheet's drag down (a drawer's to the left), kept in its box's [ElementState] across frames. */
internal class SheetPull {
    var downY = 0f
    var downX = 0f
    var dragging = false
    var offset = 0f
    /** The way back after a release short of closing. It sets out in the frame after [letGo], at [speed]. */
    val settle = SpringGlide(0f)
    var letGo = false
    var speed = 0f
}

/** How far a finger moves down on a sheet (left on a drawer) before the sheet follows it. */
private const val SHEET_SLOP = 8f

/** The part of its height a sheet must be pulled down to close when the finger lifts. */
private const val SHEET_CLOSE = 0.25f

/** How fast, in logical pixels a second, a flick down closes a sheet however far it went, and one up keeps it. */
private const val SHEET_FLING = 800f

/** Takes a sheet that was let go of short of closing back to its place. */
private val SHEET_SETTLE = Spring(280)
