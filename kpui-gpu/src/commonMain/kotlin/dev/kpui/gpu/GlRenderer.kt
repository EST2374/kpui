package dev.kpui.gpu

import kotlin.math.max

/** What a texel of a [GlDevice.texture] is. */
enum class GlTexels {
    /** One byte, read as red: the coverage of a glyph. */
    Red,

    /** Four bytes, premultiplied red, green, blue and alpha. */
    Color,

    /** Four 32-bit floats: a `vec4` of an instance. */
    Floats,
}

/**
 * What [GlRenderer] asks of OpenGL ES 3.0 or WebGL 2, each of them a few calls that belong
 * together. [T] is what the binding calls its textures, framebuffers and programs. All of it runs
 * on the thread and with the context the objects were made with.
 */
interface GlDevice<T : Any> {
    /** Whether the context is gone, with everything made in it; nothing is drawn then. */
    val isLost: Boolean

    /**
     * What every frame starts from: colours blended premultiplied over what is there, as the CPU
     * reference and Skia do, and nothing else between a fragment and its pixel.
     */
    fun begin()

    /** Has what is drawn take away what is there, as much as it is opaque ([on]), or blend over it again. */
    fun holes(on: Boolean)

    /**
     * A program of the two shaders of [GlslShaders]: its instances are texture 0, the page texture
     * 1, the backdrop texture 2. Fails with the compiler's words if a shader is rejected.
     */
    fun program(vertex: String, fragment: String): T

    fun deleteProgram(program: T)

    /** A texture of [width] × [height] texels, read texel by texel (`texelFetch`), so without filtering. */
    fun texture(width: Int, height: Int, texels: GlTexels): T

    fun deleteTexture(texture: T)

    /** A framebuffer that draws into [texture]. */
    fun framebuffer(texture: T): T

    fun deleteFramebuffer(framebuffer: T)

    /** A framebuffer that draws into [texture] with a depth buffer of its own, [width] × [height]. */
    fun depthFramebuffer(texture: T, width: Int, height: Int): T

    /** Deletes a [depthFramebuffer] and its depth buffer. */
    fun deleteDepthFramebuffer(framebuffer: T)

    /**
     * Draws into [framebuffer] (a [depthFramebuffer]) from here on, cleared to transparent and to
     * the furthest depth, with the depth test on: the nearest wins, the later of two as near.
     */
    fun beginDepth(framebuffer: T, width: Int, height: Int)

    /** Turns the depth test of [beginDepth] off again. */
    fun endDepth()

    /**
     * Writes the first [floats] numbers of [data] into [texture], four a texel, in rows of [width]
     * texels from the top. The rest of the last row may be written too, with anything.
     */
    fun writeFloats(texture: T, data: FloatArray, floats: Int, width: Int)

    /**
     * Writes the bytes of [pixels] from [offset] on, [size] of them, in rows [rowLength] texels
     * apart, into the rectangle ([x], [y], [width], [height]) of [texture]: one byte a texel if
     * [red], else four.
     */
    fun writeBytes(
        texture: T, pixels: ByteArray, offset: Int, size: Int, rowLength: Int,
        x: Int, y: Int, width: Int, height: Int, red: Boolean,
    )

    /**
     * Draws into [framebuffer] from here on, or into the window if null, [width] × [height]
     * pixels; with a [clear] colour (red, green, blue, alpha) it is filled first.
     */
    fun target(framebuffer: T?, width: Int, height: Int, clear: FloatArray?)

    /**
     * Draws [count] instances from [first] with [program], [vertices] vertices each, reading
     * [instances] and, where the program has them, [page] and [backdrop]. All three textures are
     * bound anew for every draw, also to nothing: a layer's texture must not stay bound while the
     * layer is drawn into.
     */
    fun draw(
        program: T, instances: T, page: T?, width: Float, height: Float,
        first: Int, count: Int, vertices: Int, backdrop: T?,
    )
}

/**
 * Draws [GpuFrame]s with OpenGL ES 3.0 or WebGL 2, where there is no WebGPU or none that can draw
 * them: the same batches, atlas uploads and draw calls as the WebGPU renderers, with the same
 * shaders in GLSL ([GlslShaders]). One program per kind of instance, the atlas pages and the
 * images as textures, and a texture per open layer. There are no storage buffers, so the
 * instances go to the GPU as textures of four floats a texel, and each draw command of the frame
 * becomes one instanced draw call. Triangles with depths are drawn into a texture with a depth
 * buffer of its own and laid onto the target after, as a layer is: a window has no depth buffer.
 *
 * [images] has the pixels of the frames' images; the [SceneBatcher] must use the same. A renderer
 * belongs to its [device]'s context: after that was lost, make a new one, which uploads the atlas
 * again.
 */
class GlRenderer<T : Any>(
    private val device: GlDevice<T>,
    private val atlas: GlyphAtlas,
    images: ImageStore? = null,
) {
    private val quadProgram = device.program(GlslShaders.QUAD_VERTEX, GlslShaders.QUAD_FRAGMENT)
    private val shadowProgram = device.program(GlslShaders.SHADOW_VERTEX, GlslShaders.SHADOW_FRAGMENT)
    private val glyphProgram = device.program(GlslShaders.GLYPH_VERTEX, GlslShaders.GLYPH_FRAGMENT)
    private val colorGlyphProgram = device.program(GlslShaders.GLYPH_VERTEX, GlslShaders.COLOR_GLYPH_FRAGMENT)
    private val imageProgram = device.program(GlslShaders.IMAGE_VERTEX, GlslShaders.IMAGE_FRAGMENT)
    private val triangleProgram = device.program(GlslShaders.TRIANGLE_VERTEX, GlslShaders.TRIANGLE_FRAGMENT)
    private val depthTriangleProgram =
        device.program(GlslShaders.DEPTH_TRIANGLE_VERTEX, GlslShaders.DEPTH_TRIANGLE_FRAGMENT)
    private val pictureTriangleProgram =
        device.program(GlslShaders.PICTURE_TRIANGLE_VERTEX, GlslShaders.PICTURE_TRIANGLE_FRAGMENT)
    private val depthPictureTriangleProgram =
        device.program(GlslShaders.DEPTH_PICTURE_TRIANGLE_VERTEX, GlslShaders.PICTURE_TRIANGLE_FRAGMENT)
    private val finishTriangleProgram =
        device.program(GlslShaders.FINISH_TRIANGLE_VERTEX, GlslShaders.FINISH_TRIANGLE_FRAGMENT)
    private val depthFinishTriangleProgram =
        device.program(GlslShaders.DEPTH_FINISH_TRIANGLE_VERTEX, GlslShaders.FINISH_TRIANGLE_FRAGMENT)
    private val layerProgram = device.program(GlslShaders.LAYER_VERTEX, GlslShaders.LAYER_FRAGMENT)
    private val blendProgram = device.program(GlslShaders.LAYER_VERTEX, GlslShaders.BLEND_FRAGMENT)

    /**
     * A texture of instances, [GlslShaders.INSTANCE_ROW] texels wide and as many rows as were
     * ever needed. A texture may be 2048 rows high in every OpenGL ES 3.0 and WebGL 2, 16384 on most GPUs: 160,000
     * quads of one frame at the least, which no window comes near.
     */
    private inner class Instances {
        var texture: T? = null
        var rows = 0

        fun upload(data: FloatArray, floats: Int) {
            val row = GlslShaders.INSTANCE_ROW * 4
            val needed = max((floats + row - 1) / row, 1)
            if (needed > rows) {
                texture?.let { device.deleteTexture(it) }
                rows = max(needed, rows * 2)
                texture = device.texture(GlslShaders.INSTANCE_ROW, rows, GlTexels.Floats)
            }
            if (floats > 0) device.writeFloats(texture!!, data, floats, GlslShaders.INSTANCE_ROW)
        }

        fun release() { texture?.let { device.deleteTexture(it) } }
    }

    private val quads = Instances()
    private val shadows = Instances()
    private val glyphs = Instances()
    private val pictures = Instances()
    private val triangles = Instances()
    private val pictureTriangles = Instances()
    private val finishTriangles = Instances()
    private val layerOpacities = Instances()
    private var opacities = FloatArray(GpuFrame.LAYER_FLOATS * 16)

    // Textures of the atlas pages, by page id, of the images, by image id, and of the layers,
    // by depth, each of those with the framebuffer that draws into it.
    private val pageTextures = ArrayList<T>()
    private val imageTextures = ImageTextures(images, ::imageTexture) { device.deleteTexture(it) }
    private val layers = ArrayList<Layer<T>>()
    private var spareLayer: Layer<T>? = null

    private class Layer<T>(val texture: T, val framebuffer: T, val width: Int, val height: Int)

    // Where triangles with depths are drawn first: a texture and its framebuffer with a depth
    // buffer, as large as the last frame that had them.
    private var depthTexture: T? = null
    private var depthTarget: T? = null
    private var depthWidth = 0
    private var depthHeight = 0

    /**
     * Draws [frame] into [framebuffer], or into the window or canvas if null; either must be as
     * large as the frame. With a [clear] colour (premultiplied RGBA, 0 to 1) it is filled first;
     * without, the frame is drawn over what is there.
     */
    fun render(frame: GpuFrame, framebuffer: T?, clear: FloatArray? = null) {
        if (device.isLost) return
        device.begin()
        uploadAtlas()
        imageTextures.releaseForgotten()
        quads.upload(frame.quads.data, frame.quads.count * frame.quads.stride)
        shadows.upload(frame.shadows.data, frame.shadows.count * frame.shadows.stride)
        glyphs.upload(frame.glyphs.data, frame.glyphs.count * frame.glyphs.stride)
        pictures.upload(frame.images.data, frame.images.count * frame.images.stride)
        triangles.upload(frame.triangles.data, frame.triangles.count * frame.triangles.stride)
        pictureTriangles.upload(frame.pictureTriangles.data, frame.pictureTriangles.count * frame.pictureTriangles.stride)
        finishTriangles.upload(frame.finishTriangles.data, frame.finishTriangles.count * frame.finishTriangles.stride)
        var layerCount = 0
        for (c in 0 until frame.commandCount) {
            if (frame.drawsImage(c)) imageTextures.prepare(frame.texture(c))
            if (frame.kind(c) == GpuFrame.BEGIN_LAYER) {
                if (GpuFrame.LAYER_FLOATS * (layerCount + 2) > opacities.size) opacities = opacities.copyOf(opacities.size * 2)
                frame.layerInstance(c, opacities, GpuFrame.LAYER_FLOATS * layerCount)
                layerCount++
            }
        }
        // After the layers, one drawn as it is for laying triangles with depths onto the target.
        val opaque = layerCount
        GpuFrame.plainLayerInstance(1f, opacities, GpuFrame.LAYER_FLOATS * opaque)
        layerOpacities.upload(opacities, GpuFrame.LAYER_FLOATS * (layerCount + 1))

        val width = frame.width.toFloat()
        val height = frame.height.toFloat()
        fun draw(program: T, instances: Instances, page: T?, c: Int, vertices: Int = 6) =
            device.draw(program, instances.texture!!, page, width, height, frame.first(c), frame.count(c), vertices, null)

        // The targets of the passes: the frame's, then one framebuffer per layer that is open.
        val targets = ArrayList<T?>()
        targets.add(framebuffer)
        target(framebuffer, frame, clear)
        var layer = 0
        val layerIndices = ArrayList<Int>()
        for (c in 0 until frame.commandCount) {
            when (frame.kind(c)) {
                GpuFrame.DRAW_QUADS -> draw(quadProgram, quads, null, c)
                GpuFrame.DRAW_HOLES -> {
                    device.holes(true)
                    draw(quadProgram, quads, null, c)
                    device.holes(false)
                }
                GpuFrame.DRAW_SHADOWS -> draw(shadowProgram, shadows, null, c)
                GpuFrame.DRAW_GLYPHS -> {
                    val page = atlas.pages[frame.texture(c)]
                    draw(if (page.color) colorGlyphProgram else glyphProgram, glyphs, pageTextures[page.id], c)
                }
                GpuFrame.DRAW_IMAGES -> {
                    val texture = imageTextures[frame.texture(c)] ?: continue
                    draw(imageProgram, pictures, texture, c)
                }
                GpuFrame.DRAW_TRIANGLES -> draw(triangleProgram, triangles, null, c, vertices = 3)
                GpuFrame.DRAW_PICTURE_TRIANGLES -> {
                    val texture = imageTextures[frame.texture(c)] ?: continue
                    draw(pictureTriangleProgram, pictureTriangles, texture, c, vertices = 3)
                }
                GpuFrame.DRAW_FINISH_TRIANGLES -> {
                    val texture = imageTextures[frame.texture(c)] ?: continue
                    draw(finishTriangleProgram, finishTriangles, texture, c, vertices = 3)
                }
                GpuFrame.DRAW_DEPTH_TRIANGLES, GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES, GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES -> {
                    if (!frame.sharesDepth(c)) device.beginDepth(depthTarget(frame.width, frame.height), frame.width, frame.height)
                    val texture = if (frame.drawsImage(c)) imageTextures[frame.texture(c)] else null
                    if (texture != null && frame.kind(c) == GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES) {
                        draw(depthFinishTriangleProgram, finishTriangles, texture, c, vertices = 3)
                    } else if (texture != null) {
                        draw(depthPictureTriangleProgram, pictureTriangles, texture, c, vertices = 3)
                    } else if (!frame.drawsImage(c)) {
                        draw(depthTriangleProgram, triangles, null, c, vertices = 3)
                    }
                    if (!frame.sharesDepth(c + 1)) {
                        device.endDepth()
                        target(targets[targets.size - 1], frame, null)
                        device.draw(layerProgram, layerOpacities.texture!!, depthTexture, width, height, opaque, 1, 6, null)
                    }
                }
                GpuFrame.BEGIN_LAYER -> {
                    val made = layer(targets.size - 1, frame.width, frame.height)
                    targets.add(made.framebuffer)
                    layerIndices.add(layer++)
                    target(made.framebuffer, frame, TRANSPARENT)
                }
                GpuFrame.END_LAYER -> {
                    if (targets.size < 2) continue
                    targets.removeAt(targets.size - 1)
                    val drawn = layers[targets.size - 1]
                    val index = layerIndices.removeAt(layerIndices.size - 1)
                    if (opacities[GpuFrame.LAYER_FLOATS * index + GpuFrame.LAYER_BLEND] > 0f) {
                        // Mixed with the outer layer into another texture, which takes its place.
                        val below = targets.size - 2
                        val outer = layers[below]
                        val mixed = spareLayer(frame.width, frame.height)
                        target(mixed.framebuffer, frame, TRANSPARENT)
                        device.draw(blendProgram, layerOpacities.texture!!, drawn.texture, width, height, index, 1, 6, outer.texture)
                        layers[below] = mixed
                        targets[below + 1] = mixed.framebuffer
                        spareLayer = outer
                    } else {
                        target(targets[targets.size - 1], frame, null)
                        device.draw(layerProgram, layerOpacities.texture!!, drawn.texture, width, height, index, 1, 6, null)
                    }
                }
            }
        }
    }

    private fun target(framebuffer: T?, frame: GpuFrame, clear: FloatArray?) =
        device.target(framebuffer, frame.width, frame.height, clear)

    // -----------------------------------------------------------------------------------------
    // Textures
    // -----------------------------------------------------------------------------------------

    /**
     * Brings the pages of the atlas to the GPU: a page this renderer has not seen as a whole,
     * whatever the atlas counts as changed (a renderer made after a lost context starts from
     * nothing), and of the others the changed parts.
     */
    private fun uploadAtlas() {
        val size = atlas.pageSize
        for (page in atlas.pages) {
            val bytes = if (page.color) 4 else 1
            var whole = false
            while (pageTextures.size <= page.id) {
                val color = atlas.pages[pageTextures.size].color
                pageTextures.add(device.texture(size, size, if (color) GlTexels.Color else GlTexels.Red))
                whole = true
            }
            val dirty = page.dirty
            if (whole) {
                device.writeBytes(pageTextures[page.id], page.pixels, 0, size * size * bytes, size, 0, 0, size, size, !page.color)
            } else if (dirty[2] > dirty[0]) {
                // The changed rectangle is written straight from the page's pixels, a row of the page apart.
                val first = (dirty[1] * size + dirty[0]) * bytes
                val last = ((dirty[3] - 1) * size + dirty[2]) * bytes
                device.writeBytes(
                    pageTextures[page.id], page.pixels, first, last - first, size,
                    dirty[0], dirty[1], dirty[2] - dirty[0], dirty[3] - dirty[1], !page.color,
                )
            }
        }
        atlas.markUploaded()
    }

    /** A texture with the pixels of image [id] of [store]. */
    private fun imageTexture(store: ImageStore, id: Int): T {
        val width = store.width(id)
        val height = store.height(id)
        val made = device.texture(width, height, GlTexels.Color)
        device.writeBytes(made, store.pixels(id), 0, width * height * 4, width, 0, 0, width, height, red = false)
        return made
    }

    /** The framebuffer with a depth buffer, made again when the frame's size changes. */
    private fun depthTarget(width: Int, height: Int): T {
        depthTarget?.let { if (depthWidth == width && depthHeight == height) return it }
        releaseDepth()
        val texture = device.texture(width, height, GlTexels.Color)
        val made = device.depthFramebuffer(texture, width, height)
        depthTexture = texture
        depthTarget = made
        depthWidth = width
        depthHeight = height
        return made
    }

    private fun releaseDepth() {
        depthTarget?.let { device.deleteDepthFramebuffer(it) }
        depthTexture?.let { device.deleteTexture(it) }
        depthTarget = null
        depthTexture = null
    }

    private fun layer(depth: Int, width: Int, height: Int): Layer<T> {
        val existing = layers.getOrNull(depth)
        if (existing != null && existing.width == width && existing.height == height) return existing
        release(existing)
        val made = layer(width, height)
        if (depth < layers.size) layers[depth] = made else layers.add(made)
        return made
    }

    private fun layer(width: Int, height: Int): Layer<T> {
        val texture = device.texture(width, height, GlTexels.Color)
        return Layer(texture, device.framebuffer(texture), width, height)
    }

    /** What a layer that mixes with the one around it is drawn into. */
    private fun spareLayer(width: Int, height: Int): Layer<T> {
        spareLayer?.let { if (it.width == width && it.height == height) return it }
        release(spareLayer)
        return layer(width, height).also { spareLayer = it }
    }

    private fun release(layer: Layer<T>?) {
        if (layer == null) return
        device.deleteFramebuffer(layer.framebuffer)
        device.deleteTexture(layer.texture)
    }

    /** Releases the GPU's memory for the textures and programs; the renderer cannot draw after. */
    fun close() {
        for (texture in pageTextures) device.deleteTexture(texture)
        for (layer in layers) release(layer)
        release(spareLayer)
        imageTextures.close()
        releaseDepth()
        for (instances in listOf(quads, shadows, glyphs, pictures, triangles, pictureTriangles, finishTriangles, layerOpacities)) instances.release()
        val programs = listOf(
            quadProgram, shadowProgram, glyphProgram, colorGlyphProgram, imageProgram, triangleProgram,
            depthTriangleProgram, pictureTriangleProgram, depthPictureTriangleProgram,
            finishTriangleProgram, depthFinishTriangleProgram, layerProgram, blendProgram,
        )
        for (program in programs) {
            device.deleteProgram(program)
        }
    }

    private companion object {
        val TRANSPARENT = floatArrayOf(0f, 0f, 0f, 0f)
    }
}
