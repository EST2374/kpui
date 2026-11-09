package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import java.io.File
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface

/**
 * A window without a screen. It renders into memory with Skia's CPU rasteriser, which makes it
 * the tool for tests and for producing screenshots in CI:
 *
 * ```
 * val window = HeadlessWindow(480, 320) { CounterView() }
 * window.window.mouseDown(40f, 40f); window.window.mouseUp(40f, 40f)
 * window.screenshot(File("counter.png"))
 * ```
 *
 * [width] and [height] are logical pixels; [scale] multiplies the resolution of the output.
 */
class HeadlessWindow(
    val width: Int,
    val height: Int,
    val scale: Float = 1f,
    private val background: Color = Color.White,
    root: () -> View,
) : WindowHost {
    override val textSystem = SkiaTextSystem()
    override var clipboardText: String? = null

    /** The platform-independent window; send input to it with `mouseDown`, `keyDown`, ... */
    val window = Window(this, root())

    /** Simulated time, so animations are reproducible. Move it with [advance]. */
    var timeNanos = 0L
        private set

    var cursor = Cursor.Default
        private set
    var textInputActive = false
        private set

    private var frameRequested = true

    override fun requestFrame() { frameRequested = true }
    override fun requestFrameAfter(delayMillis: Long) {}
    override fun setCursor(cursor: Cursor) { this.cursor = cursor }
    override fun setTextInputActive(active: Boolean) { textInputActive = active }

    /** Moves the simulated clock forward. */
    fun advance(millis: Long) {
        timeNanos += millis * 1_000_000L
        frameRequested = true
    }

    /**
     * Draws frames until nothing asks for another one (at most [maxFrames], each advancing the
     * clock by 16 ms) and returns the result as PNG bytes.
     */
    fun renderPng(maxFrames: Int = 60): ByteArray {
        val surface = Surface.makeRasterN32Premul((width * scale).toInt(), (height * scale).toInt())
        val canvas = surface.canvas
        var frames = 0
        do {
            frameRequested = false
            canvas.clear(background.argb)
            canvas.save()
            canvas.scale(scale, scale)
            val scene = window.draw(width.toFloat(), height.toFloat(), scale, timeNanos)
            SkiaSceneRenderer(canvas).render(scene)
            canvas.restore()
            frames++
            if (frameRequested) timeNanos += 16_000_000L
        } while (frameRequested && frames < maxFrames)
        val data = surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG, 100)
            ?: error("PNG encoding failed")
        return data.bytes
    }

    /** Renders and writes a PNG to [file], creating parent directories as needed. */
    fun screenshot(file: File) {
        file.parentFile?.mkdirs()
        file.writeBytes(renderPng())
    }

    fun dispose() = window.dispose()
}
