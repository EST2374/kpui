package dev.kpui.native

import dev.kpui.Rect
import dev.kpui.native.layershell.*
import dev.kpui.native.sdl.SDL_GetCurrentVideoDriver
import dev.kpui.native.sdl.SDL_GetGlobalProperties
import dev.kpui.native.sdl.SDL_GetNumberProperty
import dev.kpui.native.sdl.SDL_GetPointerProperty
import dev.kpui.native.sdl.SDL_GetWindowProperties
import dev.kpui.native.sdl.SDL_PROP_GLOBAL_VIDEO_WAYLAND_WL_DISPLAY_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_X11_DISPLAY_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_X11_SCREEN_NUMBER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_X11_WINDOW_NUMBER
import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*

internal actual fun windowAccessibility(host: SdlWindow, eventType: UInt): WindowAccessibility? =
    NativeAccessibility.create(host, eventType)

internal actual val weightTiesGoHeavier: Boolean = false

private fun videoDriver(): String? = SDL_GetCurrentVideoDriver()?.toKString()

/** The connection SDL has to the Wayland compositor; null with another video driver. */
private fun waylandDisplay(): COpaquePointer? =
    if (videoDriver() == "wayland") SDL_GetPointerProperty(SDL_GetGlobalProperties(), SDL_PROP_GLOBAL_VIDEO_WAYLAND_WL_DISPLAY_POINTER, null) else null

private val wakeLoop = staticCFunction<Unit> { EventLoop.wakeCurrent() }

internal actual fun layerSurface(window: CPointer<cnames.structs.SDL_Window>, options: LayerOptions): LayerSurface? {
    if (videoDriver() != "wayland") return null
    val properties = SDL_GetWindowProperties(window)
    val layer = kpui_layer_create(
        display = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER, null),
        surface = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null),
        level = options.level.ordinal.convert(),
        name = options.name,
        screen = options.screen.orEmpty(),
        width = options.width.convert(),
        height = options.height.convert(),
        anchors = options.edges.fold(0u) { bits, edge -> bits or (1u shl edge.ordinal) },
        zone = options.reserve,
        keyboard = options.keyboard.ordinal.convert(),
        wake = wakeLoop,
    ) ?: return null
    return WaylandLayer(layer)
}

internal actual fun pacesFrames(): Boolean = waylandDisplay() != null && kpui_wl_load() != 0

internal actual fun framePacing(window: CPointer<cnames.structs.SDL_Window>): FramePacing? {
    if (!pacesFrames()) return null
    val surface = SDL_GetPointerProperty(SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null)
    return WaylandPacing(kpui_pace_create(surface, wakeLoop) ?: return null)
}

/** wl_surface.frame, see layershell.def. */
private class WaylandPacing(private val pace: CPointer<kpui_pace>) : FramePacing {
    override var waiting: Boolean
        get() = pace.pointed.waiting != 0
        set(value) = if (value) kpui_pace_ask(pace) else pace.pointed.waiting = 0

    override fun close() = kpui_pace_destroy(pace)
}

internal actual fun desktopScreens(): List<DesktopScreen> {
    if (kpui_desktop_open(waylandDisplay() ?: return emptyList(), wakeLoop) == 0) return emptyList()
    return List(kpui_screen_count) { index ->
        val screen = kpui_screens[index]!!
        memScoped {
            val width = alloc<IntVar>()
            val height = alloc<IntVar>()
            kpui_screen_size(screen, width.ptr, height.ptr)
            DesktopScreen(screen.pointed.name.toKString(), screen.pointed.description.toKString(), width.value, height.value).also { it.output = screen.pointed.global }
        }
    }
}

internal actual fun windowCutouts(window: CPointer<cnames.structs.SDL_Window>): WindowCutouts? {
    val surface = SDL_GetPointerProperty(SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null)
    return WaylandCutouts(kpui_cutouts_create(waylandDisplay() ?: return null, surface, wakeLoop) ?: return null)
}

/** An xx_cutouts_v1, see layershell.def. */
private class WaylandCutouts(private val cutouts: CPointer<kpui_cutouts>) : WindowCutouts {
    override val boxes: List<Rect>
        get() = List(cutouts.pointed.count) { index ->
            fun side(at: Int) = cutouts.pointed.boxes[index * 4 + at].toFloat()
            Rect(side(0), side(1), side(2), side(3))
        }

    override fun takeChange(): Boolean = kpui_cutouts_take(cutouts) != 0

    override fun close() = kpui_cutouts_destroy(cutouts)
}

internal actual fun desktopScreensChanged(): Boolean = kpui_screens_take() != 0

internal actual fun beginSessionLock(): Boolean = kpui_lock_begin(waylandDisplay() ?: return false, wakeLoop) != 0

internal actual fun sessionLockState(): LockState = LockState.entries[kpui_lock_state]

internal actual fun sessionLockSurface(window: CPointer<cnames.structs.SDL_Window>, screen: String): LayerSurface? {
    val surface = SDL_GetPointerProperty(SDL_GetWindowProperties(window), SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null)
    return WaylandLayer(kpui_lock_surface_create(waylandDisplay() ?: return null, surface, screen) ?: return null)
}

internal actual fun endSessionLock() = kpui_lock_end(waylandDisplay())

/** A zwlr_layer_surface_v1 or an ext_session_lock_surface_v1, see layershell.def; the latter is as large as its screen, whatever is asked for. */
private class WaylandLayer(private val layer: CPointer<kpui_layer>) : LayerSurface {
    private val lock = layer.pointed.lock != 0

    override val width: Int get() = layer.pointed.width.toInt()
    override val height: Int get() = layer.pointed.height.toInt()
    override val closed: Boolean get() = layer.pointed.closed != 0

    override fun takeResize(): Boolean = kpui_layer_take(layer) != 0

    override fun setSize(width: Int, height: Int) { if (!lock) kpui_layer_resize(layer, width.convert(), height.convert()) }

    override fun setInput(bounds: Rect?) {
        if (bounds == null) kpui_layer_set_input(layer, 0, 0, -1, -1)
        else kpui_layer_set_input(layer, bounds.x.toInt(), bounds.y.toInt(), bounds.width.toInt(), bounds.height.toInt())
    }

    override fun setKeyboard(keyboard: LayerKeyboard) { if (!lock) kpui_layer_set_keyboard(layer, keyboard.ordinal.convert()) }

    override fun close() = kpui_layer_destroy(layer)
}

internal actual fun windowDisplay(window: CPointer<cnames.structs.SDL_Window>): WindowDisplay? {
    val properties = SDL_GetWindowProperties(window)
    return when (videoDriver()) {
        "wayland" -> SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER, null)
            ?.let { WindowDisplay(WGPUNativeDisplayHandleType_Wayland, it) }
        "x11" -> SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_X11_DISPLAY_POINTER, null)
            ?.let { WindowDisplay(WGPUNativeDisplayHandleType_Xlib, it, SDL_GetNumberProperty(properties, SDL_PROP_WINDOW_X11_SCREEN_NUMBER, 0).toInt()) }
        else -> null
    }
}

internal actual fun hasSurfaceSource(): Boolean = videoDriver().let { it == "wayland" || it == "x11" }

internal actual fun MemScope.chainSurfaceSource(
    window: CPointer<cnames.structs.SDL_Window>,
    descriptor: WGPUSurfaceDescriptor,
): Boolean {
    val properties = SDL_GetWindowProperties(window)
    if (videoDriver() == "wayland") {
        val source = zeroed<WGPUSurfaceSourceWaylandSurface>()
        source.chain.sType = WGPUSType_SurfaceSourceWaylandSurface
        source.display = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER, null)
        source.surface = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null)
        if (source.display == null || source.surface == null) return false
        descriptor.nextInChain = source.chain.ptr
    } else {
        val source = zeroed<WGPUSurfaceSourceXlibWindow>()
        source.chain.sType = WGPUSType_SurfaceSourceXlibWindow
        source.display = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_X11_DISPLAY_POINTER, null)
        source.window = SDL_GetNumberProperty(properties, SDL_PROP_WINDOW_X11_WINDOW_NUMBER, 0).toULong()
        if (source.display == null || source.window == 0uL) return false
        descriptor.nextInChain = source.chain.ptr
    }
    return true
}
