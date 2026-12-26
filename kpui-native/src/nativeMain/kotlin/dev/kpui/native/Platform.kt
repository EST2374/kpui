package dev.kpui.native

import dev.kpui.Rect
import dev.kpui.native.wgpu.WGPUSurfaceDescriptor
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.MemScope

/*
 * What differs between the operating systems kpui-native runs on (roadmap M6). The rest of the
 * module is the same everywhere: SDL3, FreeType, HarfBuzz, ICU and libpng exist on Linux and,
 * from MSYS2, on Windows. Fonts are found by fontconfig on Linux and by DirectWrite on Windows.
 */

/**
 * What tells screen readers about an [SdlWindow] (roadmap M8): AccessKit's Unix adapter on Linux,
 * its Windows adapter, which subclasses the window's HWND, on Windows.
 */
internal interface WindowAccessibility {
    /** Does what the screen reader asked for, on the UI thread; the loop calls it when woken for it. */
    fun handleRequests()

    /** The window moved or changed its size. */
    fun windowMoved()

    fun windowFocused(focused: Boolean)

    /** Ends with the window. */
    fun close()
}

/**
 * The screen reader adapter for [host], or null where this system has none or its library is
 * missing. It wakes the loop with an event of [eventType] when a screen reader asks for something.
 */
internal expect fun windowAccessibility(host: SdlWindow, eventType: UInt): WindowAccessibility?

/** A font file the system found for a family or a character, and what its face is. */
internal class FoundFont(
    val path: String,
    val index: Int,
    /** On the OpenType scale. */
    val weight: Int,
    val italic: Boolean,
    /** A bold the system makes from this face for the weight asked for, so FreeType makes it too. */
    val embolden: Boolean = false,
    /** An oblique the system makes from this upright face. */
    val slant: Boolean = false,
    /**
     * The values on the axes of a variable font, by OpenType tag, for an instance the system
     * names by them rather than by [index] (DirectWrite); empty for a static font, or where the
     * index says the instance (fontconfig).
     */
    val variations: Map<Int, Float> = emptyMap(),
)

/**
 * The face of [family] nearest to [weight] (OpenType's scale) and [italic], as the system picks
 * it where the JVM's Skia asks the same (fontconfig on Linux, DirectWrite on Windows), or null if
 * no family of that name is installed. The JVM's text on the same system is what native text is
 * held against.
 */
internal expect fun findSystemFont(family: String, weight: Int, italic: Boolean): FoundFont?

/**
 * Fonts that may have [codePoint] for a face of [weight] and [italic] that lacks it, best first,
 * as the system's fallback offers them; an [emoji] in its coloured form.
 */
internal expect fun findFallbackFonts(codePoint: Int, weight: Int, italic: Boolean, emoji: Boolean): List<FoundFont>

/** The desktop's hold on a window with a role of its own: its surface as a layer of the compositor, or a part of the lock screen. */
internal interface LayerSurface {
    /** The size the compositor gave it last, in SDL's window coordinates. */
    val width: Int
    val height: Int

    /** Whether the compositor took the layer away, as when its screen was unplugged. */
    val closed: Boolean

    /**
     * Whether a picture was sent that the compositor has not asked the next one after. Set it
     * before sending one, and take it back if none was sent after all. The driver's queue alone
     * would take three pictures at once, and Hyprland sometimes holds such a burst for up to a
     * second, with the loop waiting for it.
     */
    var waiting: Boolean

    /** Whether the size changed since the last call. */
    fun takeResize(): Boolean

    // These take effect with the next frame the window shows.

    fun setSize(width: Int, height: Int)

    fun setInput(bounds: Rect?)

    fun setKeyboard(keyboard: LayerKeyboard)

    /** Ends the layer; call it before SDL destroys the window. */
    fun close()
}

/**
 * Makes [window], whose surface SDL gave no role, a layer of the desktop as [options] say, or
 * null where the system or its compositor has none (Windows, X11, GNOME).
 */
internal expect fun layerSurface(window: CPointer<cnames.structs.SDL_Window>, options: LayerOptions): LayerSurface?

/** The screens of the desktop, or none where the system does not tell (Windows, X11). */
internal expect fun desktopScreens(): List<DesktopScreen>

/** Whether [desktopScreens] may give something else than when this was last asked. */
internal expect fun desktopScreensChanged(): Boolean

/** How far the session's lock is, see [SessionLock]. */
internal enum class LockState { None, Asked, Locked, Over }

/** Asks the compositor to lock the session; false where it cannot. */
internal expect fun beginSessionLock(): Boolean

internal expect fun sessionLockState(): LockState

/** Makes [window], whose surface SDL gave no role, what the lock shows on [screen]; null if that is gone. */
internal expect fun sessionLockSurface(window: CPointer<cnames.structs.SDL_Window>, screen: String): LayerSurface?

/** Opens the session again, once it is [locked][LockState.Locked], and returns when the compositor knows. */
internal expect fun endSessionLock()

/** Whether SDL's video driver gives windows WebGPU can draw on (not the tests' offscreen driver). */
internal expect fun hasSurfaceSource(): Boolean

/**
 * Chains the native window behind [window] into [descriptor], allocated in this scope.
 * Returns false where SDL does not say what it is.
 */
internal expect fun MemScope.chainSurfaceSource(
    window: CPointer<cnames.structs.SDL_Window>,
    descriptor: WGPUSurfaceDescriptor,
): Boolean
