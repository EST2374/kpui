package dev.kpui.native

import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*
import platform.posix.memset

/**
 * A WebGPU device of wgpu-native, the native counterpart of `dev.kpui.wgpu.WgpuContext`: the
 * instance, the adapter it picked (Vulkan on Linux, OpenGL where there is none) and a device with
 * its queue. Errors the device reports are kept and thrown by [checkErrors].
 */
class WgpuContext private constructor(
    internal val instance: WGPUInstance,
    internal val adapter: WGPUAdapter,
    internal val device: WGPUDevice,
    internal val queue: WGPUQueue,
    /** The graphics API the adapter uses: Vulkan, Metal, D3D12, ... */
    val backend: String,
    /** The name of the GPU. */
    val adapterName: String,
    /** Whether the adapter is a GPU, not software that stands in for one. */
    val isHardware: Boolean,
    /** Whether the CPU draws for this adapter, as Mesa's lavapipe does. A virtual machine's GPU is neither this nor [isHardware]. */
    internal val isSoftware: Boolean,
) {
    /** Whether wgpu found no other API than OpenGL. */
    internal val drawsWithOpenGl: Boolean get() = backend.startsWith("OpenGL")

    /** Waits until the GPU has done all that was submitted. */
    fun finish() {
        wgpuDevicePoll(device, 1u, null)
        checkErrors()
    }

    /** Throws if the device reported an error since the last call. */
    fun checkErrors() {
        val error = kpui_wgpu_take_error() ?: return
        throw IllegalStateException("WebGPU: ${error.toKString()}")
    }

    fun close() {
        wgpuQueueRelease(queue)
        wgpuDeviceRelease(device)
        wgpuAdapterRelease(adapter)
        wgpuInstanceRelease(instance)
    }

    companion object {
        private var sharedAsked = false
        private var sharedContext: WgpuContext? = null

        /**
         * One device for the process, opened by the first who asks; null if there is none. A
         * window that asks first opens it for its own window system, see [open].
         */
        val shared: WgpuContext? get() = shared { open() }

        /** [shared], opened with [open] if nobody asked for it before. On the thread that draws, as all of this. */
        internal inline fun shared(open: () -> WgpuContext?): WgpuContext? {
            if (!sharedAsked) {
                sharedContext = open()
                sharedAsked = true
            }
            return sharedContext
        }

        /**
         * Opens a device, or returns `null` if no adapter is there (a machine without a GPU and
         * without a software one) or it gives no device.
         */
        fun open(): WgpuContext? = open(display = null, surfaceOf = null)?.first

        /**
         * Opens a device that can draw into the windows of [display] and returns it with the
         * surface [surfaceOf] makes on its instance, or `null` if there is no such device. The
         * order matters where Vulkan is missing: OpenGL draws only into the windows of the display
         * its instance was opened for, and only an adapter that was asked for with the surface is
         * known to draw into it.
         */
        internal fun open(display: WindowDisplay?, surfaceOf: ((WGPUInstance) -> WGPUSurface?)?): Pair<WgpuContext, WGPUSurface?>? {
            val instance = kpui_wgpu_create_instance(
                display?.type ?: WGPUNativeDisplayHandleType_None, display?.display, display?.screen ?: 0,
            ) ?: return null
            // Without an adapter there may be no API behind the instance at all, neither Vulkan nor an
            // OpenGL that is new enough, and wgpu ends the program that asks it for a surface then.
            if (surfaceOf != null && !hasAdapter(instance)) {
                wgpuInstanceRelease(instance)
                return null
            }
            val surface = surfaceOf?.invoke(instance)
            val adapter = if (surfaceOf != null && surface == null) null else kpui_wgpu_request_adapter(instance, surface)
            if (adapter == null) {
                surface?.let { wgpuSurfaceRelease(it) }
                wgpuInstanceRelease(instance)
                return null
            }
            val (backend, name, type) = memScoped {
                val info = alloc<WGPUAdapterInfo>()
                memset(info.ptr, 0, sizeOf<WGPUAdapterInfo>().convert())
                wgpuAdapterGetInfo(adapter, info.ptr)
                val result = Triple(
                    BACKENDS[info.backendType] ?: "unknown",
                    info.device.text(),
                    info.adapterType,
                )
                wgpuAdapterInfoFreeMembers(info.readValue())
                result
            }
            val device = kpui_wgpu_request_device(instance, adapter)
            val refusal = if (device == null) kpui_wgpu_message()?.toKString() else unfit(device)
            if (device == null || refusal != null) {
                println("kpui: no WebGPU device from $name ($backend): $refusal")
                device?.let { wgpuDeviceRelease(it) }
                wgpuAdapterRelease(adapter)
                surface?.let { wgpuSurfaceRelease(it) }
                wgpuInstanceRelease(instance)
                return null
            }
            val queue = wgpuDeviceGetQueue(device)!!
            val hardware = type == WGPUAdapterType_DiscreteGPU || type == WGPUAdapterType_IntegratedGPU
            return WgpuContext(instance, adapter, device, queue, backend, name, hardware, type == WGPUAdapterType_CPU) to surface
        }

        /** Whether [instance] has any adapter. OpenGL is asked last: it opens a context to answer. */
        private fun hasAdapter(instance: WGPUInstance): Boolean = memScoped {
            val options = alloc<WGPUInstanceEnumerateAdapterOptions>()
            options.nextInChain = null
            listOf(WGPUInstanceBackend_Primary, WGPUInstanceBackend_GL).any {
                options.backends = it
                wgpuInstanceEnumerateAdapters(instance, options.ptr, null) > 0uL
            }
        }

        /**
         * Why the renderer cannot draw with [device], or null if it can. Its shaders read their
         * instances from a storage buffer in the vertex stage, which some OpenGL ES drivers do not
         * have (Arm's for Mali, and none before OpenGL ES 3.1). wgpu tells of it only when such a
         * binding is declared, so one is declared here, before a window counts on the device.
         */
        private fun unfit(device: WGPUDevice): String? = memScoped {
            val entry = zeroed<WGPUBindGroupLayoutEntry>()
            entry.visibility = WGPUShaderStage_Vertex or WGPUShaderStage_Fragment
            entry.buffer.type = WGPUBufferBindingType_ReadOnlyStorage
            val descriptor = zeroed<WGPUBindGroupLayoutDescriptor>()
            descriptor.entryCount = 1u
            descriptor.entries = entry.ptr
            wgpuDeviceCreateBindGroupLayout(device, descriptor.ptr)?.let { wgpuBindGroupLayoutRelease(it) }
            val error = kpui_wgpu_take_error()?.toKString() ?: return null
            // wgpu's own words for it fill half a screen.
            if ("VERTEX_STORAGE" in error) "its driver has no storage buffers for vertex shaders" else error
        }

        private val BACKENDS = mapOf(
            WGPUBackendType_Vulkan to "Vulkan",
            WGPUBackendType_Metal to "Metal",
            WGPUBackendType_D3D12 to "D3D12",
            WGPUBackendType_D3D11 to "D3D11",
            WGPUBackendType_OpenGL to "OpenGL",
            WGPUBackendType_OpenGLES to "OpenGLES",
        )
    }
}

/** The text of a `WGPUStringView`. */
internal fun WGPUStringView.text(): String {
    val bytes = data ?: return ""
    if (length == WGPU_STRLEN) return bytes.toKString()
    return bytes.readBytes(length.toInt()).decodeToString()
}

/** Points [view] at [text], which must live as long as the view is used. */
internal fun MemScope.set(view: WGPUStringView, text: String) {
    val bytes = text.encodeToByteArray()
    view.data = bytes.toCValues().ptr
    view.length = bytes.size.convert()
}

/** A [T] filled with zeros, as WebGPU's descriptors expect what is not set. */
internal inline fun <reified T : CStructVar> MemScope.zeroed(): T =
    alloc<T>().also { memset(it.ptr, 0, sizeOf<T>().convert()) }

/** [count] [T]s filled with zeros. */
internal inline fun <reified T : CStructVar> MemScope.zeroed(count: Int): CArrayPointer<T> =
    allocArray<T>(count).also { memset(it, 0, (sizeOf<T>() * count).convert()) }

/**
 * A texture of [width] by [height] pixels to draw into without a window, and the way back to the
 * CPU: [read] copies it into a buffer, maps that and returns the pixels. For tests and benchmarks.
 */
class OffscreenTarget(private val context: WgpuContext, val width: Int, val height: Int) {
    private val texture: WGPUTexture
    private val readback: WGPUBuffer

    /** The view the renderer draws into. */
    internal val view: WGPUTextureView

    // A copy from a texture to a buffer takes rows of a multiple of 256 bytes.
    private val bytesPerRow = (width * 4 + 255) / 256 * 256

    init {
        val usage = WGPUTextureUsage_RenderAttachment or WGPUTextureUsage_CopySrc or WGPUTextureUsage_TextureBinding
        val (texture, view) = createTexture(context, width, height, WGPUTextureFormat_RGBA8Unorm, usage)
        this.texture = texture
        this.view = view
        readback = memScoped {
            val descriptor = zeroed<WGPUBufferDescriptor>()
            descriptor.usage = WGPUBufferUsage_MapRead or WGPUBufferUsage_CopyDst
            descriptor.size = (bytesPerRow.toLong() * height).convert()
            wgpuDeviceCreateBuffer(context.device, descriptor.ptr)!!
        }
    }

    /** The pixels as premultiplied `0xAARRGGBB`, row after row, as the CPU renderer gives them. */
    fun read(): IntArray = memScoped {
        val encoder = wgpuDeviceCreateCommandEncoder(context.device, null)!!
        val source = zeroed<WGPUTexelCopyTextureInfo>()
        source.texture = texture
        source.aspect = WGPUTextureAspect_All
        val destination = zeroed<WGPUTexelCopyBufferInfo>()
        destination.buffer = readback
        destination.layout.bytesPerRow = bytesPerRow.convert()
        destination.layout.rowsPerImage = height.convert()
        val size = zeroed<WGPUExtent3D>()
        size.width = width.convert()
        size.height = height.convert()
        size.depthOrArrayLayers = 1u
        wgpuCommandEncoderCopyTextureToBuffer(encoder, source.ptr, destination.ptr, size.ptr)
        val commands = allocArray<WGPUCommandBufferVar>(1)
        commands[0] = wgpuCommandEncoderFinish(encoder, null)
        wgpuQueueSubmit(context.queue, 1u, commands)
        wgpuCommandBufferRelease(commands[0])
        wgpuCommandEncoderRelease(encoder)

        val total = bytesPerRow.toLong() * height
        check(kpui_wgpu_map_read(context.instance, context.device, readback, total.convert()) != 0) {
            "Reading the target failed: ${kpui_wgpu_message()?.toKString()}"
        }
        val data = wgpuBufferGetConstMappedRange(readback, 0u, total.convert())!!.reinterpret<ByteVar>()
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = y * bytesPerRow
            for (x in 0 until width) {
                // RGBA in memory.
                val at = row + 4 * x
                val r = data[at].toInt() and 0xFF
                val g = data[at + 1].toInt() and 0xFF
                val b = data[at + 2].toInt() and 0xFF
                val a = data[at + 3].toInt() and 0xFF
                pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        wgpuBufferUnmap(readback)
        context.checkErrors()
        pixels
    }

    fun close() {
        wgpuBufferRelease(readback)
        wgpuTextureViewRelease(view)
        wgpuTextureRelease(texture)
    }
}

/** Creates a 2D texture and a view of all of it. */
internal fun createTexture(
    context: WgpuContext,
    width: Int,
    height: Int,
    format: WGPUTextureFormat,
    usage: WGPUTextureUsage,
): Pair<WGPUTexture, WGPUTextureView> = memScoped {
    val descriptor = zeroed<WGPUTextureDescriptor>()
    descriptor.usage = usage
    descriptor.dimension = WGPUTextureDimension_2D
    descriptor.size.width = width.convert()
    descriptor.size.height = height.convert()
    descriptor.size.depthOrArrayLayers = 1u
    descriptor.format = format
    descriptor.mipLevelCount = 1u
    descriptor.sampleCount = 1u
    val texture = wgpuDeviceCreateTexture(context.device, descriptor.ptr)!!
    val view = wgpuTextureCreateView(texture, null)!!
    texture to view
}
