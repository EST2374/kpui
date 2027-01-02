package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** What a [StandingSheet] keeps across frames, in its [ElementState]. */
internal class StandingSheetMemory {
    /** How far below its highest place the sheet is drawn, in logical pixels; NaN before its first paint. */
    var offset = Float.NaN

    /** How tall the sheet was when it was last painted. */
    var height = Float.NaN

    /** The stop it rests at or is on its way to; [StandingSheet.OUT] for below the edge. */
    var followed = 0

    /** Whether a finger has it. */
    var dragging = false

    /** Where it was drawn when the finger took it. */
    var from = 0f

    /** The part of the finger's way that made the press a drag, which the sheet leaves out; NaN until the first move. */
    var skipped = Float.NaN

    /** Where the finger has it, before an end that gives only a little. */
    var pulled = 0f

    /** Set by the release: the next frame goes on from the finger's [speed]. */
    var letGo = false
    var speed = 0f

    /** Takes [offset] to where the sheet rests. */
    val glide = SpringGlide(0f)
}

/**
 * A sheet that stands at the foot of the box it is in and leaves the rest of that box usable: a
 * map's list of routes, a player's "now playing", the details of what is chosen above it. Unlike a
 * popover's sheet it is no dialog: it has no scrim, takes no focus, and nothing closes it but its
 * caller. It rests at one of its [stops], and a finger moves it from one to the next:
 *
 * ```
 * div {
 *     relative(); flex1()
 *     map()
 *     standingSheet(
 *         stops = listOf(72.px, 50.percent, 100.percent), stop = model.stop, onStopChange = { model.stop = it },
 *         block = { h(90.percent) },
 *     ) {
 *         bg(surface); rounded(18.px, 18.px, 0.px, 0.px)
 *         header()
 *         div { flex1(); minH(0.px); overflowYScroll(); rows() }
 *     }
 * }
 * ```
 *
 * A stop says how much of the sheet shows there: so many logical pixels from its top edge
 * (`72.px`, a header's height), or a part of the sheet's own height (`50.percent`). Name them from
 * the lowest to the highest. Which one it rests at is controlled state, as an input's value is:
 * the stop a release decides on is reported through [onStopChange], and a caller that does not
 * take it sees the sheet go back. A `stop` set from outside takes the sheet there on a [Spring].
 *
 * The sheet follows the finger from where it stands. Let go, it goes to the nearest stop; a
 * flick takes it to the next one in the flick's direction, however short it was. Past its lowest
 * and its highest stop it gives only a little. With [onDismiss] it goes on down instead: pulled
 * clearly below its lowest stop, or flicked down from there, it asks to be closed, and the caller
 * answers with `open = false`, at which the sheet leaves below the edge. Opened, it comes up from
 * there. While it is closed nothing of it is painted.
 *
 * What is in the sheet stays usable. A button that the drag started on is not pressed, and a list
 * scrolls, as in a popover's sheet; but as long as the sheet can still rise, a finger moving up
 * raises it first, and one moving down lowers it once the list is at its top. With the mouse it
 * is dragged anywhere; the wheel scrolls what is in it.
 *
 * It lies along the bottom of the nearest box around it that is `relative()`, as wide as that
 * box and, unless [block] gives it a height, as tall as what it holds. What [content] builds is
 * a column, the sheet's box: its background, its corners and a header go there. Below a stop the
 * rest of the box is drawn where it stands, below the edge: a box around it that does not end
 * at the window's foot cuts it off there with `overflowHidden()`. The sheet has no keys and says
 * nothing to a screen reader by itself: give its header a `role`, a `label` and an `onClick`
 * that raises it, so that it is used without a drag as well.
 */
class StandingSheet internal constructor(
    private val stops: List<Length>,
    private val stop: Int,
    private val onStopChange: ((Int) -> Unit)?,
    private val open: Boolean,
    private val onDismiss: (() -> Unit)?,
) : Div() {
    /** The sheet's box, which moves; this element is the place it moves in. */
    internal val box = Div()

    init {
        require(stops.isNotEmpty()) { "A standing sheet rests somewhere: give it at least one stop" }
        for (at in stops) {
            require(at is Px || at is Fraction) { "A stop of a standing sheet is pixels or a part of its height, not $at" }
        }
        style.position = Position.Absolute
        style.left = Px.Zero
        style.right = Px.Zero
        style.bottom = Px.Zero
        col()
        box.col()
        // As tall as a sheet that was given a height; one that was not is as tall as its box.
        box.style.grow = 1f
        box.style.minHeight = Px.Zero
        // The sheet is a surface: a press on it is not one on what the box around it does with presses.
        box.onMouseDown { }
        box.onDrag(DragAxis.Vertical, ::drag)
        box.dragsBeforeScroll = ::risesFirst
        add(box)
    }

    override val kind: String get() = "standing sheet"

    override fun describe(into: MutableList<String>) {
        into.add("stops=$stops")
        into.add("stop=$stop")
        if (!open) into.add("closed")
        super.describe(into)
    }

    private fun memoryOf(cx: Window): StandingSheetMemory = cx.state(elementId).slot(MEMORY) { StandingSheetMemory() }

    /** The stop the caller asks for. */
    private val asked: Int get() = if (open) stop.coerceIn(0, stops.lastIndex) else OUT

    /** How much of a sheet [height] tall shows at stop [index]. */
    private fun shownAt(index: Int, height: Float): Float {
        if (index == OUT) return 0f
        val shown = when (val at = stops[index]) {
            is Px -> at.value
            is Fraction -> at.value * height
            else -> height
        }
        return shown.coerceIn(0f, height)
    }

    private fun offsetAt(index: Int, height: Float): Float = height - shownAt(index, height)

    /** The offsets of the highest and of the lowest stop of a sheet [height] tall. */
    private fun highest(height: Float): Float {
        var least = height
        for (i in stops.indices) least = min(least, offsetAt(i, height))
        return least
    }

    private fun lowest(height: Float): Float {
        var most = 0f
        for (i in stops.indices) most = max(most, offsetAt(i, height))
        return most
    }

    // -----------------------------------------------------------------------------------------
    // The gesture: the box follows the finger, a release decides on a stop
    // -----------------------------------------------------------------------------------------

    private fun drag(event: DragEvent) {
        val window = event.window
        val mem = memoryOf(window)
        when (event.phase) {
            GesturePhase.Start -> {
                // Not painted yet, or closed and on its way out: nothing to take hold of.
                if (mem.offset.isNaN() || !open) return event.propagate()
                mem.dragging = true
                mem.from = mem.offset
                mem.pulled = mem.offset
                mem.skipped = Float.NaN
                mem.letGo = false
                // Caught on its way, it goes on from where it is.
                mem.glide.rest(mem.offset, window.frameTimeNanos)
            }
            GesturePhase.Move -> {
                if (!mem.dragging) return
                // The way that made the press a drag is left out, so that the sheet does not jump.
                if (mem.skipped.isNaN()) {
                    val slop = window.touchSettings.slop
                    mem.skipped = event.movedY.coerceIn(-slop, slop)
                }
                mem.pulled = mem.from + event.movedY - mem.skipped
                val next = banded(mem.pulled, mem.height)
                if (next != mem.offset) {
                    mem.offset = next
                    window.invalidate(elementId)
                }
            }
            GesturePhase.End -> {
                if (!mem.dragging) return
                mem.dragging = false
                mem.glide.rest(mem.offset, window.frameTimeNanos)
                mem.letGo = true
                mem.speed = 0f
                if (!event.cancelled) letGo(mem, event.velocityY)
                window.invalidate(elementId)
            }
        }
    }

    /**
     * Where a sheet [height] tall is drawn when the finger has it [pulled] pixels below its
     * highest place: there, between its stops; past the last one only a little of the way, and
     * never more than [GIVE]. With [onDismiss] it follows all the way down.
     */
    private fun banded(pulled: Float, height: Float): Float {
        val top = highest(height)
        val foot = lowest(height)
        return when {
            pulled < top -> max(0f, top - give(top - pulled))
            pulled <= foot -> pulled
            onDismiss != null -> min(pulled, height)
            else -> min(height, foot + give(pulled - foot))
        }
    }

    private fun give(past: Float): Float = GIVE * past / (past + 3f * GIVE)

    /** The finger let go of the sheet at [velocity] logical pixels a second, down positive. */
    private fun letGo(mem: StandingSheetMemory, velocity: Float) {
        val height = mem.height
        val shown = height - mem.pulled.coerceIn(0f, height)
        val least = height - lowest(height)
        var target = OUT
        when {
            // A flick goes to the next stop its way, and past the last one down out of the box.
            velocity >= FLING -> {
                var best = -1f
                for (i in stops.indices) {
                    val at = shownAt(i, height)
                    if (at < shown - NEAR && at > best) {
                        best = at
                        target = i
                    }
                }
                if (target == OUT && onDismiss == null) target = nearest(shown, height)
            }
            velocity <= -FLING -> {
                var best = Float.MAX_VALUE
                for (i in stops.indices) {
                    val at = shownAt(i, height)
                    if (at > shown + NEAR && at < best) {
                        best = at
                        target = i
                    }
                }
                if (target == OUT) target = nearest(shown, height)
            }
            // Let go of slowly, clearly below everything it rests at: away with it.
            onDismiss != null && least - shown > min(least * AWAY_MOST, max(least * AWAY, AWAY_LEAST)) -> {}
            else -> target = nearest(shown, height)
        }
        mem.speed = velocity
        val before = asked
        // The sheet goes there at once, at the finger's speed. Whether it stays is the caller's
        // to say: a `stop` that does not follow takes it back in the next frame.
        mem.followed = target
        if (target == OUT) onDismiss?.invoke() else if (target != before) onStopChange?.invoke(target)
    }

    private fun nearest(shown: Float, height: Float): Int {
        var target = 0
        var best = Float.MAX_VALUE
        for (i in stops.indices) {
            val away = abs(shownAt(i, height) - shown)
            if (away < best) {
                best = away
                target = i
            }
        }
        return target
    }

    /** Whether a finger moving by ([dx], [dy]) on a list in the sheet moves the sheet instead: up, while it can rise. */
    private fun risesFirst(window: Window, dx: Float, dy: Float): Boolean {
        val mem = memoryOf(window)
        if (mem.offset.isNaN() || !open) return false
        return dy < 0f && mem.offset > highest(mem.height) + NEAR
    }

    // -----------------------------------------------------------------------------------------
    // Paint: follow the controlled stop, step the glide, draw the box where it is
    // -----------------------------------------------------------------------------------------

    /** Brings [StandingSheetMemory.offset] to where the sheet is in this frame. */
    private fun advance(cx: Window, mem: StandingSheetMemory) {
        val height = node.height
        val frame = cx.frameTimeNanos
        val still = SystemAppearance.motion == MotionPreference.None
        val wanted = asked
        if (mem.offset.isNaN()) {
            mem.height = height
            mem.followed = wanted
            val goal = offsetAt(wanted, height)
            // It comes up from below the edge, unless nothing is to travel across the window.
            mem.offset = if (wanted == OUT || SystemAppearance.motion != MotionPreference.Full) goal else height
            mem.glide.rest(mem.offset, frame)
            if (mem.offset != goal) mem.glide.go(goal, SETTLE, 0f, frame)
            return
        }
        val resized = height != mem.height
        mem.height = height
        if (mem.dragging) {
            if (resized) mem.offset = banded(mem.pulled, height)
            return
        }
        val glide = mem.glide
        val released = mem.letGo
        mem.letGo = false
        val turned = wanted != mem.followed
        mem.followed = wanted
        val goal = offsetAt(wanted, height)
        if (released || turned) {
            // From under the finger at its speed; turned round on its way, at the speed it has.
            val speed = if (released) mem.speed else glide.speed
            if (still) glide.rest(goal, frame) else glide.go(goal, SETTLE, speed, cx.movingSince(glide))
        } else if (glide.target != goal) {
            // The box around it has another height: a sheet at rest is where its stop is now.
            if (glide.moving && !still) glide.go(goal, SETTLE, glide.speed, cx.movingSince(glide)) else glide.rest(goal, frame)
        }
        glide.step(frame)
        mem.offset = glide.value
    }

    override fun paint(origin: Point, cx: Window) {
        val mem = memoryOf(cx)
        advance(cx, mem)
        if (!open && !mem.glide.moving && mem.offset >= mem.height) {
            // Below the edge: nothing of it is painted or pressed, and what it holds keeps its state.
            cx.keepStatesInside(elementId)
            return
        }
        super.paint(origin, cx)
    }

    override fun pushChildTransform(childX: Float, childY: Float, cx: Window): Boolean {
        // The box keeps the layout it has and is painted lower, which costs a drag no layout.
        val shift = cx.snap(memoryOf(cx).offset)
        if (shift == 0f) return false
        cx.pushPaintTransform(1f, 0f, shift)
        return true
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        // The glide's next step is a frame away.
        if (memoryOf(cx).glide.moving) cx.invalidate(elementId)
    }

    internal companion object {
        const val MEMORY = "kpui.standingSheet"

        /** [StandingSheetMemory.followed] of a sheet that is closed, or thrown down to be. */
        const val OUT = -1

        /** Takes the sheet to its stop. */
        val SETTLE = Spring(320)

        /** How fast a flick is, in logical pixels a second: it decides by its direction, however far it went. */
        const val FLING = 800f

        /** How far the sheet gives past its last stop, at the most. */
        const val GIVE = 20f

        /** How near to a stop counts as at it, in logical pixels. */
        const val NEAR = 0.5f

        /**
         * How far below its lowest stop a sheet is let go of to be closed: this part of what
         * shows there, but at least [AWAY_LEAST] pixels, so that a low header is not lost to a
         * slip of the finger, and never more than [AWAY_MOST] of it.
         */
        const val AWAY = 0.25f
        const val AWAY_LEAST = 48f
        const val AWAY_MOST = 0.5f
    }
}

// -----------------------------------------------------------------------------------------
// Builder functions
// -----------------------------------------------------------------------------------------

/** Creates a standalone [StandingSheet], see [ParentElement.standingSheet]. */
fun standingSheet(
    stops: List<Length>,
    stop: Int,
    onStopChange: (Int) -> Unit,
    open: Boolean = true,
    onDismiss: (() -> Unit)? = null,
    block: StandingSheet.() -> Unit = {},
    content: Div.() -> Unit,
): StandingSheet {
    val sheet = StandingSheet(stops, stop, onStopChange, open, onDismiss)
    sheet.block()
    sheet.box.content()
    return sheet
}

/**
 * Adds a [StandingSheet]: a sheet at the foot of this box that leaves the rest of it usable and
 * rests at one of [stops], each so many pixels of it or a part of its height, from the lowest to
 * the highest. [stop] is the one it is at, and [onStopChange] hears where a finger let it go.
 * [block] styles the place it moves in (give it a height, or it is as tall as what it holds);
 * [content] builds the sheet's box, a column:
 *
 * ```
 * standingSheet(listOf(64.px, 100.percent), stop = if (raised) 1 else 0, onStopChange = { raised = it == 1 }) {
 *     bg(theme.palette.surface)
 *     div { h(64.px); onClick { raised = !raised }; text(song.title) }
 *     lyrics()
 * }
 * ```
 *
 * With [onDismiss] a finger can throw it down out of the box: the caller then sets [open] to
 * `false`, and the sheet leaves; `true` brings it up again. A sheet with one place to rest names
 * one stop: `standingSheet(listOf(100.percent), 0, {}, open = card != null, onDismiss = { card = null })`.
 */
fun ParentElement.standingSheet(
    stops: List<Length>,
    stop: Int,
    onStopChange: (Int) -> Unit,
    open: Boolean = true,
    onDismiss: (() -> Unit)? = null,
    block: StandingSheet.() -> Unit = {},
    content: Div.() -> Unit,
): StandingSheet = add(dev.kpui.standingSheet(stops, stop, onStopChange, open, onDismiss, block, content))
