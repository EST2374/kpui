package dev.kpui.native

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*

/**
 * Draws an SDL window's frames with WebGPU, the native counterpart of kpui-wgpu's
 * `WgpuDesktopSurface`: a surface on the window's Wayland surface or X11 window (Linux) or its
 * HWND (Windows), presented in step with the display (vsync), or in step with what paces the window.
 */
internal class WgpuWindowSurface private constructor(
    private val context: WgpuContext,
    private val surface: WGPUSurface,
    private val format: WGPUTextureFormat,
    private val alphaMode: WGPUCompositeAlphaMode,
    private val presentMode: WGPUPresentMode,
    atlas: GlyphAtlas,
    images: ImageStore,
) : WindowSurface {
    private val renderer = WgpuRenderer(context, atlas, format, images)
    private var configuredWidth = 0
    private var configuredHeight = 0

    /** False if the surface had no texture to give, as after a resize it had not seen; it is set up anew then. */
    override fun present(frame: GpuFrame, clear: FloatArray): Boolean = memScoped {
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
        configuration.presentMode = presentMode
        wgpuSurfaceConfigure(surface, configuration.ptr)
        configuredWidth = width
        configuredHeight = height
        context.checkErrors()
    }

    override fun close() {
        renderer.close()
        wgpuSurfaceUnconfigure(surface)
        wgpuSurfaceRelease(surface)
    }

    /** The device and a surface it can draw into. */
    class Opened(val context: WgpuContext, val surface: WGPUSurface) {
        fun release() = wgpuSurfaceRelease(surface)
    }

    companion object {
        /**
         * The device with a surface on [window], or null if there is no adapter that can draw into
         * it, or SDL's video driver gives no window WebGPU can draw on (the offscreen driver of
         * the tests, for instance). Whoever does not draw with it gives it back ([Opened.release]).
         */
        fun open(window: CPointer<cnames.structs.SDL_Window>): Opened? {
            // Asked before the device is: a window without a source should not be what opens it.
            if (!hasSurfaceSource() || !memScoped { chainSurfaceSource(window, zeroed()) }) return null
            // The first window opens the device, for its window system and with its surface.
            var first: WGPUSurface? = null
            val context = WgpuContext.shared {
                WgpuContext.open(windowDisplay(window)) { instance -> surfaceOn(instance, window) }?.let { (context, surface) ->
                    first = surface
                    context
                }
            } ?: return null
            return Opened(context, first ?: surfaceOn(context.instance, window) ?: return null)
        }

        /**
         * What draws into [opened]'s window, or null if the adapter shows nothing there.
         * A [transparent] one lets the desktop through where the frame does, if the system can.
         * A [paced] one is drawn into only when the compositor asks ([FrameWait]), so that showing
         * a frame must not wait for the display once more: with Fifo the loop stood still for as
         * long as the window could not be seen.
         */
        fun create(
            opened: Opened,
            atlas: GlyphAtlas,
            images: ImageStore,
            transparent: Boolean = false,
            paced: Boolean = false,
        ): WgpuWindowSurface? {
            val context = opened.context
            val surface = opened.surface
            val (format, alphaMode, presentMode) = memScoped {
                val capabilities = zeroed<WGPUSurfaceCapabilities>()
                wgpuSurfaceGetCapabilities(surface, context.adapter, capabilities.ptr)
                val formats = List(capabilities.formatCount.toInt()) { capabilities.formats!![it] }
                val alphaModes = List(capabilities.alphaModeCount.toInt()) { capabilities.alphaModes!![it] }
                val presentModes = List(capabilities.presentModeCount.toInt()) { capabilities.presentModes!![it] }
                wgpuSurfaceCapabilitiesFreeMembers(capabilities.readValue())
                // No format: the adapter cannot show anything in this window, as OpenGL in a window
                // of a display it was not opened for. Configuring such a surface ends the program.
                if (formats.isEmpty()) {
                    wgpuSurfaceRelease(surface)
                    println("kpui: ${context.adapterName} (${context.backend}) cannot draw into this window; drawing on the CPU")
                    return null
                }
                // Without conversion to sRGB, as the CPU reference and Skia blend: the same pixels.
                val format = when {
                    WGPUTextureFormat_BGRA8Unorm in formats -> WGPUTextureFormat_BGRA8Unorm
                    WGPUTextureFormat_RGBA8Unorm in formats -> WGPUTextureFormat_RGBA8Unorm
                    else -> formats.first()
                }
                val alpha = when {
                    // The renderer's pixels are premultiplied.
                    transparent && WGPUCompositeAlphaMode_Premultiplied in alphaModes -> WGPUCompositeAlphaMode_Premultiplied
                    WGPUCompositeAlphaMode_Opaque in alphaModes -> WGPUCompositeAlphaMode_Opaque
                    else -> alphaModes.firstOrNull() ?: WGPUCompositeAlphaMode_Auto
                }
                Triple(format, alpha, if (paced && WGPUPresentMode_Mailbox in presentModes) WGPUPresentMode_Mailbox else WGPUPresentMode_Fifo)
            }
            return WgpuWindowSurface(context, surface, format, alphaMode, presentMode, atlas, images).also { context.checkErrors() }
        }

        /** The surface of [window] on [instance], or null where SDL does not say what the window is. */
        private fun surfaceOn(instance: WGPUInstance, window: CPointer<cnames.structs.SDL_Window>): WGPUSurface? = memScoped {
            val descriptor = zeroed<WGPUSurfaceDescriptor>()
            if (!chainSurfaceSource(window, descriptor)) return null
            wgpuInstanceCreateSurface(instance, descriptor.ptr)
        }
    }
}
