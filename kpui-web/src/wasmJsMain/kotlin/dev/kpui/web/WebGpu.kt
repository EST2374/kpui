@file:OptIn(UnsafeWasmMemoryApi::class)

package dev.kpui.web

import kotlinx.coroutines.await
import kotlin.js.Promise
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// The browser's WebGPU (navigator.gpu), reached through small pieces of JavaScript. Its objects
// stay JavaScript objects that Kotlin holds as JsAny. What goes to the GPU in bulk (instances,
// atlas pages, images) is first copied into the module's linear memory, a loop of stores in
// WebAssembly, and handed to the queue from there in one call: a call per number would cost
// more than the frame.

/** Whether the page has WebGPU at all; it may still have no adapter. */
internal fun hasWebGpu(): Boolean = js("typeof navigator !== 'undefined' && !!navigator.gpu")

private fun jsRequestDevice(): Promise<JsAny?> = js(
    """(async () => {
        const adapter = await navigator.gpu.requestAdapter();
        if (!adapter) return null;
        const device = await adapter.requestDevice();
        return device;
    })()""",
)

internal fun jsQueue(device: JsAny): JsAny = js("device.queue")

/** The format a canvas of this browser shows without converting (`bgra8unorm` on most). */
internal fun jsPreferredFormat(): String = js("navigator.gpu.getPreferredCanvasFormat()")

/** The browser's GPU device and its queue; [create] answers null where the page has none. */
class WebGpuContext private constructor(internal val device: JsAny) {
    internal val queue: JsAny = jsQueue(device)

    /** Releases the device; nothing made from it can be used after. */
    fun close() = jsDestroy(device)

    companion object {
        /** Asks the browser for a GPU device, or null if it has no WebGPU or no adapter. */
        suspend fun create(): WebGpuContext? {
            if (!hasWebGpu()) return null
            val device = try {
                jsRequestDevice().await<JsAny?>()
            } catch (e: Throwable) {
                null
            } ?: return null
            return WebGpuContext(device)
        }
    }
}

private fun jsDestroy(o: JsAny) { js("o.destroy()") }

private fun jsWriteBuffer(memory: JsAny, queue: JsAny, buffer: JsAny, address: Int, size: Int) {
    js("queue.writeBuffer(buffer, 0, memory.buffer, address, size)")
}

private fun jsWriteTexture(
    memory: JsAny, queue: JsAny, texture: JsAny, address: Int, size: Int, bytesPerRow: Int,
    x: Int, y: Int, width: Int, height: Int,
) {
    js(
        """queue.writeTexture(
            { texture, origin: { x, y } },
            new Uint8Array(memory.buffer, address, size),
            { offset: 0, bytesPerRow, rowsPerImage: height },
            { width, height })""",
    )
}

/** Writes the first [floats] numbers of [data] to the start of [buffer]. */
internal fun writeBuffer(queue: JsAny, buffer: JsAny, data: FloatArray, floats: Int) {
    if (floats == 0) return
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(floats * 4)
        var p = at
        for (i in 0 until floats) {
            p.storeInt(data[i].toRawBits())
            p += 4
        }
        jsWriteBuffer(wasmMemory, queue, buffer, at.address.toInt(), floats * 4)
    }
}

/**
 * Writes [size] bytes of [pixels] from [offset], rows [bytesPerRow] apart, into the rectangle
 * ([x], [y], [width], [height]) of [texture].
 */
internal fun writeTexture(
    queue: JsAny, texture: JsAny, pixels: ByteArray, offset: Int, size: Int, bytesPerRow: Int,
    x: Int, y: Int, width: Int, height: Int,
) {
    if (size <= 0) return
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(size)
        copyInto(at, pixels, offset, size)
        jsWriteTexture(wasmMemory, queue, texture, at.address.toInt(), size, bytesPerRow, x, y, width, height)
    }
}

/** Copies [size] bytes of [bytes] from [offset] into linear memory at [at]. */
internal fun copyInto(at: Pointer, bytes: ByteArray, offset: Int, size: Int) {
    var p = at
    var i = offset
    val words = size / 4
    // Four bytes a store, little-endian as WebAssembly's memory is.
    repeat(words) {
        p.storeInt(
            (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8) or
                ((bytes[i + 2].toInt() and 0xFF) shl 16) or (bytes[i + 3].toInt() shl 24),
        )
        p += 4
        i += 4
    }
    for (k in 0 until size - words * 4) (p + k).storeByte(bytes[i + k])
}

/**
 * The first [count] numbers of a typed array or `ArrayBuffer` from JavaScript, four bytes each,
 * little-endian: one copy into linear memory, then loads.
 */
internal fun readInts(source: JsAny, count: Int): IntArray = withScopedMemoryAllocator { allocator ->
    val at = allocator.allocate(count * 4)
    jsCopyToMemory(wasmMemory, source, at.address.toInt(), count * 4)
    val out = IntArray(count)
    var p = at
    for (i in 0 until count) {
        out[i] = p.loadInt()
        p += 4
    }
    out
}

private fun jsCopyToMemory(memory: JsAny, source: JsAny, address: Int, size: Int) {
    js(
        """new Uint8Array(memory.buffer, address, size).set(
            source instanceof ArrayBuffer ? new Uint8Array(source, 0, size) : new Uint8Array(source.buffer, source.byteOffset, size))""",
    )
}

/**
 * A `Uint8ClampedArray` copy of [ints] (`0xAABBGGRR` read little-endian is the bytes R, G, B, A),
 * for `ImageData`.
 */
internal fun clampedBytes(ints: IntArray): JsAny = withScopedMemoryAllocator { allocator ->
    val at = allocator.allocate(ints.size * 4)
    var p = at
    for (v in ints) {
        p.storeInt(v)
        p += 4
    }
    jsClampedCopy(wasmMemory, at.address.toInt(), ints.size * 4)
}

private fun jsClampedCopy(memory: JsAny, address: Int, size: Int): JsAny =
    js("new Uint8ClampedArray(memory.buffer, address, size).slice()")

// ---------------------------------------------------------------------------------------------
// Objects. The usage and stage numbers are WebGPU's (GPUBufferUsage, GPUTextureUsage, ...).
// ---------------------------------------------------------------------------------------------

internal const val BUFFER_COPY_DST = 0x8
internal const val BUFFER_UNIFORM = 0x40
internal const val BUFFER_STORAGE = 0x80
internal const val TEXTURE_COPY_SRC = 0x1
internal const val TEXTURE_COPY_DST = 0x2
internal const val TEXTURE_BINDING = 0x4
internal const val TEXTURE_RENDER_ATTACHMENT = 0x10

internal fun jsCreateBuffer(device: JsAny, size: Int, usage: Int): JsAny = js("device.createBuffer({ size, usage })")

internal fun jsCreateTexture(device: JsAny, width: Int, height: Int, format: String, usage: Int): JsAny =
    js("device.createTexture({ size: { width, height }, format, usage })")

internal fun jsCreateView(texture: JsAny): JsAny = js("texture.createView()")

internal fun jsShaderModule(device: JsAny, code: String): JsAny = js("device.createShaderModule({ code })")

/** The layout of group 0: the viewport (uniform) and a storage buffer of instances. */
internal fun jsInstanceLayout(device: JsAny): JsAny = js(
    """device.createBindGroupLayout({ entries: [
        { binding: 0, visibility: GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT, buffer: { type: 'uniform' } },
        { binding: 1, visibility: GPUShaderStage.VERTEX | GPUShaderStage.FRAGMENT, buffer: { type: 'read-only-storage' } },
    ] })""",
)

/** The layout of group 1: one texture, read by the fragment shader. */
internal fun jsTextureLayout(device: JsAny): JsAny = js(
    """device.createBindGroupLayout({ entries: [
        { binding: 0, visibility: GPUShaderStage.FRAGMENT, texture: { sampleType: 'float', viewDimension: '2d' } },
    ] })""",
)

internal fun jsPipelineLayout(device: JsAny, first: JsAny, second: JsAny?, third: JsAny? = null): JsAny =
    js("device.createPipelineLayout({ bindGroupLayouts: [first, second, third].filter(group => group) })")

/** A pipeline that blends premultiplied colours over what is there, as the CPU reference and Skia do. */
internal fun jsPipeline(device: JsAny, layout: JsAny, module: JsAny, vertex: String, fragment: String, format: String): JsAny = js(
    """device.createRenderPipeline({
        layout,
        vertex: { module, entryPoint: vertex },
        fragment: { module, entryPoint: fragment, targets: [{
            format,
            blend: {
                color: { operation: 'add', srcFactor: 'one', dstFactor: 'one-minus-src-alpha' },
                alpha: { operation: 'add', srcFactor: 'one', dstFactor: 'one-minus-src-alpha' },
            },
        }] },
        primitive: { topology: 'triangle-list', frontFace: 'ccw', cullMode: 'none' },
    })""",
)

/** [jsPipeline] for [dev.kpui.gpu.GpuFrame.DRAW_HOLES]: takes away what is there as much as the fragment is opaque. */
internal fun jsHolePipeline(device: JsAny, layout: JsAny, module: JsAny, vertex: String, fragment: String, format: String): JsAny = js(
    """device.createRenderPipeline({
        layout,
        vertex: { module, entryPoint: vertex },
        fragment: { module, entryPoint: fragment, targets: [{
            format,
            blend: {
                color: { operation: 'add', srcFactor: 'zero', dstFactor: 'one-minus-src-alpha' },
                alpha: { operation: 'add', srcFactor: 'zero', dstFactor: 'one-minus-src-alpha' },
            },
        }] },
        primitive: { topology: 'triangle-list', frontFace: 'ccw', cullMode: 'none' },
    })""",
)

/**
 * [jsPipeline] with a depth buffer of `depth32float`: the nearest wins, the later of two as
 * near, and each fragment that is drawn writes its depth.
 */
internal fun jsDepthPipeline(device: JsAny, layout: JsAny, module: JsAny, vertex: String, fragment: String, format: String): JsAny = js(
    """device.createRenderPipeline({
        layout,
        vertex: { module, entryPoint: vertex },
        fragment: { module, entryPoint: fragment, targets: [{
            format,
            blend: {
                color: { operation: 'add', srcFactor: 'one', dstFactor: 'one-minus-src-alpha' },
                alpha: { operation: 'add', srcFactor: 'one', dstFactor: 'one-minus-src-alpha' },
            },
        }] },
        primitive: { topology: 'triangle-list', frontFace: 'ccw', cullMode: 'none' },
        depthStencil: { format: 'depth32float', depthWriteEnabled: true, depthCompare: 'less-equal' },
    })""",
)

internal fun jsBufferGroup(device: JsAny, layout: JsAny, viewport: JsAny, instances: JsAny): JsAny = js(
    """device.createBindGroup({ layout, entries: [
        { binding: 0, resource: { buffer: viewport, size: 16 } },
        { binding: 1, resource: { buffer: instances } },
    ] })""",
)

internal fun jsTextureGroup(device: JsAny, layout: JsAny, view: JsAny): JsAny =
    js("device.createBindGroup({ layout, entries: [{ binding: 0, resource: view }] })")

internal fun jsEncoder(device: JsAny): JsAny = js("device.createCommandEncoder()")

/** A render pass into [view]; with [clear] (r, g, b, a) the view is filled first, else drawn over. */
internal fun jsBeginPass(encoder: JsAny, view: JsAny, clear: Boolean, r: Double, g: Double, b: Double, a: Double): JsAny = js(
    """encoder.beginRenderPass({ colorAttachments: [{
        view,
        loadOp: clear ? 'clear' : 'load',
        storeOp: 'store',
        clearValue: { r, g, b, a },
    }] })""",
)

/** A render pass that draws over [view] with the depth buffer [depth], cleared to the furthest. */
internal fun jsBeginDepthPass(encoder: JsAny, view: JsAny, depth: JsAny): JsAny = js(
    """encoder.beginRenderPass({
        colorAttachments: [{ view, loadOp: 'load', storeOp: 'store' }],
        depthStencilAttachment: { view: depth, depthLoadOp: 'clear', depthStoreOp: 'discard', depthClearValue: 1 },
    })""",
)

internal fun jsDraw(
    pass: JsAny, pipeline: JsAny, instances: JsAny, texture: JsAny?, first: Int, count: Int, backdrop: JsAny? = null,
) {
    js(
        """{
            pass.setPipeline(pipeline);
            pass.setBindGroup(0, instances);
            if (texture) pass.setBindGroup(1, texture);
            if (backdrop) pass.setBindGroup(2, backdrop);
            pass.draw(6, count, 0, first);
        }""",
    )
}

internal fun jsEnd(pass: JsAny) { js("pass.end()") }

internal fun jsSubmit(queue: JsAny, encoder: JsAny) { js("queue.submit([encoder.finish()])") }

internal fun jsRelease(o: JsAny?) { js("if (o && o.destroy) o.destroy()") }

/**
 * Copies [texture] (RGBA8, [width] × [height]) into a buffer and answers with its pixels as an
 * `ArrayBuffer` of rows [width] × 4 bytes long, once the GPU has drawn them.
 */
internal fun jsReadTexture(device: JsAny, texture: JsAny, width: Int, height: Int): Promise<JsAny> = js(
    """(async () => {
        const stride = Math.ceil(width * 4 / 256) * 256;
        const buffer = device.createBuffer({ size: stride * height, usage: GPUBufferUsage.COPY_DST | GPUBufferUsage.MAP_READ });
        const encoder = device.createCommandEncoder();
        encoder.copyTextureToBuffer({ texture }, { buffer, bytesPerRow: stride }, { width, height });
        device.queue.submit([encoder.finish()]);
        await buffer.mapAsync(GPUMapMode.READ);
        const mapped = new Uint8Array(buffer.getMappedRange());
        const out = new Uint8Array(width * 4 * height);
        for (let y = 0; y < height; y++) out.set(mapped.subarray(y * stride, y * stride + width * 4), y * width * 4);
        buffer.unmap();
        buffer.destroy();
        return out.buffer;
    })()""",
)

/** Starts collecting validation errors, which WebGPU otherwise only logs. */
internal fun jsPushErrors(device: JsAny) { js("device.pushErrorScope('validation')") }

/** The first validation error since [jsPushErrors], or null. */
internal fun jsPopErrors(device: JsAny): Promise<JsAny?> =
    js("device.popErrorScope().then(e => e ? e.message : null)")

/** Runs [block] and fails with the first validation error WebGPU reported meanwhile. */
internal suspend fun <T> WebGpuContext.checked(block: () -> T): T {
    jsPushErrors(device)
    val result = block()
    val error = jsPopErrors(device).await<JsAny?>()
    if (error != null) error("WebGPU: ${(error as JsString).toString()}")
    return result
}
