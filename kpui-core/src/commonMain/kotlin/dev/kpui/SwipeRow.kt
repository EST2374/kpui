package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What lies behind one side of a [SwipeRow] and what happens when the row is pushed off it.
 *
 * [behind] builds what shows there while the row is pushed aside: a coloured ground with an icon at
 * its outer edge. It is only to look at: it takes no input, and a screen reader does not hear of it.
 * [onSwipe] runs when the row was let go of far enough. With [leaves] the row goes on
 * out of its place first, the place closes, and only then does [onSwipe] run, which takes the row
 * out of the list; a row that is still there afterwards comes back. Without it the row goes back at
 * once and [onSwipe] runs as the finger lifts: for what only changes the row, as "read".
 */
class SwipeSide(
    val leaves: Boolean = true,
    val behind: Div.() -> Unit = {},
    val onSwipe: () -> Unit,
)

internal class SwipeRowMemory {
    /** How far the row stands from its place, in logical pixels, positive to the right. */
    var offset = 0f

    /** The row's size when it was last painted. */
    var width = 0f
    var height = 0f

    var dragging = false
    var from = 0f

    /** The part of the finger's way that made the press a drag, which the row leaves out; NaN until the first move. */
    var skipped = Float.NaN

    /** How far the finger pushed it, before a side with nothing behind gives only a little. */
    var pushed = 0f

    /** Set by the release: the next frame goes on from the finger's [speed] to [goal]. */
    var letGo = false
    var speed = 0f

    /** Where it goes: 0 for back into its place, 1 and -1 for out to the right and to the left. */
    var goal = 0

    /** When its place began to close, once the row is out of it. */
    var closingSince = NOT_CLOSING

    /** The part of its height that is left, 1 for a row that is there. */
    var open = 1f

    /** How much of its full colour what lies behind shows: from a hint to all, once letting go would count. */
    val shown = SpringGlide(HINT)

    val glide = SpringGlide(0f)

    /** The row is as it was: in its place, open, at rest. */
    fun reset(now: Long) {
        offset = 0f
        goal = 0
        open = 1f
        closingSince = NOT_CLOSING
        glide.rest(0f, now)
        shown.rest(HINT, now)
    }

    companion object {
        const val NOT_CLOSING = Long.MIN_VALUE

        /** How strong what lies behind is while letting go would only bring the row back. */
        const val HINT = 0.35f
    }
}

/**
 * A row of a list that a finger, or the mouse, pushes aside to do something with it. See
 * [ParentElement.swipeRow].
 */
class SwipeRow internal constructor(private val start: SwipeSide?, private val end: SwipeSide?) : Div() {
    /** What moves. */
    internal val box = Div()
    private val mover = Mover()

    init {
        // What is behind is painted under the row and never over the rows beside it.
        overflowHidden()
        relative()
        col()
        if (start != null) add(Behind(atStart = true).apply(start.behind))
        if (end != null) add(Behind(atStart = false).apply(end.behind))
        // Keeps its height while the place around it closes.
        box.col()
        box.flexNone()
        mover.col()
        mover.flexNone()
        mover.add(box)
        add(mover)
        if (start != null || end != null) onDrag(DragAxis.Horizontal, ::drag)
    }

    override val kind: String get() = "swipe row"

    override fun describe(into: MutableList<String>) {
        if (start != null) into.add("start")
        if (end != null) into.add("end")
        super.describe(into)
    }

    private fun memoryOf(cx: Window): SwipeRowMemory = cx.state(elementId).slot(MEMORY) { SwipeRowMemory() }

    /** The side that shows when the row is pushed [way], positive to the right. */
    private fun side(way: Float): SwipeSide? = when {
        way == 0f -> null
        (way > 0f) != node.rtl -> start
        else -> end
    }

    /** How far the row has to be pushed for letting go to count. */
    private fun enough(mem: SwipeRowMemory): Float = min(mem.width * ENOUGH_PART, ENOUGH_MOST)

    private fun counts(mem: SwipeRowMemory): Boolean = side(mem.offset) != null && abs(mem.offset) >= enough(mem)

    // -----------------------------------------------------------------------------------------
    // The gesture: the row follows the finger, a release decides
    // -----------------------------------------------------------------------------------------

    private fun drag(event: DragEvent) {
        val window = event.window
        val mem = memoryOf(window)
        when (event.phase) {
            GesturePhase.Start -> {
                // On its way out: nothing to take hold of any more.
                if (mem.goal != 0 || mem.width <= 0f) return
                mem.dragging = true
                mem.from = mem.offset
                mem.pushed = mem.offset
                mem.skipped = Float.NaN
                mem.letGo = false
                mem.glide.rest(mem.offset, window.frameTimeNanos)
            }
            GesturePhase.Move -> {
                if (!mem.dragging) return
                // The way that made the press a drag is left out, so that the row does not jump.
                if (mem.skipped.isNaN()) {
                    val slop = window.touchSettings.slop
                    mem.skipped = event.movedX.coerceIn(-slop, slop)
                }
                mem.pushed = mem.from + event.movedX - mem.skipped
                val next = banded(mem.pushed, mem.width)
                if (next == mem.offset) return
                val counted = counts(mem)
                mem.offset = next
                if (counts(mem) != counted) window.performHaptic(Haptic.Tick)
                window.invalidate(elementId)
            }
            GesturePhase.End -> {
                if (!mem.dragging) return
                mem.dragging = false
                mem.glide.rest(mem.offset, window.frameTimeNanos)
                mem.letGo = true
                mem.speed = if (event.cancelled) 0f else event.velocityX
                window.invalidate(elementId)
                if (event.cancelled) return
                val side = side(mem.offset) ?: return
                val outwards = if (mem.offset > 0f) event.velocityX else -event.velocityX
                val swiped = when {
                    // A flick decides by its direction, back as well as out, unless the row hardly moved.
                    outwards >= FLING -> abs(mem.offset) >= FLING_LEAST
                    outwards <= -FLING -> false
                    else -> counts(mem)
                }
                if (!swiped) return
                window.performHaptic(Haptic.Confirm)
                if (side.leaves) mem.goal = if (mem.offset > 0f) 1 else -1 else side.onSwipe()
            }
        }
    }

    /** Where a row the finger [pushed] stands: with it, or hardly off its place where nothing is behind. */
    private fun banded(pushed: Float, width: Float): Float {
        if (side(pushed) != null) return pushed.coerceIn(-width, width)
        val given = GIVE * abs(pushed) / (abs(pushed) + 3f * GIVE)
        return if (pushed < 0f) -given else given
    }

    // -----------------------------------------------------------------------------------------
    // Layout and paint: where the row is in this frame, and how much of its place is left
    // -----------------------------------------------------------------------------------------

    override fun prepare(cx: Window) {
        val mem = memoryOf(cx)
        advance(cx, mem)
        val height = if (mem.open < 1f) Px(mem.height * mem.open) else Auto
        if (mover.style.height != height) {
            mover.style.height = height
            // Its style is the same object as before, which layout takes for no change.
            mover.invalidateHeight()
        }
    }

    private fun advance(cx: Window, mem: SwipeRowMemory) {
        val now = cx.frameTimeNanos
        val still = SystemAppearance.motion == MotionPreference.None
        if (!mem.dragging) {
            val target = mem.goal * mem.width
            val glide = mem.glide
            if (mem.letGo) {
                mem.letGo = false
                if (still) glide.rest(target, now) else glide.go(target, SETTLE, mem.speed, cx.movingSince(glide))
            } else if (glide.target != target) {
                glide.rest(target, now)
            }
            glide.step(now)
            mem.offset = glide.value
            // Out of sight, its place closes, and the rows after it move up.
            if (mem.goal != 0 && !glide.moving) {
                if (mem.closingSince == SwipeRowMemory.NOT_CLOSING) mem.closingSince = now
                val part = if (still) 1f else ((now - mem.closingSince) / CLOSE_NANOS).coerceIn(0f, 1f)
                mem.open = 1f - Easing.EaseOut.transform(part)
            }
        }
        val full = if (mem.goal != 0 || counts(mem)) 1f else SwipeRowMemory.HINT
        if (mem.shown.target != full) {
            if (still) mem.shown.rest(full, now) else mem.shown.go(full, TELL, 0f, cx.movingSince(mem.shown))
        }
        mem.shown.step(now)
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val mem = memoryOf(cx)
        if (mem.goal == 0) {
            mem.width = node.width
            mem.height = node.height
        } else if (mem.closingSince != SwipeRowMemory.NOT_CLOSING && mem.open == 0f) {
            // Between two passes of this frame, as what hears of a size: the list without the row
            // is what is seen next. A row that its list keeps is in its place again.
            val side = side(mem.offset)
            mover.tellOnce(cx) {
                mem.reset(cx.frameTimeNanos)
                cx.invalidate(elementId)
                side?.onSwipe?.invoke()
            }
            return
        }
        if (mem.glide.moving || mem.shown.moving || mem.goal != 0) cx.invalidate(elementId)
    }

    /** What moves the row while it is painted, which costs a drag no layout of what is in it. */
    private inner class Mover : Div() {
        fun invalidateHeight() {
            keptNode?.invalidateLayout()
        }

        /** Runs [handler] once this pass of the frame is painted. */
        fun tellOnce(cx: Window, handler: () -> Unit) {
            cx.state(elementId).toldWidth = Float.NaN
            cx.reportSize(elementId, 0f, 0f) { handler() }
        }

        override fun pushChildTransform(childX: Float, childY: Float, cx: Window): Boolean {
            val shift = cx.snap(this@SwipeRow.memoryOf(cx).offset)
            if (shift == 0f) return false
            cx.pushPaintTransform(1f, shift, 0f)
            return true
        }
    }

    /** What lies behind one side: painted only where the row has left it free. */
    private inner class Behind(private val atStart: Boolean) : Div() {
        init {
            absolute()
            inset(0.px)
            // Only to look at. A screen reader would find it behind every row, shown or not.
            inert()
        }

        override fun paint(origin: Point, cx: Window) {
            val mem = this@SwipeRow.memoryOf(cx)
            val shift = cx.snap(mem.offset)
            val shows = shift != 0f && (if (shift > 0f) !this@SwipeRow.node.rtl else this@SwipeRow.node.rtl) == atStart
            if (!shows) {
                cx.keepStatesInside(elementId)
                return
            }
            val bounds = boundsAt(origin, cx)
            val free = abs(shift)
            cx.pushClip(Rect(if (shift > 0f) bounds.x else bounds.right - free, bounds.y, free, bounds.height), Corners.Zero)
            cx.scene.pushLayer(mem.shown.value)
            super.paint(origin, cx)
            cx.scene.popLayer()
            cx.popClip()
        }
    }

    internal companion object {
        const val MEMORY = "kpui.swipeRow"

        /** Letting go counts from this part of the row's width on, or from [ENOUGH_MOST] pixels in a wide one. */
        const val ENOUGH_PART = 0.4f
        const val ENOUGH_MOST = 160f

        /** How fast a flick is, in logical pixels a second, and how far the row has to be off its place for one. */
        const val FLING = 800f
        const val FLING_LEAST = 24f

        /** How far the row gives to a side with nothing behind it, at the most. */
        const val GIVE = 16f

        /** Takes the row out or back. */
        val SETTLE = Spring(280)

        /** Brings out what lies behind as letting go begins to count. */
        val TELL = Spring(140)

        const val CLOSE_NANOS = 150_000_000f
    }
}

/** Creates a standalone [SwipeRow], see [ParentElement.swipeRow]. */
fun swipeRow(start: SwipeSide? = null, end: SwipeSide? = null, style: SwipeRow.() -> Unit = {}, content: Div.() -> Unit): SwipeRow {
    val row = SwipeRow(start, end)
    row.box.content()
    row.style()
    return row
}

/**
 * Adds a [SwipeRow]: a row of a list that is pushed aside, with a finger or the mouse, to do
 * something with it. What [content] builds follows the finger and uncovers what lies behind it:
 * [start] when it is pushed away from where a line of text begins (to the right, or to the left in a
 * right-to-left interface), [end] when it is pushed the other way. A side without anything gives
 * only a little.
 *
 * ```
 * list(count = mails.size, key = { mails[it].id }) { index ->
 *     val mail = mails[index]
 *     swipeRow(end = SwipeSide(behind = { bg(theme.palette.danger) }, onSwipe = { model.trash(mail) })) {
 *         bg(theme.palette.window)
 *         mailRow(mail)
 *     }
 * }
 * ```
 *
 * Let go of after 40 % of its width, or 160 pixels in a wide row, or flicked, the row leaves and its
 * place closes before [SwipeSide.onSwipe] runs; let go of earlier it goes back. What lies behind is
 * faint until letting go counts, and the phone ticks there. Give the content a background, or what is
 * behind shows through it, and the row a key ([list]'s `key`, or `id(...)`), or the next row takes over
 * its state.
 *
 * The list still scrolls up and down under a finger that starts on the row, and what is in it can be
 * clicked. A swipe is only the quick way: no keyboard and no screen reader can do it, so what it does
 * has to be in a menu or on the page the row opens as well.
 */
fun ParentElement.swipeRow(
    start: SwipeSide? = null,
    end: SwipeSide? = null,
    style: SwipeRow.() -> Unit = {},
    content: Div.() -> Unit,
): SwipeRow = add(dev.kpui.swipeRow(start, end, style, content))
