package dev.kpui.native

import dev.kpui.native.sdl.SDL_GetCurrentVideoDriver
import dev.kpui.native.sdl.SDL_GetPointerProperty
import dev.kpui.native.sdl.SDL_GetWindowProperties
import dev.kpui.native.sdl.SDL_PROP_WINDOW_WIN32_HWND_POINTER
import dev.kpui.native.sdl.SDL_PROP_WINDOW_WIN32_INSTANCE_POINTER
import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*

// AccessKit's Windows adapter, which subclasses the window to answer UI Automation. SDL's offscreen
// driver, which the tests use, has no HWND: those windows have no screen reader.
internal actual fun windowAccessibility(host: SdlWindow, eventType: UInt): WindowAccessibility? {
    val hwnd = SDL_GetPointerProperty(SDL_GetWindowProperties(host.sdl), SDL_PROP_WINDOW_WIN32_HWND_POINTER, null) ?: return null
    return NativeAccessibility.create(host, eventType, hwnd)
}

// Windows' desktop has no layers a program could put a surface in.
internal actual fun layerSurface(window: CPointer<cnames.structs.SDL_Window>, options: LayerOptions): LayerSurface? = null
internal actual fun desktopScreens(): List<DesktopScreen> = emptyList()
internal actual fun desktopScreensChanged(): Boolean = false

// Nor may a program lock the session with a screen of its own.
internal actual fun beginSessionLock(): Boolean = false
internal actual fun sessionLockState(): LockState = LockState.None
internal actual fun sessionLockSurface(window: CPointer<cnames.structs.SDL_Window>, screen: String): LayerSurface? = null
internal actual fun endSessionLock() {}

internal actual fun hasSurfaceSource(): Boolean =SDL_GetCurrentVideoDriver()?.toKString() == "windows"

internal actual fun MemScope.chainSurfaceSource(
    window: CPointer<cnames.structs.SDL_Window>,
    descriptor: WGPUSurfaceDescriptor,
): Boolean {
    val properties = SDL_GetWindowProperties(window)
    val source = zeroed<WGPUSurfaceSourceWindowsHWND>()
    source.chain.sType = WGPUSType_SurfaceSourceWindowsHWND
    source.hinstance = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WIN32_INSTANCE_POINTER, null)
    source.hwnd = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WIN32_HWND_POINTER, null)
    if (source.hwnd == null) return false
    descriptor.nextInChain = source.chain.ptr
    return true
}
