package dev.kpui.web

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.ImageTextures
import kotlin.math.max

/**
 * Draws [GpuFrame]s with the browser's WebGL 2, where it has no WebGPU: the same batches, atlas
 * uploads and draw calls as [WebGpuRenderer], with the same shaders in WebGL's language
 * ([GlslShaders]). One program per kind of instance, the atlas pages and the images as textures,
 * and a texture per open layer. WebGL 2 has no storage buffers, so the instances go to the GPU
 * as textures of four floats a texel, and each draw command of the frame becomes one instanced
 * draw call. Triangles with depths are drawn into a texture with a depth buffer of its own and
 * laid onto the target after, as a layer is: the canvas has no depth buffer.
 *
 * [images] has the pixels of the frames' images; the [dev.kpui.gpu.SceneBatcher] must use the
 * same. A renderer belongs to its [context]: when the browser takes the context away
 * ([WebGlContext.isLost]) and gives it back, make a new one, which uploads the atlas again.
 */
class WebGlRenderer(
    private val context: WebGlContext,
    private val atlas: GlyphAtlas,
    images: ImageStore? = null,
) {
    private val gl = context.gl

    private val quadProgram = jsGlProgram(gl, GlslShaders.QUAD_VERTEX, GlslShaders.QUAD_FRAGMENT)
    private val shadowProgram = jsGlProgram(gl, GlslShaders.SHADOW_VERTEX, GlslShaders.SHADOW_FRAGMENT)
    private val glyphProgram = jsGlProgram(gl, GlslShaders.GLYPH_VERTEX, GlslShaders.GLYPH_FRAGMENT)
    private val colorGlyphProgram = jsGlProgram(gl, GlslShaders.GLYPH_VERTEX, GlslShaders.COLOR_GLYPH_FRAGMENT)
    private val imageProgram = jsGlProgram(gl, GlslShaders.IMAGE_VERTEX, GlslShaders.IMAGE_FRAGMENT)
    private val triangleProgram = jsGlProgram(gl, GlslShaders.TRIANGLE_VERTEX, GlslShaders.TRIANGLE_FRAGMENT)
    private val depthTriangleProgram =
        jsGlProgram(gl, GlslShaders.DEPTH_TRIANGLE_VERTEX, GlslShaders.DEPTH_TRIANGLE_FRAGMENT)
    private val pictureTriangleProgram =
        jsGlProgram(gl, GlslShaders.PICTURE_TRIANGLE_VERTEX, GlslShaders.PICTURE_TRIANGLE_FRAGMENT)
    private val depthPictureTriangleProgram =
        jsGlProgram(gl, GlslShaders.DEPTH_PICTURE_TRIANGLE_VERTEX, GlslShaders.PICTURE_TRIANGLE_FRAGMENT)
    private val finishTriangleProgram =
        jsGlProgram(gl, GlslShaders.FINISH_TRIANGLE_VERTEX, GlslShaders.FINISH_TRIANGLE_FRAGMENT)
    private val depthFinishTriangleProgram =
        jsGlProgram(gl, GlslShaders.DEPTH_FINISH_TRIANGLE_VERTEX, GlslShaders.FINISH_TRIANGLE_FRAGMENT)
    private val layerProgram = jsGlProgram(gl, GlslShaders.LAYER_VERTEX, GlslShaders.LAYER_FRAGMENT)
    private val blendProgram = jsGlProgram(gl, GlslShaders.LAYER_VERTEX, GlslShaders.BLEND_FRAGMENT)

    /**
     * A texture of instances, [GlslShaders.INSTANCE_ROW] texels wide and as many rows as were
     * ever needed. A texture may be 2048 rows high in every WebGL 2, 16384 on most GPUs: 160,000
     * quads of one frame at the least, which no window comes near.
     */
    private inner class Instances {
        var texture: JsAny? = null
        var rows = 0

        fun upload(data: FloatArray, floats: Int) {
            val row = GlslShaders.INSTANCE_ROW * 4
            val needed = max((floats + row - 1) / row, 1)
            if (needed > rows) {
                jsGlDeleteTexture(gl, texture)
                rows = max(needed, rows * 2)
                texture = jsGlTexture(gl, GlslShaders.INSTANCE_ROW, rows, GL_RGBA32F)
            }
            glWriteFloats(gl, texture!!, data, floats, GlslShaders.INSTANCE_ROW)
        }

        fun release() = jsGlDeleteTexture(gl, texture)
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
    private val pageTextures = ArrayList<JsAny>()
    private val imageTextures = ImageTextures(images, ::imageTexture) { jsGlDeleteTexture(gl, it) }
    private val layers = ArrayList<Layer>()
    private var spareLayer: Layer? = null

    private class Layer(val texture: JsAny, val framebuffer: JsAny, val width: Int, val height: Int)

    // Where triangles with depths are drawn first: a texture and its framebuffer with a depth
    // buffer, as large as the last frame that had them.
    private var depthTexture: JsAny? = null
    private var depthTarget: JsAny? = null
    private var depthWidth = 0
    private var depthHeight = 0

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
    internal fun render(frame: GpuFrame, framebuffer: JsAny?, clear: FloatArray?) {
        if (context.isLost) return
        jsGlBegin(gl)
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
        fun draw(program: JsAny, instances: Instances, page: JsAny?, c: Int, vertices: Int = 6) =
            jsGlDraw(gl, program, instances.texture!!, page, width, height, frame.first(c), frame.count(c), vertices)

        // The targets of the passes: the frame's, then one framebuffer per layer that is open.
        val targets = ArrayList<JsAny?>()
        targets.add(framebuffer)
        target(framebuffer, frame, clear)
        var layer = 0
        val layerIndices = ArrayList<Int>()
        for (c in 0 until frame.commandCount) {
            when (frame.kind(c)) {
                GpuFrame.DRAW_QUADS -> draw(quadProgram, quads, null, c)
                GpuFrame.DRAW_HOLES -> {
                    jsGlHoles(gl, true)
                    draw(quadProgram, quads, null, c)
                    jsGlHoles(gl, false)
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
                    if (!frame.sharesDepth(c)) jsGlBeginDepth(gl, depthTarget(frame.width, frame.height), frame.width, frame.height)
                    val texture = if (frame.drawsImage(c)) imageTextures[frame.texture(c)] else null
                    if (texture != null && frame.kind(c) == GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES) {
                        draw(depthFinishTriangleProgram, finishTriangles, texture, c, vertices = 3)
                    } else if (texture != null) {
                        draw(depthPictureTriangleProgram, pictureTriangles, texture, c, vertices = 3)
                    } else if (!frame.drawsImage(c)) {
                        draw(depthTriangleProgram, triangles, null, c, vertices = 3)
                    }
                    if (!frame.sharesDepth(c + 1)) {
                        jsGlEndDepth(gl)
                        target(targets[targets.size - 1], frame, null)
                        jsGlDraw(gl, layerProgram, layerOpacities.texture!!, depthTexture, width, height, opaque, 1, 6)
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
                        jsGlDraw(gl, blendProgram, layerOpacities.texture!!, drawn.texture, width, height, index, 1, 6, outer.texture)
                        layers[below] = mixed
                        targets[below + 1] = mixed.framebuffer
                        spareLayer = outer
                    } else {
                        target(targets[targets.size - 1], frame, null)
                        jsGlDraw(gl, layerProgram, layerOpacities.texture!!, drawn.texture, width, height, index, 1, 6)
                    }
                }
            }
        }
    }

    private fun target(framebuffer: JsAny?, frame: GpuFrame, clear: FloatArray?) =
        if (clear == null) {
            jsGlTarget(gl, framebuffer, frame.width, frame.height, false, 0f, 0f, 0f, 0f)
        } else {
            jsGlTarget(gl, framebuffer, frame.width, frame.height, true, clear[0], clear[1], clear[2], clear[3])
        }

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
                pageTextures.add(jsGlTexture(gl, size, size, if (color) GL_RGBA8 else GL_R8))
                whole = true
            }
            val dirty = page.dirty
            if (whole) {
                glWriteBytes(gl, pageTextures[page.id], page.pixels, 0, size * size * bytes, size, 0, 0, size, size, !page.color)
            } else if (dirty[2] > dirty[0]) {
                // The changed rectangle is written straight from the page's pixels, a row of the page apart.
                val first = (dirty[1] * size + dirty[0]) * bytes
                val last = ((dirty[3] - 1) * size + dirty[2]) * bytes
                glWriteBytes(
                    gl, pageTextures[page.id], page.pixels, first, last - first, size,
                    dirty[0], dirty[1], dirty[2] - dirty[0], dirty[3] - dirty[1], !page.color,
                )
            }
        }
        atlas.markUploaded()
    }

    /** A texture with the pixels of image [id] of [store]. */
    private fun imageTexture(store: ImageStore, id: Int): JsAny {
        val width = store.width(id)
        val height = store.height(id)
        val made = jsGlTexture(gl, width, height, GL_RGBA8)
        glWriteBytes(gl, made, store.pixels(id), 0, width * height * 4, width, 0, 0, width, height, red = false)
        return made
    }

    /** The framebuffer with a depth buffer, made again when the frame's size changes. */
    private fun depthTarget(width: Int, height: Int): JsAny {
        depthTarget?.let { if (depthWidth == width && depthHeight == height) return it }
        releaseDepth()
        val texture = jsGlTexture(gl, width, height, GL_RGBA8)
        val made = jsGlDepthFramebuffer(gl, texture, width, height)
        depthTexture = texture
        depthTarget = made
        depthWidth = width
        depthHeight = height
        return made
    }

    private fun releaseDepth() {
        jsGlDeleteDepthFramebuffer(gl, depthTarget)
        jsGlDeleteTexture(gl, depthTexture)
        depthTarget = null
        depthTexture = null
    }

    private fun layer(depth: Int, width: Int, height: Int): Layer {
        val existing = layers.getOrNull(depth)
        if (existing != null && existing.width == width && existing.height == height) return existing
        release(existing)
        val made = layer(width, height)
        if (depth < layers.size) layers[depth] = made else layers.add(made)
        return made
    }

    private fun layer(width: Int, height: Int): Layer {
        val texture = jsGlTexture(gl, width, height, GL_RGBA8)
        return Layer(texture, jsGlFramebuffer(gl, texture), width, height)
    }

    /** What a layer that mixes with the one around it is drawn into. */
    private fun spareLayer(width: Int, height: Int): Layer {
        spareLayer?.let { if (it.width == width && it.height == height) return it }
        release(spareLayer)
        return layer(width, height).also { spareLayer = it }
    }

    private fun release(layer: Layer?) {
        if (layer == null) return
        jsGlDeleteFramebuffer(gl, layer.framebuffer)
        jsGlDeleteTexture(gl, layer.texture)
    }

    /** Releases the GPU's memory for the textures and programs; the renderer cannot draw after. */
    fun close() {
        for (texture in pageTextures) jsGlDeleteTexture(gl, texture)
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
            jsGlDeleteProgram(gl, program)
        }
    }

    private companion object {
        val TRANSPARENT = floatArrayOf(0f, 0f, 0f, 0f)
    }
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
