package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Haptic
import dev.kpui.Found
import dev.kpui.Kpui
import dev.kpui.PickedFile
import dev.kpui.PlatformRequest
import dev.kpui.PlatformViewBox
import dev.kpui.Point
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.SemanticsTree
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.boundsOf
import dev.kpui.click
import dev.kpui.dragFiles
import dev.kpui.dropFiles
import dev.kpui.clickText
import dev.kpui.find
import dev.kpui.hoverText
import dev.kpui.kpuiTest
import dev.kpui.onlyText
import dev.kpui.scrollTo
import dev.kpui.settleFrames
import dev.kpui.shows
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
 * Tests find what to click by what is shown, rather than by coordinates:
 *
 * ```
 * window.clickText("Send")              // the button whose label reads "Send"
 * window.click("composer")              // the element given id("composer")
 * assertTrue(window.shows("Delivered"))
 * ```
 *
 * With a [clock], coroutines that entities launch wait for [advance] instead of the wall clock.
 *
 * [width] and [height] are logical pixels; [scale] multiplies the resolution of the output.
 */
class HeadlessWindow(
    width: Int,
    height: Int,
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
    init {
        if (clock != null) Kpui.uiDispatcher = clock
    }

    override val textSystem = SkiaTextSystem()
    override var clipboardText: String? = null

    /** The picture a test puts on the clipboard, for a field that takes pictures. */
    var copiedPicture: PickedFile? = null
    override val clipboardHasPicture: Boolean get() = copiedPicture != null
    override fun clipboardPicture(): PickedFile? = copiedPicture

    /** Width in logical pixels; change it with [resize]. */
    var width: Int = width
        private set

    /** Height in logical pixels; change it with [resize]. */
    var height: Int = height
        private set

    /** The platform-independent window; send input to it with `mouseDown`, `keyDown`, ... */
    val window = Window(this, root())

    /**
     * Simulated time, so animations are reproducible. Move it with [advance]. The window reads
     * it as its clock too, so a long press or a key sequence's timeout comes with [advance].
     */
    var timeNanos = 0L
        private set(value) {
            field = value
            window.testNanos = value
        }

    init {
        window.testNanos = 0L
    }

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
     * The touch feedback the window asked for ([Window.performHaptic]), oldest first, for a
     * test to check what a finger would have felt. Clear it between the steps of a test.
     */
    val haptics = ArrayList<Haptic>()

    override fun performHaptic(kind: Haptic) {
        haptics.add(kind)
    }

    /**
     * Whether a view closed the window ([Window.close]), for a test to check: after
     * `window.closeRequested()` was kept open and the view's question was answered, for
     * instance. The window itself goes on working.
     */
    var isClosed = false
        private set

    override fun closeWindow() {
        isClosed = true
    }

    /** What the window last asked of the screen ([Window.keepsScreenOn]), for a test to check. */
    var screenKeptOn = false
        private set

    override fun setKeepScreenOn(on: Boolean) {
        screenKeptOn = on
    }

    /**
     * How the window answers what its views and models ask the platform ([Window.ask]): return
     * an answer of the request's type. The default answers [PlatformRequest.fallback], as the
     * desktop does. Set it to `null` to keep requests open until the test calls [answer], to
     * see what the app shows while the system's dialog would be up:
     *
     * ```
     * window.answerRequests = { if (it is PermissionRequest) PermissionAnswer(it.permissions.associateWith { PermissionState.Denied }) else it.fallback }
     * ```
     */
    var answerRequests: ((PlatformRequest<*>) -> Any?)? = { it.fallback }

    /** Every request asked so far, in order, answered or not. */
    val requests: List<PlatformRequest<*>> get() = asked

    /** The requests that wait for [answer], when [answerRequests] is `null`. */
    val openRequests: List<PlatformRequest<*>> get() = waiting.keys.toList()

    private val asked = ArrayList<PlatformRequest<*>>()
    private val waiting = LinkedHashMap<PlatformRequest<*>, (Any?) -> Unit>()

    override fun ask(request: PlatformRequest<*>, answer: (Any?) -> Unit) {
        asked += request
        val answers = answerRequests
        if (answers != null) answer(answers(request)) else waiting[request] = answer
    }

    /**
     * Answers the open [request] with [value], as the user would in the system's dialog, and
     * runs the coroutines that waited for it when the window has a [clock].
     */
    fun <A> answer(request: PlatformRequest<A>, value: A) {
        val answer = waiting.remove(request) ?: error("$request is not open; open are $openRequests")
        answer(value)
        clock?.runCurrent()
        frameRequested = true
    }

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
    fun settle(maxMillis: Long = 10_000, background: Boolean = true) =
        settleFrames(clock, maxMillis, background, { frameRequested }, { drawFrame() }, { advance(it) })

    // A frame's scene without its pixels.
    private fun drawFrame(): Scene {
        // What was launched or resumed since the last frame runs first, as on a UI thread.
        clock?.runCurrent()
        frameRequested = false
        return window.draw(width.toFloat(), height.toFloat(), scale, timeNanos)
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
        val scene = drawFrame()
        canvas.clear(background.argb)
        canvas.save()
        canvas.scale(scale, scale)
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


    // -----------------------------------------------------------------------------------------
    // Finding what is shown. Each draws the pending frame first, so it sees the input before it,
    // and the input ones draw the frame they ask for after, as a screen would: focus that comes
    // back from a closed menu, for one, arrives in that frame.
    // -----------------------------------------------------------------------------------------

    /** What the window shows that [predicate] accepts; see [Window.find]. */
    fun find(predicate: (Found) -> Boolean = { true }): List<Found> = current().find(predicate)

    /** What [find] finds inside the element that was given `id(within)`; see [Window.find]. */
    fun find(within: Any, predicate: (Found) -> Boolean = { true }): List<Found> = current().find(within, predicate)

    /** Where the element that was given `id(key)` is; see [Window.boundsOf]. */
    fun boundsOf(key: Any): Rect = current().boundsOf(key)

    /** Clicks the element that was given `id(key)`; see [Window.click]. */
    fun click(key: Any) = input { current().click(key) }

    /** Clicks the middle of what [found] is. */
    fun click(found: Found) = input { current().click(found) }

    /** Clicks the text that reads [text], [within] an element if given, and what is under it; see [Window.clickText]. */
    fun clickText(text: String, within: Any? = null) = input { current().clickText(text, within) }

    /**
     * Presses a finger on the element that was given `id(key)` until the window takes it for a
     * long press, and lifts it: a selection begins, a menu opens.
     */
    fun longPress(key: Any) = longPress(current().boundsOf(key).center)

    /** A finger's long press on the text that reads [text], as [clickText] clicks it. */
    fun longPressText(text: String, within: Any? = null) = longPress(current().onlyText(text, within).center)

    /** A finger's long press at [at], where neither an element nor a text says the place: a word in a text field. */
    fun longPress(at: Point) {
        window.touchDown(DRAG_POINTER, at.x, at.y, touchMillis())
        advance(window.touchSettings.longPressMillis)
        // The window looks for a long press before it draws.
        renderFrame()
        input { window.touchUp(DRAG_POINTER, at.x, at.y, touchMillis()) }
    }

    /**
     * Scrolls the containers around the element that was given `id(key)` so that it shows, for a
     * [click] on a row further down. A row that a virtualised list has not built is not there
     * yet: ask its [ListHandle] for it.
     */
    fun scrollTo(key: Any) = input { current().scrollTo(key) }

    /** Moves the pointer onto the line of text that reads [text]. */
    fun hoverText(text: String) = input { current().hoverText(text) }

    /** Drags files over the element that was given `id(key)` without letting go; see [Window.dragFiles]. */
    fun dragFiles(key: Any) = input { current().dragFiles(key) }

    /**
     * Lets go of dragged files over the element that was given `id(key)`; see [Window.dropFiles].
     * Those of [paths] that are there can be read, as in a real window; pass [files] alone for a
     * drop as a browser tells of it.
     */
    fun dropFiles(key: Any, vararg paths: String, files: List<PickedFile> = droppedFiles(paths.asList())) =
        input { current().dropFiles(key, *paths, files = files) }

    /** Clicks at ([x], [y]), in logical pixels. */
    fun click(x: Float, y: Float) = input { current().click(x, y) }

    /**
     * Drags a finger from ([fromX], [fromY]) to ([toX], [toY]), in logical pixels: it goes down,
     * moves there in [steps] even steps over [millis] (the clock moves with it, and each step
     * draws a frame, so what follows the finger is laid out under it), rests [holdMillis] and
     * is lifted. A slider's drag, a reorder, a pull; [swipe] is the quick one.
     *
     * With [longPress] it rests first until the window takes that for a long press, and picks up
     * what waits for one ([dev.kpui.Div.onDragAfterLongPress]) instead of scrolling.
     */
    fun drag(
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        millis: Long = 300,
        steps: Int = 10,
        holdMillis: Long = 0,
        longPress: Boolean = false,
    ) {
        require(steps > 0) { "a drag takes at least one step" }
        current().touchDown(DRAG_POINTER, fromX, fromY, touchMillis())
        if (longPress) {
            advance(window.touchSettings.longPressMillis)
            // The window looks for a long press before it draws.
            renderFrame()
        }
        for (step in 1..steps) {
            advance(millis * step / steps - millis * (step - 1) / steps)
            val x = fromX + (toX - fromX) * step / steps
            val y = fromY + (toY - fromY) * step / steps
            current().touchMove(DRAG_POINTER, x, y, touchMillis())
        }
        if (holdMillis > 0) {
            advance(holdMillis)
            current().touchMove(DRAG_POINTER, toX, toY, touchMillis())
        }
        input { window.touchUp(DRAG_POINTER, toX, toY, touchMillis()) }
    }

    /** Drags from the middle of the element that was given `id(key)` by ([dx], [dy]); see [drag]. */
    fun drag(key: Any, dx: Float, dy: Float, millis: Long = 300, holdMillis: Long = 0) {
        val from = current().boundsOf(key).center
        drag(from.x, from.y, from.x + dx, from.y + dy, millis, holdMillis = holdMillis)
    }

    /**
     * A quick drag from the middle of the element that was given `id(key)` by ([dx], [dy]), as
     * a flick: over 120 ms, lifted without resting, so it leaves with its speed.
     */
    fun swipe(key: Any, dx: Float, dy: Float) = drag(key, dx, dy, millis = 120)

    // Touch times of the window's clock; far from zero, so that the first touch of a test is
    // no double tap with an imagined one at time 0.
    private fun touchMillis(): Long = TOUCH_EPOCH_MILLIS + timeNanos / 1_000_000L

    /** Whether a visible text contains [text], across the lines it wraps into; see [Window.shows]. */
    fun shows(text: String): Boolean = current().shows(text)

    /**
     * Where the window's platform views are and whether they would show ([Window.platformViews]).
     * A headless window has no native views; what the elements paint in their place is drawn.
     */
    val platformViews: List<PlatformViewBox> get() = current().platformViews

    /**
     * What a screen reader is told about what the window shows ([Window.semantics]). Like
     * [shows] and [find] it draws the pending frame first, so it knows of a change just made.
     */
    fun semantics(): SemanticsTree = current().semantics()

    /**
     * Waits until [condition] is true, for work that is really done elsewhere: a file read on
     * `Dispatchers.IO`, a picture decoded by another thread. [advance] cannot wait for those,
     * since they do not follow the window's clock, which stands still meanwhile.
     *
     * ```
     * window.awaitUntil { model.loaded }
     * window.awaitUntil { shows("12 files") }
     * ```
     *
     * Fails after [timeoutMillis] of real time, naming the texts the window shows. Call it on the
     * thread that made the window.
     */
    fun awaitUntil(timeoutMillis: Long = 10_000, condition: HeadlessWindow.() -> Boolean) {
        val end = System.nanoTime() + timeoutMillis * 1_000_000L
        while (true) {
            // What came back from the other threads runs first, so that the condition sees it.
            clock?.runCurrent()
            if (condition()) return
            if (System.nanoTime() >= end) break
            Thread.sleep(2)
        }
        val texts = find { it.text != null && it.isVisible }.joinToString(", ") { "\"${it.text}\"" }
        throw AssertionError("Still waiting after $timeoutMillis ms. The window shows ${texts.ifEmpty { "no text" }.take(600)}")
    }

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

private const val DRAG_POINTER = 0
private const val TOUCH_EPOCH_MILLIS = 1_000_000L
