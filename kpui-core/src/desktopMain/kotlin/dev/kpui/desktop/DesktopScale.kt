package dev.kpui.desktop

import java.awt.Component
import java.awt.GraphicsConfiguration
import java.awt.GraphicsDevice
import java.awt.GraphicsEnvironment

/**
 * The scale kpui draws [component] at: device pixels per logical pixel of the window.
 *
 * Usually that is the scale AWT reports for the component's screen. Two cases differ:
 * - The environment variable `KPUI_SCALE` (or the system property `kpui.scale`) names a scale,
 *   `1.5` for instance: every kpui window then draws at it, on every screen.
 * - On a Wayland desktop, AWT runs under XWayland and reports 1 where the compositor leaves
 *   XWayland windows unscaled (Hyprland with `xwayland:force_zero_scaling`, KDE's "apply
 *   scaling themselves"). Then the scale the compositor has for that screen is taken, so a
 *   window is as large as the desktop's other windows and drawn sharp. A scale that AWT does
 *   report (`GDK_SCALE`, GNOME's settings) is kept.
 *
 * A [DesktopSurface] draws a frame of `component.width × component.height` AWT units at this
 * scale; AWT's own scale turns those units into the surface's pixels.
 */
fun desktopScale(component: Component): Float {
    val config = configurationOf(component) ?: return DesktopScales.explicit ?: 1f
    return DesktopScales.scaleOf(config)
}

/**
 * How many AWT units a logical pixel of [component]'s window is: 1 unless [desktopScale] differs
 * from AWT's scale. Positions from AWT events are divided by it, sizes for AWT multiplied.
 * Without a component, or with one that is on no screen yet, the default screen's.
 */
internal fun awtUnitsPerPixel(component: Component?): Float {
    val config = configurationOf(component) ?: return 1f
    return DesktopScales.scaleOf(config) / awtScale(config)
}

private fun configurationOf(component: Component?): GraphicsConfiguration? =
    component?.graphicsConfiguration
        ?: if (GraphicsEnvironment.isHeadless()) null
        else GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration

private fun awtScale(config: GraphicsConfiguration): Float =
    config.defaultTransform.scaleX.toFloat().takeIf { it > 0f } ?: 1f

private object DesktopScales {
    val explicit: Float? = parseScale(System.getenv("KPUI_SCALE") ?: System.getProperty("kpui.scale"))

    /** The compositor's screens, asked once; only where AWT runs under XWayland. */
    private val outputs: List<WaylandOutput> by lazy {
        val linux = System.getProperty("os.name").lowercase().contains("linux")
        if (linux && explicit == null) queryWaylandOutputs() else emptyList()
    }

    private val byDevice = HashMap<GraphicsDevice, Float>()

    fun scaleOf(config: GraphicsConfiguration): Float {
        explicit?.let { return it }
        val awt = awtScale(config)
        if (awt > 1f) return awt
        val device = config.device
        synchronized(byDevice) { byDevice[device]?.let { return it } }
        val mode = device.displayMode
        val bounds = config.bounds
        val scale = screenScale(
            awt,
            if (mode.width > 0) mode.width else bounds.width,
            if (mode.height > 0) mode.height else bounds.height,
            outputs,
        )
        synchronized(byDevice) { byDevice[device] = scale }
        return scale
    }
}

/** A scale as `KPUI_SCALE` gives it: a number above 0 and at most 16; `null` for anything else. */
internal fun parseScale(text: String?): Float? =
    text?.trim()?.toFloatOrNull()?.takeIf { it > 0f && it <= 16f }

/**
 * The scale for a screen of [screenWidth] × [screenHeight] pixels for which AWT reports
 * [awtScale]: AWT's when it scales at all, else that of the compositor's screen of the same size
 * in pixels. Where XWayland's screens are scaled by the compositor, they are as large as the
 * logical size and match none, and AWT's 1 stays.
 */
internal fun screenScale(awtScale: Float, screenWidth: Int, screenHeight: Int, outputs: List<WaylandOutput>): Float {
    if (awtScale > 1f) return awtScale
    val match = outputs.firstOrNull { it.pixelWidth == screenWidth && it.pixelHeight == screenHeight }
    return match?.scale?.takeIf { it > awtScale } ?: awtScale
}
