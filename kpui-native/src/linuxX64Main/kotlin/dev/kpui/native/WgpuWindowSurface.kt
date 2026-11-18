package dev.kpui.native

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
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

/**
 * Draws an SDL window's frames with WebGPU, the native counterpart of kpui-wgpu's
 * `WgpuDesktopSurface`: a surface on the window's Wayland surface or X11 window, presented in
 * step with the display (vsync).
 */
internal class WgpuWindowSurface private constructor(
    private val context: WgpuContext,
    private val surface: WGPUSurface,
    private val format: WGPUTextureFormat,
    private val alphaMode: WGPUCompositeAlphaMode,
    atlas: GlyphAtlas,
    images: ImageStore,
) {
    private val renderer = WgpuRenderer(context, atlas, format, images)
    private var configuredWidth = 0
    private var configuredHeight = 0

    /**
     * Draws [frame] and shows it, the window filled with [clear] (premultiplied RGBA) first.
     * Returns false if the surface had no texture to give, as after a resize it had not seen;
     * it is then set up anew, and the frame should be drawn again.
     */
    fun present(frame: GpuFrame, clear: FloatArray): Boolean = memScoped {
        if (frame.width != configuredWidth || frame.height != configuredHeight) configure(frame.width, frame.height)
        val current = zeroed<WGPUSurfaceTexture>()
        wgpuSurfaceGetCurrentTexture(surface, current.ptr)
        val texture = current.texture
        val status = current.status
        if (texture == null ||
            (status != WGPUSurfaceGetCurrentTextureStatus_SuccessOptimal &&
                status != WGPUSurfaceGetCurrentTextureStatus_SuccessSuboptimal)
        ) {
            texture?.let { wgpuTextureRelease(it) }
            configure(frame.width, frame.height)
            return@memScoped false
        }
        val view = wgpuTextureCreateView(texture, null)!!
        renderer.render(frame, view, clear)
        wgpuSurfacePresent(surface)
        wgpuTextureViewRelease(view)
        wgpuTextureRelease(texture)
        true
    }

    private fun configure(width: Int, height: Int) = memScoped {
        val configuration = zeroed<WGPUSurfaceConfiguration>()
        configuration.device = context.device
        configuration.format = format
        configuration.usage = WGPUTextureUsage_RenderAttachment
        configuration.width = width.convert()
        configuration.height = height.convert()
        configuration.alphaMode = alphaMode
        configuration.presentMode = WGPUPresentMode_Fifo
        wgpuSurfaceConfigure(surface, configuration.ptr)
        configuredWidth = width
        configuredHeight = height
        context.checkErrors()
    }

    fun close() {
        renderer.close()
        wgpuSurfaceUnconfigure(surface)
        wgpuSurfaceRelease(surface)
    }

    companion object {
        /**
         * A WebGPU surface on [window], or null if there is no adapter, or SDL's video driver is
         * neither Wayland nor X11 (the offscreen driver of the tests, for instance).
         */
        fun create(window: CPointer<cnames.structs.SDL_Window>, atlas: GlyphAtlas, images: ImageStore): WgpuWindowSurface? {
            val driver = SDL_GetCurrentVideoDriver()?.toKString()
            if (driver != "wayland" && driver != "x11") return null
            val context = WgpuContext.shared ?: return null.also { println("kpui: no WebGPU adapter; drawing on the CPU") }
            val properties = SDL_GetWindowProperties(window)
            val surface = memScoped {
                val descriptor = zeroed<WGPUSurfaceDescriptor>()
                if (driver == "wayland") {
                    val source = zeroed<WGPUSurfaceSourceWaylandSurface>()
                    source.chain.sType = WGPUSType_SurfaceSourceWaylandSurface
                    source.display = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_DISPLAY_POINTER, null)
                    source.surface = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_WAYLAND_SURFACE_POINTER, null)
                    if (source.display == null || source.surface == null) return null
                    descriptor.nextInChain = source.chain.ptr
                } else {
                    val source = zeroed<WGPUSurfaceSourceXlibWindow>()
                    source.chain.sType = WGPUSType_SurfaceSourceXlibWindow
                    source.display = SDL_GetPointerProperty(properties, SDL_PROP_WINDOW_X11_DISPLAY_POINTER, null)
                    source.window = SDL_GetNumberProperty(properties, SDL_PROP_WINDOW_X11_WINDOW_NUMBER, 0).toULong()
                    if (source.display == null || source.window == 0uL) return null
                    descriptor.nextInChain = source.chain.ptr
                }
                wgpuInstanceCreateSurface(context.instance, descriptor.ptr)
            } ?: return null

            val (format, alphaMode) = memScoped {
                val capabilities = zeroed<WGPUSurfaceCapabilities>()
                wgpuSurfaceGetCapabilities(surface, context.adapter, capabilities.ptr)
                val formats = List(capabilities.formatCount.toInt()) { capabilities.formats!![it] }
                val alphaModes = List(capabilities.alphaModeCount.toInt()) { capabilities.alphaModes!![it] }
                wgpuSurfaceCapabilitiesFreeMembers(capabilities.readValue())
                // Without conversion to sRGB, as the CPU reference and Skia blend: the same pixels.
                val format = when {
                    WGPUTextureFormat_BGRA8Unorm in formats -> WGPUTextureFormat_BGRA8Unorm
                    WGPUTextureFormat_RGBA8Unorm in formats -> WGPUTextureFormat_RGBA8Unorm
                    else -> formats.firstOrNull() ?: WGPUTextureFormat_BGRA8Unorm
                }
                val alpha = if (WGPUCompositeAlphaMode_Opaque in alphaModes) WGPUCompositeAlphaMode_Opaque
                else alphaModes.firstOrNull() ?: WGPUCompositeAlphaMode_Auto
                format to alpha
            }
            return WgpuWindowSurface(context, surface, format, alphaMode, atlas, images).also { context.checkErrors() }
        }
    }
}
