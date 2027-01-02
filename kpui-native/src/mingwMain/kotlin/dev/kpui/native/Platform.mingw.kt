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

internal actual fun systemHaptics(): SystemHaptics? = null

// Windows' desktop has no layers a program could put a surface in.
internal actual fun layerSurface(window: CPointer<cnames.structs.SDL_Window>, options: LayerOptions): LayerSurface? = null
internal actual fun pacesFrames(): Boolean = false
internal actual fun framePacing(window: CPointer<cnames.structs.SDL_Window>): FramePacing? = null
internal actual fun desktopScreens(): List<DesktopScreen> = emptyList()
internal actual fun windowCutouts(window: CPointer<cnames.structs.SDL_Window>): WindowCutouts? = null
internal actual fun desktopScreensChanged(): Boolean = false

// Nor may a program lock the session with a screen of its own.
internal actual fun beginSessionLock(): Boolean = false
internal actual fun sessionLockState(): LockState = LockState.None
internal actual fun sessionLockSurface(window: CPointer<cnames.structs.SDL_Window>, screen: String): LayerSurface? = null
internal actual fun endSessionLock() {}

internal actual fun windowDisplay(window: CPointer<cnames.structs.SDL_Window>): WindowDisplay? = null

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

// As the JVM's DesktopStorage.configFolder has it on Windows.
internal actual fun configHome(): String =
    platform.posix.getenv("APPDATA")?.toKString()?.takeIf { it.isNotEmpty() }
        ?: "${platform.posix.getenv("USERPROFILE")?.toKString().orEmpty()}/AppData/Roaming"

internal actual fun makeFolder(path: String) {
    platform.posix.mkdir(path)
}

// The Credential Manager is not bound yet: a program on Windows has no place for secrets.
@dev.kpui.ExperimentalKpuiApi
internal actual fun keyringSecrets(app: String): dev.kpui.SecretsHost? = null

// Windows' own notifications are not bound yet.
@dev.kpui.ExperimentalKpuiApi
internal actual fun systemNotifications(
    app: String, name: String, icon: String, respond: (dev.kpui.NotificationResponse) -> Unit,
): dev.kpui.FreedesktopNotifications? = null
