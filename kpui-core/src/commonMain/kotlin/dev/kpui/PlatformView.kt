package dev.kpui

/**
 * A box in which the host shows a native view of its platform, such as an Android `View`: a map,
 * a video, a web page or a widget of another app. The element is laid out and styled like a
 * [Div]; what it paints, its background and children, is what shows where the host has no
 * native view for [key] (on the desktop, in tests) and while the native view is hidden.
 *
 * After every frame the window tells its host where each platform view is
 * ([WindowHost.placePlatformViews], [Window.platformViews]): its box, the part of it the clips
 * around it leave, the opacity of the layers it is in, and whether something kpui painted later
 * overlaps it. A native view is drawn above the whole of kpui's canvas, so it is hidden while
 * anything painted after it covers any of it, such as a drawer gliding in, a scrim, a popover or
 * an item being dragged; the content painted here shows meanwhile. Nothing kpui paints can be
 * drawn above a native view, the same limit `AndroidView` has inside a `SurfaceView`.
 *
 * A press on a shown platform view goes to the native view. The host tells the window
 * (`Window.mouseDown(sharedWith = key)`), whose elements around this one see the press as
 * well, so that a long press or a swipe over the native view can still be theirs; it makes no
 * click. [Window.holdPress] takes the press from the native view, which the host then cancels
 * ([WindowHost.takePlatformPress]); a touch host does the same when the press becomes a scroll.
 *
 * On Android, register the native view with `KpuiView.addPlatformView(key, view)`; there one can
 * also be drawn in place among kpui's elements, which then lie over it (`inPlace`).
 *
 * In a browser, `BrowserWindow.addPlatformView(key, element)` takes an element of the page, such as
 * a `<video>`. It lies behind the canvas, which is see-through there, so what kpui paints later
 * does show above it, and presses on it stay kpui's.
 */
class PlatformView internal constructor(
    /** Names the native view that goes here; the host keeps its views by this key. */
    val key: Any,
) : Div() {
    override val kind: String get() = "platform view"

    override fun paintOverlay(bounds: Rect, cx: Window) {
        // After the children: they are what shows in its place, not something above it.
        cx.scene.platformView(key, bounds)
    }
}

/** Creates a standalone [PlatformView] for the native view [key]. */
fun platformView(key: Any, block: PlatformView.() -> Unit = {}): PlatformView = PlatformView(key).apply(block)

/** Adds a [PlatformView] for the native view [key] to this element. */
fun ParentElement.platformView(key: Any, block: PlatformView.() -> Unit = {}): PlatformView =
    add(PlatformView(key).apply(block))

/**
 * Where a [PlatformView] is in the frame painted last, in logical pixels of the window, for the
 * host that places the native view [key].
 */
data class PlatformViewBox(
    val key: Any,
    /** The element's box. */
    val bounds: Rect,
    /** The part of [bounds] the clips around the element leave inside the window; may be empty. */
    val visible: Rect,
    /** The opacity of the layers the element is in, from 0 to 1. */
    val opacity: Float,
    /** Whether something painted after the element overlaps [visible]. */
    val covered: Boolean,
) {
    /** Whether the host shows the native view: something of it is visible and nothing covers it. */
    val shown: Boolean get() = !covered && !visible.isEmpty && opacity > 0f
}

/**
 * How many device pixels long a host makes a native view whose box is [box] pixels long now and
 * which is [now] long: the box's length, but a pixel more while it is that already.
 *
 * A box's edges are snapped to pixels one by one, so a box that only moves (a page being swiped)
 * is now a pixel longer, now shorter. A native view takes each new size for a reason to lay
 * itself out again, and a widget of another app has the system wake that app: so it grows once
 * and keeps that.
 */
internal fun steadyPixels(now: Int, box: Int): Int = if (now == box + 1) now else box
