package dev.kpui

/**
 * What the operating system reports about its look. Platform hosts keep it up to date; reading
 * [isDark] in `render` is enough to follow the system theme, because changing it redraws.
 */
object SystemAppearance {
    var isDark: Boolean by globalState(false)
}
