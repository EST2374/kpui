package dev.kpui.web

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.ImageTextures
import dev.kpui.gpu.Shaders
import kotlinx.coroutines.await
import kotlin.math.max

/**
 * Draws [GpuFrame]s with the browser's WebGPU, as `WgpuRenderer` does with wgpu-native on the
 * JVM and the native desktop, with the same shaders ([Shaders]), which are WGSL, the browser's
 * own language: one pipeline per kind of instance, the atlas pages and the images as textures,
 * and a texture per open layer. Instances go to the GPU as they are, in storage buffers, and each
 * draw command of the frame becomes one draw call of six vertices per instance.
 *
 * [format] is the format of the textures it draws into: what the canvas takes
 * ([jsPreferredFormat]) for a page, `rgba8unorm` for [OffscreenTarget]s. [images] has the pixels
 * of the frames' images; the [dev.kpui.gpu.SceneBatcher] must use the same.
 */
class WebGpuRenderer(
    private val context: WebGpuContext,
    private val atlas: GlyphAtlas,
    images: ImageStore? = null,
    internal val format: String = "rgba8unorm",
) {
    private val device = context.device
    private val queue = context.queue

    private val module = jsShaderModule(device, Shaders.WGSL)
    private val instanceLayout = jsInstanceLayout(device)
    private val textureLayout = jsTextureLayout(device)
    private val plainLayout = jsPipelineLayout(device, instanceLayout, null)
    private val texturedLayout = jsPipelineLayout(device, instanceLayout, textureLayout)
    private val quadPipeline = pipeline(plainLayout, Shaders.QUAD_VERTEX, Shaders.QUAD_FRAGMENT)
    private val holePipeline = jsHolePipeline(device, plainLayout, module, Shaders.QUAD_VERTEX, Shaders.QUAD_FRAGMENT, format)
    private val shadowPipeline = pipeline(plainLayout, Shaders.SHADOW_VERTEX, Shaders.SHADOW_FRAGMENT)
    private val glyphPipeline = pipeline(texturedLayout, Shaders.GLYPH_VERTEX, Shaders.GLYPH_FRAGMENT)
    private val colorGlyphPipeline = pipeline(texturedLayout, Shaders.GLYPH_VERTEX, Shaders.COLOR_GLYPH_FRAGMENT)
    private val imagePipeline = pipeline(texturedLayout, Shaders.IMAGE_VERTEX, Shaders.IMAGE_FRAGMENT)
    private val trianglePipeline = pipeline(plainLayout, Shaders.TRIANGLE_VERTEX, Shaders.TRIANGLE_FRAGMENT)
    private val depthTrianglePipeline =
        jsDepthPipeline(device, plainLayout, module, Shaders.TRIANGLE_VERTEX, Shaders.DEPTH_TRIANGLE_FRAGMENT, format)
    private val pictureTrianglePipeline =
        pipeline(texturedLayout, Shaders.PICTURE_TRIANGLE_VERTEX, Shaders.PICTURE_TRIANGLE_FRAGMENT)
    private val depthPictureTrianglePipeline =
        jsDepthPipeline(device, texturedLayout, module, Shaders.PICTURE_TRIANGLE_VERTEX, Shaders.PICTURE_TRIANGLE_FRAGMENT, format)
    private val finishTrianglePipeline = pipeline(texturedLayout, Shaders.FINISH_TRIANGLE_VERTEX, Shaders.FINISH_TRIANGLE_FRAGMENT)
    private val depthFinishTrianglePipeline =
        jsDepthPipeline(device, texturedLayout, module, Shaders.FINISH_TRIANGLE_VERTEX, Shaders.FINISH_TRIANGLE_FRAGMENT, format)

    // The depth buffer of triangles with depths, as large as the last frame that had them.
    private var depthTexture: JsAny? = null
    private var depthView: JsAny? = null
    private var depthWidth = 0
    private var depthHeight = 0
    private val layerPipeline = pipeline(texturedLayout, Shaders.LAYER_VERTEX, Shaders.LAYER_FRAGMENT)
    private val blendPipeline =
        pipeline(jsPipelineLayout(device, instanceLayout, textureLayout, textureLayout), Shaders.LAYER_VERTEX, Shaders.BLEND_FRAGMENT)

    private val viewport = jsCreateBuffer(device, 16, BUFFER_UNIFORM or BUFFER_COPY_DST)
    private val viewportSize = FloatArray(4)

    /** A storage buffer of instances and the bind group that shows it to the shaders. */
    private inner class Instances {
        var buffer: JsAny? = null
        var size = 0
        var group: JsAny? = null

        fun upload(data: FloatArray, floats: Int) {
            val bytes = max(floats * 4, 256)
            if (bytes > size) {
                jsRelease(buffer)
                size = max(bytes, size * 2)
                val made = jsCreateBuffer(device, size, BUFFER_STORAGE or BUFFER_COPY_DST)
                buffer = made
                group = jsBufferGroup(device, instanceLayout, viewport, made)
            }
            writeBuffer(queue, buffer!!, data, floats)
        }

        fun release() = jsRelease(buffer)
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
    // by depth.
    private val pageTextures = ArrayList<Texture>()
    private val imageTextures = ImageTextures(images, ::imageTexture) { jsRelease(it.texture) }
    private val layerTextures = ArrayList<Texture>()
    private var spareTexture: Texture? = null

    private class Texture(val texture: JsAny, val view: JsAny, val group: JsAny, val width: Int, val height: Int)

    /**
     * Draws [frame] into [target], which must be as large as the frame. With a [clear] colour
     * (premultiplied RGBA, 0 to 1) the target is filled with it first; without, the frame is
     * drawn over what is there.
     */
    fun render(frame: GpuFrame, target: OffscreenTarget, clear: FloatArray? = null) = render(frame, target.view, clear)

    /** Draws [frame] into [view], a view of a texture of [format] as large as the frame. */
    internal fun render(frame: GpuFrame, view: JsAny, clear: FloatArray?) {
        uploadAtlas()
        imageTextures.releaseForgotten()
        quads.upload(frame.quads.data, frame.quads.count * frame.quads.stride)
        shadows.upload(frame.shadows.data, frame.shadows.count * frame.shadows.stride)
        glyphs.upload(frame.glyphs.data, frame.glyphs.count * frame.glyphs.stride)
        pictures.upload(frame.images.data, frame.images.count * frame.images.stride)
        triangles.upload(frame.triangles.data, frame.triangles.count * frame.triangles.stride)
        pictureTriangles.upload(frame.pictureTriangles.data, frame.pictureTriangles.count * frame.pictureTriangles.stride)
        finishTriangles.upload(frame.finishTriangles.data, frame.finishTriangles.count * frame.finishTriangles.stride)
        var layers = 0
        for (c in 0 until frame.commandCount) {
            if (frame.drawsImage(c)) imageTextures.prepare(frame.texture(c))
            if (frame.kind(c) == GpuFrame.BEGIN_LAYER) {
                if (GpuFrame.LAYER_FLOATS * (layers + 1) > opacities.size) opacities = opacities.copyOf(opacities.size * 2)
                frame.layerInstance(c, opacities, GpuFrame.LAYER_FLOATS * layers)
                layers++
            }
        }
        layerOpacities.upload(opacities, GpuFrame.LAYER_FLOATS * max(layers, 1))
        viewportSize[0] = frame.width.toFloat()
        viewportSize[1] = frame.height.toFloat()
        writeBuffer(queue, viewport, viewportSize, 4)

        val encoder = jsEncoder(device)
        // The targets of the passes: the frame's, then one texture per layer that is open.
        val targets = ArrayList<JsAny>()
        targets.add(view)
        var pass = beginPass(encoder, view, clear)
        var layer = 0
        val layerIndices = ArrayList<Int>()
        for (c in 0 until frame.commandCount) {
            when (frame.kind(c)) {
                GpuFrame.DRAW_QUADS -> jsDraw(pass, quadPipeline, quads.group!!, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_HOLES -> jsDraw(pass, holePipeline, quads.group!!, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_SHADOWS -> jsDraw(pass, shadowPipeline, shadows.group!!, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_GLYPHS -> {
                    val page = atlas.pages[frame.texture(c)]
                    val pipeline = if (page.color) colorGlyphPipeline else glyphPipeline
                    jsDraw(pass, pipeline, glyphs.group!!, pageTextures[page.id].group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_IMAGES -> {
                    val texture = imageTextures[frame.texture(c)] ?: continue
                    jsDraw(pass, imagePipeline, pictures.group!!, texture.group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_TRIANGLES ->
                    jsDraw(pass, trianglePipeline, triangles.group!!, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_PICTURE_TRIANGLES -> {
                    val texture = imageTextures[frame.texture(c)] ?: continue
                    jsDraw(pass, pictureTrianglePipeline, pictureTriangles.group!!, texture.group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_FINISH_TRIANGLES -> {
                    val texture = imageTextures[frame.texture(c)] ?: continue
                    jsDraw(pass, finishTrianglePipeline, finishTriangles.group!!, texture.group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_DEPTH_TRIANGLES, GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES, GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES -> {
                    // Those of one operation get a pass of their own onto the same target, with
                    // the depth buffer cleared.
                    val target = targets[targets.size - 1]
                    if (!frame.sharesDepth(c)) {
                        jsEnd(pass)
                        pass = jsBeginDepthPass(encoder, target, depthView(frame.width, frame.height))
                    }
                    val texture = if (frame.drawsImage(c)) imageTextures[frame.texture(c)] else null
                    if (texture != null && frame.kind(c) == GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES) {
                        jsDraw(pass, depthFinishTrianglePipeline, finishTriangles.group!!, texture.group, frame.first(c), frame.count(c))
                    } else if (texture != null) {
                        jsDraw(pass, depthPictureTrianglePipeline, pictureTriangles.group!!, texture.group, frame.first(c), frame.count(c))
                    } else if (!frame.drawsImage(c)) {
                        jsDraw(pass, depthTrianglePipeline, triangles.group!!, null, frame.first(c), frame.count(c))
                    }
                    if (!frame.sharesDepth(c + 1)) {
                        jsEnd(pass)
                        pass = beginPass(encoder, target, null)
                    }
                }
                GpuFrame.BEGIN_LAYER -> {
                    jsEnd(pass)
                    val texture = layerTexture(targets.size - 1, frame.width, frame.height)
                    targets.add(texture.view)
                    layerIndices.add(layer++)
                    pass = beginPass(encoder, texture.view, TRANSPARENT)
                }
                GpuFrame.END_LAYER -> {
                    if (targets.size < 2) continue
                    jsEnd(pass)
                    targets.removeAt(targets.size - 1)
                    val texture = layerTextures[targets.size - 1]
                    val index = layerIndices.removeAt(layerIndices.size - 1)
                    if (opacities[GpuFrame.LAYER_FLOATS * index + GpuFrame.LAYER_BLEND] > 0f) {
                        // Mixed with the outer layer into another texture, which takes its place.
                        val below = targets.size - 2
                        val outer = layerTextures[below]
                        val mixed = spareTexture(frame.width, frame.height)
                        pass = beginPass(encoder, mixed.view, TRANSPARENT)
                        jsDraw(pass, blendPipeline, layerOpacities.group!!, texture.group, index, 1, outer.group)
                        layerTextures[below] = mixed
                        targets[below + 1] = mixed.view
                        spareTexture = outer
                    } else {
                        pass = beginPass(encoder, targets[targets.size - 1], null)
                        jsDraw(pass, layerPipeline, layerOpacities.group!!, texture.group, index, 1)
                    }
                }
            }
        }
        jsEnd(pass)
        jsSubmit(queue, encoder)
    }

    private fun beginPass(encoder: JsAny, view: JsAny, clear: FloatArray?): JsAny =
        if (clear == null) {
            jsBeginPass(encoder, view, false, 0.0, 0.0, 0.0, 0.0)
        } else {
            jsBeginPass(encoder, view, true, clear[0].toDouble(), clear[1].toDouble(), clear[2].toDouble(), clear[3].toDouble())
        }

    // -----------------------------------------------------------------------------------------
    // Textures
    // -----------------------------------------------------------------------------------------

    /** Brings the pages of the atlas to the GPU: new pages as textures, changed parts as uploads. */
    private fun uploadAtlas() {
        for (page in atlas.pages) {
            while (pageTextures.size <= page.id) pageTextures.add(newPageTexture(atlas.pages[pageTextures.size]))
            val dirty = page.dirty
            if (dirty[2] <= dirty[0]) continue
            val bytes = if (page.color) 4 else 1
            // The changed rectangle is written straight from the page's pixels, a row of the page apart.
            val first = (dirty[1] * atlas.pageSize + dirty[0]) * bytes
            val last = ((dirty[3] - 1) * atlas.pageSize + dirty[2]) * bytes
            writeTexture(
                queue, pageTextures[page.id].texture, page.pixels, first, last - first, atlas.pageSize * bytes,
                dirty[0], dirty[1], dirty[2] - dirty[0], dirty[3] - dirty[1],
            )
        }
        atlas.markUploaded()
    }

    /** A texture with the pixels of image [id] of [store]. */
    private fun imageTexture(store: ImageStore, id: Int): Texture {
        val width = store.width(id)
        val height = store.height(id)
        val made = texture(width, height, "rgba8unorm", TEXTURE_BINDING or TEXTURE_COPY_DST)
        writeTexture(queue, made.texture, store.pixels(id), 0, width * height * 4, width * 4, 0, 0, width, height)
        return made
    }

    private fun newPageTexture(page: GlyphAtlas.Page): Texture = texture(
        atlas.pageSize, atlas.pageSize, if (page.color) "rgba8unorm" else "r8unorm", TEXTURE_BINDING or TEXTURE_COPY_DST,
    )

    /** The view of the depth buffer, made again when the frame's size changes. */
    private fun depthView(width: Int, height: Int): JsAny {
        depthView?.let { if (depthWidth == width && depthHeight == height) return it }
        jsRelease(depthTexture)
        val texture = jsCreateTexture(device, width, height, "depth32float", TEXTURE_RENDER_ATTACHMENT)
        val view = jsCreateView(texture)
        depthTexture = texture
        depthView = view
        depthWidth = width
        depthHeight = height
        return view
    }

    private fun layerTexture(depth: Int, width: Int, height: Int): Texture {
        val existing = layerTextures.getOrNull(depth)
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.let { jsRelease(it.texture) }
        val made = layerTexture(width, height)
        if (depth < layerTextures.size) layerTextures[depth] = made else layerTextures.add(made)
        return made
    }

    private fun layerTexture(width: Int, height: Int): Texture =
        texture(width, height, format, TEXTURE_RENDER_ATTACHMENT or TEXTURE_BINDING)

    /** What a layer that mixes with the one around it is drawn into. */
    private fun spareTexture(width: Int, height: Int): Texture {
        spareTexture?.let {
            if (it.width == width && it.height == height) return it
            jsRelease(it.texture)
        }
        return layerTexture(width, height).also { spareTexture = it }
    }

    private fun texture(width: Int, height: Int, format: String, usage: Int): Texture {
        val texture = jsCreateTexture(device, width, height, format, usage)
        val view = jsCreateView(texture)
        return Texture(texture, view, jsTextureGroup(device, textureLayout, view), width, height)
    }

    private fun pipeline(layout: JsAny, vertex: String, fragment: String): JsAny =
        jsPipeline(device, layout, module, vertex, fragment, format)

    /** Releases the GPU's memory for the textures and buffers; the renderer cannot draw after. */
    fun close() {
        for (texture in pageTextures) jsRelease(texture.texture)
        for (texture in layerTextures) jsRelease(texture.texture)
        jsRelease(spareTexture?.texture)
        imageTextures.close()
        jsRelease(depthTexture)
        for (instances in listOf(quads, shadows, glyphs, pictures, triangles, pictureTriangles, finishTriangles, layerOpacities)) instances.release()
        jsRelease(viewport)
    }

    private companion object {
        val TRANSPARENT = floatArrayOf(0f, 0f, 0f, 0f)
    }
}

/**
 * A texture to draw into without a canvas, [width] × [height] pixels of RGBA8, whose pixels can
 * be read back ([read]): for tests and screenshots.
 */
class OffscreenTarget(private val context: WebGpuContext, val width: Int, val height: Int) {
    internal val texture = jsCreateTexture(
        context.device, width, height, "rgba8unorm", TEXTURE_RENDER_ATTACHMENT or TEXTURE_BINDING or TEXTURE_COPY_SRC,
    )
    internal val view = jsCreateView(texture)

    /** The pixels drawn so far as ARGB, premultiplied, row after row, once the GPU has drawn them. */
    suspend fun read(): IntArray {
        val bytes = jsReadTexture(context.device, texture, width, height).await<JsAny>()
        val rgba = readInts(bytes, width * height)
        // Each Int is the bytes R, G, B, A read little-endian: 0xAABBGGRR.
        for (i in rgba.indices) {
            val p = rgba[i]
            rgba[i] = (p and 0xFF00FF00.toInt()) or ((p and 0xFF) shl 16) or ((p ushr 16) and 0xFF)
        }
        return rgba
    }

    fun close() = jsRelease(texture)
}
