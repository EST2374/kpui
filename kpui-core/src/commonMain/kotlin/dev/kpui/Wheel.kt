package dev.kpui

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What a [Wheel] keeps across frames and renders, in its [ElementState]: where it stands, as the
 * fraction of a row, the drag or the glide in course, and the rows it built.
 */
internal class WheelMemory {
    /**
     * The row in the middle: 3.0 is row 3, 3.4 is on the way to row 4. On an endless wheel it
     * runs on past the last one and below 0; the item of a row is then the row modulo the count.
     */
    var position = Float.NaN

    /** The index the position last followed. An `index` that differs is a change from outside. */
    var followed = -1

    var dragging = false
    var dragFrom = 0f

    /** Whether the press in course stopped a turning wheel: letting go then chooses nothing else. */
    var caught = false

    var settleFrom = 0f
    var settleTo = 0f
    var settleStart = 0L
    var settleMillis = 0f

    /** Whether a finger set off the glide, so that its rows are felt as they pass. */
    var settleTicks = false
    var tickedRow = 0

    /** The rows built, by row; [builtBy] made them, and another element (after a `render`) builds its own. */
    var rows = HashMap<Int, Div>()
    var spare = HashMap<Int, Div>()
    var builtBy: Wheel? = null
    var from = 0
}

/**
 * Items under each other on a wheel that a finger turns, of which the one in the middle is chosen,
 * as a phone sets the hour of an alarm:
 *
 * ```
 * wheel(count = 24, index = hour, onIndexChange = { hour = it }, block = { w(96.px) }) { index ->
 *     text(index.toString().padStart(2, '0')) { size(48.px) }
 * }
 * ```
 *
 * A drag turns it with the finger, a flick lets it spin on and slow down, and it always comes to
 * rest on an item. A tap on another item in view turns it to that one, a press on a spinning wheel
 * stops it, and a mouse's wheel turns it by one. While it turns under the finger every item that
 * passes the middle is reported through [onIndexChange]; on release the item it will come to rest
 * on is, at once, so what is saved meanwhile is what the wheel shows in the end. An index set from
 * outside, or a report the caller did not take, turns the wheel there. Every item that passes is
 * felt as a [Haptic.Tick].
 *
 * It shows [rows] items of [rowHeight], an odd number so that one is in the middle; those further
 * out are paler. An [endless] wheel goes on with the first item after the last. Give it a width in
 * [block], or it is as wide as the widest item in view and changes with it. It has no keys and says
 * nothing to a screen reader by itself, since only its caller knows what an item is called: add
 * `focusable()`, `role(Role.Slider)`, `valueText(...)` and [Div.onKeyDown], as `timeWheels` of
 * kpui-components does.
 */
class Wheel internal constructor(
    private val count: Int,
    private val index: Int,
    private val onIndexChange: (Int) -> Unit,
    rowHeight: Px,
    rows: Int,
    private val endless: Boolean,
    private val content: Div.(Int) -> Unit,
) : Div() {
    private val rowSize = rowHeight.value
    private val visible = max(1, rows)

    // How many rows are above the middle one, half ones included for an even number.
    private val above = (visible - 1) / 2f

    init {
        col()
        style.height = Px(rowSize * visible)
        style.overflowX = Overflow.Hidden
        style.overflowY = Overflow.Hidden
        onMouseDown(::press)
        onMouseUp(::release)
        onPressCancel(::cancel)
        onDrag(DragAxis.Vertical, ::drag)
        onClick(::tap)
        onScrollWheel(fingers = false, ::scroll)
    }

    // The window it was laid out in: a press the system cancels brings no event that knows it.
    private var window: Window? = null

    override val kind: String get() = "wheel"

    // The rows are built while the wheel is laid out, from [content], which cannot be compared.
    override val renderedChildren: List<Element> get() = emptyList()

    override fun describe(into: MutableList<String>) {
        into.add("count=$count")
        into.add("index=$index")
        super.describe(into)
    }

    private fun memoryOf(cx: Window): WheelMemory = cx.state(elementId).slot(MEMORY) { WheelMemory() }

    private fun itemOf(row: Int): Int = if (endless) row.mod(count) else row.coerceIn(0, count - 1)

    private fun within(row: Int): Int = if (endless) row else row.coerceIn(0, count - 1)

    // -----------------------------------------------------------------------------------------
    // Layout: follow the controlled index, step a glide, build the rows in view
    // -----------------------------------------------------------------------------------------

    override fun prepare(cx: Window) {
        window = cx
        val mem = memoryOf(cx)
        if (count <= 0) {
            if (children.isNotEmpty()) clearChildren()
            mem.position = Float.NaN
            return
        }
        val asked = index.coerceIn(0, count - 1)
        if (mem.position.isNaN()) {
            mem.position = asked.toFloat()
            mem.followed = asked
        } else if (asked != mem.followed && !mem.dragging) {
            mem.followed = asked
            glide(mem, nearestRowOf(asked, mem.position), OUTSIDE_MILLIS, ticks = false, cx)
        }
        if (mem.settleMillis > 0f) {
            val t = ((cx.nowNanos() - mem.settleStart) / 1e6f) / mem.settleMillis
            if (t >= 1f) {
                mem.settleMillis = 0f
                // Back among the first turn's rows, so that a wheel turned for long stays exact.
                mem.position = if (endless) mem.settleTo.roundToInt().mod(count).toFloat() else mem.settleTo
            } else {
                val left = 1f - t
                mem.position = mem.settleFrom + (mem.settleTo - mem.settleFrom) * (1f - left * left * left)
            }
        }
        build(mem)
    }

    /** The row of item [asked] that is the shortest turn away from [position]. */
    private fun nearestRowOf(asked: Int, position: Float): Int {
        if (!endless) return asked
        val here = position.roundToInt()
        var turn = (asked - here).mod(count)
        if (turn > count / 2) turn -= count
        return here + turn
    }

    private fun build(mem: WheelMemory) {
        if (mem.builtBy !== this) {
            mem.builtBy = this
            mem.rows.clear()
        }
        var from = floor(mem.position - above).toInt()
        var to = from + visible + 1
        if (!endless) {
            from = max(0, from)
            to = to.coerceAtMost(count)
        }
        mem.from = from
        val rows = mem.spare
        rows.clear()
        val build = content
        clearChildren()
        for (row in from until to) {
            val shown = mem.rows[row] ?: Div().also { box ->
                box.id(row)
                box.style.height = Px(rowSize)
                box.shrink0()
                box.row(); box.center()
                build(box, itemOf(row))
            }
            // Paler with every row away from the middle, at once as it turns.
            val away = abs(row - mem.position)
            val faded = if (away >= 1f) FADED / away else 1f - (1f - FADED) * away
            shown.style.opacity = faded
            rows[row] = shown
            add(shown)
        }
        mem.spare = mem.rows
        mem.rows = rows
    }

    // -----------------------------------------------------------------------------------------
    // Turning it
    // -----------------------------------------------------------------------------------------

    private fun press(event: MouseEvent) {
        // Only the left button catches it: the release of another one need not come back here.
        if (event.button != MouseButton.Left) return event.propagate()
        val window = event.window
        val mem = memoryOf(window)
        mem.caught = mem.settleMillis > 0f
        mem.tickedRow = mem.position.roundToInt()
        mem.settleMillis = 0f
        if (mem.caught) window.invalidate(elementId)
    }

    private fun release(event: MouseEvent) {
        if (event.button == MouseButton.Left) letGo(event.window) else event.propagate()
    }

    private fun cancel() {
        letGo(window ?: return)
    }

    /** A press that stopped the wheel between two items and did not turn it lets it come to rest. */
    private fun letGo(window: Window) {
        val mem = memoryOf(window)
        if (mem.caught && !mem.dragging) rest(mem, window)
    }

    private fun tap(event: ClickEvent) {
        val mem = memoryOf(event.window)
        if (count <= 0 || mem.caught || mem.position.isNaN()) return
        val rowsAway = floor(event.localPosition.y / rowSize - above).toInt()
        if (rowsAway != 0) turnTo(mem, within(mem.position.roundToInt() + rowsAway), TAP_MILLIS, event.window)
    }

    private fun drag(event: DragEvent) {
        val window = event.window
        val mem = memoryOf(window)
        if (count <= 0 || mem.position.isNaN()) return
        when (event.phase) {
            GesturePhase.Start -> {
                mem.dragging = true
                mem.dragFrom = mem.position
                mem.settleMillis = 0f
                mem.settleTicks = true
            }
            GesturePhase.Move -> {
                if (!mem.dragging) return
                // A finger that moves down brings the items above to the middle.
                var to = mem.dragFrom - event.movedY / rowSize
                if (!endless) to = to.coerceIn(0f, (count - 1).toFloat())
                mem.position = to
                report(mem, to.roundToInt())
                window.invalidate(elementId)
            }
            GesturePhase.End -> {
                mem.dragging = false
                val speed = -event.velocityY / rowSize
                if (event.cancelled || abs(event.velocityY) < window.touchSettings.minFlingVelocity) {
                    rest(mem, window)
                    return
                }
                // At least the next item in the flick's direction.
                val here = mem.position
                val next = if (speed > 0f) floor(here).toInt() + 1 else -floor(-here).toInt() - 1
                val far = (here + speed * GLIDE_SECONDS).roundToInt()
                val target = within(if (speed > 0f) max(far, next) else minOf(far, next))
                // It sets off as fast as the finger went: the curve starts at three times its mean speed.
                val millis = (3_000f * abs(target - here) / abs(speed)).coerceIn(MIN_MILLIS, MAX_MILLIS)
                turnTo(mem, target, millis, window)
            }
        }
    }

    private fun scroll(event: ScrollEvent) {
        // A disabled element still hears the mouse's wheel, so that what is around it can scroll.
        if (!enabled) {
            event.propagate()
            return
        }
        val mem = memoryOf(event.window)
        if (count <= 0 || mem.position.isNaN() || event.deltaY == 0f) return
        // From where it is going, so that quick notches add up.
        val here = (if (mem.settleMillis > 0f) mem.settleTo else mem.position).roundToInt()
        if (mem.settleMillis <= 0f) mem.tickedRow = here
        val target = within(here + if (event.deltaY > 0f) 1 else -1)
        if (target != here) turnTo(mem, target, TAP_MILLIS, event.window)
    }

    /** Comes to rest on the item nearest to the middle. */
    private fun rest(mem: WheelMemory, window: Window) = turnTo(mem, within(mem.position.roundToInt()), TAP_MILLIS, window)

    private fun turnTo(mem: WheelMemory, row: Int, millis: Float, window: Window) {
        report(mem, row)
        glide(mem, row, millis, ticks = true, window)
        window.invalidate(elementId)
    }

    private fun report(mem: WheelMemory, row: Int) {
        val item = itemOf(row)
        if (item == mem.followed) return
        mem.followed = item
        onIndexChange(item)
    }

    private fun glide(mem: WheelMemory, row: Int, millis: Float, ticks: Boolean, cx: Window) {
        mem.settleFrom = mem.position
        mem.settleTo = row.toFloat()
        mem.settleStart = cx.nowNanos()
        mem.settleMillis = if (mem.settleTo == mem.position) 0f else millis
        mem.settleTicks = ticks
    }

    // -----------------------------------------------------------------------------------------
    // Paint: the rows where the position says, and the glide's next frame
    // -----------------------------------------------------------------------------------------

    override fun pushChildTransform(childX: Float, childY: Float, cx: Window): Boolean {
        val mem = memoryOf(cx)
        if (mem.position.isNaN()) return false
        // The first row built stands at the top; the rows are moved to where they belong as they
        // are painted, which keeps the layout of each while the wheel turns.
        val shift = (mem.from - mem.position + above) * rowSize
        if (shift == 0f) return false
        cx.pushPaintTransform(1f, 0f, shift)
        return true
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val mem = memoryOf(cx)
        if (mem.position.isNaN()) return
        val turning = mem.settleMillis > 0f
        if ((mem.dragging || turning) && mem.settleTicks) {
            val row = mem.position.roundToInt()
            if (row != mem.tickedRow) {
                mem.tickedRow = row
                cx.performHaptic(Haptic.Tick)
            }
        }
        if (turning) cx.invalidate(elementId)
    }

    private companion object {
        const val MEMORY = "kpui.wheel"

        /** How strongly the item next to the middle one is seen; one further out has half of it. */
        const val FADED = 0.35f

        /** For how long a flick's speed carries the wheel on: that much times the speed is how far it goes. */
        const val GLIDE_SECONDS = 0.3f
        const val MIN_MILLIS = 160f
        const val MAX_MILLIS = 1_200f

        /** To the item a tap, a notch or a slow release chose, and to one set from outside. */
        const val TAP_MILLIS = 220f
        const val OUTSIDE_MILLIS = 220f
    }
}

/** Creates a standalone [Wheel], see [ParentElement.wheel]. */
fun wheel(
    count: Int,
    index: Int,
    onIndexChange: (Int) -> Unit,
    rowHeight: Px = 56.px,
    rows: Int = 3,
    endless: Boolean = true,
    block: Wheel.() -> Unit = {},
    content: Div.(Int) -> Unit,
): Wheel = Wheel(count, index, onIndexChange, rowHeight, rows, endless, content).apply(block)

/**
 * Adds a [Wheel]: [count] items on a wheel that a finger turns, with item [index] in the middle.
 * It shows [rows] of them, each [rowHeight] high, and goes on with the first after the last if it
 * is [endless]. [block] styles the wheel itself (give it a width); [content] builds an item.
 */
fun ParentElement.wheel(
    count: Int,
    index: Int,
    onIndexChange: (Int) -> Unit,
    rowHeight: Px = 56.px,
    rows: Int = 3,
    endless: Boolean = true,
    block: Wheel.() -> Unit = {},
    content: Div.(Int) -> Unit,
): Wheel = add(Wheel(count, index, onIndexChange, rowHeight, rows, endless, content).apply(block))
