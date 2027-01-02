package dev.kpui.examples.android

import android.app.WallpaperManager
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import dev.kpui.Point
import dev.kpui.examples.apps.launcher.WallpaperHost
import dev.kpui.examples.apps.launcher.WallpaperShift
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Tells the system's wallpaper what the launcher over it does ([WallpaperHost]): a picture wider
 * than the screen moves with the pages, a live wallpaper hears of taps and drops on the home
 * screen, and from Android 12 on the wallpaper goes out of focus behind the drawer, on a phone
 * that blurs at all ([blurs]).
 *
 * Two things Android keeps for itself. A launcher cannot zoom the wallpaper as Android's own does
 * when an app opens (`setWallpaperZoomOut` is not for apps). And it blurs behind a whole window,
 * not behind a part of one, so the dock keeps its frosted look.
 *
 * [view] is the launcher's view once there is one: its window token names the launcher to the
 * wallpaper, and its place and density make the screen's pixels of kpui's.
 */
internal class SystemWallpaper(
    private val manager: WallpaperManager,
    private val window: Window,
    private val view: () -> View?,
) : WallpaperHost {
    private var position = 0f
    private var pages = 0
    private var stepsFor = 0
    private var placed = false
    private var cover = 0f
    private var blurred = 0
    private val corner = IntArray(2)

    /**
     * Where the wallpaper stands between its left edge (0) and its right one (1), as it was last
     * told. The picture behind a bar is another one on another page.
     */
    var offset = 0f
        private set

    /** Called when the pages have come to rest with the wallpaper at another [offset] than at their last rest. */
    var onRest: (() -> Unit)? = null
    private var restedAt = 0f

    /**
     * Whether the phone blurs what is behind a window now: not every one can, and one that can
     * stops while it saves power. The activity follows `addCrossWindowBlurEnabledListener`.
     */
    var blurs = false
        set(value) {
            if (field == value) return
            field = value
            showCover()
        }

    override fun pagesAt(position: Float, pages: Int) {
        this.position = position
        this.pages = pages
        place()
    }

    /** The view has come into its window: what the wallpaper was to hear before that has a name to go by now. */
    fun attached() = place()

    private fun place() {
        if (pages == 0) return
        val token = view()?.windowToken ?: return
        val to = WallpaperShift.at(position, pages)
        try {
            if (stepsFor != pages) {
                manager.setWallpaperOffsetSteps(WallpaperShift.step(pages), 1f)
                stepsFor = pages
            }
            if (!placed || to != offset) manager.setWallpaperOffsets(token, to, 0.5f)
            placed = true
        } catch (e: IllegalArgumentException) {
            // The window is on its way out; the next one tells the wallpaper anew.
            return
        }
        offset = to
        if (abs(position - position.roundToInt()) < AT_REST && to != restedAt) {
            restedAt = to
            onRest?.invoke()
        }
    }

    override fun tapped(at: Point) = send(WallpaperManager.COMMAND_TAP, at)

    override fun dropped(at: Point) = send(WallpaperManager.COMMAND_DROP, at)

    private fun send(command: String, at: Point) {
        val view = view() ?: return
        val token = view.windowToken ?: return
        view.getLocationOnScreen(corner)
        val density = view.resources.displayMetrics.density
        try {
            manager.sendWallpaperCommand(
                token, command, corner[0] + (at.x * density).roundToInt(), corner[1] + (at.y * density).roundToInt(), 0, null,
            )
        } catch (e: IllegalArgumentException) {
            // As above.
        }
    }

    override fun covered(amount: Float) {
        cover = amount
        showCover()
    }

    // With every frame of the drawer's way, as Android's own example of a blur that comes in does:
    // each other radius is a message to the window manager, so a frame that changes none sends none.
    private fun showCover() {
        if (Build.VERSION.SDK_INT < 31) return
        val radius = if (blurs) (cover * BLUR * window.context.resources.displayMetrics.density).roundToInt() else 0
        if (radius == blurred) return
        blurred = radius
        val attributes = window.attributes
        attributes.blurBehindRadius = radius
        // Without a radius the flag goes too: it asks the system for a layer behind the window.
        attributes.flags =
            if (radius > 0) attributes.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            else attributes.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
        window.attributes = attributes
    }

    private companion object {
        /** How far the wallpaper is out of focus behind the open drawer, in kpui's pixels. */
        const val BLUR = 24f

        /** How near to a page the pages count as resting on it. */
        const val AT_REST = 0.001f
    }
}
