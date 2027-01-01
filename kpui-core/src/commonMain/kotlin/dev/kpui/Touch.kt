package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** What moved the pointer of a [MouseEvent]: a mouse or touchpad, a finger, or a pen. */
enum class PointerKind { Mouse, Touch, Pen }

/** Where a gesture of several events stands: its first event, one of the middle, its last. */
enum class GesturePhase { Start, Move, End }

/** Which way a drag has to begin for [Div.onDrag] to take it. */
enum class DragAxis {
    /** Any way. */
    Both,

    /** More to the side than up or down: a swipe between pages, a row pushed aside. */
    Horizontal,

    /** More up or down than to the side: a sheet, a value pulled up. */
    Vertical;

    /** Whether a pointer that moved by ([dx], [dy]) since its press went this way. */
    internal fun fits(dx: Float, dy: Float): Boolean = when (this) {
        Both -> true
        Horizontal -> abs(dx) > abs(dy)
        Vertical -> abs(dy) > abs(dx)
    }
}

/**
 * A finger, or the mouse with its left button down, dragging an element: what [Div.onDrag]
 * hears, from the start to the end of the drag. All distances are in logical pixels, positive to
 * the right and downwards; for an element painted turned ([rotate]), along its own axes.
 */
class DragEvent internal constructor(
    /**
     * Where the drag stands. Every drag that sent [GesturePhase.Start] sends one
     * [GesturePhase.End] as its last event, unless its element has left the window meanwhile.
     */
    val phase: GesturePhase,
    /** Where the pointer is, in window coordinates; for [GesturePhase.Start], where it was pressed. */
    val position: Point,
    /** How far the pointer moved since the event before this one. */
    val deltaX: Float,
    /** See [deltaX]. */
    val deltaY: Float,
    /** How far the pointer is from where it was pressed. */
    val movedX: Float,
    /** See [movedX]. */
    val movedY: Float,
    /**
     * How fast a finger moved when it lifted, in logical pixels a second, on
     * [GesturePhase.End]: what decides whether a short flick counts, as [MouseEvent.velocityX]
     * says. It is 0 for a mouse and for a drag that was [cancelled].
     */
    val velocityX: Float,
    /** See [velocityX]. */
    val velocityY: Float,
    /**
     * `true` on the [GesturePhase.End] of a drag that nobody finished: a second finger made it a
     * pinch, or the system took the touch. What was dragged goes back to where it was.
     */
    val cancelled: Boolean,
    /** What drags: a finger or the mouse. */
    val pointer: PointerKind,
    val modifiers: Modifiers,
) : InputEvent() {
    /** Where the pointer was pressed, in window coordinates. */
    val start: Point get() = Point(position.x - movedX, position.y - movedY)

    /** Where the pointer is, relative to the top-left corner of the element as it is painted now. */
    val localPosition: Point get() = Point(position.x - bounds.x, position.y - bounds.y)

    /**
     * How far what the element lies in has scrolled since the drag began, under a drag that
     * called [scrollAtEdges]; positive when the content went to the left. On the content the
     * pointer is [movedX] + [scrolledX] from where it was pressed.
     */
    var scrolledX: Float = 0f
        internal set

    /** See [scrolledX]; positive when the content went up. */
    var scrolledY: Float = 0f
        internal set

    internal var edgeZone = 0f

    /**
     * Called on [GesturePhase.Start]: while the pointer is less than [zone] from an edge of the
     * scroll container around the element, or past it, the container scrolls that way, the
     * faster the nearer. What is picked up can so be carried to a place that is not in view.
     *
     * ```
     * onDragAfterLongPress { drag ->
     *     if (drag.phase == GesturePhase.Start) drag.scrollAtEdges()
     *     hour = pressedHour + (drag.movedY + drag.scrolledY) / hourHeight
     * }
     * ```
     *
     * The drag gets a [GesturePhase.Move] whenever the content has passed under it, also from a
     * pointer that rests. It scrolls once the pointer has moved, so a long press beside an edge
     * does not. Of several containers around the element the innermost one that can still go that
     * way scrolls; one that is painted turned ([rotate]) does not.
     *
     * An element that scrolls out of a [VirtualList] is gone, and its drag with it: put the
     * handler on the list, or on what the list lies in.
     */
    fun scrollAtEdges(zone: Px = 56.px) {
        edgeZone = max(0f, zone.value)
    }
}

/**
 * Two fingers moving on the screen, for [Div.onPinch]: zoom, pan and turn in one. Each event is
 * the step since the last one, so a handler multiplies its zoom by [scale], moves by [panX] and
 * [panY] and, if it can, turns by [turn]. [position] is the point between the fingers, about
 * which the content zooms and turns.
 */
class PinchEvent(
    position: Point,
    /** The fingers' distance now over their distance at the last event; 1 for [GesturePhase.Start] and [GesturePhase.End]. */
    val scale: Float,
    panX: Float,
    panY: Float,
    val phase: GesturePhase,
    /**
     * How far the line between the fingers turned since the last event, in degrees, clockwise.
     * Two fingers that only zoom turn a little too: what turns its content waits for a dozen
     * degrees in all first, so that a zoom leaves it upright.
     */
    val turn: Float = 0f,
) : InputEvent() {
    /** The point between the fingers; for an element painted turned ([rotate]), where it is before the turn. */
    var position: Point = position
        internal set

    /**
     * How far the point between the fingers moved since the last event, in logical pixels; for
     * an element painted turned ([rotate]), along the element's own axes.
     */
    var panX: Float = panX
        internal set

    /** See [panX]. */
    var panY: Float = panY
        internal set

    override var point: Point?
        get() = position
        set(value) { if (value != null) position = value }
}

/** Where a finger is in its touch, for [Div.onTouch]. */
enum class TouchPhase {
    /** The finger came down on the element. */
    Down,

    /** The finger moved, inside the element or anywhere else. */
    Move,

    /** The finger left the screen. */
    Up,

    /** The system took the touch (a gesture of its own, the view went away): nothing it did counts. */
    Cancel,
}

/**
 * One finger's step, as [Div.onTouch] gets it: every finger by itself, at once, with no gesture
 * made of it. [pointerId] tells fingers that are down together apart; it is the host's own
 * (Android's pointer id) and comes back for another finger once this one is up.
 */
class TouchEvent(
    val pointerId: Int,
    position: Point,
    val phase: TouchPhase,
    /** When, on the host's clock for touches (see [Window.touchDown]). */
    val timeMillis: Long,
) : InputEvent() {
    /** Where the finger is, in window coordinates; for an element painted turned ([rotate]), where it is before the turn. */
    var position: Point = position
        internal set

    override var point: Point?
        get() = position
        set(value) { if (value != null) position = value }

    /** The finger's position relative to the top-left corner of the handling element. */
    val localPosition: Point get() = Point(position.x - bounds.x, position.y - bounds.y)
}

/**
 * How a window tells touch gestures apart (see [Window.touchDown]). A host sets the platform's
 * own values, as `KpuiView` does with Android's `ViewConfiguration`; the defaults are Android's,
 * in logical pixels.
 */
class TouchSettings {
    /** How far a finger moves before the touch is a drag or a scroll and no longer a tap. */
    var slop: Float = 8f

    /** How long a finger stays down before the touch is a long press. */
    var longPressMillis: Long = 400

    /** The most time between a tap's lift and the next touch for that one to be a double tap. */
    var doubleTapMillis: Long = 300

    /** How far apart the two taps of a double tap may be. */
    var doubleTapSlop: Float = 100f

    /** The speed, in logical pixels a second, below which a lifted finger does not fling. */
    var minFlingVelocity: Float = 50f

    /** The fastest a fling starts. */
    var maxFlingVelocity: Float = 8000f

    /**
     * How fast a fling slows down: its speed falls by `e` every `1 / flingFriction` seconds, and
     * it travels its starting speed over this in all. Android's lists go about as far.
     */
    var flingFriction: Float = 2.6f
}

/**
 * The window's touch gestures (roadmap I4): turns the touches a host reports into taps, double
 * taps, long presses, drags, scrolls with their fling, and pinches. One finger at a time drives
 * the pointer events of [Window.mouseDown] and its kin, so everything made for a mouse works
 * with a finger; a second finger starts a pinch.
 */
internal class TouchRecognizer(private val window: Window) {
    private enum class Mode { None, Undecided, Drag, Scroll, LongPressed, Pinch, Ignored }

    private var mode = Mode.None
    private var first = -1
    private var second = -1
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var secondX = 0f
    private var secondY = 0f
    private var pinchSpan = 0f
    private var pinchAngle = 0f
    private var pinchX = 0f
    private var pinchY = 0f
    // By their ids: a view that renders during the pinch has new elements, whose handlers see
    // the state it was rendered with.
    private var pinched: List<ElementId> = emptyList()
    private var longPressDeadline = -1L
    private var clickCount = 1

    // The last tap's lift, for a double tap.
    private var tapTime = Long.MIN_VALUE
    private var tapX = 0f
    private var tapY = 0f

    // The finger's last positions with their times, for the speed it lifts at.
    private val sampleT = LongArray(SAMPLES)
    private val sampleX = FloatArray(SAMPLES)
    private val sampleY = FloatArray(SAMPLES)
    private var samples = 0
    private var sampleNext = 0

    // The fling in progress: its speed in logical pixels a second, and where it scrolls.
    private var flingVX = 0f
    private var flingVY = 0f
    private var flingX = 0f
    private var flingY = 0f
    private var flingLast = -1L

    val scrolling: Boolean get() = mode == Mode.Scroll
    val flinging: Boolean get() = flingVX != 0f || flingVY != 0f

    fun down(id: Int, x: Float, y: Float, time: Long, sharedWith: Any?) {
        if (mode != Mode.None) {
            if (second < 0 && mode != Mode.Ignored) startPinch(id, x, y) else Unit
            return
        }
        stopFling()
        first = id
        second = -1
        downX = x; downY = y; lastX = x; lastY = y
        samples = 0
        sampleNext = 0
        sample(time, x, y)
        mode = Mode.Undecided
        val settings = window.touchSettings
        clickCount = if (tapTime != Long.MIN_VALUE && time - tapTime <= settings.doubleTapMillis && hypot(x - tapX, y - tapY) <= settings.doubleTapSlop) 2 else 1
        // A timer the window checks before each frame: no thread of its own.
        longPressDeadline = if (window.wantsLongPress(x, y)) window.nowNanos() + settings.longPressMillis * 1_000_000L else -1L
        if (longPressDeadline >= 0) window.requestFrameAfter(settings.longPressMillis)
        window.asTouch {
            window.mouseMove(x, y)
            // Focus moves when the finger lifts: a touch that turns into a scroll must not take
            // it from a text field and close the keyboard.
            window.mouseDown(x, y, clickCount = clickCount, touch = true, sharedWith = sharedWith)
        }
    }

    fun move(id: Int, x: Float, y: Float, time: Long) {
        when (mode) {
            Mode.Pinch -> {
                if (id == first) { lastX = x; lastY = y } else if (id == second) { secondX = x; secondY = y } else return
                pinchStep(GesturePhase.Move)
                return
            }
            Mode.None, Mode.Ignored -> return
            else -> if (id != first) return
        }
        sample(time, x, y)
        if (mode == Mode.Undecided) {
            val dx = downX - x
            val dy = downY - y
            if (hypot(dx, dy) > window.touchSettings.slop) {
                longPressDeadline = -1L
                // Only the dominant direction counts, so a horizontal drag on a slider inside a
                // vertical list stays a drag.
                val horizontal = abs(dx) > abs(dy)
                mode = if (window.canScroll(downX, downY, if (horizontal) dx else 0f, if (horizontal) 0f else dy)) {
                    window.touchBecameScroll()
                    Mode.Scroll
                } else {
                    window.touchBecameDrag()
                    Mode.Drag
                }
            }
        }
        if (mode == Mode.Scroll) {
            window.scroll(downX, downY, lastX - x, lastY - y, touch = true)
        } else {
            window.asTouch { window.mouseMove(x, y) }
        }
        lastX = x; lastY = y
    }

    fun up(id: Int, x: Float, y: Float, time: Long) {
        when (mode) {
            Mode.None -> return
            Mode.Pinch -> {
                if (id == first || id == second) {
                    pinchStep(GesturePhase.End)
                    // The other finger stays down without doing anything until it lifts too.
                    mode = Mode.Ignored
                    second = -1
                }
                return
            }
            Mode.Ignored -> {
                if (id == first || second < 0) reset()
                return
            }
            else -> if (id != first) {
                if (id == second) second = -1
                return
            }
        }
        // A busy app gets the last part of the way with the lift alone, or all of it: without this
        // a page let go of past its middle went back, and a quick swipe was a tap. The end of an
        // element's drag says itself where it is.
        if ((x != lastX || y != lastY) && !window.isDragging) move(id, x, y, time) else sample(time, x, y)
        // Whatever the touch became, a lift closes the popovers it landed outside of; a scroll
        // has no mouseUp to do it.
        window.touchLifted()
        when (mode) {
            Mode.Scroll -> startFling(time)
            Mode.LongPressed -> {
                releaseSpeed(time)
                window.withReleaseVelocity(speed[0], speed[1]) {
                    window.asTouch { window.mouseUpWithoutClick(x, y, clickCount) }
                }
            }
            else -> {
                val tap = mode == Mode.Undecided
                // A tap has no speed, whatever the finger did within the slop.
                if (tap) { speed[0] = 0f; speed[1] = 0f } else releaseSpeed(time)
                window.withReleaseVelocity(speed[0], speed[1]) {
                    window.asTouch { window.mouseUp(x, y, clickCount = clickCount) }
                }
                if (tap) {
                    if (clickCount == 2) {
                        window.dispatchDoubleTap(x, y)
                        tapTime = Long.MIN_VALUE
                    } else {
                        tapTime = time; tapX = x; tapY = y
                    }
                }
            }
        }
        // A finger that lifts is no longer hovering; without this hover styles would stick.
        window.mouseExit()
        reset()
    }

    fun cancel() {
        window.touchTakenBack()
        if (mode != Mode.None && mode != Mode.Pinch && mode != Mode.Ignored) window.cancelPress()
        if (mode == Mode.Pinch) pinchStep(GesturePhase.End)
        window.mouseExit()
        reset()
    }

    private fun reset() {
        mode = Mode.None
        first = -1
        second = -1
        longPressDeadline = -1L
        pinched = emptyList()
    }

    /** Fires a long press whose time has come, and moves a fling; before each frame. */
    fun beforeFrame(timeNanos: Long) {
        if (longPressDeadline >= 0 && mode == Mode.Undecided) {
            val left = longPressDeadline - window.nowNanos()
            if (left <= 0) {
                longPressDeadline = -1L
                var taken = false
                window.asTouch { taken = window.dispatchLongPress(downX, downY) }
                if (taken) {
                    // Felt as on the rest of the phone: the press was taken.
                    window.performHaptic(Haptic.LongPress)
                    mode = Mode.LongPressed
                    // What follows is a drag of what was long pressed, never a scroll.
                    window.holdPress()
                }
            } else {
                // The host's timer came early.
                window.requestFrameAfter(left / 1_000_000L + 1)
            }
        }
        if (flinging) stepFling(timeNanos)
    }

    private fun startPinch(id: Int, x: Float, y: Float) {
        val fx = (lastX + x) / 2
        val fy = (lastY + y) / 2
        val chain = window.pinchedAt(fx, fy)
        if (chain.isEmpty()) {
            // Nothing zooms here: the second finger changes nothing.
            return
        }
        if (mode != Mode.Scroll) window.cancelPress()
        window.mouseExit()
        longPressDeadline = -1L
        second = id
        secondX = x; secondY = y
        pinched = chain
        pinchSpan = hypot(x - lastX, y - lastY)
        pinchAngle = pinchDegrees()
        pinchX = fx; pinchY = fy
        mode = Mode.Pinch
        window.dispatchPinch(pinched, PinchEvent(Point(fx, fy), 1f, 0f, 0f, GesturePhase.Start))
    }

    private fun pinchStep(phase: GesturePhase) {
        val fx = (lastX + secondX) / 2
        val fy = (lastY + secondY) / 2
        val span = hypot(secondX - lastX, secondY - lastY)
        val scale = if (phase == GesturePhase.Move && pinchSpan > 0f && span > 0f) span / pinchSpan else 1f
        val moved = phase == GesturePhase.Move
        // Two fingers on one point have no direction: the one of before stands.
        val angle = if (span > 0f) pinchDegrees() else pinchAngle
        // The nearer way round: from 179 to -179 degrees are two.
        var turn = if (moved) angle - pinchAngle else 0f
        if (turn > 180f) turn -= 360f else if (turn < -180f) turn += 360f
        val event = PinchEvent(Point(fx, fy), scale, if (moved) fx - pinchX else 0f, if (moved) fy - pinchY else 0f, phase, turn)
        if (span > 0f) pinchSpan = span
        pinchAngle = angle
        pinchX = fx; pinchY = fy
        window.dispatchPinch(pinched, event)
    }

    // Which way the second finger lies from the first, in degrees, clockwise from the right.
    private fun pinchDegrees(): Float = atan2(secondY - lastY, secondX - lastX) * (180f / PI.toFloat())

    private fun sample(time: Long, x: Float, y: Float) {
        sampleT[sampleNext] = time
        sampleX[sampleNext] = x
        sampleY[sampleNext] = y
        sampleNext = (sampleNext + 1) % SAMPLES
        if (samples < SAMPLES) samples++
    }

    /**
     * The finger's speed over its last [VELOCITY_WINDOW_MILLIS], by least squares, in logical
     * pixels a second; a finger that stopped before lifting has none. A list's fling starts
     * with it, and a drag's lift hands it on ([MouseEvent.velocityX]).
     */
    private fun velocity(now: Long, out: FloatArray) {
        var n = 0
        var st = 0.0; var sx = 0.0; var sy = 0.0; var stt = 0.0; var stx = 0.0; var sty = 0.0
        for (k in 0 until samples) {
            val i = (sampleNext - 1 - k + SAMPLES) % SAMPLES
            val age = now - sampleT[i]
            if (age > VELOCITY_WINDOW_MILLIS) break
            val t = -age / 1000.0
            st += t; sx += sampleX[i]; sy += sampleY[i]
            stt += t * t; stx += t * sampleX[i]; sty += t * sampleY[i]
            n++
        }
        val d = n * stt - st * st
        if (n < 2 || d <= 1e-12) {
            out[0] = 0f; out[1] = 0f
            return
        }
        out[0] = ((n * stx - st * sx) / d).toFloat()
        out[1] = ((n * sty - st * sy) / d).toFloat()
    }

    private val speed = FloatArray(2)

    /**
     * The speed a drag ends at, into [speed], with the fling's limits: none below the least a
     * fling needs, at most the fastest one. What a handler gets is what a list would fling at.
     */
    private fun releaseSpeed(time: Long) {
        velocity(time, speed)
        val settings = window.touchSettings
        val v = sqrt(speed[0] * speed[0] + speed[1] * speed[1])
        if (v < settings.minFlingVelocity) {
            speed[0] = 0f; speed[1] = 0f
        } else if (v > settings.maxFlingVelocity) {
            speed[0] *= settings.maxFlingVelocity / v
            speed[1] *= settings.maxFlingVelocity / v
        }
    }

    private fun startFling(time: Long) {
        releaseSpeed(time)
        if (speed[0] == 0f && speed[1] == 0f) return
        // Scrolling moves content against the finger.
        flingVX = -speed[0]; flingVY = -speed[1]
        flingX = downX; flingY = downY
        flingLast = -1L
        window.requestFrame()
    }

    // Runs before the frame, where a request for an animation frame would be forgotten: the
    // next frame is asked of the host directly.
    private fun stepFling(timeNanos: Long) {
        if (flingLast < 0) {
            // The first frame starts the clock: the time before it was the finger's.
            flingLast = timeNanos
            window.scheduleFrame()
            return
        }
        val dt = ((timeNanos - flingLast) / 1e9f).coerceIn(0f, 0.05f)
        if (dt == 0f) {
            // A second frame at the same time (a test drawing twice): nothing moved, which is
            // no reason to stop.
            window.scheduleFrame()
            return
        }
        flingLast = timeNanos
        val k = window.touchSettings.flingFriction
        val decay = exp(-k * dt)
        val dx = flingVX / k * (1 - decay)
        val dy = flingVY / k * (1 - decay)
        flingVX *= decay
        flingVY *= decay
        val moved = (dx != 0f || dy != 0f) && window.scroll(flingX, flingY, dx, dy, touch = true)
        if (!moved || sqrt(flingVX * flingVX + flingVY * flingVY) < FLING_STOP) stopFling() else window.scheduleFrame()
    }

    fun stopFling() {
        flingVX = 0f
        flingVY = 0f
        flingLast = -1L
    }

    private companion object {
        const val SAMPLES = 20
        const val VELOCITY_WINDOW_MILLIS = 100L
        const val FLING_STOP = 20f
    }
}
