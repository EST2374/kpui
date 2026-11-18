package dev.kpui.native

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Scene
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher

/**
 * A window without a screen on the native desktop, the counterpart of the JVM's
 * `dev.kpui.desktop.HeadlessWindow`: for tests and screenshots. It draws with the GPU renderer's
 * pipelines run on the CPU ([CpuRenderer]), with text from [NativeTextSystem] and glyphs and
 * icons from FreeType.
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
    override val textSystem = NativeTextSystem()
    override var clipboardText: String? = null

    /** The platform-independent window; send input to it with `mouseDown`, `keyDown`, ... */
    val window: Window

    init {
        // Images decoded for the view are what this window draws.
        installNativeImageDecoder()
        window = Window(this, root())
    }

    /** Simulated time, so animations are reproducible. Move it with [advance]. */
    var timeNanos = 0L
        private set

    var cursor = Cursor.Default
        private set
    var textInputActive = false
        private set

    /** Whether something asked for a frame since the last one was drawn; a new window starts with one. */
    var frameRequested = true
        private set

    private val atlas = GlyphAtlas(FreeTypeGlyphRasterizer(), paths = FreeTypePathRasterizer())
    private val images = ImageStore { it.platformImage as? ByteArray }
    private val batcher = SceneBatcher(atlas, images)
    private val renderer = CpuRenderer(atlas, images)
    private val frame = GpuFrame()
    private val pixelWidth = (width * scale).toInt()
    private val pixelHeight = (height * scale).toInt()

    /** The last frame's pixels, premultiplied. */
    val pixels = Pixels(pixelWidth, pixelHeight, IntArray(pixelWidth * pixelHeight))

    override fun requestFrame() { frameRequested = true }
    override fun requestFrameAfter(delayMillis: Long) {}
    override fun setCursor(cursor: Cursor) { this.cursor = cursor }
    override fun setTextInputActive(active: Boolean) { textInputActive = active }

    /** Moves the simulated clock forward. */
    fun advance(millis: Long) {
        timeNanos += millis * 1_000_000L
        frameRequested = true
    }

    /** Draws exactly one frame into [pixels], whether or not one was requested, and returns its scene. */
    fun renderFrame(): Scene {
        frameRequested = false
        val scene = window.draw(width.toFloat(), height.toFloat(), scale, timeNanos)
        batcher.batch(scene, scale, pixelWidth, pixelHeight, frame)
        pixels.argb.fill(background.argb)
        renderer.render(frame, pixels.argb)
        return scene
    }

    /**
     * Draws frames until nothing asks for another one (at most [maxFrames], each advancing the
     * clock by 16 ms), as the JVM's headless window does before a screenshot.
     */
    fun render(maxFrames: Int = 60): Pixels {
        var frames = 0
        do {
            renderFrame()
            frames++
            if (frameRequested) timeNanos += 16_000_000L
        } while (frameRequested && frames < maxFrames)
        return pixels
    }

    /** Renders and writes a PNG to [path]. */
    fun screenshot(path: String): Boolean = writePng(path, render())

    fun dispose() = window.dispose()
}
