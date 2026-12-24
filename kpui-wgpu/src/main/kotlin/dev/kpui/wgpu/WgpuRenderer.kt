package dev.kpui.wgpu

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.Shaders
import java.lang.foreign.Arena
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import kotlin.math.max

/**
 * Draws [GpuFrame]s with WebGPU: one pipeline per kind of instance, the atlas pages and the
 * images as textures, and a texture per open layer. Instances go to the GPU as they are, in
 * storage buffers, and each draw command of the frame becomes one draw call of six vertices per
 * instance. Triangles with depths get a pass of their own with a depth buffer, cleared for each
 * operation of the scene that has them, onto the same target.
 *
 * [format] is the format of the textures it draws into (RGBA8 for offscreen targets). [images]
 * has the pixels of the frames' images; the [dev.kpui.gpu.SceneBatcher] must use the same.
 */
class WgpuRenderer(
    private val context: WgpuContext,
    private val atlas: GlyphAtlas,
    private val format: Int = Enums.TextureFormat_RGBA8Unorm,
    private val images: ImageStore? = null,
) : AutoCloseable {
    private val lib = context.lib
    private val device = context.device
    private val queue = context.queue

    // Kept for the renderer's life: pipelines, layouts, buffers, textures.
    private val arena = Arena.ofShared()

    private val module: MemorySegment
    private val instanceLayout: MemorySegment
    private val textureLayout: MemorySegment
    private val plainLayout: MemorySegment
    private val texturedLayout: MemorySegment
    private val quadPipeline: MemorySegment
    private val shadowPipeline: MemorySegment
    private val glyphPipeline: MemorySegment
    private val colorGlyphPipeline: MemorySegment
    private val imagePipeline: MemorySegment
    private val trianglePipeline: MemorySegment
    private val depthTrianglePipeline: MemorySegment
    private val pictureTrianglePipeline: MemorySegment
    private val depthPictureTrianglePipeline: MemorySegment
    private val finishTrianglePipeline: MemorySegment
    private val depthFinishTrianglePipeline: MemorySegment
    private val layerPipeline: MemorySegment
    private val blendPipeline: MemorySegment
    private val blendLayout: MemorySegment

    private val viewport = buffer(16, Enums.BufferUsage_Uniform or Enums.BufferUsage_CopyDst)

    /** A storage buffer of instances and the bind group that shows it to the shaders. */
    private inner class Instances {
        var buffer: MemorySegment = MemorySegment.NULL
        var size = 0L
        var group: MemorySegment = MemorySegment.NULL

        fun upload(data: FloatArray, floats: Int) {
            val bytes = max(floats * 4L, 256L)
            if (bytes > size) {
                if (buffer != MemorySegment.NULL) {
                    lib.bindGroupRelease.invoke(group)
                    lib.bufferRelease.invoke(buffer)
                }
                size = max(bytes, size * 2)
                buffer = buffer(size, Enums.BufferUsage_Storage or Enums.BufferUsage_CopyDst)
                group = bindGroup(instanceLayout, viewport to 16L, buffer to Enums.WHOLE_SIZE)
            }
            if (floats > 0) write(buffer, data, floats)
        }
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
    private val imageTextures = ArrayList<Texture?>()
    private val layerTextures = ArrayList<Texture>()
    private var spareTexture: Texture? = null

    // The depth buffer of triangles with depths, as large as the last frame that had them.
    private var depthTexture: MemorySegment = MemorySegment.NULL
    private var depthView: MemorySegment = MemorySegment.NULL
    private var depthWidth = 0
    private var depthHeight = 0

    private class Texture(
        val texture: MemorySegment,
        val view: MemorySegment,
        val group: MemorySegment,
        val width: Int,
        val height: Int,
    )

    // Scratch memory for what is written to the GPU, grown as needed and kept.
    private var staging: MemorySegment = MemorySegment.NULL

    init {
        Arena.ofConfined().use { scope ->
            val source = Structs.ShaderSourceWGSL.allocate(scope)
            Structs.ShaderSourceWGSL.write(source).int("chain.sType", Enums.SType_ShaderSourceWGSL)
                .string("code", Shaders.WGSL, scope)
            val descriptor = Structs.ShaderModuleDescriptor.allocate(scope)
            Structs.ShaderModuleDescriptor.write(descriptor).ptr("nextInChain", source)
            module = lib.deviceCreateShaderModule.invoke(device, descriptor) as MemorySegment

            val instanceEntries = Structs.BindGroupLayoutEntry.allocate(scope, 2)
            Structs.BindGroupLayoutEntry.write(instanceEntries, 0).int("binding", 0)
                .long("visibility", Enums.ShaderStage_Vertex or Enums.ShaderStage_Fragment)
                .int("buffer.type", Enums.BufferBindingType_Uniform)
            Structs.BindGroupLayoutEntry.write(instanceEntries, 1).int("binding", 1)
                .long("visibility", Enums.ShaderStage_Vertex or Enums.ShaderStage_Fragment)
                .int("buffer.type", Enums.BufferBindingType_ReadOnlyStorage)
            instanceLayout = bindGroupLayout(scope, instanceEntries, 2)

            val textureEntries = Structs.BindGroupLayoutEntry.allocate(scope)
            Structs.BindGroupLayoutEntry.write(textureEntries).int("binding", 0)
                .long("visibility", Enums.ShaderStage_Fragment)
                .int("texture.sampleType", Enums.TextureSampleType_Float)
                .int("texture.viewDimension", Enums.TextureViewDimension_2D)
            textureLayout = bindGroupLayout(scope, textureEntries, 1)

            plainLayout = pipelineLayout(scope, instanceLayout)
            texturedLayout = pipelineLayout(scope, instanceLayout, textureLayout)
            blendLayout = pipelineLayout(scope, instanceLayout, textureLayout, textureLayout)
            quadPipeline = pipeline(scope, plainLayout, Shaders.QUAD_VERTEX, Shaders.QUAD_FRAGMENT)
            shadowPipeline = pipeline(scope, plainLayout, Shaders.SHADOW_VERTEX, Shaders.SHADOW_FRAGMENT)
            glyphPipeline = pipeline(scope, texturedLayout, Shaders.GLYPH_VERTEX, Shaders.GLYPH_FRAGMENT)
            colorGlyphPipeline = pipeline(scope, texturedLayout, Shaders.GLYPH_VERTEX, Shaders.COLOR_GLYPH_FRAGMENT)
            imagePipeline = pipeline(scope, texturedLayout, Shaders.IMAGE_VERTEX, Shaders.IMAGE_FRAGMENT)
            trianglePipeline = pipeline(scope, plainLayout, Shaders.TRIANGLE_VERTEX, Shaders.TRIANGLE_FRAGMENT)
            depthTrianglePipeline =
                pipeline(scope, plainLayout, Shaders.TRIANGLE_VERTEX, Shaders.DEPTH_TRIANGLE_FRAGMENT, depth = true)
            pictureTrianglePipeline =
                pipeline(scope, texturedLayout, Shaders.PICTURE_TRIANGLE_VERTEX, Shaders.PICTURE_TRIANGLE_FRAGMENT)
            depthPictureTrianglePipeline =
                pipeline(scope, texturedLayout, Shaders.PICTURE_TRIANGLE_VERTEX, Shaders.PICTURE_TRIANGLE_FRAGMENT, depth = true)
            finishTrianglePipeline =
                pipeline(scope, texturedLayout, Shaders.FINISH_TRIANGLE_VERTEX, Shaders.FINISH_TRIANGLE_FRAGMENT)
            depthFinishTrianglePipeline =
                pipeline(scope, texturedLayout, Shaders.FINISH_TRIANGLE_VERTEX, Shaders.FINISH_TRIANGLE_FRAGMENT, depth = true)
            layerPipeline = pipeline(scope, texturedLayout, Shaders.LAYER_VERTEX, Shaders.LAYER_FRAGMENT)
            blendPipeline = pipeline(scope, blendLayout, Shaders.LAYER_VERTEX, Shaders.BLEND_FRAGMENT)
        }
        context.checkErrors()
    }

    /**
     * Draws [frame] into the texture behind [target], a view of a texture of [format] as large
     * as the frame. With a [clear] colour (premultiplied RGBA, 0 to 1) the target is filled with
     * it first; without, the frame is drawn over what is there.
     */
    fun render(frame: GpuFrame, target: MemorySegment, clear: FloatArray? = null) {
        uploadAtlas()
        quads.upload(frame.quads.data, frame.quads.count * frame.quads.stride)
        shadows.upload(frame.shadows.data, frame.shadows.count * frame.shadows.stride)
        glyphs.upload(frame.glyphs.data, frame.glyphs.count * frame.glyphs.stride)
        pictures.upload(frame.images.data, frame.images.count * frame.images.stride)
        triangles.upload(frame.triangles.data, frame.triangles.count * frame.triangles.stride)
        pictureTriangles.upload(frame.pictureTriangles.data, frame.pictureTriangles.count * frame.pictureTriangles.stride)
        finishTriangles.upload(frame.finishTriangles.data, frame.finishTriangles.count * frame.finishTriangles.stride)
        var layers = 0
        for (c in 0 until frame.commandCount) {
            if (frame.drawsImage(c)) imageTexture(frame.texture(c))
            if (frame.kind(c) == GpuFrame.BEGIN_LAYER) {
                if (GpuFrame.LAYER_FLOATS * (layers + 1) > opacities.size) opacities = opacities.copyOf(opacities.size * 2)
                frame.layerInstance(c, opacities, GpuFrame.LAYER_FLOATS * layers)
                layers++
            }
        }
        layerOpacities.upload(opacities, GpuFrame.LAYER_FLOATS * max(layers, 1))
        write(viewport, floatArrayOf(frame.width.toFloat(), frame.height.toFloat(), 0f, 0f), 4)

        Arena.ofConfined().use { scope ->
            val encoder = lib.deviceCreateCommandEncoder.invoke(device, MemorySegment.NULL) as MemorySegment
            // The targets of the passes: the frame's, then one texture per layer that is open.
            val targets = ArrayList<MemorySegment>()
            targets.add(target)
            var pass = beginPass(scope, encoder, target, clear)
            var layer = 0
            val layerIndices = ArrayList<Int>()
            for (c in 0 until frame.commandCount) {
                when (frame.kind(c)) {
                    GpuFrame.DRAW_QUADS -> draw(pass, quadPipeline, quads.group, null, frame.first(c), frame.count(c))
                    GpuFrame.DRAW_SHADOWS ->
                        draw(pass, shadowPipeline, shadows.group, null, frame.first(c), frame.count(c))
                    GpuFrame.DRAW_GLYPHS -> {
                        val page = atlas.pages[frame.texture(c)]
                        val pipeline = if (page.color) colorGlyphPipeline else glyphPipeline
                        draw(pass, pipeline, glyphs.group, pageTextures[page.id].group, frame.first(c), frame.count(c))
                    }
                    GpuFrame.DRAW_IMAGES -> {
                        val texture = imageTextures.getOrNull(frame.texture(c)) ?: continue
                        draw(pass, imagePipeline, pictures.group, texture.group, frame.first(c), frame.count(c))
                    }
                    GpuFrame.DRAW_TRIANGLES ->
                        draw(pass, trianglePipeline, triangles.group, null, frame.first(c), frame.count(c))
                    GpuFrame.DRAW_PICTURE_TRIANGLES -> {
                        val texture = imageTextures.getOrNull(frame.texture(c)) ?: continue
                        draw(pass, pictureTrianglePipeline, pictureTriangles.group, texture.group, frame.first(c), frame.count(c))
                    }
                    GpuFrame.DRAW_FINISH_TRIANGLES -> {
                        val texture = imageTextures.getOrNull(frame.texture(c)) ?: continue
                        draw(pass, finishTrianglePipeline, finishTriangles.group, texture.group, frame.first(c), frame.count(c))
                    }
                    GpuFrame.DRAW_DEPTH_TRIANGLES, GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES, GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES -> {
                        // Those of one operation get a pass of their own onto the same target,
                        // with the depth buffer cleared.
                        val view = targets[targets.size - 1]
                        if (!frame.sharesDepth(c)) {
                            endPass(pass)
                            pass = beginPass(scope, encoder, view, null, depthView(frame.width, frame.height))
                        }
                        val texture = if (frame.drawsImage(c)) imageTextures.getOrNull(frame.texture(c)) else null
                        if (texture != null && frame.kind(c) == GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES) {
                            draw(pass, depthFinishTrianglePipeline, finishTriangles.group, texture.group, frame.first(c), frame.count(c))
                        } else if (texture != null) {
                            draw(pass, depthPictureTrianglePipeline, pictureTriangles.group, texture.group, frame.first(c), frame.count(c))
                        } else if (!frame.drawsImage(c)) {
                            draw(pass, depthTrianglePipeline, triangles.group, null, frame.first(c), frame.count(c))
                        }
                        if (!frame.sharesDepth(c + 1)) {
                            endPass(pass)
                            pass = beginPass(scope, encoder, view, null)
                        }
                    }
                    GpuFrame.BEGIN_LAYER -> {
                        endPass(pass)
                        val texture = layerTexture(targets.size - 1, frame.width, frame.height)
                        targets.add(texture.view)
                        layerIndices.add(layer++)
                        pass = beginPass(scope, encoder, texture.view, TRANSPARENT)
                    }
                    GpuFrame.END_LAYER -> {
                        if (targets.size < 2) continue
                        endPass(pass)
                        targets.removeAt(targets.size - 1)
                        val texture = layerTextures[targets.size - 1]
                        val index = layerIndices.removeAt(layerIndices.size - 1)
                        if (opacities[GpuFrame.LAYER_FLOATS * index + GpuFrame.LAYER_BLEND] > 0f) {
                            // Mixed with the outer layer into another texture, which takes its place.
                            val below = targets.size - 2
                            val outer = layerTextures[below]
                            val mixed = spareTexture(frame.width, frame.height)
                            pass = beginPass(scope, encoder, mixed.view, TRANSPARENT)
                            draw(pass, blendPipeline, layerOpacities.group, texture.group, index, 1, outer.group)
                            layerTextures[below] = mixed
                            targets[below + 1] = mixed.view
                            spareTexture = outer
                        } else {
                            pass = beginPass(scope, encoder, targets[targets.size - 1], null)
                            draw(pass, layerPipeline, layerOpacities.group, texture.group, index, 1)
                        }
                    }
                }
            }
            endPass(pass)
            submit(scope, encoder)
        }
        context.checkErrors()
    }

    private fun draw(
        pass: MemorySegment,
        pipeline: MemorySegment,
        instances: MemorySegment,
        texture: MemorySegment?,
        first: Int,
        count: Int,
        backdrop: MemorySegment? = null,
    ) {
        lib.renderPassSetPipeline.invoke(pass, pipeline)
        lib.renderPassSetBindGroup.invoke(pass, 0, instances, 0L, MemorySegment.NULL)
        if (texture != null) lib.renderPassSetBindGroup.invoke(pass, 1, texture, 0L, MemorySegment.NULL)
        if (backdrop != null) lib.renderPassSetBindGroup.invoke(pass, 2, backdrop, 0L, MemorySegment.NULL)
        lib.renderPassDraw.invoke(pass, 6, count, 0, first)
    }

    private fun beginPass(
        scope: Arena,
        encoder: MemorySegment,
        view: MemorySegment,
        clear: FloatArray?,
        depth: MemorySegment? = null,
    ): MemorySegment {
        val attachment = Structs.RenderPassColorAttachment.allocate(scope)
        val w = Structs.RenderPassColorAttachment.write(attachment).ptr("view", view)
            .int("depthSlice", Enums.DEPTH_SLICE_UNDEFINED)
            .int("loadOp", if (clear != null) Enums.LoadOp_Clear else Enums.LoadOp_Load)
            .int("storeOp", Enums.StoreOp_Store)
        if (clear != null) {
            w.double("clearValue.r", clear[0].toDouble()).double("clearValue.g", clear[1].toDouble())
                .double("clearValue.b", clear[2].toDouble()).double("clearValue.a", clear[3].toDouble())
        }
        val descriptor = Structs.RenderPassDescriptor.allocate(scope)
        Structs.RenderPassDescriptor.write(descriptor)
            .long("colorAttachmentCount", 1).ptr("colorAttachments", attachment)
        if (depth != null) {
            // Cleared to the furthest; no stencil in the format, so its operations stay unset.
            val depthAttachment = Structs.RenderPassDepthStencilAttachment.allocate(scope)
            Structs.RenderPassDepthStencilAttachment.write(depthAttachment).ptr("view", depth)
                .int("depthLoadOp", Enums.LoadOp_Clear).int("depthStoreOp", Enums.StoreOp_Discard)
                .float("depthClearValue", 1f)
            Structs.RenderPassDescriptor.write(descriptor).ptr("depthStencilAttachment", depthAttachment)
        }
        return lib.commandEncoderBeginRenderPass.invoke(encoder, descriptor) as MemorySegment
    }

    private fun endPass(pass: MemorySegment) {
        lib.renderPassEnd.invoke(pass)
        lib.renderPassRelease.invoke(pass)
    }

    internal fun submit(scope: Arena, encoder: MemorySegment) {
        val commands = lib.commandEncoderFinish.invoke(encoder, MemorySegment.NULL) as MemorySegment
        val list = scope.allocate(ValueLayout.ADDRESS)
        list.set(ValueLayout.ADDRESS, 0, commands)
        lib.queueSubmit.invoke(queue, 1L, list)
        lib.commandBufferRelease.invoke(commands)
        lib.commandEncoderRelease.invoke(encoder)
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
            val width = dirty[2] - dirty[0]
            val height = dirty[3] - dirty[1]
            val row = width * bytes
            val data = staging(row.toLong() * height)
            for (y in 0 until height) {
                MemorySegment.copy(
                    page.pixels, ((dirty[1] + y) * atlas.pageSize + dirty[0]) * bytes,
                    data, ValueLayout.JAVA_BYTE, y.toLong() * row, row,
                )
            }
            Arena.ofConfined().use { scope ->
                val destination = Structs.TexelCopyTextureInfo.allocate(scope)
                Structs.TexelCopyTextureInfo.write(destination).ptr("texture", pageTextures[page.id].texture)
                    .int("origin.x", dirty[0]).int("origin.y", dirty[1]).int("aspect", Enums.TextureAspect_All)
                val layout = Structs.TexelCopyBufferLayout.allocate(scope)
                Structs.TexelCopyBufferLayout.write(layout).int("bytesPerRow", row).int("rowsPerImage", height)
                val size = Structs.Extent3D.allocate(scope)
                Structs.Extent3D.write(size).int("width", width).int("height", height).int("depthOrArrayLayers", 1)
                lib.queueWriteTexture.invoke(queue, destination, data, row.toLong() * height, layout, size)
            }
        }
        atlas.markUploaded()
    }

    /** The texture of image [id], made and filled the first time a frame draws the image. */
    private fun imageTexture(id: Int): Texture? {
        val store = images ?: return null
        while (imageTextures.size <= id) imageTextures.add(null)
        imageTextures[id]?.let { return it }
        val width = store.width(id)
        val height = store.height(id)
        val made = texture(
            width, height, Enums.TextureFormat_RGBA8Unorm,
            Enums.TextureUsage_TextureBinding or Enums.TextureUsage_CopyDst,
        )
        val row = width * 4
        val data = staging(row.toLong() * height)
        MemorySegment.copy(store.pixels(id), 0, data, ValueLayout.JAVA_BYTE, 0L, row * height)
        Arena.ofConfined().use { scope ->
            val destination = Structs.TexelCopyTextureInfo.allocate(scope)
            Structs.TexelCopyTextureInfo.write(destination).ptr("texture", made.texture)
                .int("aspect", Enums.TextureAspect_All)
            val layout = Structs.TexelCopyBufferLayout.allocate(scope)
            Structs.TexelCopyBufferLayout.write(layout).int("bytesPerRow", row).int("rowsPerImage", height)
            val size = Structs.Extent3D.allocate(scope)
            Structs.Extent3D.write(size).int("width", width).int("height", height).int("depthOrArrayLayers", 1)
            lib.queueWriteTexture.invoke(queue, destination, data, row.toLong() * height, layout, size)
        }
        imageTextures[id] = made
        return made
    }

    private fun newPageTexture(page: GlyphAtlas.Page): Texture = texture(
        atlas.pageSize, atlas.pageSize,
        if (page.color) Enums.TextureFormat_RGBA8Unorm else Enums.TextureFormat_R8Unorm,
        Enums.TextureUsage_TextureBinding or Enums.TextureUsage_CopyDst,
    )

    /** The view of the depth buffer, made again when the frame's size changes. */
    private fun depthView(width: Int, height: Int): MemorySegment {
        if (depthView != MemorySegment.NULL && depthWidth == width && depthHeight == height) return depthView
        releaseDepth()
        val (texture, view) = createTexture(
            context, width, height, Enums.TextureFormat_Depth32Float, Enums.TextureUsage_RenderAttachment,
        )
        depthTexture = texture
        depthView = view
        depthWidth = width
        depthHeight = height
        return view
    }

    private fun releaseDepth() {
        if (depthView == MemorySegment.NULL) return
        lib.textureViewRelease.invoke(depthView)
        lib.textureRelease.invoke(depthTexture)
        depthView = MemorySegment.NULL
        depthTexture = MemorySegment.NULL
    }

    private fun layerTexture(depth: Int, width: Int, height: Int): Texture {
        val existing = layerTextures.getOrNull(depth)
        if (existing != null && existing.width == width && existing.height == height) return existing
        existing?.let { release(it) }
        val made = layerTexture(width, height)
        if (depth < layerTextures.size) layerTextures[depth] = made else layerTextures.add(made)
        return made
    }

    private fun layerTexture(width: Int, height: Int): Texture =
        texture(width, height, format, Enums.TextureUsage_RenderAttachment or Enums.TextureUsage_TextureBinding)

    /** What a layer that mixes with the one around it is drawn into. */
    private fun spareTexture(width: Int, height: Int): Texture {
        spareTexture?.let {
            if (it.width == width && it.height == height) return it
            release(it)
        }
        return layerTexture(width, height).also { spareTexture = it }
    }

    private fun texture(width: Int, height: Int, format: Int, usage: Long): Texture {
        val (texture, view) = createTexture(context, width, height, format, usage)
        val group = bindGroup(textureLayout, view)
        return Texture(texture, view, group, width, height)
    }

    private fun release(texture: Texture) {
        lib.bindGroupRelease.invoke(texture.group)
        lib.textureViewRelease.invoke(texture.view)
        lib.textureRelease.invoke(texture.texture)
    }

    // -----------------------------------------------------------------------------------------
    // Objects
    // -----------------------------------------------------------------------------------------

    private fun buffer(size: Long, usage: Long): MemorySegment = Arena.ofConfined().use { scope ->
        val descriptor = Structs.BufferDescriptor.allocate(scope)
        Structs.BufferDescriptor.write(descriptor).long("usage", usage).long("size", size)
        lib.deviceCreateBuffer.invoke(device, descriptor) as MemorySegment
    }

    private fun write(buffer: MemorySegment, data: FloatArray, floats: Int) {
        val bytes = floats * 4L
        val target = staging(bytes)
        MemorySegment.copy(data, 0, target, ValueLayout.JAVA_FLOAT, 0, floats)
        lib.queueWriteBuffer.invoke(queue, buffer, 0L, target, bytes)
    }

    /** Scratch memory of at least [bytes]; the queue copies what it is given before it returns. */
    private fun staging(bytes: Long): MemorySegment {
        if (staging.byteSize() < bytes) staging = arena.allocate(max(bytes, staging.byteSize() * 2), 16)
        return staging
    }

    private fun bindGroupLayout(scope: Arena, entries: MemorySegment, count: Long): MemorySegment {
        val descriptor = Structs.BindGroupLayoutDescriptor.allocate(scope)
        Structs.BindGroupLayoutDescriptor.write(descriptor).long("entryCount", count).ptr("entries", entries)
        return lib.deviceCreateBindGroupLayout.invoke(device, descriptor) as MemorySegment
    }

    private fun pipelineLayout(scope: Arena, vararg groups: MemorySegment): MemorySegment {
        val list = scope.allocate(ValueLayout.ADDRESS, groups.size.toLong())
        for ((i, group) in groups.withIndex()) list.setAtIndex(ValueLayout.ADDRESS, i.toLong(), group)
        val descriptor = Structs.PipelineLayoutDescriptor.allocate(scope)
        Structs.PipelineLayoutDescriptor.write(descriptor).long("bindGroupLayoutCount", groups.size.toLong())
            .ptr("bindGroupLayouts", list)
        return lib.deviceCreatePipelineLayout.invoke(device, descriptor) as MemorySegment
    }

    private fun pipeline(
        scope: Arena,
        layout: MemorySegment,
        vertex: String,
        fragment: String,
        depth: Boolean = false,
    ): MemorySegment {
        val blend = Structs.BlendState.allocate(scope)
        Structs.BlendState.write(blend)
            .int("color.operation", Enums.BlendOperation_Add).int("color.srcFactor", Enums.BlendFactor_One)
            .int("color.dstFactor", Enums.BlendFactor_OneMinusSrcAlpha)
            .int("alpha.operation", Enums.BlendOperation_Add).int("alpha.srcFactor", Enums.BlendFactor_One)
            .int("alpha.dstFactor", Enums.BlendFactor_OneMinusSrcAlpha)
        val target = Structs.ColorTargetState.allocate(scope)
        Structs.ColorTargetState.write(target).int("format", format).ptr("blend", blend)
            .long("writeMask", Enums.ColorWriteMask_All)
        val fragmentState = Structs.FragmentState.allocate(scope)
        Structs.FragmentState.write(fragmentState).ptr("module", module).string("entryPoint", fragment, scope)
            .long("targetCount", 1).ptr("targets", target)
        val descriptor = Structs.RenderPipelineDescriptor.allocate(scope)
        Structs.RenderPipelineDescriptor.write(descriptor).ptr("layout", layout)
            .ptr("vertex.module", module).string("vertex.entryPoint", vertex, scope)
            .int("primitive.topology", Enums.PrimitiveTopology_TriangleList)
            .int("primitive.frontFace", Enums.FrontFace_CCW).int("primitive.cullMode", Enums.CullMode_None)
            .int("multisample.count", 1).int("multisample.mask", -1)
            .ptr("fragment", fragmentState)
        if (depth) {
            // The nearest wins, the later of two as near; stencil is left alone.
            val state = Structs.DepthStencilState.allocate(scope)
            val w = Structs.DepthStencilState.write(state).int("format", Enums.TextureFormat_Depth32Float)
                .int("depthWriteEnabled", Enums.OptionalBool_True).int("depthCompare", Enums.CompareFunction_LessEqual)
                .int("stencilReadMask", -1).int("stencilWriteMask", -1)
            for (face in listOf("stencilFront", "stencilBack")) {
                w.int("$face.compare", Enums.CompareFunction_Always).int("$face.failOp", Enums.StencilOperation_Keep)
                    .int("$face.depthFailOp", Enums.StencilOperation_Keep).int("$face.passOp", Enums.StencilOperation_Keep)
            }
            Structs.RenderPipelineDescriptor.write(descriptor).ptr("depthStencil", state)
        }
        return lib.deviceCreateRenderPipeline.invoke(device, descriptor) as MemorySegment
    }

    private fun bindGroup(layout: MemorySegment, vararg buffers: Pair<MemorySegment, Long>): MemorySegment =
        Arena.ofConfined().use { scope ->
            val entries = Structs.BindGroupEntry.allocate(scope, buffers.size.toLong())
            for ((i, entry) in buffers.withIndex()) {
                Structs.BindGroupEntry.write(entries, i.toLong()).int("binding", i).ptr("buffer", entry.first)
                    .long("size", entry.second)
            }
            val descriptor = Structs.BindGroupDescriptor.allocate(scope)
            Structs.BindGroupDescriptor.write(descriptor).ptr("layout", layout)
                .long("entryCount", buffers.size.toLong()).ptr("entries", entries)
            lib.deviceCreateBindGroup.invoke(device, descriptor) as MemorySegment
        }

    private fun bindGroup(layout: MemorySegment, view: MemorySegment): MemorySegment = Arena.ofConfined().use { scope ->
        val entries = Structs.BindGroupEntry.allocate(scope)
        Structs.BindGroupEntry.write(entries).int("binding", 0).ptr("textureView", view)
        val descriptor = Structs.BindGroupDescriptor.allocate(scope)
        Structs.BindGroupDescriptor.write(descriptor)
            .ptr("layout", layout).long("entryCount", 1).ptr("entries", entries)
        lib.deviceCreateBindGroup.invoke(device, descriptor) as MemorySegment
    }

    override fun close() {
        for (texture in pageTextures) release(texture)
        for (texture in layerTextures) release(texture)
        spareTexture?.let { release(it) }
        for (texture in imageTextures) texture?.let { release(it) }
        releaseDepth()
        for (instances in listOf(quads, shadows, glyphs, pictures, triangles, pictureTriangles, finishTriangles, layerOpacities)) {
            if (instances.buffer != MemorySegment.NULL) {
                lib.bindGroupRelease.invoke(instances.group)
                lib.bufferRelease.invoke(instances.buffer)
            }
        }
        lib.bufferRelease.invoke(viewport)
        val pipelines = listOf(
            quadPipeline, shadowPipeline, glyphPipeline, colorGlyphPipeline, imagePipeline, trianglePipeline,
            depthTrianglePipeline, pictureTrianglePipeline, depthPictureTrianglePipeline,
            finishTrianglePipeline, depthFinishTrianglePipeline, layerPipeline, blendPipeline,
        )
        for (pipeline in pipelines) {
            lib.renderPipelineRelease.invoke(pipeline)
        }
        lib.pipelineLayoutRelease.invoke(plainLayout)
        lib.pipelineLayoutRelease.invoke(texturedLayout)
        lib.pipelineLayoutRelease.invoke(blendLayout)
        lib.bindGroupLayoutRelease.invoke(instanceLayout)
        lib.bindGroupLayoutRelease.invoke(textureLayout)
        lib.shaderModuleRelease.invoke(module)
        arena.close()
    }

    private companion object {
        val TRANSPARENT = floatArrayOf(0f, 0f, 0f, 0f)
    }
}

/** Creates a 2D texture and a view of all of it. */
internal fun createTexture(
    context: WgpuContext,
    width: Int,
    height: Int,
    format: Int,
    usage: Long,
): Pair<MemorySegment, MemorySegment> =
    Arena.ofConfined().use { scope ->
        val descriptor = Structs.TextureDescriptor.allocate(scope)
        Structs.TextureDescriptor.write(descriptor).long("usage", usage).int("dimension", Enums.TextureDimension_2D)
            .int("size.width", width).int("size.height", height).int("size.depthOrArrayLayers", 1)
            .int("format", format).int("mipLevelCount", 1).int("sampleCount", 1)
        val texture = context.lib.deviceCreateTexture.invoke(context.device, descriptor) as MemorySegment
        val view = context.lib.textureCreateView.invoke(texture, MemorySegment.NULL) as MemorySegment
        texture to view
    }
