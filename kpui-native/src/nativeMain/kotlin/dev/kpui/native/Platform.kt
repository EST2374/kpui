package dev.kpui.native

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
