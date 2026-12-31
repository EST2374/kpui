package dev.kpui.native

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.native.sdl.*
import kotlin.experimental.ExperimentalNativeApi
import kotlinx.cinterop.*
import platform.posix.getenv

/** The GPU's way into an [SdlWindow]: WebGPU ([WgpuWindowSurface]) or OpenGL ES ([GlesWindowSurface]). */
internal interface WindowSurface {
    /**
     * Draws [frame] and shows it, the window filled with [clear] (premultiplied RGBA) first.
     * Returns false if the surface could not take it now; the frame should then be drawn again.
     */
    fun present(frame: GpuFrame, clear: FloatArray): Boolean

    fun close()
}

/** An SDL window with what draws into it; without a [surface] the CPU does. */
internal class DrawnWindow(val window: CPointer<cnames.structs.SDL_Window>, val surface: WindowSurface?)

// What the process's windows draw with, once the first one has found out.
private var glesChosen: Boolean? = null

/**
 * Whether OpenGL ES draws this program's windows instead of what wgpu found: a device that is
 * [software] or reaches the GPU through [openGl] itself, or none at all ([found] is false).
 * [glesSoftware] says that OpenGL ES would be drawn on the CPU too.
 */
internal fun takesGles(found: Boolean, software: Boolean, openGl: Boolean, glesSoftware: Boolean): Boolean =
    if (!found || openGl) true else software && !glesSoftware

/**
 * Opens a window with [open] and finds what draws into it: WebGPU on a GPU, else OpenGL ES, else
 * WebGPU as the computer has it in software, else the CPU. `KPUI_RENDERER` set to `gles` or `cpu`
 * starts further down.
 *
 * WebGPU comes first with Vulkan (and what Windows and macOS have) only. Where wgpu falls back to
 * OpenGL ES, kpui's own renderer takes its place: it needs no storage buffers in the vertex stage,
 * which Mali's drivers lack. And a phone with a GPU that only OpenGL ES reaches often has Mesa's
 * Vulkan on the CPU installed, which must not win.
 *
 * SDL has to know when it makes a window whether OpenGL will draw into it, so [open] may be
 * called twice for the first window of the process; none of them may be shown before.
 */
internal fun openDrawnWindow(
    atlas: GlyphAtlas,
    images: ImageStore,
    transparent: Boolean,
    paced: Boolean,
    open: (openGl: Boolean) -> CPointer<cnames.structs.SDL_Window>?,
): DrawnWindow? {
    fun gles(): DrawnWindow? {
        GlesContext.prepare(transparent)
        val window = open(true) ?: return null.also { GlesContext.refuse(sdlError()) }
        return DrawnWindow(window, GlesWindowSurface(window, atlas, images, paced))
    }

    val wanted = getenv("KPUI_RENDERER")?.toKString()
    if (wanted == "cpu") return open(false)?.let { DrawnWindow(it, null) }
    if (glesChosen == true || wanted == "gles" && probeGles { true }) gles()?.let { return it }

    val window = open(false) ?: return null
    // SDL's offscreen driver, which the tests use: the CPU draws unless OpenGL ES was asked for.
    if (!hasSurfaceSource()) return DrawnWindow(window, null)
    val opened = WgpuWindowSurface.open(window)
    if (glesChosen == null && triesGles) {
        val context = opened?.context
        fun better(glesSoftware: Boolean) =
            takesGles(context != null, context?.isSoftware == true, context?.drawsWithOpenGl == true, glesSoftware)
        val made = if (better(glesSoftware = false) && probeGles { better(it.isSoftware) }) gles() else null
        glesChosen = made != null
        if (made != null) {
            val instead = context?.let { "${it.adapterName} (${it.backend})" } ?: "WebGPU, which has no adapter here"
            println("kpui: drawing with OpenGL ES instead of $instead")
            opened?.release()
            SDL_DestroyWindow(window)
            return made
        }
    }
    if (opened == null) println("kpui: no GPU to draw with; drawing on the CPU")
    return DrawnWindow(window, opened?.let { WgpuWindowSurface.create(it, atlas, images, transparent, paced) })
}

/** Whether there is OpenGL ES 3.0 here and it [fits], tried in a window that nobody sees. */
private fun probeGles(fits: (GlesContext) -> Boolean): Boolean {
    val context = GlesContext.open() ?: return false
    return fits(context).also { context.close() }
}

// Windows and macOS have APIs of their own below WebGPU; OpenGL ES was tried on Linux only.
@OptIn(ExperimentalNativeApi::class)
private val triesGles = Platform.osFamily == OsFamily.LINUX

/**
 * Draws an SDL window's frames with OpenGL ES 3.0 ([GlesRenderer]) into the window's own buffers.
 * Unless something else paces the window ([paced]), showing a frame waits for the display.
 */
internal class GlesWindowSurface(
    private val window: CPointer<cnames.structs.SDL_Window>,
    atlas: GlyphAtlas,
    images: ImageStore,
    paced: Boolean,
) : WindowSurface {
    // Made with the first frame, when the window has its size. Mesa takes the window's buffer
    // when the context comes, and a layer of a Wayland desktop has a single pixel until the
    // compositor gave it a size: drawn into after that, the window stayed empty.
    private val context by lazy {
        GlesContext.create(window) ?: error("OpenGL ES gave a context before, but none for this window: ${sdlError()}")
    }
    private val lazyRenderer = lazy { GlesRenderer(context, atlas, images) }
    private val renderer by lazyRenderer
    private val interval = if (paced) 0 else 1
    private var saidWhy = false

    override fun present(frame: GpuFrame, clear: FloatArray): Boolean {
        renderer.render(frame, null, clear)
        // SDL keeps one interval for all windows of the process.
        if (interval != currentInterval) {
            SDL_GL_SetSwapInterval(interval)
            currentInterval = interval
        }
        if (!SDL_GL_SwapWindow(window) && !saidWhy) {
            // Not drawn again: what refuses one frame would refuse the next, without an end.
            saidWhy = true
            println("kpui: OpenGL ES could not show a frame: ${sdlError()}")
        }
        return true
    }

    /** What [present] would show of [frame] at [places], from the window's back buffer. For tests. */
    fun pixels(frame: GpuFrame, clear: FloatArray, places: Array<out Pair<Int, Int>>): List<Int> {
        renderer.render(frame, null, clear)
        val rows = readGles(null, frame.width, frame.height)
        context.checkErrors()
        return places.map { (x, y) -> rows[y * frame.width + x] }
    }

    override fun close() {
        if (!lazyRenderer.isInitialized()) return
        renderer.close()
        context.close()
    }

    private companion object {
        var currentInterval = -1
    }
}
