package dev.kpui.native

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*

/**
 * Draws an SDL window's frames with WebGPU, the native counterpart of kpui-wgpu's
 * `WgpuDesktopSurface`: a surface on the window's Wayland surface or X11 window (Linux) or its
 * HWND (Windows), presented in step with the display (vsync).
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
         * A WebGPU surface on [window], or null if there is no adapter, or SDL's video driver
         * gives no window WebGPU can draw on (the offscreen driver of the tests, for instance).
         * A [transparent] one lets the desktop through where the frame does, if the system can.
         */
        fun create(
            window: CPointer<cnames.structs.SDL_Window>,
            atlas: GlyphAtlas,
            images: ImageStore,
            transparent: Boolean = false,
        ): WgpuWindowSurface? {
            if (!hasSurfaceSource()) return null
            val context = WgpuContext.shared ?: return null.also { println("kpui: no WebGPU adapter; drawing on the CPU") }
            val surface = memScoped {
                val descriptor = zeroed<WGPUSurfaceDescriptor>()
                if (!chainSurfaceSource(window, descriptor)) return null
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
                val alpha = when {
                    // The renderer's pixels are premultiplied.
                    transparent && WGPUCompositeAlphaMode_Premultiplied in alphaModes -> WGPUCompositeAlphaMode_Premultiplied
                    WGPUCompositeAlphaMode_Opaque in alphaModes -> WGPUCompositeAlphaMode_Opaque
                    else -> alphaModes.firstOrNull() ?: WGPUCompositeAlphaMode_Auto
                }
                format to alpha
            }
            return WgpuWindowSurface(context, surface, format, alphaMode, atlas, images).also { context.checkErrors() }
        }
    }
}
