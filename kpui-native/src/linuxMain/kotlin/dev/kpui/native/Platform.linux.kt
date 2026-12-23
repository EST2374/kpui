package dev.kpui.native

import dev.kpui.Rect
import dev.kpui.native.layershell.*
import dev.kpui.native.sdl.SDL_GetCurrentVideoDriver
import dev.kpui.native.sdl.SDL_GetNumberProperty
import dev.kpui.native.sdl.SDL_GetPointerProperty
import dev.kpui.native.sdl.SDL_GetWindowProperties
import dev.kpui.native.sdl.SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_X11_DISPLAY_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_X11_WINDOW_NUMBER
import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*

internal actual fun windowAccessibility(host: SdlWindow, eventType: UInt): WindowAccessibility? =
    NativeAccessibility.create(host, eventType)

internal actual val weightTiesGoHeavier: Boolean = false

private fun videoDriver(): String? =SDL_GetCurrentVideoDriver()?.toKString()

internal actual fun layerSurface(window: CPointer<cnames.structs.SDL_Window>, options: LayerOptions): LayerSurface? {
    if (videoDriver() != "wayland") return null
    val properties = SDL_GetWindowProperties(window)
    val layer = kpui_layer_create(
        display = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER, null),
        surface = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null),
        level = options.level.ordinal.convert(),
        name = options.name,
        width = options.width.convert(),
        height = options.height.convert(),
        anchors = options.edges.fold(0u) { bits, edge -> bits or (1u shl edge.ordinal) },
        zone = options.reserve,
        keyboard = options.keyboard.ordinal.convert(),
        wake = staticCFunction<Unit> { EventLoop.wakeCurrent() },
    ) ?: return null
    return WaylandLayer(layer)
}

/** A zwlr_layer_surface_v1, see layershell.def. */
private class WaylandLayer(private val layer: CPointer<kpui_layer>) : LayerSurface {
    override val width: Int get() = layer.pointed.width.toInt()
    override val height: Int get() = layer.pointed.height.toInt()
    override val closed: Boolean get() = layer.pointed.closed != 0

    override var waiting: Boolean
        get() = layer.pointed.waiting != 0
        set(value) = if (value) kpui_layer_ask_frame(layer) else layer.pointed.waiting = 0

    override fun takeResize(): Boolean = kpui_layer_take(layer) != 0

    override fun setSize(width: Int, height: Int) = kpui_layer_resize(layer, width.convert(), height.convert())

    override fun setInput(bounds: Rect?) {
        if (bounds == null) kpui_layer_set_input(layer, 0, 0, -1, -1)
        else kpui_layer_set_input(layer, bounds.x.toInt(), bounds.y.toInt(), bounds.width.toInt(), bounds.height.toInt())
    }

    override fun setKeyboard(keyboard: LayerKeyboard) = kpui_layer_set_keyboard(layer, keyboard.ordinal.convert())

    override fun close() = kpui_layer_destroy(layer)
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
