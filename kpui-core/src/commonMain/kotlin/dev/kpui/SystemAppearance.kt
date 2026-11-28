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
     * keep its content out of it, which the components' `surface { }` does for you.
     */
    var safeArea: Edges by globalState(Edges.Zero)

    /**
     * Whether the UI behind the system bars is dark, so their icons should be light. The app
     * sets this (the components' `surface { }` does, from the theme) and the Android host
     * applies it; `null` leaves the bars alone.
     */
    var contentIsDark: Boolean? by globalState(null)

    /**
     * The colour of the UI behind the system bars. The app sets it (the components' `surface { }`
     * does, from the theme) and the Android host makes it the window's background, from which
     * Android 15 and later pick the colour and the icons of a three-button navigation bar;
     * `null` leaves the window's background alone.
     */
    var windowColor: Color? by globalState(null)

    /**
     * How the user wants text sizes changed, set on Android from the system's font size. Every
     * window applies it to all text it lays out; the rest of the UI keeps its size and makes
     * room. A host that changes it calls [Window.refresh] on its windows.
     */
    var fontScale: FontScale by globalState(FontScale.Unscaled)
}

/** Maps a text size, in logical pixels, to the size it is shaped and drawn at. */
fun interface FontScale {
    fun scale(size: Float): Float

    companion object {
        /** Text at the size it was given. */
        val Unscaled = FontScale { it }
    }
}
