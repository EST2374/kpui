package dev.kpui.native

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
