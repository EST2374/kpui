package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Scene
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
    width: Int,
    height: Int,
    val scale: Float = 1f,
    private val background: Color = Color.White,
    root: () -> View,
) : WindowHost {
    override val textSystem = SkiaTextSystem()
    override var clipboardText: String? = null

    /** Width in logical pixels; change it with [resize]. */
    var width: Int = width
        private set

    /** Height in logical pixels; change it with [resize]. */
    var height: Int = height
        private set

    /** The platform-independent window; send input to it with `mouseDown`, `keyDown`, ... */
    val window = Window(this, root())

    /** Simulated time, so animations are reproducible. Move it with [advance]. */
    var timeNanos = 0L
        private set

    var cursor = Cursor.Default
        private set
    var textInputActive = false
        private set

    /**
     * Whether something asked for a frame since the last one was drawn. A new window starts with
     * one pending. A frame loop draws only while this is `true`.
     */
    var frameRequested = true
        private set

    // Created on first use and kept, so drawing many frames does not allocate a bitmap each time.
    private var surface: Surface? = null
    private var renderer: SkiaSceneRenderer? = null

    override fun requestFrame() { frameRequested = true }
    override fun requestFrameAfter(delayMillis: Long) {}
    override fun setCursor(cursor: Cursor) { this.cursor = cursor }
    override fun setTextInputActive(active: Boolean) { textInputActive = active }

    /**
     * Gives the window a new size, as a user dragging its edge would, and asks for a frame.
     * Views that read the size ([dev.kpui.windowSize], [dev.kpui.windowSizeClass]) render again.
     */
    fun resize(width: Int, height: Int) {
        if (width == this.width && height == this.height) return
        this.width = width
        this.height = height
        surface?.close()
        surface = null
        renderer = null
        frameRequested = true
    }

    /** Moves the simulated clock forward. */
    fun advance(millis: Long) {
        timeNanos += millis * 1_000_000L
        frameRequested = true
    }

    /**
     * Draws exactly one frame into the window's off-screen surface, whether or not one was
     * requested, and returns its scene. Unlike [renderPng] it neither advances the clock nor
     * encodes an image, which makes it the building block for frame loops and benchmarks.
     */
    fun renderFrame(): Scene {
        val target = surface
            ?: Surface.makeRasterN32Premul((width * scale).toInt(), (height * scale).toInt()).also { surface = it }
        val canvas = target.canvas
        val sceneRenderer = renderer ?: SkiaSceneRenderer(canvas).also { renderer = it }
        frameRequested = false
        canvas.clear(background.argb)
        canvas.save()
        canvas.scale(scale, scale)
        val scene = window.draw(width.toFloat(), height.toFloat(), scale, timeNanos)
        sceneRenderer.render(scene)
        canvas.restore()
        return scene
    }

    /**
     * Draws frames until nothing asks for another one (at most [maxFrames], each advancing the
     * clock by 16 ms) and returns the result as PNG bytes.
     */
    fun renderPng(maxFrames: Int = 60): ByteArray {
        var frames = 0
        do {
            renderFrame()
            frames++
            if (frameRequested) timeNanos += 16_000_000L
        } while (frameRequested && frames < maxFrames)
        val data = surface!!.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG, 100)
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
