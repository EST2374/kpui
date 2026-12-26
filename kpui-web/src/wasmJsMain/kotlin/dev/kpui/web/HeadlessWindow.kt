package dev.kpui.web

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
 * A window without a canvas on screen, the browser's counterpart of the JVM's and the native
 * desktop's `HeadlessWindow`: for tests and screenshots. It draws with the GPU renderer's
 * pipelines run on the CPU ([CpuRenderer]), with text from [WebTextSystem] and glyphs and icons
 * drawn in Kotlin ([WebGlyphRasterizer], [WebPathRasterizer]).
 *
 * Tests find what to click by what is shown ([clickText], [click], [shows]), and with a [clock]
 * the coroutines of views and models wait for [advance] instead of the wall clock.
 *
 * [width] and [height] are logical pixels; [scale] multiplies the resolution of the output.
 * With a [gpu], frames are drawn with the browser's WebGPU ([WebGpuRenderer]) instead, into a
 * texture whose pixels [readGpu] reads back; with a [gl], with WebGL 2 ([WebGlRenderer]), read
 * back by [readGl]. [pixels] then stays empty.
 */
class HeadlessWindow(
    /** The fonts to draw text in; register them before the window is made. */
    fonts: WebFonts,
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
    /** Draws the frames with WebGPU instead of the CPU, into a texture that [readGpu] reads. */
    gpu: WebGpuContext? = null,
    /** Draws the frames with WebGL 2 instead, into a texture that [readGl] reads; not with a [gpu]. */
    gl: WebGlContext? = null,
    root: () -> View,
) : WindowHost {
    override val textSystem = WebTextSystem(fonts)
    override val hasDepthBuffer: Boolean get() = true
    override var clipboardText: String? = null

    /** The platform-independent window; send input to it with `mouseDown`, `keyDown`, ... */
    val window: Window

    init {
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

    private val atlas = GlyphAtlas(WebGlyphRasterizer(fonts), paths = WebPathRasterizer())
    private val images = ImageStore { it.platformImage as? ByteArray }
    private val batcher = SceneBatcher(atlas, images)
    private val renderer = CpuRenderer(atlas, images)
    private val frame = GpuFrame()

    /** The size of [pixels]. */
    val pixelWidth = (width * scale).toInt()
    val pixelHeight = (height * scale).toInt()

    private val gpuRenderer = gpu?.let { WebGpuRenderer(it, atlas, images) }
    private val gpuTarget = gpu?.let { OffscreenTarget(it, pixelWidth, pixelHeight) }
    private val glRenderer = gl?.let { WebGlRenderer(it, atlas, images) }
    private val glTarget = gl?.let { WebGlTarget(it, pixelWidth, pixelHeight) }
    private val clear = floatArrayOf(
        background.red / 255f * background.alpha / 255f, background.green / 255f * background.alpha / 255f,
        background.blue / 255f * background.alpha / 255f, background.alpha / 255f,
    )

    /** The last frame's pixels as ARGB, premultiplied, row after row. */
    val pixels = IntArray(pixelWidth * pixelHeight)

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
     * Draws frames until nothing moves any more: animations have come to their end, and the
     * coroutines have nothing to do that is ready. The clock goes on by 16 ms a frame; a
     * coroutine in a `delay` longer than the motion stays in it, [advance] is for that. What
     * coroutines left to other dispatchers is not waited for, as it is on the JVM and the
     * native desktop: the page has one thread, and it is the one that would wait.
     *
     * A window that still moves after [maxMillis] of its time is an error: a spinner
     * never settles.
     */
    fun settle(maxMillis: Long = 10_000) {
        settleFrames(clock, maxMillis, background = false, { frameRequested }, { drawFrame() }, { advance(it) })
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
        if (gpuTarget != null) {
            gpuRenderer!!.render(frame, gpuTarget, clear)
        } else if (glTarget != null) {
            glRenderer!!.render(frame, glTarget, clear)
        } else {
            pixels.fill(background.argb)
            renderer.render(frame, pixels)
        }
        return scene
    }

    /**
     * Draws frames until nothing asks for another one (at most [maxFrames], each advancing the
     * clock by 16 ms), as the JVM's headless window does before a screenshot.
     */
    fun render(maxFrames: Int = 60): IntArray {
        var frames = 0
        do {
            renderFrame()
            frames++
            if (frameRequested) timeNanos += 16_000_000L
        } while (frameRequested && frames < maxFrames)
        return pixels
    }

    // -----------------------------------------------------------------------------------------
    // Finding what is shown. Each draws the pending frame first, so it sees the input before it,
    // and the input ones draw the frame they ask for after, as a screen would.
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

    /** The last frame as WebGPU drew it, as [pixels] holds the CPU's; needs a `gpu`. */
    suspend fun readGpu(): IntArray = checkNotNull(gpuTarget) { "No gpu given" }.read()

    /** The last frame as WebGL drew it, as [pixels] holds the CPU's; needs a `gl`. */
    fun readGl(): IntArray = checkNotNull(glTarget) { "No gl given" }.read()

    fun dispose() {
        window.dispose()
        gpuRenderer?.close()
        gpuTarget?.close()
        glRenderer?.close()
        glTarget?.close()
    }
}
