package dev.kpui.examples.android

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.ContentResolver
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.Window
import android.view.WindowManager
import dev.kpui.Point
import dev.kpui.examples.apps.launcher.BarGround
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

    /**
     * Whether the wallpaper hears of the pages and never moves ([staysPut]): then it is not told.
     * A message with every frame of a swipe keeps its process at work for nothing.
     */
    var still = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) {
                stepsFor = 0
                placed = false
                place()
            }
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
        if (!still) try {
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

    companion object {
        /**
         * Whether the live wallpaper [service] stays where it is whatever the pages do. Android
         * has no word for it, so this is a list of those that were seen to: Samsung's own on a
         * Galaxy S24 did not move by a pixel, and its process took three and a half times the
         * processor's time while the pages turned.
         */
        fun staysPut(service: ComponentName?): Boolean = service?.className in STILL

        private val STILL = setOf("com.samsung.android.wallpaper.live.layered.LayeredWallpaperService")

        /** How far the wallpaper is out of focus behind the open drawer, in kpui's pixels. */
        private const val BLUR = 24f

        /** How near to a page the pages count as resting on it. */
        private const val AT_REST = 0.001f
    }
}

/**
 * What a Samsung phone says of its wallpaper, for its own launcher: settings that are 1 where the
 * picture is light enough for dark text. Its live wallpapers report no colours to anyone, and this
 * is all there is to know of them. Another phone has no such settings, and says nothing.
 *
 * Only a 1 counts. On a Galaxy S24 [FONT] was 0 on a picture that is light behind the clock and
 * dark behind some of the labels, so a 0 is no word for a dark picture.
 */
internal object SamsungWallpaper {
    /** The text of the home screen as a whole. */
    const val FONT = "need_dark_font"
    const val STATUS_BAR = "need_dark_statusbar"
    const val BUTTONS = "need_dark_navigationbar"

    fun isLight(resolver: ContentResolver, setting: String): Boolean = try {
        Settings.System.getInt(resolver, setting, 0) == 1
    } catch (e: SecurityException) {
        // Android may refuse an app what is not in its own list of settings.
        false
    }

    /** What is behind the bar of [setting], as far as it says. */
    fun behind(resolver: ContentResolver, setting: String): BarGround? = if (isLight(resolver, setting)) BarGround.Light else null
}
