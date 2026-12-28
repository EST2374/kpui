@file:OptIn(UnsafeWasmMemoryApi::class)

package dev.kpui.web

import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

// The browser's WebGL 2 (a canvas's 'webgl2' context), reached through small pieces of
// JavaScript, for browsers without WebGPU. As in WebGpu.kt, its objects stay JavaScript objects,
// and what goes to the GPU in bulk is copied into linear memory first and handed over from
// there in one call.

/**
 * A WebGL 2 context. [create] makes one without a canvas on the page, for [WebGlTarget]s; a
 * [BrowserWindow] takes its canvas's. A page may hold only so many at once (sixteen in Chrome
 * on the desktop, fewer on phones): beyond that the browser takes the oldest away.
 */
class WebGlContext private constructor(internal val gl: JsAny) {
    /** Whether the browser took the context away (too many of them, a GPU reset, a sleeping tab). */
    val isLost: Boolean get() = jsGlIsLost(gl)

    /**
     * The first error WebGL reported since the last call, as its number, or 0: WebGL reports
     * what it rejects only when asked. For tests.
     */
    fun error(): Int = jsGlError(gl)

    /** Gives the context and everything made from it back to the browser. */
    fun close() = jsGlLose(gl)

    companion object {
        /** A context of its own, or null if the browser has no WebGL 2. */
        fun create(): WebGlContext? = jsGlOffscreen()?.let { WebGlContext(it) }

        /** The context of [canvas], which then has no other; null without WebGL 2. */
        internal fun of(canvas: JsAny): WebGlContext? = jsGlOf(canvas)?.let { WebGlContext(it) }
    }
}

// Neither depth nor stencil nor multisampling: the shaders work out the coverage of every
// pixel. No alpha: the canvas is opaque, as with WebGPU.
// With an alpha channel, for the holes through which native views behind the canvas show: a context
// has one for good or not at all.
private const val ATTRIBUTES =
    "{ alpha: true, antialias: false, depth: false, stencil: false, premultipliedAlpha: true, preserveDrawingBuffer: false }"

private fun jsGlOf(canvas: JsAny): JsAny? = js("canvas.getContext('webgl2', $ATTRIBUTES)")

private fun jsGlOffscreen(): JsAny? = js(
    """(() => {
        const canvas = typeof OffscreenCanvas !== 'undefined' ? new OffscreenCanvas(1, 1) : document.createElement('canvas');
        return canvas.getContext('webgl2', $ATTRIBUTES);
    })()""",
)

private fun jsGlIsLost(gl: JsAny): Boolean = js("gl.isContextLost()")

private fun jsGlError(gl: JsAny): Int = js("gl.getError()")

private fun jsGlLose(gl: JsAny) { js("{ const lose = gl.getExtension('WEBGL_lose_context'); if (lose) lose.loseContext(); }") }

/**
 * What every frame starts from: colours blended premultiplied over what is there, as the CPU
 * reference and Skia do, and nothing else between a fragment and its pixel.
 */
internal fun jsGlBegin(gl: JsAny) {
    js(
        """{
            gl.disable(gl.DEPTH_TEST);
            gl.disable(gl.STENCIL_TEST);
            gl.disable(gl.SCISSOR_TEST);
            gl.disable(gl.CULL_FACE);
            gl.disable(gl.DITHER);
            gl.enable(gl.BLEND);
            gl.blendEquation(gl.FUNC_ADD);
            gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
            gl.colorMask(true, true, true, true);
            gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1);
            gl.pixelStorei(gl.PACK_ALIGNMENT, 1);
        }""",
    )
}

/** Has what is drawn take away what is there, as much as it is opaque ([on]), or blend over it again. */
internal fun jsGlHoles(gl: JsAny, on: Boolean) { js("gl.blendFunc(on ? gl.ZERO : gl.ONE, gl.ONE_MINUS_SRC_ALPHA)") }

/**
 * A program of the two shaders, with its uniforms: the instances are texture 0, the page
 * texture 1. Fails with the compiler's words if a shader is rejected.
 */
internal fun jsGlProgram(gl: JsAny, vertex: String, fragment: String): JsAny = js(
    """(() => {
        const compile = (type, source) => {
            const shader = gl.createShader(type);
            gl.shaderSource(shader, source);
            gl.compileShader(shader);
            return shader;
        };
        const vs = compile(gl.VERTEX_SHADER, vertex);
        const fs = compile(gl.FRAGMENT_SHADER, fragment);
        const program = gl.createProgram();
        gl.attachShader(program, vs);
        gl.attachShader(program, fs);
        gl.linkProgram(program);
        if (!gl.getProgramParameter(program, gl.LINK_STATUS) && !gl.isContextLost()) {
            throw new Error('WebGL: ' + (gl.getShaderInfoLog(vs) || gl.getShaderInfoLog(fs) || gl.getProgramInfoLog(program)));
        }
        gl.deleteShader(vs);
        gl.deleteShader(fs);
        gl.useProgram(program);
        gl.uniform1i(gl.getUniformLocation(program, 'u_instances'), 0);
        gl.uniform1i(gl.getUniformLocation(program, 'u_page'), 1);
        gl.uniform1i(gl.getUniformLocation(program, 'u_backdrop'), 2);
        return {
            program,
            first: gl.getUniformLocation(program, 'u_first'),
            viewport: gl.getUniformLocation(program, 'u_viewport'),
        };
    })()""",
)

internal fun jsGlDeleteProgram(gl: JsAny, program: JsAny) { js("gl.deleteProgram(program.program)") }

internal const val GL_R8 = 0
internal const val GL_RGBA8 = 1
internal const val GL_RGBA32F = 2

/**
 * A texture of [width] × [height] texels of [kind], read texel by texel (`texelFetch`), so
 * without filtering: float textures cannot be filtered in plain WebGL 2 anyway.
 */
internal fun jsGlTexture(gl: JsAny, width: Int, height: Int, kind: Int): JsAny = js(
    """(() => {
        const texture = gl.createTexture();
        gl.activeTexture(gl.TEXTURE1);
        gl.bindTexture(gl.TEXTURE_2D, texture);
        gl.texStorage2D(gl.TEXTURE_2D, 1, kind === 0 ? gl.R8 : kind === 1 ? gl.RGBA8 : gl.RGBA32F, width, height);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
        return texture;
    })()""",
)

internal fun jsGlDeleteTexture(gl: JsAny, texture: JsAny?) { js("if (texture) gl.deleteTexture(texture)") }

/** A framebuffer that draws into [texture]. */
internal fun jsGlFramebuffer(gl: JsAny, texture: JsAny): JsAny = js(
    """(() => {
        const framebuffer = gl.createFramebuffer();
        gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer);
        gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, texture, 0);
        return framebuffer;
    })()""",
)

/**
 * A framebuffer that draws into [texture] with a depth buffer of its own, [width] × [height]:
 * the canvas has none (it would cost every page one), so triangles with depths are drawn into
 * this and laid onto the target after. Answers the framebuffer and the depth buffer.
 */
internal fun jsGlDepthFramebuffer(gl: JsAny, texture: JsAny, width: Int, height: Int): JsAny = js(
    """(() => {
        const framebuffer = gl.createFramebuffer();
        gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer);
        gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, texture, 0);
        const depth = gl.createRenderbuffer();
        gl.bindRenderbuffer(gl.RENDERBUFFER, depth);
        gl.renderbufferStorage(gl.RENDERBUFFER, gl.DEPTH_COMPONENT24, width, height);
        gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.DEPTH_ATTACHMENT, gl.RENDERBUFFER, depth);
        return { framebuffer, depth };
    })()""",
)

internal fun jsGlDeleteDepthFramebuffer(gl: JsAny, target: JsAny?) {
    js("if (target) { gl.deleteFramebuffer(target.framebuffer); gl.deleteRenderbuffer(target.depth); }")
}

/**
 * Draws into [target] (from [jsGlDepthFramebuffer]) from here on, cleared to transparent and
 * to the furthest depth, with the depth test on: the nearest wins, the later of two as near.
 */
internal fun jsGlBeginDepth(gl: JsAny, target: JsAny, width: Int, height: Int) {
    js(
        """{
            gl.bindFramebuffer(gl.FRAMEBUFFER, target.framebuffer);
            gl.viewport(0, 0, width, height);
            gl.clearColor(0, 0, 0, 0);
            gl.clearDepth(1);
            gl.depthMask(true);
            gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);
            gl.enable(gl.DEPTH_TEST);
            gl.depthFunc(gl.LEQUAL);
        }""",
    )
}

/** Turns the depth test of [jsGlBeginDepth] off again. */
internal fun jsGlEndDepth(gl: JsAny) { js("gl.disable(gl.DEPTH_TEST)") }

internal fun jsGlDeleteFramebuffer(gl: JsAny, framebuffer: JsAny?) { js("if (framebuffer) gl.deleteFramebuffer(framebuffer)") }

private fun jsGlWriteFloats(memory: JsAny, gl: JsAny, texture: JsAny, address: Int, width: Int, rows: Int) {
    js(
        """{
            const floats = width * rows * 4;
            // A view where the memory is aligned for one, which the allocator's is; else a copy.
            const data = address % 4 === 0
                ? new Float32Array(memory.buffer, address, floats)
                : new Float32Array(memory.buffer.slice(address, address + floats * 4));
            gl.activeTexture(gl.TEXTURE0);
            gl.bindTexture(gl.TEXTURE_2D, texture);
            gl.texSubImage2D(gl.TEXTURE_2D, 0, 0, 0, width, rows, gl.RGBA, gl.FLOAT, data);
        }""",
    )
}

/**
 * Writes the first [floats] numbers of [data] into [texture], four a texel, in rows of [width]
 * texels from the top; the rest of the last row is written too, with whatever the memory holds.
 */
internal fun glWriteFloats(gl: JsAny, texture: JsAny, data: FloatArray, floats: Int, width: Int) {
    if (floats == 0) return
    val rows = (floats + width * 4 - 1) / (width * 4)
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(rows * width * 16)
        var p = at
        for (i in 0 until floats) {
            p.storeInt(data[i].toRawBits())
            p += 4
        }
        jsGlWriteFloats(wasmMemory, gl, texture, at.address.toInt(), width, rows)
    }
}

private fun jsGlWriteBytes(
    memory: JsAny, gl: JsAny, texture: JsAny, address: Int, size: Int, rowLength: Int,
    x: Int, y: Int, width: Int, height: Int, red: Boolean,
) {
    js(
        """{
            gl.activeTexture(gl.TEXTURE1);
            gl.bindTexture(gl.TEXTURE_2D, texture);
            gl.pixelStorei(gl.UNPACK_ROW_LENGTH, rowLength);
            gl.texSubImage2D(gl.TEXTURE_2D, 0, x, y, width, height, red ? gl.RED : gl.RGBA, gl.UNSIGNED_BYTE,
                new Uint8Array(memory.buffer, address, size));
            gl.pixelStorei(gl.UNPACK_ROW_LENGTH, 0);
        }""",
    )
}

/**
 * Writes [size] bytes of [pixels] from [offset], rows [rowLength] texels apart, into the
 * rectangle ([x], [y], [width], [height]) of [texture]: one byte a texel if [red], else four.
 */
internal fun glWriteBytes(
    gl: JsAny, texture: JsAny, pixels: ByteArray, offset: Int, size: Int, rowLength: Int,
    x: Int, y: Int, width: Int, height: Int, red: Boolean,
) {
    if (size <= 0) return
    withScopedMemoryAllocator { allocator ->
        val at = allocator.allocate(size)
        copyInto(at, pixels, offset, size)
        jsGlWriteBytes(wasmMemory, gl, texture, at.address.toInt(), size, rowLength, x, y, width, height, red)
    }
}

/**
 * Draws into [framebuffer] from here on, or into the canvas if null, [width] × [height]
 * pixels; with [clear] (r, g, b, a) it is filled first.
 */
internal fun jsGlTarget(
    gl: JsAny, framebuffer: JsAny?, width: Int, height: Int, clear: Boolean, r: Float, g: Float, b: Float, a: Float,
) {
    js(
        """{
            gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer);
            gl.viewport(0, 0, width, height);
            if (clear) {
                gl.clearColor(r, g, b, a);
                gl.clear(gl.COLOR_BUFFER_BIT);
            }
        }""",
    )
}

/**
 * Draws [count] instances from [first] with [program], [vertices] vertices each, reading
 * [instances] and, where the program has one, [page].
 */
internal fun jsGlDraw(
    gl: JsAny, program: JsAny, instances: JsAny, page: JsAny?, width: Float, height: Float,
    first: Int, count: Int, vertices: Int, backdrop: JsAny? = null,
) {
    js(
        """{
            gl.useProgram(program.program);
            gl.uniform2f(program.viewport, width, height);
            gl.uniform1i(program.first, first);
            gl.activeTexture(gl.TEXTURE0);
            gl.bindTexture(gl.TEXTURE_2D, instances);
            // Bound anew for every draw, also to nothing: a layer's texture must not stay
            // bound while the layer is drawn into.
            gl.activeTexture(gl.TEXTURE1);
            gl.bindTexture(gl.TEXTURE_2D, page);
            gl.activeTexture(gl.TEXTURE2);
            gl.bindTexture(gl.TEXTURE_2D, backdrop);
            gl.drawArraysInstanced(gl.TRIANGLES, 0, vertices, count);
        }""",
    )
}

/**
 * The pixels of [framebuffer], [width] × [height] of RGBA8, as a `Uint8Array` of rows from the
 * top: WebGL reads them from the bottom.
 */
internal fun jsGlRead(gl: JsAny, framebuffer: JsAny?, width: Int, height: Int): JsAny = js(
    """(() => {
        gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer);
        const stride = width * 4;
        const upwards = new Uint8Array(stride * height);
        gl.readPixels(0, 0, width, height, gl.RGBA, gl.UNSIGNED_BYTE, upwards);
        const out = new Uint8Array(stride * height);
        for (let y = 0; y < height; y++) out.set(upwards.subarray((height - 1 - y) * stride, (height - y) * stride), y * stride);
        return out;
    })()""",
)

/** Tells [onLost] and [onRestored] when the browser takes [canvas]'s context away and gives it back. */
internal fun jsGlWatch(canvas: JsAny, onLost: () -> Unit, onRestored: () -> Unit) {
    js(
        """{
            // Without preventDefault the context is never given back.
            const lost = e => { e.preventDefault(); onLost(); };
            const restored = () => onRestored();
            canvas.addEventListener('webglcontextlost', lost);
            canvas.addEventListener('webglcontextrestored', restored);
            canvas.kpuiUnwatch = () => {
                canvas.removeEventListener('webglcontextlost', lost);
                canvas.removeEventListener('webglcontextrestored', restored);
                delete canvas.kpuiUnwatch;
            };
        }""",
    )
}

internal fun jsGlUnwatch(canvas: JsAny) { js("if (canvas.kpuiUnwatch) canvas.kpuiUnwatch()") }
