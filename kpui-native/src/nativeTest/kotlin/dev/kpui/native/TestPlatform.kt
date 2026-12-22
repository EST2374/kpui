package dev.kpui.native

/**
 * SDL's video driver for tests of the screen reader adapter. AccessKit's Unix adapter needs no
 * window of the display's, so SDL's offscreen driver does on Linux; its Windows adapter subclasses
 * the window's HWND, which only SDL's own Windows driver gives.
 */
internal expect val accessibilityVideoDriver: String
