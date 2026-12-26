package dev.kpui

/**
 * How much room a window has, in three steps, as Android's window size classes and Material
 * have them: a phone held upright is [Compact], a small tablet or a phone on its side [Medium],
 * a desktop window or a large tablet [Expanded]. Where the steps are is [Kpui.breakpoints].
 */
enum class SizeClass { Compact, Medium, Expanded }

/**
 * The widths, in logical pixels, from which a window is [SizeClass.Medium] and
 * [SizeClass.Expanded]. The defaults are Material's: 600 and 840.
 */
data class Breakpoints(val medium: Float = 600f, val expanded: Float = 840f) {
    init {
        require(medium <= expanded) { "The medium breakpoint ($medium) is above the expanded one ($expanded)" }
    }

    /** The size class of a window [width] logical pixels wide. */
    fun classOf(width: Float): SizeClass = when {
        width >= expanded -> SizeClass.Expanded
        width >= medium -> SizeClass.Medium
        else -> SizeClass.Compact
    }
}

/**
 * What a window tells the views it shows about itself, as state: a view that reads a property
 * in `render` renders again when, and only when, that property changes. Views get it with
 * [windowSize], [windowSizeClass] and [windowActive]; handlers through [Window.info].
 */
class WindowInfo internal constructor() {
    // One entity each: a view depends on the entities whose state it read, so one that reads
    // only the size class would otherwise render on every pixel of a resize.
    private val sizeHolder = Holder(Size(0f, 0f))
    private val classHolder = Holder(SizeClass.Compact)
    private val activeHolder = Holder(true)

    /** The window's size in logical pixels. A view that reads it renders on every resize. */
    val size: Size get() = sizeHolder.value

    /**
     * The window's [SizeClass] for its width. A view that reads it renders when a resize
     * crosses a breakpoint, not on every pixel.
     */
    val sizeClass: SizeClass get() = classHolder.value

    /**
     * Whether the window is the one the user works in ([Window.isWindowActive]). A view that
     * reads it renders when the window comes to the front or another one takes its place.
     */
    val isActive: Boolean get() = activeHolder.value

    internal fun update(active: Boolean) {
        activeHolder.value = active
    }

    internal fun update(width: Float, height: Float, breakpoints: Breakpoints) {
        sizeHolder.value = Size(width, height)
        classHolder.value = breakpoints.classOf(width)
    }

    internal fun owns(entity: Entity): Boolean = entity === sizeHolder || entity === classHolder

    private class Holder<T>(initial: T) : Entity() {
        var value: T by state(initial)
    }
}

/** The info of the window being drawn on this thread; outside a frame, one of a window of no size. */
private fun currentInfo(): WindowInfo = Kpui.windowDrawingHere()?.info ?: Detached.info

private object Detached {
    val info = WindowInfo()
}

/**
 * The size, in logical pixels, of the window that is rendering the view. Read it in `render`:
 * the view then renders again when the window is resized, and views that do not read it do
 * not. Outside a window's frame (a test calling `render()` itself) it is zero.
 *
 * It is all of the window, on a phone with the system's bars; what they leave is [contentSize].
 *
 * For a layout that changes between phones and larger windows, [windowSizeClass] is the better
 * question: it changes only at the breakpoints.
 */
fun windowSize(): Size = currentInfo().size

/**
 * The room an app has in the window that is rendering the view: [windowSize] less what the
 * system's bars, a camera cutout and the on-screen keyboard cover ([SystemAppearance.safeArea]),
 * which a `surface { }` keeps its content clear of. On a phone the window is drawn edge to edge
 * and [windowSize] is all of it, bars included; a map, a sheet or a grid that is laid out by
 * numbers takes them from here. The two are the same on the desktop.
 *
 * A view that reads it renders when the window is resized and when the bars or the keyboard
 * come and go.
 */
fun contentSize(): Size {
    val size = windowSize()
    val safe = SystemAppearance.safeArea
    return Size((size.width - safe.horizontal).coerceAtLeast(0f), (size.height - safe.vertical).coerceAtLeast(0f))
}

/**
 * The [SizeClass] of the window that is rendering the view: read it in `render` to choose a
 * layout, e.g. a list *or* a conversation on a phone and both side by side on a desktop:
 *
 * ```
 * override fun render() = div {
 *     if (windowSizeClass() == SizeClass.Compact) phoneLayout() else wideLayout()
 * }
 * ```
 *
 * The view renders again only when a resize crosses a breakpoint ([Kpui.breakpoints]).
 * Outside a window's frame it is [SizeClass.Compact].
 */
fun windowSizeClass(): SizeClass = currentInfo().sizeClass

/**
 * Whether the window that is rendering the view is the one the user works in: the one that
 * has the keyboard, as far as its host can tell ([Window.isWindowActive]). Read it in `render`
 * to show a window that waits behind another one more quietly, a title bar in grey for
 * instance; the view renders again when it changes. Outside a window's frame it is `true`.
 */
fun windowActive(): Boolean = currentInfo().isActive
