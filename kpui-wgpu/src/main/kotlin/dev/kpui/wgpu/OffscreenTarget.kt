package dev.kpui.wgpu

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType

/**
 * A texture of [width] by [height] pixels to draw into without a window, and the way back to
 * the CPU: [read] copies it into a buffer, maps that and returns the pixels. For tests and for
 * screenshots of the GPU renderer.
 */
class OffscreenTarget(private val context: WgpuContext, val width: Int, val height: Int) : AutoCloseable {
    private val lib = context.lib
    private val texture: MemorySegment
    private val readback: MemorySegment

    /** The view to draw into, see [WgpuRenderer.render]. */
    val view: MemorySegment

    // A copy from a texture to a buffer takes rows of a multiple of 256 bytes.
    private val bytesPerRow = (width * 4 + 255) / 256 * 256

    init {
        val (texture, view) = createTexture(
            context, width, height, Enums.TextureFormat_RGBA8Unorm,
            Enums.TextureUsage_RenderAttachment or Enums.TextureUsage_CopySrc or Enums.TextureUsage_TextureBinding,
        )
        this.texture = texture
        this.view = view
        readback = Arena.ofConfined().use { scope ->
            val descriptor = Structs.BufferDescriptor.allocate(scope)
            Structs.BufferDescriptor.write(descriptor)
                .long("usage", Enums.BufferUsage_MapRead or Enums.BufferUsage_CopyDst)
                .long("size", bytesPerRow.toLong() * height)
            lib.deviceCreateBuffer.invoke(context.device, descriptor) as MemorySegment
        }
    }

    /** The pixels as premultiplied ARGB, row after row: the format the Skia renderer's tests use. */
    fun read(): IntArray = Arena.ofConfined().use { scope ->
        val encoder = lib.deviceCreateCommandEncoder.invoke(context.device, MemorySegment.NULL) as MemorySegment
        val source = Structs.TexelCopyTextureInfo.allocate(scope)
        Structs.TexelCopyTextureInfo.write(source).ptr("texture", texture).int("aspect", Enums.TextureAspect_All)
        val destination = Structs.TexelCopyBufferInfo.allocate(scope)
        Structs.TexelCopyBufferInfo.write(destination).ptr("buffer", readback)
            .int("layout.bytesPerRow", bytesPerRow).int("layout.rowsPerImage", height)
        val size = Structs.Extent3D.allocate(scope)
        Structs.Extent3D.write(size).int("width", width).int("height", height).int("depthOrArrayLayers", 1)
        lib.commandEncoderCopyTextureToBuffer.invoke(encoder, source, destination, size)
        val commands = lib.commandEncoderFinish.invoke(encoder, MemorySegment.NULL) as MemorySegment
        val list = scope.allocate(ValueLayout.ADDRESS)
        list.set(ValueLayout.ADDRESS, 0, commands)
        lib.queueSubmit.invoke(context.queue, 1L, list)
        lib.commandBufferRelease.invoke(commands)
        lib.commandEncoderRelease.invoke(encoder)

        val total = bytesPerRow.toLong() * height
        val info = Structs.CallbackInfo.allocate(scope)
        Structs.CallbackInfo.write(info).int("mode", Enums.CallbackMode_AllowSpontaneous).ptr("callback", mapped)
        Callbacks.done = false
        lib.bufferMapAsync.invoke(scope, readback, Enums.MapMode_Read, 0L, total, info)
        context.waitForCallback(wait = true)
        check(Callbacks.status == Enums.MapAsyncStatus_Success) { "Reading the target failed: ${Callbacks.message}" }
        val data = (lib.bufferGetConstMappedRange.invoke(readback, 0L, total) as MemorySegment).reinterpret(total)
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val row = y.toLong() * bytesPerRow
            for (x in 0 until width) {
                // RGBA in memory; the tests compare ARGB.
                val rgba = data.get(ValueLayout.JAVA_INT_UNALIGNED, row + 4L * x)
                val r = rgba and 0xFF
                val g = (rgba ushr 8) and 0xFF
                val b = (rgba ushr 16) and 0xFF
                val a = (rgba ushr 24) and 0xFF
                pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        lib.bufferUnmap.invoke(readback)
        context.checkErrors()
        pixels
    }

    override fun close() {
        lib.bufferRelease.invoke(readback)
        lib.textureViewRelease.invoke(view)
        lib.textureRelease.invoke(texture)
    }

    private val mapped: MemorySegment by lazy {
        lib.upcall(
            MethodHandles.lookup().findStatic(
                Callbacks::class.java, "mapped",
                MethodType.methodType(
                    Void.TYPE, Int::class.javaPrimitiveType, MemorySegment::class.java,
                    MemorySegment::class.java, MemorySegment::class.java,
                ),
            ),
            FunctionDescriptor.ofVoid(ENUM, Structs.StringView.layout, PTR, PTR),
        )
    }
}
