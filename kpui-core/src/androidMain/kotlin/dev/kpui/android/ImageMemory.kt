package dev.kpui.android

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import dev.kpui.Kpui

/**
 * Fits [Kpui.images] to the device: a limit of a quarter of the memory an app may use (64 MB
 * at most), most of the kept pictures dropped when the user leaves the app, and all of them when
 * Android says memory is short. Set up by the first
 * [KpuiView]; an app may set `Kpui.images.maxBytes` itself afterwards.
 */
internal object ImageMemory {
    // What stays of the limit when the app is left: at 64 MB, 16, about a screen of a gallery's
    // grid or a photo as large as the screen.
    private const val LEFT_SHARE = 4

    private var watching = false

    fun watch(context: Context) {
        if (watching) return
        watching = true
        val app = context.applicationContext
        val megabytes = app.getSystemService(ActivityManager::class.java)?.memoryClass ?: 64
        Kpui.images.maxBytes = minOf(Kpui.images.maxBytes, megabytes.toLong() * 1024 * 1024 / 4)
        app.registerComponentCallbacks(object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                // None of the process's windows is seen any more. At once and not after a while:
                // Android soon freezes a process in the background, and a timer would never run.
                if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) Kpui.images.shrinkTo(Kpui.images.maxBytes / LEFT_SHARE)
                // Far down among the background apps, or the system runs short: pictures are
                // loaded again when shown again.
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    Kpui.images.clear()
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Kpui.images.clear()
        })
    }
}
