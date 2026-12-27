package dev.kpui.android

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.kpui.Cursor
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.TextSystem
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import kotlin.math.ceil

/**
 * Draws [view] once, without a screen, into a new bitmap of [width] × [height] logical pixels
 * at [density] physical pixels each (`resources.displayMetrics.density` for the screen's).
 *
 * For pictures that leave the app: a home-screen widget (its `RemoteViews` take bitmaps, not
 * views), a notification's picture, an image to share. What the view does not paint stays
 * transparent, so rounded corners show the home screen behind them. It is one frame: images
 * that load later are not waited for, and animations stand at their start. Call it on the UI
 * thread, as the view's models expect.
 */
@ExperimentalKpuiApi
fun renderBitmap(width: Float, height: Float, density: Float, view: () -> View): Bitmap = drawOnce(width, height, density, view) {}

/** [renderBitmap], and [look] at the window once it is drawn. */
internal fun drawOnce(width: Float, height: Float, density: Float, view: () -> View, look: (Window) -> Unit): Bitmap {
    val host = BitmapHost()
    val window = Window(host, view())
    try {
        val scene = window.draw(width, height, density)
        val bitmap = Bitmap.createBitmap(
            ceil(width * density).toInt().coerceAtLeast(1),
            ceil(height * density).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        // The scene is in logical pixels; the canvas scales them, as KpuiView's does.
        val canvas = Canvas(bitmap)
        canvas.scale(density, density)
        AndroidSceneRenderer().also { it.scale = density }.render(canvas, scene)
        look(window)
        return bitmap
    } finally {
        window.dispose()
    }
}

/** The host of a window drawn into a bitmap: text, and nothing to ask of a screen. */
private class BitmapHost : WindowHost {
    override val textSystem: TextSystem = androidTextSystem()
    override fun requestFrame() {}
    override fun requestFrameAfter(delayMillis: Long) {}
    override fun setCursor(cursor: Cursor) {}
    override fun setTextInputActive(active: Boolean) {}
    override var clipboardText: String? = null
}
