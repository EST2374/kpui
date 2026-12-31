package dev.kpui.native

import dev.kpui.gpu.GlDevice
import dev.kpui.gpu.GlRenderer
import dev.kpui.gpu.GlTexels
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.native.gles.*
import kotlinx.cinterop.*

/**
 * Draws [GpuFrame]s with OpenGL ES 3.0 (roadmap M11, part 4), for machines without a usable
 * Vulkan: [GlRenderer], which draws with WebGL 2 in the browser too, on the bindings of gles.def.
 */
internal class GlesRenderer(private val context: GlesContext, atlas: GlyphAtlas, images: ImageStore?) {
    private val renderer: GlRenderer<GlName>

    init {
        context.makeCurrent()
        renderer = GlRenderer(GlesDevice, atlas, images)
    }

    /**
     * Draws [frame] into [target], or into the context's window if null; either must be as large
     * as the frame. With a [clear] colour (premultiplied RGBA, 0 to 1) it is filled first.
     */
    fun render(frame: GpuFrame, target: GlesTarget?, clear: FloatArray? = null) {
        context.makeCurrent()
        renderer.render(frame, target?.framebuffer, clear)
    }

    fun close() {
        context.makeCurrent()
        renderer.close()
    }
}

/** An object of OpenGL's by its number: a texture, a framebuffer with its [depth] buffer, or a program with its uniforms. */
internal class GlName(val id: UInt, val depth: UInt = 0u, val viewport: Int = -1, val first: Int = -1)

/** What [GlRenderer] asks of OpenGL, in the context that is current. */
private object GlesDevice : GlDevice<GlName> {
    // Without robustness extensions OpenGL ES does not tell of a lost context, and Mesa loses none.
    override val isLost: Boolean get() = false

    override fun begin() = kpui_gl_begin()

    override fun holes(on: Boolean) = kpui_gl_holes(if (on) 1 else 0)

    override fun program(vertex: String, fragment: String): GlName = memScoped {
        val log = allocArray<ByteVar>(LOG_SIZE)
        val program = kpui_gl_program(vertex, fragment, log, LOG_SIZE)
        check(program != 0u) { "OpenGL ES: ${log.toKString()}" }
        GlName(program, viewport = kpui_gl_uniform(program, "u_viewport"), first = kpui_gl_uniform(program, "u_first"))
    }

    override fun deleteProgram(program: GlName) = kpui_gl_delete_program(program.id)

    override fun texture(width: Int, height: Int, texels: GlTexels): GlName = GlName(kpui_gl_texture(width, height, texels.ordinal))

    override fun deleteTexture(texture: GlName) = kpui_gl_delete_texture(texture.id)

    override fun framebuffer(texture: GlName): GlName = GlName(kpui_gl_framebuffer(texture.id))

    override fun deleteFramebuffer(framebuffer: GlName) = kpui_gl_delete_framebuffer(framebuffer.id)

    override fun depthFramebuffer(texture: GlName, width: Int, height: Int): GlName {
        val framebuffer = kpui_gl_framebuffer(texture.id)
        return GlName(framebuffer, depth = kpui_gl_depth_buffer(framebuffer, width, height))
    }

    override fun deleteDepthFramebuffer(framebuffer: GlName) {
        kpui_gl_delete_framebuffer(framebuffer.id)
        kpui_gl_delete_depth_buffer(framebuffer.depth)
    }

    override fun beginDepth(framebuffer: GlName, width: Int, height: Int) = kpui_gl_begin_depth(framebuffer.id, width, height)

    override fun endDepth() = kpui_gl_end_depth()

    override fun writeFloats(texture: GlName, data: FloatArray, floats: Int, width: Int) =
        data.usePinned { kpui_gl_write_floats(texture.id, it.addressOf(0), floats, width) }

    override fun writeBytes(
        texture: GlName, pixels: ByteArray, offset: Int, size: Int, rowLength: Int,
        x: Int, y: Int, width: Int, height: Int, red: Boolean,
    ) {
        if (size <= 0) return
        pixels.usePinned { kpui_gl_write_bytes(texture.id, it.addressOf(offset), rowLength, x, y, width, height, if (red) 1 else 0) }
    }

    override fun target(framebuffer: GlName?, width: Int, height: Int, clear: FloatArray?) {
        kpui_gl_target(framebuffer?.id ?: 0u, width, height)
        if (clear != null) kpui_gl_clear(clear[0], clear[1], clear[2], clear[3])
    }

    override fun draw(
        program: GlName, instances: GlName, page: GlName?, width: Float, height: Float,
        first: Int, count: Int, vertices: Int, backdrop: GlName?,
    ) = kpui_gl_draw(
        program.id, program.viewport, program.first, instances.id, page?.id ?: 0u, backdrop?.id ?: 0u,
        width, height, first, count, vertices,
    )

    private const val LOG_SIZE = 4096
}

/** A texture to draw into without a window, whose pixels can be read back: [OffscreenTarget] for OpenGL ES. */
internal class GlesTarget(private val context: GlesContext, val width: Int, val height: Int) {
    private val texture: GlName
    val framebuffer: GlName

    init {
        context.makeCurrent()
        texture = GlesDevice.texture(width, height, GlTexels.Color)
        framebuffer = GlesDevice.framebuffer(texture)
    }

    /** The pixels as premultiplied `0xAARRGGBB`, row after row, as the CPU renderer gives them. */
    fun read(): IntArray {
        context.makeCurrent()
        return readGles(framebuffer, width, height).also { context.checkErrors() }
    }

    fun close() {
        context.makeCurrent()
        GlesDevice.deleteFramebuffer(framebuffer)
        GlesDevice.deleteTexture(texture)
    }
}

/** The pixels of [framebuffer], or of the current context's window if null, as `0xAARRGGBB` from the top left. */
internal fun readGles(framebuffer: GlName?, width: Int, height: Int): IntArray {
    val rgba = ByteArray(width * height * 4)
    rgba.usePinned { kpui_gl_read(framebuffer?.id ?: 0u, width, height, it.addressOf(0)) }
    return IntArray(width * height) { i ->
        // OpenGL counts the rows from the bottom.
        val at = 4 * ((height - 1 - i / width) * width + i % width)
        fun channel(c: Int) = rgba[at + c].toInt() and 0xFF
        (channel(3) shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
    }
}
