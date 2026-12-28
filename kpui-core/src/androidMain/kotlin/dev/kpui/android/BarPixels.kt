package dev.kpui.android

import android.annotation.TargetApi
import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import dev.kpui.BarGlances
import dev.kpui.Color
import dev.kpui.Rect
import dev.kpui.Window
import dev.kpui.averageOfPixels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

/**
 * Looks at the pixels behind the system bars where the scene does not tell their colour: over a
 * picture, a map, a 3D scene or a video. [BarGlances] says when; what was seen goes to the
 * window, and [onNews] hears of it if it is another colour. Main thread only.
 */
@TargetApi(26)
internal class BarPixels(private val view: KpuiView, private val onNews: () -> Unit) {
    private val glances = BarGlances()
    private val main = Handler(Looper.getMainLooper())
    private val look = Runnable { look() }
    private var activity: Activity? = null
    private var window: Window? = null

    private val status = Strip()
    private val buttons = Strip()

    // The look on its way: how many answers it still waits for, and whether one was news. The
    // answers of a look from before the last [stop] have another number.
    private var number = 0
    private var open = 0
    private var news = false

    /**
     * A frame of [window] was drawn. [statusBar] and [buttonsBar] are the places whose colour it
     * does not tell, in logical pixels, `null` for one that is known.
     */
    fun frame(activity: Activity, window: Window, statusBar: Rect?, buttonsBar: Rect?) {
        if (statusBar == null && buttonsBar == null) return stop()
        this.activity = activity
        this.window = window
        status.place = statusBar
        buttons.place = buttonsBar
        askIn(glances.frame(SystemClock.uptimeMillis()))
    }

    fun stop() {
        if (window == null) return
        window = null
        activity = null
        main.removeCallbacks(look)
        number++
        glances.stop()
    }

    private fun askIn(millis: Long) {
        if (millis >= 0) main.postDelayed(look, millis)
    }

    private fun look() {
        val from = activity?.window ?: return
        glances.looking()
        val asked = number
        news = false
        val strips = listOf(status, buttons).filter { it.place != null }
        open = strips.size
        for (strip in strips) {
            val source = strip.source(view)
            val into = strip.bitmap(source)
            val answer = { result: Int ->
                if (asked == number) {
                    if (result == PixelCopy.SUCCESS && strip.place != null) news = saw(strip, strip.average(into)) || news
                    if (--open == 0) {
                        if (news) onNews()
                        askIn(glances.looked(news))
                    }
                }
            }
            // Not on the main thread, which older versions of Android let wait for the graphics chip.
            Dispatchers.Default.asExecutor().execute {
                try {
                    PixelCopy.request(from, source, into, { answer(it) }, main)
                } catch (e: IllegalArgumentException) {
                    // The window has no surface: it is being closed, or was not shown yet.
                    main.post { answer(PixelCopy.ERROR_SOURCE_NO_DATA) }
                }
            }
        }
    }

    private fun saw(strip: Strip, color: Color?): Boolean {
        val window = window ?: return false
        return if (strip === status) window.sawBehindStatusBar(color) else window.sawBehindButtons(color)
    }

    /** One bar's place and its pixels, an eighth as large each way. They are kept, as looks are many. */
    private class Strip {
        var place: Rect? = null
        private var kept: Bitmap? = null
        private var pixels = IntArray(0)

        /** [place] in the pixels of the activity's window. */
        fun source(view: KpuiView): android.graphics.Rect {
            val bar = place!!
            val at = IntArray(2)
            view.getLocationInWindow(at)
            val left = at[0] + (bar.x * view.density).toInt()
            val top = at[1] + (bar.y * view.density).toInt()
            return android.graphics.Rect(
                left, top,
                left + (bar.width * view.density).toInt().coerceAtLeast(1), top + (bar.height * view.density).toInt().coerceAtLeast(1),
            )
        }

        fun bitmap(source: android.graphics.Rect): Bitmap {
            val width = (source.width() / SMALLER).coerceAtLeast(1)
            val height = (source.height() / SMALLER).coerceAtLeast(1)
            kept?.let { if (it.width == width && it.height == height) return it }
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { kept = it }
        }

        fun average(bitmap: Bitmap): Color? {
            val count = bitmap.width * bitmap.height
            if (pixels.size < count) pixels = IntArray(count)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return averageOfPixels(pixels, count)
        }
    }

    private companion object {
        const val SMALLER = 8
    }
}
