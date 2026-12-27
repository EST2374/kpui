package dev.kpui

/**
 * What the operating system reports about its look. Platform hosts keep it up to date; reading
 * [isDark] in `render` is enough to follow the system theme, because changing it redraws.
 */
object SystemAppearance {
    var isDark: Boolean by globalState(false)

    /**
     * Space at the window's edges that system UI covers: status and navigation bars, display
     * cutouts and the on-screen keyboard on Android. Zero on desktop. The root element should
     * keep its content out of it, which the components' `surface { }` does for you. The
     * background of a box that ends where a bar begins goes on behind the bar, and what
     * scrolls down to the bar at the foot shows behind it too, so the bars look like the app.
     */
    var safeArea: Edges by globalState(Edges.Zero)

    /**
     * How much of [safeArea]'s bottom the on-screen keyboard takes, in logical pixels: zero
     * while it is closed, and on the desktop. For a screen that must keep its layout while the
     * keyboard is up (a home screen behind a field that is being edited), lay it out as high
     * as `safeArea.bottom - keyboardHeight` allows and let the keyboard cover it.
     */
    var keyboardHeight: Float by globalState(0f)

    /**
     * Whether the system's bar at the foot has buttons to press (back, home), which content
     * scrolled behind it must leave legible; not so where one swipes instead. It comes with
     * another [safeArea], so windows need not be told.
     */
    internal var barHasButtons = true

    /**
     * Whether the UI behind the system bars is dark, so their icons should be light, for every
     * window that did not say so itself with [reportPageBehindBars] (the components'
     * `surface { }` does) or [reportContentBehindBars]. The Android host goes by it where the colours drawn behind a bar do
     * not tell; `null` leaves the bars alone there.
     */
    var contentIsDark: Boolean? by globalState(null)

    /**
     * The colour of the UI behind the system bars, for every window that did not say so itself
     * with [reportContentBehindBars]. The Android host makes it the window's background, which
     * shows until a frame reaches the window's edges; `null` leaves that alone.
     */
    var windowColor: Color? by globalState(null)

    /**
     * How the user wants text sizes changed, set on Android from the system's font size. Every
     * window applies it to all text it lays out; the rest of the UI keeps its size and makes
     * room. A host that changes it calls [Window.refresh] on its windows.
     */
    var fontScale: FontScale by globalState(FontScale.Unscaled)

    /**
     * How much motion the user asked the system for, set by the hosts from the system's
     * setting (Android's animator duration scale, the browser's `prefers-reduced-motion`, the
     * desktop's switch for animations where it has one). Popovers follow it, see
     * [PopoverMotion]; an app's own animations can.
     */
    var motion: MotionPreference by globalState(MotionPreference.Full)
}

/** How much motion the user wants to see, see [SystemAppearance.motion]. */
enum class MotionPreference {
    /** Everything moves as it was designed to. */
    Full,

    /** Less motion: what pops up only fades, briefly, and nothing travels across the window. */
    Reduced,

    /** No motion at all: what pops up is there at once and gone at once. */
    None,
}

/**
 * Says how the content of the window being drawn looks behind its system bars: whether it is
 * [dark], so that the bars get light icons, and its [color], which becomes the background of
 * the window. The Android host looks at what is drawn behind each bar first and goes by [dark]
 * where that does not tell: over a picture, a 3D scene or the wallpaper, and on a colour of
 * middling brightness, such as a blue sky. Call it in the `render` of a window's root, where the
 * content knows better than its theme ([reportPageBehindBars]). Each window keeps what it was told, so two
 * activities or windows with different themes leave each other's bars alone, and telling it
 * renders nothing again. Outside a window's frame it does nothing.
 *
 * A [color] that is not opaque, such as [Color.Transparent] for a home screen over the
 * wallpaper (with a wallpaper theme), lets what is behind the window show behind the bars too.
 * Call it after `surface { }`, which reports first.
 */
fun reportContentBehindBars(dark: Boolean, color: Color) = reportContentBehindBars(dark, darkBehindButtons = dark, color)

/**
 * The same for a window whose bars lie on different ground, a home screen over a picture with a
 * white sky and a dark wood for one: [dark] is about the status bar, [darkBehindButtons] about
 * the bar with the system's buttons, at the foot or at a side.
 */
fun reportContentBehindBars(dark: Boolean, darkBehindButtons: Boolean, color: Color) {
    val window = Kpui.windowDrawingHere() ?: return
    window.contentIsDark = dark
    window.contentIsDarkBehindButtons = darkBehindButtons
    window.contentColor = color
    window.contentIsPage = false
}

/**
 * Says how a page looks behind the system bars where nothing else is drawn on it: its theme, as
 * the components' `surface { }` does. Unlike [reportContentBehindBars], which is the last word
 * wherever the drawn colours do not tell, this is only what to start from there: the Android
 * host looks at the pixels behind a bar when a picture, a map or a 3D scene comes to lie there,
 * and gives the bar the signs that can be read on them.
 */
fun reportPageBehindBars(dark: Boolean, color: Color) {
    val window = Kpui.windowDrawingHere() ?: return
    window.contentIsDark = dark
    window.contentIsDarkBehindButtons = dark
    window.contentColor = color
    window.contentIsPage = true
}

/** Maps a text size, in logical pixels, to the size it is shaped and drawn at. */
fun interface FontScale {
    fun scale(size: Float): Float

    companion object {
        /** Text at the size it was given. */
        val Unscaled = FontScale { it }
    }
}
