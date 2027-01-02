package dev.kpui.native

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.Edges
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Haptic
import dev.kpui.Modifiers
import dev.kpui.MouseButton
import dev.kpui.PickFilesAnswer
import dev.kpui.PickFilesRequest
import dev.kpui.PickedFile
import dev.kpui.PlatformRequest
import dev.kpui.Rect
import dev.kpui.SystemAppearance
import dev.kpui.TextKind
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.filterNameOf
import dev.kpui.knownExtensionsOf
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import dev.kpui.native.sdl.*
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.cinterop.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * A window of the native desktop: an SDL3 window driving a platform-independent [Window], as
 * `DesktopWindow` does with AWT on the JVM. Open one with [ApplicationScope.window].
 *
 * Frames are drawn with WebGPU ([WgpuRenderer]) into a surface on the window's Wayland surface
 * or X11 window, and on Linux machines without a usable Vulkan with OpenGL ES 3.0. Where there is
 * neither, with SDL's offscreen driver (tests), or with `KPUI_RENDERER=cpu`, they are drawn on the
 * CPU with the pipelines' reference ([CpuRenderer]) and shown as one texture through SDL's
 * renderer, which is far slower. `KPUI_RENDERER=gles` asks for OpenGL ES.
 *
 * Sizes and positions given to the [Window] are logical pixels: SDL's window coordinates times
 * the window's pixel density, divided by the scale of its display. Where the density is the
 * scale (Wayland, macOS) the coordinates are logical already; on X11 they are pixels.
 */
class SdlWindow internal constructor(
    private val loop: EventLoop,
    /** The window's title, which a screen reader reads for it. */
    internal val title: String,
    width: Int,
    height: Int,
    resizable: Boolean,
    private val background: Color,
    root: View,
    private val role: SurfaceRole? = null,
) : WindowHost {
    override val textSystem = NativeTextSystem()
    override val hasDepthBuffer: Boolean get() = true

    /** The platform-independent window; it receives this window's input. */
    val window: Window

    internal val sdl: CPointer<cnames.structs.SDL_Window>

    /** The window's place in the desktop, for one that is a layer of it; null for an ordinary window. */
    private val layer: LayerSurface?
    private val wait: FrameWait
    internal val id: UInt

    /** The GPU's way to the window, or null where frames are drawn on the CPU. */
    private val gpu: WindowSurface?

    /** SDL's renderer, which shows the CPU's frames; null when the GPU draws. */
    private val renderer: CPointer<cnames.structs.SDL_Renderer>?

    /** What the window is filled with before a frame: [background], premultiplied, 0 to 1. */
    private val clear = floatArrayOf(
        background.red / 255f * background.alpha / 255f, background.green / 255f * background.alpha / 255f,
        background.blue / 255f * background.alpha / 255f, background.alpha / 255f,
    )

    /** Whether the frames are drawn by the GPU, not on the CPU. */
    val drawsWithGpu: Boolean get() = gpu != null

    private var texture: CPointer<SDL_Texture>? = null
    private var textureWidth = 0
    private var textureHeight = 0
    private var pixels = IntArray(0)

    private val atlas = GlyphAtlas(FreeTypeGlyphRasterizer(), paths = FreeTypePathRasterizer())
    private val images = ImageStore { it.platformImage as? ByteArray }
    private val batcher = SceneBatcher(atlas, images)
    private val cpu by lazy { CpuRenderer(atlas, images) }
    private val frame = GpuFrame()

    /** Whether a frame was asked for and not drawn yet. Set from any thread. */
    @Volatile
    internal var frameRequested = true
        private set

    /** When [requestFrameAfter] wants the next frame, in [nowMillis]; `Long.MAX_VALUE` if it does not. */
    internal val deadline: Long get() = times.next

    private val times = FrameTimes()

    private var closed = false
    private var textInput = false

    /** The kind of text SDL's text input was started for, while it is on; the keyboard is told again when it changes. */
    private var textKind: TextKind? = null

    /** Called once the window is closed, by [close] or by the desktop, as when a [layer][LayerOptions]'s screen was unplugged. */
    var onClosed: (() -> Unit)? = null

    /**
     * Called when Control, Shift, Alt or Super went down or up, with those held now. They reach no
     * element by themselves; this is for what lasts as long as one is held, as a window switcher.
     */
    var onModifiers: ((Modifiers) -> Unit)? = null

    /** The modifier keys held now, as far as the desktop told this program. */
    val heldModifiers: Modifiers get() = modifiers()

    /** The focused field's caret as SDL was last told, for input methods' candidate windows. */
    private var inputArea: dev.kpui.Rect? = null

    /** What the display cuts out of the window; null where nobody tells, and for a layer, which no protocol tells yet. */
    private val cutouts: WindowCutouts?

    /** What tells screen readers about the window; null where AccessKit's library is missing. */
    internal val accessibility: WindowAccessibility?

    init {
        val drawn = openDrawnWindow(atlas, images, transparent = background.alpha < 255, paced = pacesFrames()) { openGl ->
            if (role == null) {
                var flags = SDL_WINDOW_HIDDEN or SDL_WINDOW_HIGH_PIXEL_DENSITY
                if (resizable) flags = flags or SDL_WINDOW_RESIZABLE
                if (openGl) flags = flags or SDL_WINDOW_OPENGL
                // OpenGL gets its picture's alpha channel from the window, WebGPU from its surface.
                if (openGl && background.alpha < 255) flags = flags or SDL_WINDOW_TRANSPARENT
                SDL_CreateWindow(title, width, height, flags)
            } else {
                createBareWindow(title, width, height, openGl)
            }
        } ?: error("SDL could not open a window: ${sdlError()}")
        sdl = drawn.window
        gpu = drawn.surface
        // Shown first: SDL commits an empty surface to show it, which would take a layer down again.
        if (role != null) SDL_ShowWindow(sdl)
        layer = role?.let {
            it.take(sdl) ?: run {
                gpu?.close()
                SDL_DestroyWindow(sdl)
                error(it.refused)
            }
        }
        wait = FrameWait(framePacing(sdl))
        layer?.let { it.takeResize(); SDL_SetWindowSize(sdl, it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) }
        // SDL counts the size in the screen's coordinates, which on X11 are pixels; a window of
        // 960 logical pixels on a screen scaled by 2 is 1920 of them there.
        val factor = SDL_GetWindowDisplayScale(sdl).takeIf { it > 0f }?.div(density()) ?: 1f
        if (layer == null && abs(factor - 1f) > 0.01f) {
            SDL_SetWindowSize(sdl, (width * factor).roundToInt(), (height * factor).roundToInt())
            SDL_SetWindowPosition(sdl, SDL_WINDOWPOS_CENTERED.toInt(), SDL_WINDOWPOS_CENTERED.toInt())
        }
        renderer = if (gpu != null) {
            null
        } else {
            val made = SDL_CreateRenderer(sdl, null) ?: error("SDL could not make a renderer: ${sdlError()}")
            // Presenting waits for the screen, which paces drawing while something animates.
            SDL_SetRenderVSync(made, if (pacesFrames()) 0 else 1)
            made
        }
        id = SDL_GetWindowID(sdl)
        window = Window(this, root)
        loop.register(this)
        accessibility = windowAccessibility(this, loop.accessibilityType)
        // Shown before the first frame: on Wayland a surface takes no picture before it is a window.
        if (layer == null) SDL_ShowWindow(sdl)
        cutouts = if (layer == null) windowCutouts(sdl) else null
        drawIfWanted(nowMillis())
    }

    override fun closeWindow() = close()

    /** Closes the window, without asking its views; the application ends with its last one. */
    fun close() {
        if (closed) return
        closed = true
        loop.unregister(this)
        if (textInput) SDL_StopTextInput(sdl)
        accessibility?.close()
        window.dispose()
        cutouts?.close()
        if (safeAreaOwner === this) {
            safeAreaOwner = null
            SystemAppearance.safeArea = Edges.Zero
        }
        gpu?.close()
        texture?.let { SDL_DestroyTexture(it) }
        renderer?.let { SDL_DestroyRenderer(it) }
        wait.close()
        layer?.close()
        SDL_DestroyWindow(sdl)
        onClosed?.invoke()
    }

    // SDL leaves the surface without a role, which [role] gives it.
    private fun createBareWindow(title: String, width: Int, height: Int, openGl: Boolean): CPointer<cnames.structs.SDL_Window>? {
        val properties = SDL_CreateProperties()
        SDL_SetStringProperty(properties, SDL_PROP_WINDOW_CREATE_TITLE_STRING, title)
        SDL_SetNumberProperty(properties, SDL_PROP_WINDOW_CREATE_WIDTH_NUMBER, width.toLong())
        SDL_SetNumberProperty(properties, SDL_PROP_WINDOW_CREATE_HEIGHT_NUMBER, height.toLong())
        SDL_SetBooleanProperty(properties, SDL_PROP_WINDOW_CREATE_HIGH_PIXEL_DENSITY_BOOLEAN, true)
        SDL_SetBooleanProperty(properties, SDL_PROP_WINDOW_CREATE_TRANSPARENT_BOOLEAN, background.alpha < 255)
        SDL_SetBooleanProperty(properties, SDL_PROP_WINDOW_CREATE_OPENGL_BOOLEAN, openGl)
        SDL_SetBooleanProperty(properties, SDL_PROP_WINDOW_CREATE_WAYLAND_SURFACE_ROLE_CUSTOM_BOOLEAN, true)
        return SDL_CreateWindowWithProperties(properties).also { SDL_DestroyProperties(properties) }
    }

    /**
     * Asks the desktop for another size of a [layer][LayerOptions]; 0 is as wide or high as the
     * edges it is anchored to. The room it keeps free ([LayerOptions.reserve]) stays as it was,
     * so a bar can grow over the windows below it while a menu is open. Does nothing for an
     * ordinary window.
     */
    @ExperimentalKpuiApi
    fun resizeLayer(width: Int, height: Int) {
        val layer = layer ?: return
        layer.setSize(width, height)
        requestFrame()
    }

    /**
     * The part of a [layer][LayerOptions] that takes the pointer; what is outside [bounds] goes to
     * the windows below, and null takes all of it. With this a bar can always be as high as the
     * screen and open its menus without a new size, at which compositors tend to flicker. Does
     * nothing for an ordinary window.
     */
    @ExperimentalKpuiApi
    fun setLayerInput(bounds: Rect?) {
        val layer = layer ?: return
        layer.setInput(bounds)
        requestFrame()
    }

    /** Changes when a [layer][LayerOptions] gets the keyboard. Does nothing for an ordinary window. */
    @ExperimentalKpuiApi
    fun setLayerKeyboard(keyboard: LayerKeyboard) {
        val layer = layer ?: return
        layer.setKeyboard(keyboard)
        requestFrame()
    }

    /** Takes over the size the compositor gave the layer, and what is cut out of a window; the loop calls it after each turn's events. */
    internal fun followLayer() {
        if (cutouts?.takeChange() == true) requestFrame()
        val layer = layer ?: return
        if (layer.closed) return close()
        if (!layer.takeResize()) return
        wait.seen()
        SDL_SetWindowSize(sdl, layer.width.coerceAtLeast(1), layer.height.coerceAtLeast(1))
        requestFrame()
    }

    // -----------------------------------------------------------------------------------------
    // WindowHost
    // -----------------------------------------------------------------------------------------

    override fun requestFrame() {
        if (FrameLog.on && !frameRequested) FrameLog.note(nowMillis(), title, "ask")
        frameRequested = true
        if (!loop.isLoopThread) loop.wake()
    }

    override fun requestFrameAfter(delayMillis: Long) {
        val at = nowMillis() + delayMillis.coerceAtLeast(0)
        val first = times.ask(at)
        if (FrameLog.on) FrameLog.note(nowMillis(), title, if (first) "after $delayMillis" else "after $delayMillis, later than the one asked for")
        if (!loop.isLoopThread) loop.wake()
    }

    override fun performHaptic(kind: Haptic) = loop.performHaptic(kind)

    override fun setCursor(cursor: Cursor) {
        SDL_SetCursor(cursors.getOrPut(cursor) { SDL_CreateSystemCursor(systemCursor(cursor)) })
    }

    override fun setTextInputActive(active: Boolean) {
        if (active == textInput) return
        textInput = active
        inputArea = null
        if (active) startTextInput() else {
            textKind = null
            SDL_StopTextInput(sdl)
        }
    }

    private fun startTextInput() {
        val kind = window.focusedTextKind ?: TextKind.Line
        textKind = kind
        startTextInput(sdl, kind)
    }

    /**
     * Tells the keyboard again when the focus went from one field to another of a different kind
     * (a name, then a password), or a field changed its kind. SDL's Wayland driver sends a new
     * content type only when the text input is turned on, so it is turned off and on again.
     */
    private fun updateTextKind() {
        if (!textInput) return
        val kind = window.focusedTextKind ?: return
        if (kind == textKind) return
        SDL_StopTextInput(sdl)
        startTextInput()
        inputArea = null
    }

    // The window inserted what was composed; SDL drops it from the input method (and the
    // window drops it if the input method commits it all the same).
    override fun resetInputMethod() {
        SDL_ClearComposition(sdl)
    }

    /** Tells SDL where the focused field's caret is now, so candidate windows open next to it. */
    private fun updateInputArea() {
        if (!textInput) return
        val caret = window.imeCursorRect
        if (caret == inputArea) return
        inputArea = caret
        if (caret == null) {
            SDL_SetTextInputArea(sdl, null, 0)
            return
        }
        // SDL's window coordinates, as its mouse events give them.
        val toWindow = scale() / density()
        memScoped {
            val area = alloc<SDL_Rect>()
            area.x = floor(caret.x * toWindow).toInt()
            area.y = floor(caret.y * toWindow).toInt()
            area.w = ceil(caret.width * toWindow).toInt().coerceAtLeast(1)
            area.h = ceil((caret.y + caret.height) * toWindow).toInt() - area.y
            SDL_SetTextInputArea(sdl, area.ptr, 0)
        }
    }

    override var clipboardText: String?
        get() {
            val text = SDL_GetClipboardText() ?: return null
            try {
                return text.toKString().takeIf { it.isNotEmpty() }
            } finally {
                SDL_free(text)
            }
        }
        set(value) {
            SDL_SetClipboardText(value ?: "")
        }

    override fun ask(request: PlatformRequest<*>, answer: (Any?) -> Unit) {
        when (request) {
            is PickFilesRequest ->
                // SDL wants its dialogs called from the main thread; `ask` runs where the caller
                // of window.pickFiles does, which is not always the loop's.
                if (loop.isLoopThread) pickFiles(request, answer)
                else loop.dispatcher.dispatch(EmptyCoroutineContext) { pickFiles(request, answer) }
            else -> answer(request.fallback)
        }
    }

    /**
     * Opens SDL's file dialog (the portal's or zenity's on Linux) and answers with the files
     * chosen, none when the user cancelled or nothing came of the dialog. SDL may call the
     * answer from a thread of its own, so it is handed to the loop's dispatcher, like anything
     * else that reaches the window from outside.
     */
    @OptIn(dev.kpui.InternalKpuiApi::class)
    private fun pickFiles(request: PickFilesRequest, answer: (Any?) -> Unit) = memScoped {
        val filters = nativeHeap.allocArray<SDL_DialogFileFilter>(request.types.size)
        val pointers = ArrayList<CPointer<*>>(request.types.size * 2 + 1)
        pointers += filters
        val count = request.types.fold(0) { made, type ->
            val endings = knownExtensionsOf(type)
            if (endings.isEmpty()) made
            else {
                val name = heapCopy(filterNameOf(type))
                val pattern = heapCopy(endings.joinToString(";"))
                filters[made].name = name
                filters[made].pattern = pattern
                pointers += name
                pointers += pattern
                made + 1
            }
        }
        // The stable reference is the callback's only way back into Kotlin: a static function
        // captures nothing. SDL invokes the callback once, even when the dialog fails, so the
        // strings and the reference are freed there.
        val holder = StableRef.create(DialogAnswer(loop, pointers) { paths ->
            answer(PickFilesAnswer(paths.map { it.asPickedFile() }))
        }).asCPointer()
        SDL_ShowOpenFileDialog(staticCFunction(::dialogAnswered), holder, sdl, filters, count, null, request.multiple)
    }

    // -----------------------------------------------------------------------------------------
    // Drawing
    // -----------------------------------------------------------------------------------------

    /** Draws a frame if one was asked for, or the time [requestFrameAfter] named has come. */
    @OptIn(ExperimentalKpuiApi::class)
    internal fun drawIfWanted(now: Long) {
        if (closed) return
        if (times.due(now)) {
            if (FrameLog.on) FrameLog.note(now, title, "due")
            frameRequested = true
        }
        if (!frameRequested) return
        if (now < wait.until) {
            if (FrameLog.on && !saidWaits) { saidWaits = true; FrameLog.note(now, title, "waits") }
            return
        }
        // Asked each time: a key or a click in between ends the wait ([Window.maxFrameRate]).
        val held = window.frameWaitNanos()
        if (held > 0L) {
            if (FrameLog.on && !saidWaits) { saidWaits = true; FrameLog.note(now, title, "held") }
            heldUntil = now + (held + 999_999L) / 1_000_000L
            return
        }
        heldUntil = 0L
        saidWaits = false
        if (FrameLog.on) FrameLog.note(now, title, "draw")
        frameRequested = false
        wait.sending(now)
        draw()
    }

    /** [FrameLog] has it that the frame wanted now waits: once is enough. */
    private var saidWaits = false

    // Until when the frame wanted now is held back to the window's highest rate; 0 if it is not.
    private var heldUntil = 0L

    /** Until when a wanted frame has to wait, for the compositor or for its step; 0 if it need not. */
    internal val waitsUntil: Long get() = maxOf(wait.until, heldUntil)

    private fun draw() = memScoped {
        val w = alloc<IntVar>()
        val h = alloc<IntVar>()
        SDL_GetWindowSizeInPixels(sdl, w.ptr, h.ptr)
        val pixelWidth = w.value.coerceAtLeast(1)
        val pixelHeight = h.value.coerceAtLeast(1)
        val scale = scale()
        updateSafeArea(pixelWidth / scale, pixelHeight / scale)
        val scene = window.draw(pixelWidth / scale, pixelHeight / scale, scale)
        updateTextKind()
        updateInputArea()
        batcher.batch(scene, scale, pixelWidth, pixelHeight, frame)
        gpu?.let {
            // A surface that lost its size gives no texture; it is set up anew and drawn again.
            if (!it.present(frame, clear)) {
                if (FrameLog.on) FrameLog.note(nowMillis(), title, "lost")
                wait.lost()
                requestFrame()
            }
            return@memScoped
        }
        if (pixels.size != pixelWidth * pixelHeight) pixels = IntArray(pixelWidth * pixelHeight)
        pixels.fill(background.argb)
        cpu.render(frame, pixels)
        val target = textureFor(pixelWidth, pixelHeight)
        // 0xAARRGGBB in an Int is ARGB8888 in SDL's terms; the pixels are opaque where it counts.
        pixels.usePinned { SDL_UpdateTexture(target, null, it.addressOf(0), pixelWidth * 4) }
        present()
    }

    /**
     * Tells the UI what to keep clear of. The safe area is one for the whole program, so of
     * several windows the one the user works in says it. An on-screen keyboard is no part of it:
     * Wayland's compositors make the window smaller instead.
     */
    private fun updateSafeArea(width: Float, height: Float) {
        val cutouts = cutouts ?: return
        if (safeAreaOwner != null && safeAreaOwner !== this && !hasInputFocus) return
        val toLogical = density() / scale()
        val boxes = cutouts.boxes.map { Rect(it.x * toLogical, it.y * toLogical, it.width * toLogical, it.height * toLogical) }
        safeAreaOwner = this
        val edges = edgesAround(boxes, width, height)
        if (SystemAppearance.safeArea != edges) SystemAppearance.safeArea = edges
    }

    /** Shows the last frame again, as after the window was uncovered. */
    private fun present() {
        if (gpu != null) return requestFrame()
        val renderer = renderer ?: return
        val shown = texture ?: return
        SDL_RenderClear(renderer)
        SDL_RenderTexture(renderer, shown, null, null)
        SDL_RenderPresent(renderer)
    }

    /** Whether SDL's text input is on for the window: an on-screen keyboard's cue. For tests. */
    internal fun sdlTextInputActive(): Boolean = SDL_TextInputActive(sdl)

    /** The kind of text SDL's text input was last started for, null while it is off. For tests. */
    internal fun sdlTextKind(): TextKind? = textKind

    /** Resizes the window, in SDL's window coordinates, as a Wayland compositor would. For tests. */
    internal fun sdlResize(width: Int, height: Int) {
        SDL_SetWindowSize(sdl, width, height)
    }

    /** The text input area SDL holds, as x, y, width and height in its window coordinates. For tests. */
    internal fun sdlInputArea(): List<Int> = memScoped {
        val area = alloc<SDL_Rect>()
        val cursor = alloc<IntVar>()
        SDL_GetTextInputArea(sdl, area.ptr, cursor.ptr)
        listOf(area.x, area.y, area.w, area.h)
    }

    /** The pixels at [places] of the last frame, drawn once more into the window's OpenGL ES back buffer. For tests. */
    internal fun glesPixels(vararg places: Pair<Int, Int>): List<Int> = (gpu as GlesWindowSurface).pixels(frame, clear, places)

    /**
     * The colour SDL's renderer shows at the window pixel ([x], [y]) for the last frame, as
     * `0xAARRGGBB`: what reached the screen, through the texture. For tests.
     */
    internal fun shownPixel(x: Int, y: Int): Int = memScoped {
        val renderer = renderer ?: return 0
        val shown = texture ?: return 0
        SDL_RenderClear(renderer)
        SDL_RenderTexture(renderer, shown, null, null)
        val surface = SDL_RenderReadPixels(renderer, null) ?: error("SDL could not read pixels: ${sdlError()}")
        try {
            val r = alloc<UByteVar>()
            val g = alloc<UByteVar>()
            val b = alloc<UByteVar>()
            val a = alloc<UByteVar>()
            check(SDL_ReadSurfacePixel(surface, x, y, r.ptr, g.ptr, b.ptr, a.ptr)) { sdlError() }
            (a.value.toInt() shl 24) or (r.value.toInt() shl 16) or (g.value.toInt() shl 8) or b.value.toInt()
        } finally {
            SDL_DestroySurface(surface)
        }
    }

    private fun textureFor(width: Int, height: Int): CPointer<SDL_Texture> {
        texture?.let { if (textureWidth == width && textureHeight == height) return it }
        texture?.let { SDL_DestroyTexture(it) }
        val made = SDL_CreateTexture(
            renderer!!, SDL_PIXELFORMAT_ARGB8888, SDL_TextureAccess.SDL_TEXTUREACCESS_STREAMING, width, height,
        ) ?: error("SDL could not make a texture: ${sdlError()}")
        SDL_SetTextureBlendMode(made, SDL_BLENDMODE_NONE)
        SDL_SetTextureScaleMode(made, SDL_SCALEMODE_NEAREST)
        texture = made
        textureWidth = width
        textureHeight = height
        return made
    }

    /** Logical pixels to SDL's window coordinates, as its mouse events give them. */
    internal val logicalToWindow: Float get() = scale() / density()

    /** Whether the window has the keyboard. */
    internal val hasInputFocus: Boolean get() = SDL_GetWindowFlags(sdl) and SDL_WINDOW_INPUT_FOCUS != 0uL

    /**
     * Where the window is on the screen, in SDL's coordinates: with its frame (left, top, right,
     * bottom), then without. Only X11 tells a program where its window is; elsewhere it is at 0, 0.
     */
    internal fun screenBounds(): DoubleArray = memScoped {
        val x = alloc<IntVar>()
        val y = alloc<IntVar>()
        val w = alloc<IntVar>()
        val h = alloc<IntVar>()
        SDL_GetWindowPosition(sdl, x.ptr, y.ptr)
        SDL_GetWindowSize(sdl, w.ptr, h.ptr)
        val top = alloc<IntVar>()
        val left = alloc<IntVar>()
        val bottom = alloc<IntVar>()
        val right = alloc<IntVar>()
        // Fails where the frame is unknown (Wayland), leaving the borders at 0.
        SDL_GetWindowBordersSize(sdl, top.ptr, left.ptr, bottom.ptr, right.ptr)
        val x0 = x.value.toDouble()
        val y0 = y.value.toDouble()
        val x1 = x0 + w.value
        val y1 = y0 + h.value
        doubleArrayOf(x0 - left.value, y0 - top.value, x1 + right.value, y1 + bottom.value, x0, y0, x1, y1)
    }

    /** Does what screen readers asked for, on the UI thread; the loop calls it when AccessKit woke it. */
    internal fun handleAccessibility() {
        if (!closed) accessibility?.handleRequests()
    }

    /** The display's scale: logical pixels to the window's pixels. */
    private fun scale(): Float = SDL_GetWindowDisplayScale(sdl).takeIf { it > 0f } ?: 1f

    /** The window's pixels per unit of SDL's window coordinates. */
    private fun density(): Float = SDL_GetWindowPixelDensity(sdl).takeIf { it > 0f } ?: 1f

    // -----------------------------------------------------------------------------------------
    // Input
    // -----------------------------------------------------------------------------------------

    internal fun handle(event: SDL_Event) {
        val toLogical = density() / scale()
        if (event.type in SHOWS_AGAIN) wait.seen()
        when (event.type) {
            SDL_EVENT_WINDOW_CLOSE_REQUESTED -> if (window.closeRequested()) close()
            SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED, SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED -> requestFrame()
            SDL_EVENT_WINDOW_RESIZED -> {
                requestFrame()
                accessibility?.windowMoved()
            }
            SDL_EVENT_WINDOW_MOVED -> accessibility?.windowMoved()
            SDL_EVENT_WINDOW_FOCUS_GAINED -> {
                window.setWindowActive(true)
                if (cutouts != null && safeAreaOwner !== this) requestFrame()
                accessibility?.windowFocused(true)
            }
            SDL_EVENT_WINDOW_FOCUS_LOST -> {
                window.setWindowActive(false)
                accessibility?.windowFocused(false)
            }
            SDL_EVENT_WINDOW_EXPOSED -> present()
            SDL_EVENT_WINDOW_MOUSE_LEAVE -> window.mouseExit()
            // SDL makes mouse events of the first finger too; the window has the touch itself.
            SDL_EVENT_MOUSE_MOTION -> if (event.motion.which != TOUCH_MOUSE_ID) window.mouseMove(event.motion.x * toLogical, event.motion.y * toLogical, modifiers())
            SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                val b = event.button
                if (b.which == TOUCH_MOUSE_ID) return
                val button = when (b.button.toInt()) {
                    SDL_BUTTON_LEFT -> MouseButton.Left
                    SDL_BUTTON_RIGHT -> MouseButton.Right
                    SDL_BUTTON_MIDDLE -> MouseButton.Middle
                    // The side buttons are no clicks; back goes back on the release, as in browsers.
                    else -> null
                }
                val clicks = b.clicks.toInt().coerceAtLeast(1)
                if (button == null) {
                    if (b.button.toInt() == SDL_BUTTON_X1 && event.type == SDL_EVENT_MOUSE_BUTTON_UP) window.back()
                } else if (event.type == SDL_EVENT_MOUSE_BUTTON_DOWN) {
                    window.mouseDown(b.x * toLogical, b.y * toLogical, button, modifiers(), clicks)
                } else {
                    window.mouseUp(b.x * toLogical, b.y * toLogical, button, modifiers(), clicks)
                }
            }
            SDL_EVENT_MOUSE_WHEEL -> {
                val wheel = event.wheel
                val flip = if (wheel.direction == SDL_MouseWheelDirection.SDL_MOUSEWHEEL_FLIPPED) -1f else 1f
                // SDL counts a notch away from the user as +1; kpui scrolls the content down for a
                // positive delta, as the JVM host does for a notch towards the user.
                val dx = wheel.x * flip * WHEEL_STEP
                val dy = -wheel.y * flip * WHEEL_STEP
                val modifiers = modifiers()
                val x = wheel.mouse_x * toLogical
                val y = wheel.mouse_y * toLogical
                if (modifiers.shift && dx == 0f) window.scroll(x, y, dy, 0f, modifiers) else window.scroll(x, y, dx, dy, modifiers)
            }
            SDL_EVENT_FINGER_DOWN, SDL_EVENT_FINGER_MOTION, SDL_EVENT_FINGER_UP -> touch(event.tfinger)
            SDL_EVENT_FINGER_CANCELED -> {
                fingers.clear()
                window.touchCancel()
            }
            SDL_EVENT_KEY_DOWN -> {
                val key = keyName(event.key.key) ?: return tellModifiers(event.key)
                val modifiers = modifiers(event.key.mod.toUInt())
                // The key's name leaves its modifiers out; asked with them, SDL says what it types.
                val typed = SDL_GetKeyFromScancode(event.key.scancode, event.key.mod, false)
                // The number pad has codes of its own there; the event's says what NumLock makes of it.
                val typedOrNamed = if (typed and SDLK_SCANCODE_MASK != 0u) event.key.key else typed
                window.keyDown(key, modifiers, event.key.repeat, typedBy(typedOrNamed, modifiers))
            }
            SDL_EVENT_KEY_UP -> {
                val key = keyName(event.key.key) ?: return tellModifiers(event.key)
                window.keyUp(key, modifiers(event.key.mod.toUInt()))
            }
            // While an input method composes, SDL sends what it shows; what it commits comes as
            // text input and ends the composition.
            SDL_EVENT_TEXT_INPUT -> {
                val text = event.text.text?.toKString() ?: return
                if (text.isNotEmpty()) window.textInput(text)
            }
            SDL_EVENT_TEXT_EDITING -> {
                val text = event.edit.text?.toKString().orEmpty()
                val start = event.edit.start
                window.setComposition(text, if (start < 0) text.length else utf16Offset(text, start))
            }
            // SDL tells of what is let go over the window one file at a time, between a begin
            // and a complete; the window hears of all of them at once, where the pointer was. A
            // drag that leaves ends with a complete too, without a file. What is dragged SDL
            // does not say before the drop: a text looks like files until then.
            SDL_EVENT_DROP_BEGIN -> droppedFiles.clear()
            SDL_EVENT_DROP_POSITION -> window.dragFiles(event.drop.x * toLogical, event.drop.y * toLogical)
            SDL_EVENT_DROP_FILE -> event.drop.data?.toKString()?.let { droppedFiles.add(it) }
            SDL_EVENT_DROP_COMPLETE -> {
                val paths = droppedFiles.toList()
                droppedFiles.clear()
                if (paths.isEmpty()) window.dragFilesExit()
                else window.dropFiles(event.drop.x * toLogical, event.drop.y * toLogical, paths, modifiers(), paths.filter(::isFile).map { it.asPickedFile() })
            }
        }
    }

    private fun tellModifiers(event: SDL_KeyboardEvent) {
        when (event.key) {
            SDLK_LCTRL, SDLK_RCTRL, SDLK_LSHIFT, SDLK_RSHIFT, SDLK_LALT, SDLK_RALT, SDLK_LGUI, SDLK_RGUI -> onModifiers?.invoke(modifiers(event.mod.toUInt()))
        }
    }

    /** The files of the drop that SDL is telling of, until it says that these were all. */
    private val droppedFiles = ArrayList<String>()

    /** kpui's pointer ids of the fingers on the screen, by SDL's finger id: small, reused numbers. */
    private val fingers = HashMap<ULong, Int>()

    // The gestures are told apart in common code (Window.touchDown, roadmap I4); this only turns
    // SDL's fingers into logical pixels, as KpuiView does with Android's.
    private fun touch(finger: SDL_TouchFingerEvent) {
        // Touches SDL made of the mouse (SDL_HINT_MOUSE_TOUCH_EVENTS) are the mouse's already.
        if (finger.touchID == MOUSE_TOUCH_ID) return
        val (width, height) = memScoped {
            val w = alloc<IntVar>()
            val h = alloc<IntVar>()
            SDL_GetWindowSize(sdl, w.ptr, h.ptr)
            w.value to h.value
        }
        // SDL gives a finger's place as a share of the window, in window coordinates.
        val toLogical = density() / scale()
        val x = finger.x * width * toLogical
        val y = finger.y * height * toLogical
        val time = (finger.timestamp / 1_000_000uL).toLong()
        when (finger.type) {
            SDL_EVENT_FINGER_DOWN -> {
                var id = 0
                while (fingers.containsValue(id)) id++
                fingers[finger.fingerID] = id
                window.touchDown(id, x, y, time)
            }
            SDL_EVENT_FINGER_MOTION -> fingers[finger.fingerID]?.let { window.touchMove(it, x, y, time) }
            SDL_EVENT_FINGER_UP -> fingers.remove(finger.fingerID)?.let { window.touchUp(it, x, y, time) }
        }
    }

    private fun modifiers(mod: UInt = SDL_GetModState().toUInt()): Modifiers = Modifiers(
        control = mod and SDL_KMOD_CTRL != 0u,
        shift = mod and SDL_KMOD_SHIFT != 0u,
        alt = mod and SDL_KMOD_ALT != 0u,
        meta = mod and SDL_KMOD_GUI != 0u,
    )

    private companion object {
        /** Logical pixels scrolled per wheel notch, as on the JVM. */
        const val WHEEL_STEP = 48f

        /** What tells that the window can be seen again, or has to follow a new size. */
        val SHOWS_AGAIN = setOf(
            SDL_EVENT_WINDOW_SHOWN, SDL_EVENT_WINDOW_EXPOSED, SDL_EVENT_WINDOW_RESTORED, SDL_EVENT_WINDOW_FOCUS_GAINED,
            SDL_EVENT_WINDOW_RESIZED, SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED, SDL_EVENT_WINDOW_DISPLAY_SCALE_CHANGED,
        )

        /** `SDL_TOUCH_MOUSEID`: the mouse events SDL makes of a finger. A cast macro, which cinterop leaves out. */
        val TOUCH_MOUSE_ID = UInt.MAX_VALUE

        /** `SDL_MOUSE_TOUCHID`: the touches SDL makes of the mouse. */
        val MOUSE_TOUCH_ID = ULong.MAX_VALUE

        /** The window whose cutouts [SystemAppearance.safeArea] holds. */
        var safeAreaOwner: SdlWindow? = null

        val cursors = HashMap<Cursor, CPointer<cnames.structs.SDL_Cursor>?>()

        fun systemCursor(cursor: Cursor): SDL_SystemCursor = when (cursor) {
            Cursor.Default -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_DEFAULT
            Cursor.Pointer -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_POINTER
            Cursor.Text -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_TEXT
            Cursor.Grab, Cursor.Grabbing -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_MOVE
            Cursor.ResizeHorizontal -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_EW_RESIZE
            Cursor.ResizeVertical -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_NS_RESIZE
            Cursor.NotAllowed -> SDL_SystemCursor.SDL_SYSTEM_CURSOR_NOT_ALLOWED
        }
    }
}

/** What a window is instead of an ordinary one: [take] gives its surface the role, or null, of which [refused] says why. */
internal class SurfaceRole(val refused: String, val take: (CPointer<cnames.structs.SDL_Window>) -> LayerSurface?)

/**
 * Where the [codePoints]th character of [text] starts, in the UTF-16 units Kotlin strings count:
 * SDL counts the caret of a composition in characters.
 */
internal fun utf16Offset(text: String, codePoints: Int): Int {
    var index = 0
    var counted = 0
    while (index < text.length && counted < codePoints) {
        index += if (text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1
        counted++
    }
    return index
}

/** kpui's name for an SDL key code, the one the JVM host gives the same key; null for modifier keys. */
internal fun keyName(key: UInt): String? = when (key) {
    SDLK_RETURN, SDLK_KP_ENTER -> "enter"
    SDLK_ESCAPE -> "escape"
    SDLK_BACKSPACE -> "backspace"
    SDLK_DELETE -> "delete"
    SDLK_TAB -> "tab"
    SDLK_SPACE -> "space"
    SDLK_LEFT -> "left"
    SDLK_RIGHT -> "right"
    SDLK_UP -> "up"
    SDLK_DOWN -> "down"
    SDLK_HOME -> "home"
    SDLK_END -> "end"
    SDLK_PAGEUP -> "pageup"
    SDLK_PAGEDOWN -> "pagedown"
    SDLK_INSERT -> "insert"
    in SDLK_F1..SDLK_F12 -> "f${key - SDLK_F1 + 1u}"
    else -> when {
        // Keys without a character have the scancode bit; the others are their character.
        key and SDLK_SCANCODE_MASK != 0u || key < 32u -> null
        key < 0x10000u -> key.toInt().toChar().lowercaseChar().toString()
        else -> null
    }
}

/** What a key types that is [typed] with its modifiers down; null for a named key and for a shortcut. */
internal fun typedBy(typed: UInt, modifiers: Modifiers): String? = when {
    typed and SDLK_SCANCODE_MASK != 0u || typed < 32u || typed == SDLK_DELETE || typed >= 0x10000u -> null
    modifiers.control || modifiers.meta -> null
    else -> typed.toInt().toChar().toString()
}

/** What the SDL dialog's callback needs after it runs: the loop the answer goes to, what to free, the answer. */
private class DialogAnswer(val loop: EventLoop, val pointers: List<CPointer<*>>, val answer: (List<String>) -> Unit)

/**
 * What SDL's file dialog calls once the user is done, from the loop's thread or one of its own:
 * [filelist] names the files chosen, is empty when the user cancelled and `null` when the
 * dialog failed — all three answer with what was picked, even when that is nothing. Everything
 * the dialog was given (the filters and their strings) is freed here, and the answer goes to
 * the loop's thread, where the window's is.
 */
private fun dialogAnswered(userdata: COpaquePointer?, filelist: CPointer<CPointerVar<ByteVar>>?, filter: Int) {
    val ref = userdata!!.asStableRef<DialogAnswer>()
    val holder = ref.get()
    val paths = ArrayList<String>()
    if (filelist != null) {
        var index = 0
        while (true) {
            val path = filelist[index] ?: break
            paths += path.toKString()
            index++
        }
    }
    for (pointer in holder.pointers) nativeHeap.free(pointer)
    ref.dispose()
    val answer = holder.answer
    holder.loop.dispatcher.dispatch(EmptyCoroutineContext) { answer(paths) }
}

/** A picked file of the native host: a path of the file system, read through SDL's IO. */
private fun String.asPickedFile(): PickedFile {
    val path = this
    val name = path.trimEnd('/').substringAfterLast('/')
    // A read blocks its worker for the length of the read; Default's pool takes that.
    return PickedFile(name, sizeOf(path), null) { withContext(Dispatchers.Default) { readAll(path) } }
}

/**
 * The bytes of [text] as a C string in memory of the native heap, which outlives the function
 * that made it: SDL keeps the dialog's filters until its callback runs. Free with
 * `nativeHeap.free`, as [dialogAnswered] does.
 */
private fun heapCopy(text: String): CPointer<ByteVar> {
    val bytes = text.encodeToByteArray()
    val copy = nativeHeap.allocArray<ByteVar>(bytes.size + 1)
    for (i in bytes.indices) copy[i] = bytes[i]
    copy[bytes.size] = 0
    return copy
}

/** Whether there is a file at [path], not a folder or nothing. */
private fun isFile(path: String): Boolean = memScoped {
    val info = alloc<SDL_PathInfo>()
    SDL_GetPathInfo(path, info.ptr) && info.type == SDL_PathType.SDL_PATHTYPE_FILE
}

/** The file's size in bytes, or `null` where it cannot be told. */
private fun sizeOf(path: String): Long? = memScoped {
    val info = alloc<SDL_PathInfo>()
    if (!SDL_GetPathInfo(path, info.ptr)) return null
    info.size.toLong()
}

/** Reads a file whole; a file of more than [Int.MAX_VALUE] bytes is refused, not truncated. */
private fun readAll(path: String): ByteArray = memScoped {
    val io = SDL_IOFromFile(path, "rb") ?: throw RuntimeException("The file would not open: $path")
    try {
        val size = SDL_GetIOSize(io)
        if (size < 0 || size > Int.MAX_VALUE) throw RuntimeException("The file is too large to read whole: $path")
        val bytes = ByteArray(size.toInt())
        if (size > 0) {
            val read = bytes.usePinned { pinned -> SDL_ReadIO(io, pinned.addressOf(0), size.convert()) }
            if (read.toLong() < size) throw RuntimeException("The file would not read: $path")
        }
        bytes
    } finally {
        SDL_CloseIO(io)
    }
}

