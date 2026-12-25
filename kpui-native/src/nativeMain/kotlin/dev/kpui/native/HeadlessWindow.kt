package dev.kpui.native

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Found
import dev.kpui.Kpui
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.boundsOf
import dev.kpui.click
import dev.kpui.clickText
import dev.kpui.find
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import dev.kpui.hoverText
import dev.kpui.kpuiTest
import dev.kpui.settleFrames
import dev.kpui.shows

/**
 * A window without a screen on the native desktop, the counterpart of the JVM's
 * `dev.kpui.desktop.HeadlessWindow`: for tests and screenshots. It draws with the GPU renderer's
 * pipelines run on the CPU ([CpuRenderer]), with text from [NativeTextSystem] and glyphs and
 * icons from FreeType.
 *
 * Tests find what to click by what is shown ([clickText], [click], [shows]), and with a [clock]
 * the coroutines of views and models wait for [advance] instead of the wall clock.
 *
 * [width] and [height] are logical pixels; [scale] multiplies the resolution of the output.
 */
class HeadlessWindow(
    val width: Int,
    val height: Int,
    val scale: Float = 1f,
    private val background: Color = Color.White,
    /**
     * Time for the coroutines of the views and models: installed as [Kpui.uiDispatcher], run
     * before every frame and moved by [advance]. The clock of the [kpuiTest] around it, if there
     * is one; `null` leaves the dispatcher alone.
     */
    val clock: VirtualClock? = VirtualClock.current,
    root: () -> View,
) : WindowHost {
    override val textSystem = NativeTextSystem()
    override val hasDepthBuffer: Boolean get() = true
    override var clipboardText: String? = null

    /** The platform-independent window; send input to it with `mouseDown`, `keyDown`, ... */
    val window: Window

    init {
        // Images decoded for the view are what this window draws.
        installNativeImageDecoder()
        if (clock != null) Kpui.uiDispatcher = clock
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

    /**
     * Moves the simulated clock forward: animations, and with a [clock] the coroutines, which
     * run what became due on the way.
     */
    fun advance(millis: Long) {
        timeNanos += millis * 1_000_000L
        clock?.advance(millis)
        frameRequested = true
    }

    /**
     * Draws frames until nothing moves any more: animations have come to their end, and what
     * the coroutines had to do is done, also what they left to other dispatchers
     * ([VirtualClock.awaitBackground]). The clock goes on by 16 ms a frame; a coroutine in a
     * `delay` longer than the motion stays in it, [advance] is for that.
     *
     * A window that still moves after [maxMillis] of its time is an error: a spinner
     * never settles. [background] `false` does not wait for other dispatchers, for a model
     * that has one at work for as long as it lives.
     */
    fun settle(maxMillis: Long = 10_000, background: Boolean = true) {
        settleFrames(clock, maxMillis, background, { frameRequested }, { drawFrame() }, { advance(it) })
        // Only what it settled on is drawn as pixels.
        renderFrame()
    }

    private fun drawFrame(): Scene {
        // What was launched or resumed since the last frame runs first, as on a UI thread.
        clock?.runCurrent()
        frameRequested = false
        return window.draw(width.toFloat(), height.toFloat(), scale, timeNanos)
    }

    /** Draws exactly one frame into [pixels], whether or not one was requested, and returns its scene. */
    fun renderFrame(): Scene {
        val scene = drawFrame()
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


    // -----------------------------------------------------------------------------------------
    // Finding what is shown. Each draws the pending frame first, so it sees the input before it,
    // and the input ones draw the frame they ask for after, as a screen would: focus that comes
    // back from a closed menu, for one, arrives in that frame.
    // -----------------------------------------------------------------------------------------

    /** What the window shows that [predicate] accepts; see [Window.find]. */
    fun find(predicate: (Found) -> Boolean = { true }): List<Found> = current().find(predicate)

    /** Where the element that was given `id(key)` is; see [Window.boundsOf]. */
    fun boundsOf(key: Any): Rect = current().boundsOf(key)

    /** Clicks the element that was given `id(key)`; see [Window.click]. */
    fun click(key: Any) = input { current().click(key) }

    /** Clicks the middle of what [found] is. */
    fun click(found: Found) = input { current().click(found) }

    /** Clicks the line of text that reads [text], and what is under it; see [Window.clickText]. */
    fun clickText(text: String) = input { current().clickText(text) }

    /** Moves the pointer onto the line of text that reads [text]. */
    fun hoverText(text: String) = input { current().hoverText(text) }

    /** Clicks at ([x], [y]), in logical pixels. */
    fun click(x: Float, y: Float) = input { current().click(x, y) }

    /** Whether a visible line of text contains [text]. */
    fun shows(text: String): Boolean = current().shows(text)

    private fun current(): Window {
        if (frameRequested) renderFrame()
        return window
    }

    private inline fun input(action: () -> Unit) {
        action()
        if (frameRequested) renderFrame()
    }

    fun dispose() = window.dispose()
}
