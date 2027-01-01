package dev.kpui.web

import dev.kpui.gpu.GlDevice
import dev.kpui.gpu.GlRenderer
import dev.kpui.gpu.GlTexels
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore

/**
 * Draws [GpuFrame]s with the browser's WebGL 2, where it has no WebGPU: [GlRenderer], which
 * `kpui-native` draws with too, on the browser's bindings ([WebGlDevice]).
 *
 * [images] has the pixels of the frames' images; the [dev.kpui.gpu.SceneBatcher] must use the
 * same. A renderer belongs to its [context]: when the browser takes the context away
 * ([WebGlContext.isLost]) and gives it back, make a new one, which uploads the atlas again.
 */
class WebGlRenderer(context: WebGlContext, atlas: GlyphAtlas, images: ImageStore? = null) {
    private val renderer = GlRenderer(WebGlDevice(context), atlas, images)

    /**
     * Draws [frame] into [target], which must be as large as the frame. With a [clear] colour
     * (premultiplied RGBA, 0 to 1) the target is filled with it first; without, the frame is
     * drawn over what is there.
     */
    fun render(frame: GpuFrame, target: WebGlTarget, clear: FloatArray? = null) = render(frame, target.framebuffer, clear)

    /**
     * Draws [frame] into [framebuffer], or into the context's canvas if null; either must be as
     * large as the frame.
     */
    internal fun render(frame: GpuFrame, framebuffer: JsAny?, clear: FloatArray?) = renderer.render(frame, framebuffer, clear)

    /** Releases the GPU's memory for the textures and programs; the renderer cannot draw after. */
    fun close() = renderer.close()
}

/** What [GlRenderer] asks of OpenGL, answered by a WebGL 2 context (WebGl.kt). */
private class WebGlDevice(private val context: WebGlContext) : GlDevice<JsAny> {
    private val gl = context.gl

    override val isLost: Boolean get() = context.isLost

    override fun begin() = jsGlBegin(gl)

    override fun holes(on: Boolean) = jsGlHoles(gl, on)

    override fun program(vertex: String, fragment: String): JsAny = jsGlProgram(gl, vertex, fragment)

    override fun deleteProgram(program: JsAny) = jsGlDeleteProgram(gl, program)

    override fun texture(width: Int, height: Int, texels: GlTexels): JsAny = jsGlTexture(
        gl, width, height,
        when (texels) {
            GlTexels.Red -> GL_R8
            GlTexels.Color -> GL_RGBA8
            GlTexels.Floats -> GL_RGBA32F
        },
    )

    override fun deleteTexture(texture: JsAny) = jsGlDeleteTexture(gl, texture)

    override fun framebuffer(texture: JsAny): JsAny = jsGlFramebuffer(gl, texture)

    override fun deleteFramebuffer(framebuffer: JsAny) = jsGlDeleteFramebuffer(gl, framebuffer)

    override fun depthFramebuffer(texture: JsAny, width: Int, height: Int): JsAny = jsGlDepthFramebuffer(gl, texture, width, height)

    override fun deleteDepthFramebuffer(framebuffer: JsAny) = jsGlDeleteDepthFramebuffer(gl, framebuffer)

    override fun beginDepth(framebuffer: JsAny, width: Int, height: Int) = jsGlBeginDepth(gl, framebuffer, width, height)

    override fun endDepth() = jsGlEndDepth(gl)

    override fun writeFloats(texture: JsAny, data: FloatArray, floats: Int, width: Int) = glWriteFloats(gl, texture, data, floats, width)

    override fun writeBytes(
        texture: JsAny, pixels: ByteArray, offset: Int, size: Int, rowLength: Int,
        x: Int, y: Int, width: Int, height: Int, red: Boolean,
    ) = glWriteBytes(gl, texture, pixels, offset, size, rowLength, x, y, width, height, red)

    override fun target(framebuffer: JsAny?, width: Int, height: Int, clear: FloatArray?) =
        if (clear == null) {
            jsGlTarget(gl, framebuffer, width, height, false, 0f, 0f, 0f, 0f)
        } else {
            jsGlTarget(gl, framebuffer, width, height, true, clear[0], clear[1], clear[2], clear[3])
        }

    override fun draw(
        program: JsAny, instances: JsAny, page: JsAny?, width: Float, height: Float,
        first: Int, count: Int, vertices: Int, backdrop: JsAny?,
    ) = jsGlDraw(gl, program, instances, page, width, height, first, count, vertices, backdrop)
}

/**
 * A texture to draw into without a canvas, [width] × [height] pixels of RGBA8, whose pixels can
 * be read back ([read]): for tests and screenshots, as [OffscreenTarget] is with WebGPU.
 */
class WebGlTarget(private val context: WebGlContext, val width: Int, val height: Int) {
    private val texture = jsGlTexture(context.gl, width, height, GL_RGBA8)
    internal val framebuffer = jsGlFramebuffer(context.gl, texture)

    /** The pixels drawn so far as ARGB, premultiplied, row after row. */
    fun read(): IntArray {
        val rgba = readInts(jsGlRead(context.gl, framebuffer, width, height), width * height)
        // Each Int is the bytes R, G, B, A read little-endian: 0xAABBGGRR.
        for (i in rgba.indices) {
            val p = rgba[i]
            rgba[i] = (p and 0xFF00FF00.toInt()) or ((p and 0xFF) shl 16) or ((p ushr 16) and 0xFF)
        }
        return rgba
    }

    fun close() {
        jsGlDeleteFramebuffer(context.gl, framebuffer)
        jsGlDeleteTexture(context.gl, texture)
    }
}
