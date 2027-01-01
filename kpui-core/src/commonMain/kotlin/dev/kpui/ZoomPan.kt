package dev.kpui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * What a [ZoomPan] keeps across frames and renders, in its [ElementState]: the zoom it shows
 * its content at, the pan it stands at, the gesture in course and the settle it glides by.
 */
internal class ZoomMemory {
    /** The zoom: 1 shows the content as it is laid out, 2 twice as wide and tall. */
    var scale = 1f

    /** Where the content stands at [scale], from the middle of the box, at the most `(scale - 1)` half boxes each way. */
    var panX = 0f
    var panY = 0f

    /** The pan the pointer drives, and where it last was, in the container's own coordinates. */
    var panning = false
    var lastX = 0f
    var lastY = 0f

    /** Where the press went down, for the wobble a tap's start gives. */
    var pressX = 0f
    var pressY = 0f

    /** The pinch's content point, for a pinch that starts before a pan claimed the press. */
    var pinching = false

    /** The settle: where the zoom and the pan glide from and to, and by when. */
    var settleMillis = 0f
    var settleStart = 0L
    var fromScale = 1f
    var toScale = 1f
    var fromPanX = 0f
    var toPanX = 0f
    var fromPanY = 0f
    var toPanY = 0f

    /** The content box, as the last paint left it; NaN before the first paint. */
    var width = Float.NaN
    var height = Float.NaN
}

/**
 * A container a pinch zooms and a drag pans, as a photo viewer's picture: the framework item
 * K9. What is in it paints moved and scaled, and its hitboxes follow, without being laid out
 * again; a photo the size of the box paints twice as large at a zoom of 2. What text and a
 * path's own shapes do is move: their glyph and point sizes are the layout's, as [Scene]'s own
 * move of a kept picture gives, so zoom what is a picture (photos, PDF pages, map tiles).
 *
 * ```
 * zoomPan { img(model.pages[shown]) }
 * ```
 *
 * Two fingers pinch about the point between them ([Div.onPinch] drives it), a double tap
 * toggles between the box's size and [DOUBLE_TAP_ZOOM], and one finger pans once the zoom is
 * past 1, rubber-banding at the edges of where the content still covers the box. At a zoom of
 * 1 the container takes nothing: a drag belongs to the pager around it and turns the page, a
 * drag down belongs to the viewer and closes it. Zoomed, a drag that pushes past the
 * content's edge hands the press to what is around the container and drags to the side
 * ([Div.onDrag]): the pager takes it mid-gesture and turns the page from where the finger is.
 *
 * With a mouse the wheel zooms about the pointer while Ctrl is held, a touchpad's pinch does
 * where the platform sends it as that (a browser), and a double click does what a double tap
 * does. Zoomed, the wheel alone moves the content, and at its edge the wheel is again what is
 * around the container's.
 *
 * The zoom is the container's own; read it on the element (`scale`) and move it with [reset].
 * [onZoomChange] reports where a gesture settles.
 */
class ZoomPan internal constructor(
    private val maxZoom: Float,
    private val onZoomChange: ((Float) -> Unit)?,
) : Div() {
    init {
        // A column, so that what it zooms fills it with `flex1()`; [content] may say otherwise.
        col()
        style.overflowX = Overflow.Hidden
        style.overflowY = Overflow.Hidden
        onMouseDown(::press)
        onMouseMove(::drag)
        onMouseUp(::release)
        onPressCancel(::cancel)
        onPinch(::pinch)
        onDoubleTap(::doubleTap)
        onScrollWheel(fingers = false, ::wheel)
    }

    override val kind: String get() = "zoomPan"

    private var window: Window? = null
    private var memory: ZoomMemory? = null

    /** The zoom the content stands at; 1 before the container was first laid out. */
    val scale: Float get() = memory?.scale ?: 1f

    /** Glides back to the box's size, as a viewer's close does before it takes the photo away. */
    fun reset() {
        val mem = memory ?: return
        settle(mem, 1f, 0f, 0f)
    }

    private fun memoryOf(cx: Window): ZoomMemory = cx.state(elementId).slot(MEMORY) { ZoomMemory() }

    private fun localOf(event: MouseEvent): Point? = localOf(event.position)

    private fun localOf(position: Point): Point? {
        val painted = paintedBounds
        if (node.width <= 0f || node.height <= 0f) return null
        // What is around the container (a pager's shift) moved and maybe scaled its paint: the
        // pointer's place in the container's own coordinates comes from the box it painted.
        val outer = painted.width / node.width
        return Point((position.x - painted.x) / outer, (position.y - painted.y) / outer)
    }

    // -----------------------------------------------------------------------------------------
    // Layout: step a settle
    // -----------------------------------------------------------------------------------------

    override fun prepare(cx: Window) {
        window = cx
        val mem = memoryOf(cx)
        memory = mem
        if (mem.settleMillis > 0f) {
            val t = ((cx.nowNanos() - mem.settleStart) / 1e6f) / mem.settleMillis
            if (t >= 1f) {
                mem.scale = mem.toScale
                mem.panX = mem.toPanX
                mem.panY = mem.toPanY
                mem.settleMillis = 0f
            } else {
                val ease = 1f - (1f - t) * (1f - t) * (1f - t)
                mem.scale = mem.fromScale + (mem.toScale - mem.fromScale) * ease
                mem.panX = mem.fromPanX + (mem.toPanX - mem.fromPanX) * ease
                mem.panY = mem.fromPanY + (mem.toPanY - mem.fromPanY) * ease
            }
        }
    }

    // -----------------------------------------------------------------------------------------
    // The gestures
    // -----------------------------------------------------------------------------------------

    private fun press(event: MouseEvent) {
        // Only the left button pans, and only it stops a glide.
        if (event.button != MouseButton.Left) return event.propagate()
        val mem = memoryOf(event.window)
        // The pan follows the finger a window pixel at a window pixel: its steps are taken in
        // the window, not in the (zoomed) content's coordinates.
        mem.panning = false
        mem.lastX = event.position.x
        mem.lastY = event.position.y
        mem.pressX = event.position.x
        mem.pressY = event.position.y
        // A finger down takes over from a settle, wherever it was.
        mem.settleMillis = 0f
        // At the zoom the page shows at, the press is only bookkeeping: what a click or a
        // gesture around the container makes of it stands. Zoomed, the press is the pan's, and
        // no drag around the container begins on it (the pager's, the viewer's that closes it).
        if (mem.scale <= 1f) event.propagate()
    }

    private fun drag(event: MouseEvent) {
        val mem = memoryOf(event.window)
        // At the zoom the page shows at, the drag is the pager's and the viewer's to have.
        if (mem.scale <= 1f) {
            event.propagate()
            return
        }
        if (!event.isDragging || mem.width.isNaN()) return
        val scale = mem.scale
        val dx = event.position.x - mem.lastX
        val dy = event.position.y - mem.lastY
        mem.lastX = event.position.x
        mem.lastY = event.position.y
        if (!mem.panning) {
            // A finger's wobble on its way down is not a pan: it would leave the content
            // standing a little off and take the tap a double tap needs.
            val slop = if (event.pointer == PointerKind.Touch) event.window.touchSettings.slop / 2f else 0f
            if (abs(event.position.x - mem.pressX) <= slop && abs(event.position.y - mem.pressY) <= slop) return
            mem.panning = true
            // The pan is a gesture of its own: no click when it lifts, and no scroll of a list
            // around it.
            event.window.claimPress()
        }
        val limitX = (scale - 1f) * mem.width / 2f
        val limitY = (scale - 1f) * mem.height / 2f
        // From where the finger put the pan, not from where the rubber band shows it: a step
        // added to the banded place would be banded again with every move, and the content
        // would creep back to its edge under a finger that still pulls.
        val nextX = unrubber(mem.panX, limitX) + dx
        val nextY = unrubber(mem.panY, limitY) + dy
        if ((nextX > limitX && dx > 0f) || (nextX < -limitX && dx < 0f)) {
            // The picture's edge: what is around it and drags that way, the pager, takes the
            // press from here, and the picture glides back to where it covers the box ([cancel]).
            // Alone the edge still gives: the picture rubber-bands, and the lift glides it back.
            mem.panX = rubber(nextX, limitX)
            mem.panY = rubber(nextY, limitY)
            event.window.invalidate(elementId)
            event.window.handPressOver(elementId, event.position.x, event.position.y, dx, 0f, event.modifiers)
            return
        }
        mem.panX = rubber(nextX, limitX)
        mem.panY = rubber(nextY, limitY)
        event.window.invalidate(elementId)
    }

    private fun release(event: MouseEvent) {
        if (event.button != MouseButton.Left) return event.propagate()
        val mem = memoryOf(event.window)
        if (!mem.panning) {
            // A mouse's double click, which comes as clicks and not as a double tap. The clicks
            // still go where they go: this is the press's end, not the click.
            if (event.pointer == PointerKind.Mouse && event.clickCount == 2) doubleTap(event)
            event.propagate()
            return
        }
        mem.panning = false
        // What the rubber band gave on the way glides back, and the pan stays inside the range.
        settle(mem, mem.scale, mem.panX.coerceIn(-limitX(mem), limitX(mem)), mem.panY.coerceIn(-limitY(mem), limitY(mem)))
    }

    // The press went to something else: the pager took it at the picture's edge, a second finger
    // made it a pinch, or the system took the touch. What the rubber band gave glides back.
    private fun cancel() {
        val mem = memory ?: return
        if (!mem.panning) return
        mem.panning = false
        settle(mem, mem.scale, mem.panX.coerceIn(-limitX(mem), limitX(mem)), mem.panY.coerceIn(-limitY(mem), limitY(mem)))
    }

    private fun pinch(event: PinchEvent) {
        val mem = memoryOf(event.window)
        val painted = paintedBounds
        if (node.width <= 0f || node.height <= 0f || painted.width <= 0f) return
        val outer = painted.width / node.width
        // The point between the fingers, in the container's own coordinates.
        val midX = (event.position.x - painted.x) / outer
        val midY = (event.position.y - painted.y) / outer
        if (event.phase == GesturePhase.Start) {
            mem.pinching = true
            mem.settleMillis = 0f
        }
        val centerX = mem.width / 2f
        val centerY = mem.height / 2f
        // The content point the fingers held, under where the middle of them was: it stays
        // under them as they move apart and about.
        val focusX = (midX - event.panX / outer - centerX - mem.panX) / mem.scale + centerX
        val focusY = (midY - event.panY / outer - centerY - mem.panY) / mem.scale + centerY
        val scale = (mem.scale * event.scale).coerceIn(1f, maxZoom)
        val limitX = (scale - 1f) * mem.width / 2f
        val limitY = (scale - 1f) * mem.height / 2f
        // The focus lands where the fingers are now, and the pan stays in the range.
        mem.scale = scale
        mem.panX = (midX - centerX - scale * (focusX - centerX)).coerceIn(-limitX, limitX)
        mem.panY = (midY - centerY - scale * (focusY - centerY)).coerceIn(-limitY, limitY)
        if (event.phase == GesturePhase.End) {
            mem.pinching = false
            report(mem)
        }
        event.window.invalidate(elementId)
    }

    private fun wheel(event: ScrollEvent) {
        val mem = memoryOf(event.window)
        val local = localOf(event.position)
        if (local == null || mem.width.isNaN()) {
            event.propagate()
            return
        }
        // Where a glide in course ends is where the next step starts from: notches that come
        // faster than a glide add up.
        val gliding = mem.settleMillis > 0f
        val fromScale = if (gliding) mem.toScale else mem.scale
        val fromPanX = if (gliding) mem.toPanX else mem.panX
        val fromPanY = if (gliding) mem.toPanY else mem.panY
        if (!event.modifiers.control) {
            // Zoomed, the wheel moves the content as it scrolls a page; what it cannot move any
            // further, and all of it at a zoom of 1, is for what is around the container.
            val limitX = (fromScale - 1f) * mem.width / 2f
            val limitY = (fromScale - 1f) * mem.height / 2f
            val panX = (fromPanX - event.deltaX).coerceIn(-limitX, limitX)
            val panY = (fromPanY - event.deltaY).coerceIn(-limitY, limitY)
            if (panX == fromPanX && panY == fromPanY) {
                event.propagate()
                return
            }
            mem.settleMillis = 0f
            mem.scale = fromScale
            mem.panX = panX
            mem.panY = panY
            event.window.invalidate(elementId)
            return
        }
        // A touchpad's pinch comes in many small steps, which are the fingers' own; a wheel's
        // notch is as large as the platform likes, and is one step of the zoom whatever it says.
        val step = (-event.deltaY / WHEEL_ZOOM).coerceIn(-WHEEL_NOTCH, WHEEL_NOTCH)
        val scale = (fromScale * exp(step)).coerceIn(1f, maxZoom)
        if (scale == fromScale) return
        val centerX = mem.width / 2f
        val centerY = mem.height / 2f
        // The content point under the pointer stays under it.
        val focusX = (local.x - centerX - fromPanX) / fromScale + centerX
        val focusY = (local.y - centerY - fromPanY) / fromScale + centerY
        val limitX = (scale - 1f) * mem.width / 2f
        val limitY = (scale - 1f) * mem.height / 2f
        val panX = (local.x - centerX - scale * (focusX - centerX)).coerceIn(-limitX, limitX)
        val panY = (local.y - centerY - scale * (focusY - centerY)).coerceIn(-limitY, limitY)
        if (abs(step) >= WHEEL_NOTCH) {
            settle(mem, scale, panX, panY)
            return
        }
        mem.settleMillis = 0f
        mem.scale = scale
        mem.panX = panX
        mem.panY = panY
        report(mem)
        event.window.invalidate(elementId)
    }

    private fun doubleTap(event: MouseEvent) {
        val mem = memoryOf(event.window)
        val local = localOf(event) ?: return
        if (mem.scale > 1f) {
            settle(mem, 1f, 0f, 0f)
            return
        }
        val scale = min(maxZoom, DOUBLE_TAP_ZOOM)
        val centerX = mem.width / 2f
        val centerY = mem.height / 2f
        val focusX = (local.x - centerX - mem.panX) / mem.scale + centerX
        val focusY = (local.y - centerY - mem.panY) / mem.scale + centerY
        val limitX = (scale - 1f) * mem.width / 2f
        val limitY = (scale - 1f) * mem.height / 2f
        val panX = (local.x - centerX - scale * (focusX - centerX)).coerceIn(-limitX, limitX)
        val panY = (local.y - centerY - scale * (focusY - centerY)).coerceIn(-limitY, limitY)
        settle(mem, scale, panX, panY)
    }

    // -----------------------------------------------------------------------------------------
    // Paint: what the content paints by, the box it paints in, the settle's next frame
    // -----------------------------------------------------------------------------------------

    override fun pushChildTransform(childOrigin: Point, cx: Window): Boolean {
        val mem = memoryOf(cx)
        val s = node.style
        // The box the content fills, from this frame's layout: the pivot and the pan's range
        // follow a box that moved or changed size at once, not a frame later.
        mem.width = node.width - s.padding.horizontal - s.borderWidths.horizontal
        mem.height = node.height - s.padding.vertical - s.borderWidths.vertical
        if (mem.scale == 1f && mem.panX == 0f && mem.panY == 0f) return false
        // The content zooms about its middle, a point of the layout; the transforms around (a
        // pager's shift, a zoom outside this one) apply after this one. The pan is the
        // finger's, in what is painted, so it is taken back by the scale around.
        val centerX = childOrigin.x + s.borderWidths.left + s.padding.left + mem.width / 2f
        val centerY = childOrigin.y + s.borderWidths.top + s.padding.top + mem.height / 2f
        val outer = cx.paintScale()
        cx.pushPaintTransform(
            mem.scale,
            (1f - mem.scale) * centerX + mem.panX / outer,
            (1f - mem.scale) * centerY + mem.panY / outer,
        )
        return true
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        if (memoryOf(cx).settleMillis > 0f) cx.invalidate(elementId)
    }

    // -----------------------------------------------------------------------------------------
    // The parts the gestures share
    // -----------------------------------------------------------------------------------------

    /** What the pan may reach at [mem]'s zoom, each way from the middle. */
    private fun limitX(mem: ZoomMemory): Float = (mem.scale - 1f) * mem.width / 2f

    private fun limitY(mem: ZoomMemory): Float = (mem.scale - 1f) * mem.height / 2f

    /** A pan past its limit follows at [RUBBER] of the way, so an edge gives before it stops. */
    private fun rubber(value: Float, limit: Float): Float {
        val beyond = abs(value) - limit
        if (beyond <= 0f) return value
        return (if (value < 0f) -1f else 1f) * (limit + beyond * RUBBER)
    }

    /** The pan a finger asked for where the rubber band shows [value]: what [rubber] was given. */
    private fun unrubber(value: Float, limit: Float): Float {
        val beyond = abs(value) - limit
        if (beyond <= 0f) return value
        return (if (value < 0f) -1f else 1f) * (limit + beyond / RUBBER)
    }

    /** Glides the zoom and the pan to where they go, as long as the way there suggests. */
    private fun settle(mem: ZoomMemory, toScale: Float, toPanX: Float, toPanY: Float) {
        if (toScale == mem.scale && toPanX == mem.panX && toPanY == mem.panY) return
        mem.fromScale = mem.scale
        mem.toScale = toScale
        mem.fromPanX = mem.panX
        mem.toPanX = toPanX
        mem.fromPanY = mem.panY
        mem.toPanY = toPanY
        mem.settleStart = window?.nowNanos() ?: 0L
        val distance = max(
            abs(toScale - mem.fromScale) * max(mem.width, 1f),
            max(abs(toPanX - mem.fromPanX), abs(toPanY - mem.fromPanY)),
        )
        mem.settleMillis = (distance / SETTLE_SPEED).coerceIn(MIN_SETTLE_MILLIS, MAX_SETTLE_MILLIS)
        window?.invalidate(elementId)
        report(mem)
    }

    private fun report(mem: ZoomMemory) {
        onZoomChange?.invoke(mem.toScale.takeIf { mem.settleMillis > 0f } ?: mem.scale)
    }

    private companion object {
        const val MEMORY = "kpui.zoomPan"

        /** The zoom a double tap goes to. */
        const val DOUBLE_TAP_ZOOM = 2.5f

        /** How far the wheel turns, in logical pixels, for the zoom to grow by e: a touchpad's pinch, as browsers send it, then zooms as the fingers move. */
        const val WHEEL_ZOOM = 100f

        /** The most one step of the wheel zooms, as a power of e: a notch is a quarter more or a fifth less. */
        const val WHEEL_NOTCH = 0.2231f

        /** A pan past its limit follows the finger at this part of the way. */
        const val RUBBER = 1f / 3f

        /** How long a settle takes, at the most and the least. */
        const val MAX_SETTLE_MILLIS = 260f
        const val MIN_SETTLE_MILLIS = 120f

        /** The speed a settle glides at, in logical pixels and zoom-parts a millisecond. */
        const val SETTLE_SPEED = 2f
    }
}

// -----------------------------------------------------------------------------------------
// Builder functions
// -----------------------------------------------------------------------------------------

/** Creates a standalone [ZoomPan], see [ParentElement.zoomPan]. */
fun zoomPan(
    maxZoom: Float = 5f,
    onZoomChange: ((Float) -> Unit)? = null,
    block: ZoomPan.() -> Unit = {},
    content: Div.() -> Unit,
): ZoomPan = ZoomPan(maxZoom, onZoomChange).apply { content(); block() }

/**
 * Adds a [ZoomPan]: a container a pinch zooms and a drag pans, of which the hitboxes follow
 * what is painted. [block] styles the container itself (give it a size or `flex1()`);
 * [content] builds what it zooms, in a column that what is in it fills with `flex1()`:
 *
 * ```
 * zoomPan(block = { flex1() }) { img(model.photo) }
 * ```
 */
fun ParentElement.zoomPan(
    maxZoom: Float = 5f,
    onZoomChange: ((Float) -> Unit)? = null,
    block: ZoomPan.() -> Unit = {},
    content: Div.() -> Unit,
): ZoomPan = add(dev.kpui.zoomPan(maxZoom, onZoomChange, block, content))
