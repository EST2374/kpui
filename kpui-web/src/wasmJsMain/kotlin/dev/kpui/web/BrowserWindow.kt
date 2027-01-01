package dev.kpui.web

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Image
import dev.kpui.Modifiers
import dev.kpui.MotionPreference
import dev.kpui.MouseButton
import dev.kpui.PickFilesRequest
import dev.kpui.PlatformRequest
import dev.kpui.PlatformViewBox
import dev.kpui.ShareFilesRequest
import dev.kpui.SystemAppearance
import dev.kpui.TextKind
import dev.kpui.View
import dev.kpui.WebImageDecoder
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What a [BrowserWindow] draws its frames with, best first: a browser that lacks one draws with
 * the next.
 */
enum class BrowserRenderer {
    /** The browser's WebGPU ([WebGpuRenderer]). */
    WebGpu,

    /** WebGL 2 ([WebGlRenderer]): the same batches and shaders, for browsers without WebGPU. */
    WebGl,

    /** The pipelines' reference on the CPU ([CpuRenderer]) into a 2D canvas: everywhere, and far slower. */
    Cpu,
}

/**
 * A kpui window in a web page: a `<canvas>` driving a platform-independent [Window], as
 * `SdlWindow` does on the native desktop. Open one with [open].
 *
 * The canvas keeps the size the page gives it (CSS); the window lays out in CSS pixels, which
 * are kpui's logical pixels, and draws at the device's resolution (`devicePixelRatio`). Frames
 * come from `requestAnimationFrame` when something asked for one, and are drawn with the
 * browser's WebGPU ([WebGpuRenderer]); in a browser without it with WebGL 2 ([WebGlRenderer]),
 * and where there is neither, on the CPU with the pipelines' reference ([CpuRenderer]) into a
 * 2D canvas, which is far slower. [renderer] says which.
 *
 * Input: the mouse as on the desktop; touches as on Android, every finger to the window's
 * gestures ([Window.touchDown]: a tap clicks, a drag scrolls and flings, a finger that stays is
 * a long press, two fingers pinch); the wheel; keys under kpui's names. Text comes through a
 * hidden `<textarea>` placed at the caret, so that input methods compose in place and phones open
 * their keyboard. It holds the text around the caret of the focused field ([TextMirror]), so
 * that a phone's keyboard corrects, suggests, capitalises and deletes as in a field of the
 * page, by the field's [TextKind]; a password is kept out of it. Copying writes to the
 * system's clipboard; pasting takes what the page's `paste` event brings, since a page may not
 * read the clipboard when it likes.
 *
 * Files: [dev.kpui.pickFiles] opens the browser's picker, from a handler of a press or a key, and
 * [dev.kpui.shareFiles] its share sheet, or downloads the files where it has none.
 */
class BrowserWindow private constructor(
    private val canvas: JsAny,
    fonts: WebFonts,
    private val background: Color,
    private val gpu: WebGpuContext?,
    private val gl: WebGlContext?,
    root: View,
) : WindowHost {
    override val textSystem = WebTextSystem(fonts)
    override val hasDepthBuffer: Boolean get() = true

    /** The platform-independent window; it receives this window's input. */
    val window: Window

    /** What frames are drawn with. */
    val renderer: BrowserRenderer = when {
        gpu != null -> BrowserRenderer.WebGpu
        gl != null -> BrowserRenderer.WebGl
        else -> BrowserRenderer.Cpu
    }

    /** Whether frames are drawn by the GPU, with WebGPU or WebGL, not on the CPU. */
    val drawsWithGpu: Boolean get() = renderer != BrowserRenderer.Cpu

    private val atlas = GlyphAtlas(WebGlyphRasterizer(fonts), paths = WebPathRasterizer())
    private val images = ImageStore { it.platformImage as? ByteArray }
    private val batcher = SceneBatcher(atlas, images).apply { isBehind = { it in platformViews } }
    private val frame = GpuFrame()
    private val format = if (gpu != null) jsPreferredFormat() else ""
    private val gpuRenderer = gpu?.let { WebGpuRenderer(it, atlas, images, format) }

    /** Null while the browser has taken the WebGL context away; made anew when it is back. */
    private var glRenderer = gl?.let { WebGlRenderer(it, atlas, images) }

    /** The canvas's WebGPU or 2D context; with WebGL, [gl] has it. */
    private val surface: JsAny? = when {
        gpu != null -> jsConfigureCanvas(canvas, gpu.device, format, "opaque")
        gl != null -> null
        else -> jsContext2d(canvas)
    }
    private val cpu by lazy { CpuRenderer(atlas, images) }
    private var pixels = IntArray(0)

    /**
     * What the canvas is filled with before a frame: [background], premultiplied, 0 to 1. Always
     * opaque: the page behind the canvas shows only where a native view does.
     */
    private val clear = floatArrayOf(
        background.red / 255f * background.alpha / 255f, background.green / 255f * background.alpha / 255f,
        background.blue / 255f * background.alpha / 255f, 1f,
    )
    private val clearArgb = (0 until 3).fold(0xFF) { argb, i -> (argb shl 8) or (clear[i] * 255).roundToInt() }

    // The page's elements shown for platform views, where those were painted last, and the box
    // behind the canvas that holds them, made for the first.
    private val platformViews = LinkedHashMap<Any, JsAny>()
    private var platformBoxes = emptyList<PlatformViewBox>()
    private var behind: JsAny? = null

    private val textarea: JsAny = jsTextarea(canvas)

    /** Keeps the textarea and the focused field the same; made once there is a window. */
    private val mirror: TextMirror
    private var frameScheduled = false
    private var closed = false
    private var textInput = false

    private val keyboard = SoftKeyboard()

    /** When the textarea was last given the focus: a phone's keyboard takes a moment to open. */
    private var keyboardAsked = Double.NEGATIVE_INFINITY
    private var cursor: Cursor? = null

    /** The last clipboard text this page wrote or was pasted; a page cannot read the clipboard at will. */
    private var clipboard: String? = null

    /** Modifiers of a paste shortcut whose key went down, waiting for the `paste` event it causes. */
    private var pendingPaste: Modifiers? = null

    /** What screen readers find of the window; made once there is a window. */
    private val semantics: BrowserSemantics

    /**
     * Whether screen readers find the window's elements (roadmap M8): its semantics as ARIA
     * elements laid over the canvas. Off until a screen reader presses the hidden button that
     * the page holds for it, or the page turns it on; a page cannot tell whether one runs, and
     * keeping the elements costs a semantics tree a frame.
     */
    var screenReader: Boolean
        get() = semantics.enabled
        set(value) { semantics.enabled = value }

    /**
     * Whether the browser's back button, and a phone's back gesture with it, is the window's
     * back action ([Window.back]) while the window has somewhere to go back to: an open dialog
     * or sheet, a page with [Div.onBack]. Meanwhile the window keeps one entry in the page's
     * history, which back takes instead of leaving the page, and removes it when nothing is
     * left to go back to. Off unless the page turns it on: a page with more than its kpui
     * canvas has a history of its own to mind.
     */
    var backButton: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) jsWatchHistory(canvas, ::historyWentBack) else jsUnwatchHistory(canvas)
            // A page loaded again while its entry was in the history starts on that entry,
            // with nothing open: it steps out of it, or back would do nothing once.
            if (value && !inHistory && jsHistoryIsOurs()) {
                ownSteps++
                jsHistoryBack()
            }
            syncHistory()
        }

    // What the window last said of its back action, whether the entry that stands for it is in
    // the page's history, and how many steps back this window asked for and has yet to hear of.
    private var handlesBack = false
    private var inHistory = false
    private var ownSteps = 0

    init {
        window = Window(this, root)
        val area = textarea
        mirror = TextMirror(
            window,
            object : MirrorField {
                override val value: String get() = jsValue(area)
                override val selectionStart: Int get() = jsSelectionStart(area)
                override val selectionEnd: Int get() = jsSelectionEnd(area)
                override fun write(value: String, start: Int, end: Int) = jsWrite(area, value, start, end)
                override fun select(start: Int, end: Int) = jsSelect(area, start, end)
                override fun restart() = jsRestartTextarea(area)
                override fun describe(kind: TextKind?) = describe(area, kind)
            },
        )
        semantics = BrowserSemantics(window, canvas, area, ::key)
        SystemAppearance.isDark = jsPrefersDark()
        SystemAppearance.motion = motionPreference(jsPrefersReducedMotion())
        jsAttach(
            canvas, textarea,
            onPointer = ::pointer,
            onWheel = ::wheel,
            onKey = ::key,
            onInput = ::input,
            onComposition = ::composition,
            onSelection = ::selection,
            onPaste = ::paste,
            onFilesOver = { x, y -> !closed && window.dragFiles(x.toFloat(), y.toFloat()) },
            onFilesGone = { if (!closed) window.dragFilesExit() },
            onFilesDropped = ::filesDropped,
            onResize = ::requestFrame,
            onTheme = { dark -> SystemAppearance.isDark = dark },
            onReducedMotion = { reduced -> SystemAppearance.motion = motionPreference(reduced) },
            onActive = window::setWindowActive,
            onViewport = ::viewport,
        )
        // A browser takes a WebGL context away when a page has too many, the GPU's driver
        // restarts or a phone needs the memory, and with it every texture and program. The
        // frame after it is back builds them again.
        if (gl != null) jsGlWatch(canvas, onLost = { glRenderer = null }, onRestored = ::requestFrame)
        requestFrame()
    }

    /** Stops drawing and taking input; the canvas stays as it was last drawn. */
    fun close() {
        if (closed) return
        closed = true
        semantics.close()
        jsDetach(canvas, textarea)
        jsGlUnwatch(canvas)
        syncHistory()
        jsUnwatchHistory(canvas)
        window.dispose()
        behind?.let(::jsRemove)
        platformViews.clear()
        gpuRenderer?.close()
        glRenderer?.close()
    }

    // -----------------------------------------------------------------------------------------
    // WindowHost
    // -----------------------------------------------------------------------------------------

    override fun requestFrame() {
        if (frameScheduled || closed) return
        frameScheduled = true
        jsAnimationFrame(::drawFrame)
    }

    /**
     * Shows [element], an `HTMLElement` of the page such as a `<video>`, wherever the UI has a
     * [dev.kpui.PlatformView] with [key], replacing one added with that key before. Until a
     * frame shows its box, it is invisible.
     *
     * The element lies behind the canvas, in which kpui leaves a hole for it: what is painted
     * after it, a video's controls, shows over it, and the clips around it apply, but it gets no
     * presses, which stay kpui's. While it is in a layer (something fading, growing or turned),
     * what the [dev.kpui.PlatformView] itself paints shows instead. The window sets the
     * element's place and size (CSS); what is in it fits itself to that, as a `<video>` does by
     * its `object-fit`. Add a video once it has a picture: until then there is only the hole.
     */
    @ExperimentalKpuiApi
    fun addPlatformView(key: Any, element: JsAny) {
        if (closed || platformViews[key] === element) return
        removePlatformView(key)
        val layer = behind ?: jsLayerBehind(canvas).also {
            behind = it
            if (gpu != null) jsConfigureCanvas(canvas, gpu.device, format, "premultiplied")
        }
        platformViews[key] = element
        jsAddBehind(layer, element)
        requestFrame()
    }

    /** Takes the element added with [key] out of the page, if there is one. */
    @ExperimentalKpuiApi
    fun removePlatformView(key: Any) {
        jsRemove(platformViews.remove(key) ?: return)
        requestFrame()
    }

    /** The element added with [key], or `null`. */
    @ExperimentalKpuiApi
    fun platformView(key: Any): JsAny? = platformViews[key]

    override fun placePlatformViews(boxes: List<PlatformViewBox>) { platformBoxes = boxes }

    private fun placeBehind() {
        if (platformViews.isEmpty()) return
        jsPlaceBehind(canvas, behind!!)
        for ((key, element) in platformViews) {
            val box = platformBoxes.firstOrNull { it.key == key && !it.visible.isEmpty && it.opacity > 0f }
            if (box == null) {
                jsHideBehind(element)
                continue
            }
            val b = box.bounds
            val v = box.visible
            // Beyond the clips it would show where the canvas is see-through itself, at its rounded corners.
            jsShowBehind(element, b.x, b.y, b.width, b.height, v.y - b.y, b.right - v.right, b.bottom - v.bottom, v.x - b.x)
        }
    }

    override fun requestFrameAfter(delayMillis: Long) {
        jsTimeout(delayMillis.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), ::requestFrame)
    }

    override fun setCursor(cursor: Cursor) {
        if (cursor == this.cursor) return
        this.cursor = cursor
        jsSetCursor(canvas, cssCursor(cursor))
    }

    // A screen wake lock, which the browser drops whenever the page is hidden: it is asked for
    // again when the page shows, for as long as the window still wants it.
    override fun setKeepScreenOn(on: Boolean) = jsKeepScreenOn(canvas, on)

    override fun setTextInputActive(active: Boolean) {
        if (active == textInput) {
            // The field that has the focus was tapped again: a keyboard that was closed comes back.
            if (active) focusTextarea()
            return
        }
        textInput = active
        // The textarea takes the keys while a field has focus, the canvas otherwise: a focused
        // textarea opens a phone's keyboard, which finds the field's text in it already.
        if (active) mirror.sync() else mirror.clear()
        if (active) focusTextarea() else jsFocus(canvas)
    }

    private fun focusTextarea() {
        keyboardAsked = jsNow()
        jsFocus(textarea)
    }

    /** What can be seen of a phone's page has a new size, in CSS pixels: its keyboard opened or closed, or the phone was turned. */
    internal fun viewport(width: Double, height: Double) {
        if (keyboard.resized(width, height)) leaveField()
    }

    /**
     * The user is done with the field: they closed the phone's keyboard, or pressed its Done.
     * The page's focus goes first, which has the input method commit what it composes.
     */
    private fun leaveField() {
        if (!textInput || closed) return
        jsFocus(canvas)
        window.blur()
    }

    override fun resetInputMethod() = mirror.forget()

    override fun ask(request: PlatformRequest<*>, answer: (Any?) -> Unit) = when (request) {
        is PickFilesRequest -> pickFiles(request, answer)
        is ShareFilesRequest -> shareFiles(request, answer)
        else -> answer(request.fallback)
    }

    override fun setHandlesBack(handles: Boolean) {
        handlesBack = handles
        syncHistory()
    }

    // Puts the window's entry into the page's history or takes it out, see [backButton].
    private fun syncHistory() {
        val wanted = backButton && handlesBack && !closed
        if (wanted == inHistory) return
        inHistory = wanted
        if (wanted) {
            jsPushHistory()
        } else {
            // The browser tells of this step like of the user's; it is not to go back twice.
            ownSteps++
            jsHistoryBack()
        }
    }

    // The page's history went a step back: by the user, if not by syncHistory.
    private fun historyWentBack() {
        if (ownSteps > 0) {
            ownSteps--
            return
        }
        // Not this window's entry: the page went somewhere of its own.
        if (!inHistory || closed) return
        inHistory = false
        window.back()
        // Still somewhere to go back to after this, and the next frame puts the entry in again.
        requestFrame()
    }

    override var clipboardText: String?
        get() = clipboard
        set(value) {
            clipboard = value
            jsWriteClipboard(value ?: "")
        }

    // -----------------------------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------------------------

    /** Draws a frame now. A page gets its frames from `requestAnimationFrame`; tests ask for one. */
    internal fun drawFrame() {
        frameScheduled = false
        if (closed) return
        val scale = jsPixelRatio().toFloat().takeIf { it > 0f } ?: 1f
        val cssWidth = jsClientWidth(canvas)
        val cssHeight = jsClientHeight(canvas)
        val pixelWidth = (cssWidth * scale).roundToInt().coerceAtLeast(1)
        val pixelHeight = (cssHeight * scale).roundToInt().coerceAtLeast(1)
        jsResize(canvas, pixelWidth, pixelHeight)
        val scene = window.draw(pixelWidth / scale, pixelHeight / scale, scale)
        // What the frame's models and coroutines did to the focused field reaches the keyboard.
        if (textInput) mirror.sync()
        placeTextarea()
        semantics.afterFrame()
        syncHistory()
        placeBehind()
        batcher.batch(scene, scale, pixelWidth, pixelHeight, frame)
        if (gpuRenderer != null) {
            gpuRenderer.render(frame, jsCurrentView(surface!!), clear)
            return
        }
        if (gl != null) {
            // Nothing to draw into while the context is lost; the window's state moved on above.
            if (gl.isLost) return
            val renderer = glRenderer ?: WebGlRenderer(gl, atlas, images).also { glRenderer = it }
            renderer.render(frame, null, clear)
            return
        }
        if (pixels.size != pixelWidth * pixelHeight) pixels = IntArray(pixelWidth * pixelHeight)
        pixels.fill(clearArgb)
        cpu.render(frame, pixels)
        // ImageData wants the bytes R, G, B, A, straight; the frame is opaque but for its holes.
        for (i in pixels.indices) {
            var p = pixels[i]
            if (p ushr 24 != 0xFF && p != 0) p = straight(p)
            pixels[i] = (p and 0xFF00FF00.toInt()) or ((p shr 16) and 0xFF) or ((p and 0xFF) shl 16)
        }
        jsPutPixels(surface!!, clampedBytes(pixels), pixelWidth, pixelHeight)
    }

    // The colour of a premultiplied pixel that one can see through.
    private fun straight(p: Int): Int {
        val alpha = p ushr 24
        if (alpha == 0) return 0
        fun part(shift: Int) = minOf(255, (((p ushr shift) and 0xFF) * 255 + alpha / 2) / alpha) shl shift
        return (alpha shl 24) or part(16) or part(8) or part(0)
    }

    /** Puts the textarea at the focused field's caret, where input methods show their candidates. */
    private fun placeTextarea() {
        if (!textInput) return
        val caret = window.imeCursorRect ?: return
        jsPlaceTextarea(canvas, textarea, caret.x.toDouble(), caret.y.toDouble(), caret.height.toDouble())
    }

    // -----------------------------------------------------------------------------------------
    // Pointers
    // -----------------------------------------------------------------------------------------

    private var lastClickAt = 0.0
    private var lastClickX = 0f
    private var lastClickY = 0f
    private var lastClickButton = -1
    private var clickCount = 0

    /** kpui's ids of the fingers on the canvas, by the browser's pointer id: small, reused numbers. */
    private val fingers = HashMap<Int, Int>()

    private fun pointer(kind: Int, touch: Boolean, id: Int, x: Double, y: Double, button: Int, mods: Int, time: Double) {
        if (closed) return
        pointerEvent(kind, touch, id, x, y, button, mods, time)
        // A press or a tap moved the caret or the focus: the keyboard hears of it before the
        // frame. A pointer that only moves waits for that.
        if (kind != POINTER_MOVE) mirrorField()
    }

    private fun pointerEvent(kind: Int, touch: Boolean, id: Int, x: Double, y: Double, button: Int, mods: Int, time: Double) {
        val px = x.toFloat()
        val py = y.toFloat()
        if (touch) return touch(kind, id, px, py, time)
        val modifiers = modifiers(mods)
        when (kind) {
            POINTER_MOVE -> window.mouseMove(px, py, modifiers)
            POINTER_LEAVE -> window.mouseExit()
            POINTER_DOWN, POINTER_UP -> {
                // The back button goes back on its release, as in browsers.
                if (button == 3) {
                    if (kind == POINTER_UP) window.back()
                    return
                }
                val mouseButton = when (button) {
                    0 -> MouseButton.Left
                    1 -> MouseButton.Middle
                    2 -> MouseButton.Right
                    else -> return
                }
                if (kind == POINTER_DOWN) {
                    focusInput()
                    // Pointer events carry no click count; a press soon after one nearby counts on.
                    val near = abs(px - lastClickX) < 4f && abs(py - lastClickY) < 4f
                    clickCount = if (near && button == lastClickButton && time - lastClickAt < 500.0) clickCount + 1 else 1
                    lastClickAt = time
                    lastClickX = px
                    lastClickY = py
                    lastClickButton = button
                    window.mouseDown(px, py, mouseButton, modifiers, clickCount)
                } else {
                    window.mouseUp(px, py, mouseButton, modifiers, clickCount)
                }
            }
            POINTER_CANCEL -> {
                window.cancelPress()
                window.mouseExit()
            }
        }
    }

    // The gestures are told apart in common code (Window.touchDown, roadmap I4), as on Android
    // and with SDL; this only numbers the fingers. A browser's pointer ids grow with every touch.
    private fun filesDropped(x: Double, y: Double, mods: Int, transfer: JsAny) {
        droppedFiles(transfer) { files ->
            if (!closed) window.dropFiles(x.toFloat(), y.toFloat(), emptyList(), modifiers(mods), files)
        }
    }

    private fun touch(kind: Int, pointerId: Int, x: Float, y: Float, time: Double) {
        val millis = time.toLong()
        when (kind) {
            POINTER_DOWN -> {
                // A browser opens the keyboard for every tap while a text field of the page has
                // the focus, wherever the tap is. So a finger gives the textarea the focus only
                // through the field it taps (setTextInputActive), and takes it away while no
                // keyboard is open, as after a field that had the focus when the page opened.
                if (fingers.isEmpty() && !keyboard.isOpen && jsNow() - keyboardAsked > KEYBOARD_OPENS) jsFocus(canvas)
                var id = 0
                while (fingers.containsValue(id)) id++
                fingers[pointerId] = id
                window.touchDown(id, x, y, millis)
            }
            POINTER_MOVE -> fingers[pointerId]?.let { window.touchMove(it, x, y, millis) }
            POINTER_UP -> fingers.remove(pointerId)?.let { window.touchUp(it, x, y, millis) }
            POINTER_CANCEL -> if (fingers.remove(pointerId) != null) {
                // The browser took the touch (a gesture of its own, the page lost the pointer):
                // the whole gesture ends, as a system's cancel does on Android.
                fingers.clear()
                window.touchCancel()
            }
        }
    }

    private fun wheel(x: Double, y: Double, dx: Double, dy: Double, mode: Int, mods: Int): Boolean {
        if (closed) return false
        // Pixels, lines or pages, as the browser counts; a line is a notch, as on the desktop.
        val unit = when (mode) {
            0 -> 1f
            1 -> WHEEL_STEP / 3f
            else -> jsClientHeight(canvas).toFloat()
        }
        val modifiers = modifiers(mods)
        val deltaX = dx.toFloat() * unit
        val deltaY = dy.toFloat() * unit
        return if (modifiers.shift && deltaX == 0f) {
            window.scroll(x.toFloat(), y.toFloat(), deltaY, 0f, modifiers)
        } else {
            window.scroll(x.toFloat(), y.toFloat(), deltaX, deltaY, modifiers)
        }
    }

    /** Keys go to the textarea while a field takes text, to the canvas otherwise. */
    private fun focusInput() = jsFocus(if (textInput) textarea else canvas)

    // -----------------------------------------------------------------------------------------
    // Keys and text
    // -----------------------------------------------------------------------------------------

    /** Returns whether the browser should not act on the key itself. */
    private fun key(down: Boolean, code: String, key: String, mods: Int, repeat: Boolean): Boolean {
        if (closed) return false
        val name = keyName(code, key) ?: return false
        val modifiers = modifiers(mods)
        if (!down) return window.keyUp(name, modifiers).also { mirrorField() }
        // A keyboard with keys, after a finger took the focus from the textarea: what it types goes there.
        if (textInput && !jsHasFocus(textarea)) focusTextarea()
        // A paste shortcut whose event never came (nothing to paste) is not waiting any more.
        pendingPaste = null
        // Pasting waits for the paste event, which carries what is pasted.
        if (name == "v" && modifiers.primary && !modifiers.alt) {
            pendingPaste = modifiers
            return false
        }
        val field = window.focused
        val handled = window.keyDown(name, modifiers, repeat, typedBy(key, modifiers))
        // Done on a phone's keyboard ends the typing, as on Android (`KpuiInputConnection`),
        // unless it went on to another field. Prose and code have a line break there instead.
        if (name == "enter" && keyboard.isOpen && window.focused == field) {
            val kind = window.focusedTextKind
            if (kind == TextKind.Line || kind == TextKind.Password) leaveField()
        }
        // What the key did to the field (Backspace, an arrow) is in the textarea before the
        // keyboard's next step, which builds on it.
        mirrorField()
        // A character typed without a shortcut modifier must reach the textarea as text.
        val typesText = name.length == 1 && !modifiers.control && !modifiers.meta
        return handled && !typesText
    }

    /** Brings the textarea up to the focused field after an event that may have changed it. */
    private fun mirrorField() {
        if (textInput && !closed) mirror.sync()
    }

    // The textarea's own events, while a field takes text: the mirror works out what the
    // keyboard did and does it to the field.

    private fun input() {
        if (textInput && !closed) mirror.input()
    }

    private fun composition(step: Int, data: String) {
        if (!textInput || closed) return
        when (step) {
            COMPOSITION_START -> mirror.compositionStart(data)
            COMPOSITION_UPDATE -> mirror.compositionUpdate(data)
            else -> mirror.compositionEnd(data)
        }
    }

    private fun selection() {
        if (textInput && !closed) mirror.selectionChanged()
    }

    private fun paste(text: String) {
        if (closed) return
        clipboard = text
        val modifiers = pendingPaste
        pendingPaste = null
        // From the keyboard the shortcut does it, as elsewhere; from the browser's menu as typing.
        if (modifiers == null || !window.keyDown("v", modifiers)) window.textInput(text)
        mirrorField()
    }

    companion object {
        /**
         * Opens a window in the `<canvas>` with the id [canvasId], showing the view [root]
         * creates, with text in [fonts]. [background] is what shows behind a transparent root.
         *
         * Draws with WebGPU where the browser has it, else with WebGL 2, else on the CPU.
         * [renderer] is where that order starts, to leave out what comes before it; without one,
         * `?webgl` or `?cpu` in the page's address says so.
         */
        @OptIn(ExperimentalKpuiApi::class)
        suspend fun open(
            canvasId: String,
            fonts: WebFonts,
            background: Color = Color.White,
            renderer: BrowserRenderer? = null,
            root: () -> View,
        ): BrowserWindow {
            val canvas = jsElement(canvasId) ?: error("No <canvas id=\"$canvasId\"> in the page")
            if (WebImageDecoder.decode == null) WebImageDecoder.decode = ::decodePngImage
            val first = renderer ?: when {
                jsAsked("cpu") -> BrowserRenderer.Cpu
                jsAsked("webgl") -> BrowserRenderer.WebGl
                else -> BrowserRenderer.WebGpu
            }
            val gpu = if (first == BrowserRenderer.WebGpu) WebGpuContext.create() else null
            // A canvas has one kind of context for good: its WebGL one is asked for only once
            // WebGPU is out, and the 2D one only when that answered null.
            val gl = if (gpu == null && first != BrowserRenderer.Cpu) WebGlContext.of(canvas) else null
            return BrowserWindow(canvas, fonts, background, gpu, gl, root())
        }

        /** Logical pixels scrolled per wheel notch, as on the JVM. */
        private const val WHEEL_STEP = 48f

        internal const val POINTER_DOWN = 0
        internal const val POINTER_MOVE = 1
        internal const val POINTER_UP = 2
        internal const val POINTER_CANCEL = 3
        internal const val POINTER_LEAVE = 4

        /** How long a phone may take to open its keyboard, in milliseconds. */
        private const val KEYBOARD_OPENS = 1000.0

        private const val COMPOSITION_START = 0
        private const val COMPOSITION_UPDATE = 1

        /**
         * Tells the keyboard what the field holds, through the attributes Chrome and Safari
         * turn into its settings, as `KpuiInputConnection` does on Android: words of a line and
         * of prose are corrected, sentences of prose start with a capital, code is left alone
         * but still gets suggestions, and for a password the suggestions go too
         * (`autocomplete="off"` is what Chrome on Android makes "no suggestions" of, so the
         * others must not carry it).
         */
        private fun describe(area: JsAny, kind: TextKind?) {
            val secret = kind == TextKind.Password || kind == null
            jsDescribeTextarea(
                area,
                suggest = !secret,
                correct = kind == TextKind.Line || kind == TextKind.Prose,
                capitals = if (kind == TextKind.Prose) "sentences" else "off",
                enter = if (kind == TextKind.Prose || kind == TextKind.Code) "enter" else "done",
            )
        }

        private fun modifiers(mods: Int) = Modifiers(
            control = mods and 1 != 0,
            shift = mods and 2 != 0,
            alt = mods and 4 != 0,
            meta = mods and 8 != 0,
        )

        private fun cssCursor(cursor: Cursor): String = when (cursor) {
            Cursor.Default -> "default"
            Cursor.Pointer -> "pointer"
            Cursor.Text -> "text"
            Cursor.Grab -> "grab"
            Cursor.Grabbing -> "grabbing"
            Cursor.ResizeHorizontal -> "ew-resize"
            Cursor.ResizeVertical -> "ns-resize"
            Cursor.NotAllowed -> "not-allowed"
        }
    }
}

/**
 * kpui's name for a key, the one the JVM host gives it, from the browser's [code] (where the key
 * is) and [key] (what it types in the current layout); null for modifier keys and keys kpui has
 * no name for. Letters are named by what the layout types, so a shortcut follows the letter on the
 * key, as on the desktop; digits by their key, so Shift+1 is still "1".
 */
internal fun keyName(code: String, key: String): String? = when (key) {
    "Enter" -> "enter"
    "Escape" -> "escape"
    "Backspace" -> "backspace"
    "Delete" -> "delete"
    "Tab" -> "tab"
    " " -> "space"
    "ArrowLeft" -> "left"
    "ArrowRight" -> "right"
    "ArrowUp" -> "up"
    "ArrowDown" -> "down"
    "Home" -> "home"
    "End" -> "end"
    "PageUp" -> "pageup"
    "PageDown" -> "pagedown"
    "Insert" -> "insert"
    else -> when {
        key.length in 2..3 && key[0] == 'F' && key.substring(1).toIntOrNull() in 1..12 -> "f${key.substring(1)}"
        code.startsWith("Digit") && code.length == 6 -> code.substring(5)
        code.startsWith("Numpad") && code.length == 7 && code[6].isDigit() -> code.substring(6)
        key.length == 1 || (key.length == 2 && key[0].isHighSurrogate()) -> key.lowercase()
        else -> null
    }
}

/** What a key types whose event says [key]; null for a named key and for a shortcut. AltGr, which types, counts as Ctrl+Alt on Windows. */
internal fun typedBy(key: String, modifiers: Modifiers): String? {
    val oneCharacter = key.length == 1 || (key.length == 2 && key[0].isHighSurrogate())
    val shortcut = (modifiers.control || modifiers.meta) && !(modifiers.control && modifiers.alt)
    return if (oneCharacter && !shortcut) key else null
}

/** [decodePng] as `decodeImage` wants it: RGBA bytes, premultiplied. */
internal fun decodePngImage(bytes: ByteArray): Image {
    val pixels = decodePng(bytes) ?: throw IllegalArgumentException("Not a PNG image (only PNG, JPEG and WebP are decoded in the browser so far)")
    val out = ByteArray(pixels.argb.size * 4)
    for (i in pixels.argb.indices) {
        val p = pixels.argb[i]
        out[4 * i] = (p shr 16).toByte()
        out[4 * i + 1] = (p shr 8).toByte()
        out[4 * i + 2] = p.toByte()
        out[4 * i + 3] = (p ushr 24).toByte()
    }
    return Image(pixels.width, pixels.height, out)
}

// ---------------------------------------------------------------------------------------------
// The page
// ---------------------------------------------------------------------------------------------

private fun jsElement(id: String): JsAny? = js("document.getElementById(id)")

/** Whether the page's address has `?name`: `?cpu` draws on the CPU and `?webgl` with WebGL, to compare. */
private fun jsAsked(name: String): Boolean = js("new URLSearchParams(location.search).has(name)")

private fun jsConfigureCanvas(canvas: JsAny, device: JsAny, format: String, alphaMode: String): JsAny = js(
    """(() => {
        const context = canvas.getContext('webgpu');
        context.configure({ device, format, alphaMode });
        return context;
    })()""",
)

/**
 * The box behind the canvas for the elements of platform views: before the canvas in the page, which
 * is positioned so that it is painted after them.
 */
private fun jsLayerBehind(canvas: JsAny): JsAny = js(
    """(() => {
        const layer = document.createElement('div');
        layer.setAttribute('data-kpui-behind', '');
        // Screen readers read of kpui's elements what is there (the semantics layer).
        layer.setAttribute('aria-hidden', 'true');
        Object.assign(layer.style, { position: 'absolute', overflow: 'hidden', pointerEvents: 'none' });
        if (getComputedStyle(canvas).position === 'static') canvas.style.position = 'relative';
        canvas.style.background = 'transparent';
        canvas.parentElement.insertBefore(layer, canvas);
        return layer;
    })()""",
)

/** Puts the box where the canvas is, with its corners. */
private fun jsPlaceBehind(canvas: JsAny, layer: JsAny) {
    js(
        """{
            const s = layer.style;
            const put = (name, value) => { if (s[name] !== value) s[name] = value; };
            put('left', (canvas.offsetLeft + canvas.clientLeft) + 'px');
            put('top', (canvas.offsetTop + canvas.clientTop) + 'px');
            put('width', canvas.clientWidth + 'px');
            put('height', canvas.clientHeight + 'px');
            put('borderRadius', getComputedStyle(canvas).borderRadius);
        }""",
    )
}

private fun jsAddBehind(layer: JsAny, element: JsAny) {
    js(
        """{
            Object.assign(element.style, { position: 'absolute', margin: '0', visibility: 'hidden', maxWidth: 'none', maxHeight: 'none' });
            layer.appendChild(element);
        }""",
    )
}

// Hidden, not taken out: a video goes on where it is.
private fun jsHideBehind(element: JsAny) { js("{ if (element.style.visibility !== 'hidden') element.style.visibility = 'hidden'; }") }

private fun jsShowBehind(
    element: JsAny, x: Float, y: Float, width: Float, height: Float,
    top: Float, right: Float, bottom: Float, left: Float,
) {
    js(
        """{
            const s = element.style;
            const put = (name, value) => { if (s[name] !== value) s[name] = value; };
            put('left', x + 'px');
            put('top', y + 'px');
            put('width', width + 'px');
            put('height', height + 'px');
            put('clipPath', top || right || bottom || left ? 'inset(' + top + 'px ' + right + 'px ' + bottom + 'px ' + left + 'px)' : '');
            put('visibility', 'visible');
        }""",
    )
}

private fun jsRemove(element: JsAny) { js("element.remove()") }

private fun jsContext2d(canvas: JsAny): JsAny = js("canvas.getContext('2d')")

private fun jsCurrentView(context: JsAny): JsAny = js("context.getCurrentTexture().createView()")

private fun jsPutPixels(context: JsAny, bytes: JsAny, width: Int, height: Int) {
    js("context.putImageData(new ImageData(bytes, width, height), 0, 0)")
}

private fun jsPixelRatio(): Double = js("window.devicePixelRatio || 1")

private fun jsClientWidth(canvas: JsAny): Double = js("canvas.clientWidth")

private fun jsClientHeight(canvas: JsAny): Double = js("canvas.clientHeight")

private fun jsResize(canvas: JsAny, width: Int, height: Int) {
    js("if (canvas.width !== width || canvas.height !== height) { canvas.width = width; canvas.height = height; }")
}

private fun jsAnimationFrame(callback: () -> Unit) { js("requestAnimationFrame(() => callback())") }

private fun jsTimeout(millis: Int, callback: () -> Unit) { js("setTimeout(() => callback(), millis)") }

private fun jsPushHistory() { js("history.pushState({ kpui: true }, '')") }

private fun jsHistoryBack() { js("history.back()") }

private fun jsHistoryIsOurs(): Boolean = js("!!(history.state && history.state.kpui)")

// The listener is kept on the canvas, so that the same one can be taken off again.
private fun jsWatchHistory(canvas: JsAny, onBack: () -> Unit) {
    js("{ if (canvas.kpuiPopState) window.removeEventListener('popstate', canvas.kpuiPopState); canvas.kpuiPopState = () => onBack(); window.addEventListener('popstate', canvas.kpuiPopState); }")
}

private fun jsUnwatchHistory(canvas: JsAny) {
    js("{ if (canvas.kpuiPopState) { window.removeEventListener('popstate', canvas.kpuiPopState); canvas.kpuiPopState = null; } }")
}

private fun jsSetCursor(canvas: JsAny, cursor: String) { js("canvas.style.cursor = cursor") }

private fun jsKeepScreenOn(canvas: JsAny, on: Boolean) {
    js(
        """{
        const s = canvas.kpuiWake || (canvas.kpuiWake = { on: false, lock: null, asking: false });
        s.on = on;
        const take = () => {
            if (!s.on || s.lock || s.asking || !navigator.wakeLock || document.visibilityState !== 'visible') return;
            s.asking = true;
            navigator.wakeLock.request('screen').then(lock => {
                s.asking = false;
                if (!s.on) { lock.release(); return; }
                s.lock = lock;
                lock.addEventListener('release', () => { s.lock = null; });
            }).catch(() => { s.asking = false; });
        };
        if (!s.listening) { s.listening = true; document.addEventListener('visibilitychange', take); }
        if (on) take(); else if (s.lock) { s.lock.release(); s.lock = null; }
    }""",
    )
}

private fun jsFocus(element: JsAny) { js("element.focus({ preventScroll: true })") }

private fun jsHasFocus(element: JsAny): Boolean = js("document.activeElement === element")

private fun jsNow(): Double = js("performance.now()")

private fun jsPrefersDark(): Boolean = js("window.matchMedia('(prefers-color-scheme: dark)').matches")

private fun jsPrefersReducedMotion(): Boolean = js("window.matchMedia('(prefers-reduced-motion: reduce)').matches")

/** `prefers-reduced-motion` asks for less motion, not for none: popups still fade. */
private fun motionPreference(reduced: Boolean): MotionPreference =
    if (reduced) MotionPreference.Reduced else MotionPreference.Full

private fun jsWriteClipboard(text: String) {
    js("if (navigator.clipboard) navigator.clipboard.writeText(text).catch(() => {})")
}

/**
 * The hidden textarea that takes text for the canvas: next to it in the page, transparent and
 * as small as a caret, so that input methods and phones treat it as the field being typed in.
 */
private fun jsTextarea(canvas: JsAny): JsAny = js(
    """(() => {
        const parent = canvas.parentElement;
        if (getComputedStyle(parent).position === 'static') parent.style.position = 'relative';
        const area = document.createElement('textarea');
        area.setAttribute('autocomplete', 'off');
        area.setAttribute('autocorrect', 'off');
        area.setAttribute('autocapitalize', 'off');
        area.setAttribute('spellcheck', 'false');
        area.setAttribute('aria-hidden', 'true');
        Object.assign(area.style, {
            position: 'absolute', left: '0px', top: '0px', width: '1px', height: '1em',
            padding: '0', border: '0', margin: '0', outline: 'none', resize: 'none', overflow: 'hidden',
            opacity: '0', color: 'transparent', background: 'transparent', caretColor: 'transparent',
            whiteSpace: 'pre', zIndex: '-1',
        });
        parent.appendChild(area);
        if (!canvas.hasAttribute('tabindex')) canvas.tabIndex = 0;
        canvas.style.outline = 'none';
        // The page scrolls and zooms nothing over the canvas: touches are kpui's.
        canvas.style.touchAction = 'none';
        return area;
    })()""",
)

private fun jsPlaceTextarea(canvas: JsAny, area: JsAny, x: Double, y: Double, height: Double) {
    js(
        """{
            // Kept inside the canvas: a browser scrolls a focused field into view as it is typed in.
            area.style.left = (canvas.offsetLeft + Math.max(0, Math.min(x, canvas.clientWidth - 1))) + 'px';
            area.style.top = (canvas.offsetTop + Math.max(0, Math.min(y, canvas.clientHeight - height))) + 'px';
            area.style.height = height + 'px';
            area.style.fontSize = height + 'px';
        }""",
    )
}

/** Ends what the input method composes: a field that loses the focus keeps it as text, and forgets it. */
private fun jsRestartTextarea(area: JsAny) {
    js("{ if (document.activeElement === area) { area.blur(); area.focus({ preventScroll: true }); } }")
}

private fun jsValue(area: JsAny): String = js("area.value")

private fun jsSelectionStart(area: JsAny): Int = js("area.selectionStart")

private fun jsSelectionEnd(area: JsAny): Int = js("area.selectionEnd")

private fun jsWrite(area: JsAny, value: String, start: Int, end: Int) {
    js("{ area.value = value; area.setSelectionRange(start, end); }")
}

private fun jsSelect(area: JsAny, start: Int, end: Int) { js("area.setSelectionRange(start, end)") }

private fun jsDescribeTextarea(area: JsAny, suggest: Boolean, correct: Boolean, capitals: String, enter: String) {
    js(
        """{
            if (suggest) area.removeAttribute('autocomplete'); else area.setAttribute('autocomplete', 'off');
            area.setAttribute('autocorrect', correct ? 'on' : 'off');
            area.setAttribute('autocapitalize', capitals);
            area.setAttribute('enterkeyhint', enter);
        }""",
    )
}

private fun jsDetach(canvas: JsAny, area: JsAny) {
    js("{ if (canvas.kpuiDetach) canvas.kpuiDetach(); area.remove(); }")
}

/**
 * Listens to the canvas, the textarea and the page and hands what happens to Kotlin as plain
 * numbers and strings. Modifiers are bits: 1 Control, 2 Shift, 4 Alt, 8 Meta.
 */
private fun jsAttach(
    canvas: JsAny,
    area: JsAny,
    onPointer: (Int, Boolean, Int, Double, Double, Int, Int, Double) -> Unit,
    onWheel: (Double, Double, Double, Double, Int, Int) -> Boolean,
    onKey: (Boolean, String, String, Int, Boolean) -> Boolean,
    onInput: () -> Unit,
    onComposition: (Int, String) -> Unit,
    onSelection: () -> Unit,
    onPaste: (String) -> Unit,
    onFilesOver: (Double, Double) -> Boolean,
    onFilesGone: () -> Unit,
    onFilesDropped: (Double, Double, Int, JsAny) -> Unit,
    onResize: () -> Unit,
    onTheme: (Boolean) -> Unit,
    onReducedMotion: (Boolean) -> Unit,
    onActive: (Boolean) -> Unit,
    onViewport: (Double, Double) -> Unit,
) {
    js(
        """{
        const mods = e => (e.ctrlKey ? 1 : 0) | (e.shiftKey ? 2 : 0) | (e.altKey ? 4 : 0) | (e.metaKey ? 8 : 0);
        const listeners = [];
        const listen = (target, type, handler, options) => {
            target.addEventListener(type, handler, options);
            listeners.push(() => target.removeEventListener(type, handler, options));
        };
        const position = e => { const r = canvas.getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; };
        const pointer = (kind, e) => {
            const [x, y] = position(e);
            onPointer(kind, e.pointerType === 'touch', e.pointerId, x, y, e.button, mods(e), e.timeStamp);
        };
        listen(canvas, 'pointerdown', e => {
            // The canvas keeps the pointer while it is down, as a window does outside its edges.
            // Firefox throws for a pointer that is no longer active (released before this ran,
            // or an event a script made); the press still counts, only without the capture.
            try { canvas.setPointerCapture(e.pointerId); } catch (error) {}
            pointer(0, e);
            e.preventDefault();
        });
        listen(canvas, 'pointermove', e => {
            const events = e.getCoalescedEvents ? e.getCoalescedEvents() : [];
            if (e.pointerType === 'touch' && events.length > 1) for (const c of events) pointer(1, c); else pointer(1, e);
        });
        listen(canvas, 'pointerup', e => pointer(2, e));
        listen(canvas, 'pointercancel', e => pointer(3, e));
        listen(canvas, 'pointerleave', e => { if (e.pointerType !== 'touch') pointer(4, e); });
        listen(canvas, 'contextmenu', e => e.preventDefault());
        listen(canvas, 'wheel', e => {
            const [x, y] = position(e);
            if (onWheel(x, y, e.deltaX, e.deltaY, e.deltaMode, mods(e))) e.preventDefault();
        }, { passive: false });
        const key = down => e => {
            // While an input method composes, its keys are its own.
            if (e.isComposing || e.keyCode === 229) return;
            if (onKey(down, e.code, e.key, mods(e), e.repeat)) e.preventDefault();
        };
        for (const target of [canvas, area]) {
            listen(target, 'keydown', key(true));
            listen(target, 'keyup', key(false));
        }
        // The textarea holds the focused field's text, and what a keyboard does to it is read
        // from it (TextMirror): the events only say that something happened, and what is composed.
        listen(area, 'input', () => onInput());
        listen(area, 'compositionstart', e => onComposition(0, e.data || ''));
        listen(area, 'compositionupdate', e => onComposition(1, e.data || ''));
        listen(area, 'compositionend', e => onComposition(2, e.data || ''));
        // A keyboard that moves the caret (a swipe along the space bar) only selects. Browsers
        // say so at the textarea or at the document, depending on their age.
        const selection = () => { if (document.activeElement === area) onSelection(); };
        listen(area, 'selectionchange', selection);
        listen(document, 'selectionchange', selection);
        const paste = e => {
            const text = e.clipboardData ? e.clipboardData.getData('text/plain') : '';
            e.preventDefault();
            if (text) onPaste(text);
        };
        listen(area, 'paste', paste);
        listen(canvas, 'paste', paste);
        // Files dragged over the page from another program. Always taken from the browser, which
        // would leave the page and show the file; the pointer says whether an element wants them.
        const hasFiles = e => e.dataTransfer && e.dataTransfer.types.includes('Files');
        for (const type of ['dragenter', 'dragover']) listen(canvas, type, e => {
            if (!hasFiles(e)) return;
            const [x, y] = position(e);
            e.dataTransfer.dropEffect = onFilesOver(x, y) ? 'copy' : 'none';
            e.preventDefault();
        });
        listen(canvas, 'dragleave', () => onFilesGone());
        listen(canvas, 'drop', e => {
            if (!hasFiles(e)) return;
            const [x, y] = position(e);
            e.preventDefault();
            onFilesDropped(x, y, mods(e), e.dataTransfer);
        });
        const observer = new ResizeObserver(() => onResize());
        observer.observe(canvas);
        listeners.push(() => observer.disconnect());
        const dark = window.matchMedia('(prefers-color-scheme: dark)');
        listen(dark, 'change', e => onTheme(e.matches));
        const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');
        listen(reduced, 'change', e => onReducedMotion(e.matches));
        // The page has the keyboard or not, whichever of its elements has the focus. Only the
        // events count: a page that was never in front (a test's, a tab opened behind) hears
        // none and stays as it is.
        listen(window, 'focus', () => onActive(true));
        listen(window, 'blur', () => onActive(false));
        // A phone's keyboard makes the part of the page that can be seen lower. A computer's
        // window that is made higher is no keyboard that closed. Zoomed in with two fingers,
        // the page shows less of itself, which the scale takes out again.
        const view = window.visualViewport;
        if (view) {
            const seen = () => {
                if (window.matchMedia('(pointer: coarse)').matches) onViewport(view.width * view.scale, view.height * view.scale);
            };
            listen(view, 'resize', seen);
            seen();
        }
        // A new devicePixelRatio (zoom, another screen) changes the canvas's pixels, not its size.
        let ratio = null;
        const watchRatio = () => {
            if (ratio) ratio.removeEventListener('change', watchRatio);
            ratio = window.matchMedia('(resolution: ' + window.devicePixelRatio + 'dppx)');
            ratio.addEventListener('change', watchRatio);
            onResize();
        };
        watchRatio();
        listeners.push(() => ratio.removeEventListener('change', watchRatio));
        canvas.kpuiDetach = () => { for (const remove of listeners) remove(); delete canvas.kpuiDetach; };
    }""",
    )
}
