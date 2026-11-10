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
}
