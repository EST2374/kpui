package dev.kpui.native

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.Shaders
import dev.kpui.native.wgpu.*
import kotlinx.cinterop.*
import kotlin.math.max

/**
 * Draws [GpuFrame]s with WebGPU, as `dev.kpui.wgpu.WgpuRenderer` does on the JVM and with the
 * same shaders ([Shaders]): one pipeline per kind of instance, the atlas pages and the images as
 * textures, and a texture per open layer. Instances go to the GPU as they are, in storage
 * buffers, and each draw command of the frame becomes one draw call of six vertices per instance.
 *
 * [format] is the format of the textures it draws into (RGBA8 for offscreen targets, what the
 * surface takes for a window). [images] has the pixels of the frames' images; the
 * [dev.kpui.gpu.SceneBatcher] must use the same.
 */
class WgpuRenderer internal constructor(
    private val context: WgpuContext,
    private val atlas: GlyphAtlas,
    private val format: WGPUTextureFormat,
    private val images: ImageStore?,
) {
    /** A renderer that draws into [OffscreenTarget]s. */
    constructor(context: WgpuContext, atlas: GlyphAtlas, images: ImageStore? = null) :
        this(context, atlas, WGPUTextureFormat_RGBA8Unorm, images)

    private val device = context.device
    private val queue = context.queue

    private val module: WGPUShaderModule
    private val instanceLayout: WGPUBindGroupLayout
    private val textureLayout: WGPUBindGroupLayout
    private val plainLayout: WGPUPipelineLayout
    private val texturedLayout: WGPUPipelineLayout
    private val quadPipeline: WGPURenderPipeline
    private val shadowPipeline: WGPURenderPipeline
    private val glyphPipeline: WGPURenderPipeline
    private val colorGlyphPipeline: WGPURenderPipeline
    private val imagePipeline: WGPURenderPipeline
    private val trianglePipeline: WGPURenderPipeline
    private val depthTrianglePipeline: WGPURenderPipeline
    private val pictureTrianglePipeline: WGPURenderPipeline
    private val depthPictureTrianglePipeline: WGPURenderPipeline
    private val finishTrianglePipeline: WGPURenderPipeline
    private val depthFinishTrianglePipeline: WGPURenderPipeline
    private val layerPipeline: WGPURenderPipeline
    private val blendPipeline: WGPURenderPipeline
    private val blendLayout: WGPUPipelineLayout

    private val viewport = buffer(16, WGPUBufferUsage_Uniform or WGPUBufferUsage_CopyDst)
    private val viewportSize = FloatArray(4)

    /** A storage buffer of instances and the bind group that shows it to the shaders. */
    private inner class Instances {
        var buffer: WGPUBuffer? = null
        var size = 0L
        var group: WGPUBindGroup? = null

        fun upload(data: FloatArray, floats: Int) {
            val bytes = max(floats * 4L, 256L)
            if (bytes > size) {
                buffer?.let {
                    wgpuBindGroupRelease(group)
                    wgpuBufferRelease(it)
                }
                size = max(bytes, size * 2)
                val made = buffer(size, WGPUBufferUsage_Storage or WGPUBufferUsage_CopyDst)
                buffer = made
                group = bufferGroup(made)
            }
            if (floats > 0) write(buffer!!, data, floats)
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
    private var depthTexture: WGPUTexture? = null
    private var depthView: WGPUTextureView? = null
    private var depthWidth = 0
    private var depthHeight = 0

    private class Texture(
        val texture: WGPUTexture,
        val view: WGPUTextureView,
        val group: WGPUBindGroup,
        val width: Int,
        val height: Int,
    )

    init {
        memScoped {
            val source = zeroed<WGPUShaderSourceWGSL>()
            source.chain.sType = WGPUSType_ShaderSourceWGSL
            set(source.code, Shaders.WGSL)
            val descriptor = zeroed<WGPUShaderModuleDescriptor>()
            descriptor.nextInChain = source.chain.ptr
            module = wgpuDeviceCreateShaderModule(device, descriptor.ptr)!!

            val instanceEntries = zeroed<WGPUBindGroupLayoutEntry>(2)
            instanceEntries[0].binding = 0u
            instanceEntries[0].visibility = WGPUShaderStage_Vertex or WGPUShaderStage_Fragment
            instanceEntries[0].buffer.type = WGPUBufferBindingType_Uniform
            instanceEntries[1].binding = 1u
            instanceEntries[1].visibility = WGPUShaderStage_Vertex or WGPUShaderStage_Fragment
            instanceEntries[1].buffer.type = WGPUBufferBindingType_ReadOnlyStorage
            instanceLayout = bindGroupLayout(instanceEntries, 2)

            val textureEntries = zeroed<WGPUBindGroupLayoutEntry>(1)
            textureEntries[0].binding = 0u
            textureEntries[0].visibility = WGPUShaderStage_Fragment
            textureEntries[0].texture.sampleType = WGPUTextureSampleType_Float
            textureEntries[0].texture.viewDimension = WGPUTextureViewDimension_2D
            textureLayout = bindGroupLayout(textureEntries, 1)

            plainLayout = pipelineLayout(instanceLayout)
            texturedLayout = pipelineLayout(instanceLayout, textureLayout)
            blendLayout = pipelineLayout(instanceLayout, textureLayout, textureLayout)
        }
        quadPipeline = pipeline(plainLayout, Shaders.QUAD_VERTEX, Shaders.QUAD_FRAGMENT)
        shadowPipeline = pipeline(plainLayout, Shaders.SHADOW_VERTEX, Shaders.SHADOW_FRAGMENT)
        glyphPipeline = pipeline(texturedLayout, Shaders.GLYPH_VERTEX, Shaders.GLYPH_FRAGMENT)
        colorGlyphPipeline = pipeline(texturedLayout, Shaders.GLYPH_VERTEX, Shaders.COLOR_GLYPH_FRAGMENT)
        imagePipeline = pipeline(texturedLayout, Shaders.IMAGE_VERTEX, Shaders.IMAGE_FRAGMENT)
        trianglePipeline = pipeline(plainLayout, Shaders.TRIANGLE_VERTEX, Shaders.TRIANGLE_FRAGMENT)
        depthTrianglePipeline = pipeline(plainLayout, Shaders.TRIANGLE_VERTEX, Shaders.DEPTH_TRIANGLE_FRAGMENT, depth = true)
        pictureTrianglePipeline = pipeline(texturedLayout, Shaders.PICTURE_TRIANGLE_VERTEX, Shaders.PICTURE_TRIANGLE_FRAGMENT)
        depthPictureTrianglePipeline =
            pipeline(texturedLayout, Shaders.PICTURE_TRIANGLE_VERTEX, Shaders.PICTURE_TRIANGLE_FRAGMENT, depth = true)
        finishTrianglePipeline = pipeline(texturedLayout, Shaders.FINISH_TRIANGLE_VERTEX, Shaders.FINISH_TRIANGLE_FRAGMENT)
        depthFinishTrianglePipeline =
            pipeline(texturedLayout, Shaders.FINISH_TRIANGLE_VERTEX, Shaders.FINISH_TRIANGLE_FRAGMENT, depth = true)
        layerPipeline = pipeline(texturedLayout, Shaders.LAYER_VERTEX, Shaders.LAYER_FRAGMENT)
        blendPipeline = pipeline(blendLayout, Shaders.LAYER_VERTEX, Shaders.BLEND_FRAGMENT)
        context.checkErrors()
    }

    /**
     * Draws [frame] into [target], which must be as large as the frame. With a [clear] colour
     * (premultiplied RGBA, 0 to 1) the target is filled with it first; without, the frame is
     * drawn over what is there.
     */
    fun render(frame: GpuFrame, target: OffscreenTarget, clear: FloatArray? = null) = render(frame, target.view, clear)

    /** Draws [frame] into the texture behind [target], a view of a texture of [format] as large as the frame. */
    internal fun render(frame: GpuFrame, target: WGPUTextureView, clear: FloatArray?) {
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
        viewportSize[0] = frame.width.toFloat()
        viewportSize[1] = frame.height.toFloat()
        write(viewport, viewportSize, 4)

        val encoder = wgpuDeviceCreateCommandEncoder(device, null)!!
        // The targets of the passes: the frame's, then one texture per layer that is open.
        val targets = ArrayList<WGPUTextureView>()
        targets.add(target)
        var pass = beginPass(encoder, target, clear)
        var layer = 0
        val layerIndices = ArrayList<Int>()
        for (c in 0 until frame.commandCount) {
            when (frame.kind(c)) {
                GpuFrame.DRAW_QUADS -> draw(pass, quadPipeline, quads.group, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_SHADOWS -> draw(pass, shadowPipeline, shadows.group, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_GLYPHS -> {
                    val page = atlas.pages[frame.texture(c)]
                    val pipeline = if (page.color) colorGlyphPipeline else glyphPipeline
                    draw(pass, pipeline, glyphs.group, pageTextures[page.id].group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_IMAGES -> {
                    val texture = imageTextures.getOrNull(frame.texture(c)) ?: continue
                    draw(pass, imagePipeline, pictures.group, texture.group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_TRIANGLES -> draw(pass, trianglePipeline, triangles.group, null, frame.first(c), frame.count(c))
                GpuFrame.DRAW_PICTURE_TRIANGLES -> {
                    val texture = imageTextures.getOrNull(frame.texture(c)) ?: continue
                    draw(pass, pictureTrianglePipeline, pictureTriangles.group, texture.group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_FINISH_TRIANGLES -> {
                    val texture = imageTextures.getOrNull(frame.texture(c)) ?: continue
                    draw(pass, finishTrianglePipeline, finishTriangles.group, texture.group, frame.first(c), frame.count(c))
                }
                GpuFrame.DRAW_DEPTH_TRIANGLES, GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES, GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES -> {
                    // Those of one operation get a pass of their own onto the same target, with
                    // the depth buffer cleared.
                    val view = targets[targets.size - 1]
                    if (!frame.sharesDepth(c)) {
                        endPass(pass)
                        pass = beginPass(encoder, view, null, depthView(frame.width, frame.height))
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
                        pass = beginPass(encoder, view, null)
                    }
                }
                GpuFrame.BEGIN_LAYER -> {
                    endPass(pass)
                    val texture = layerTexture(targets.size - 1, frame.width, frame.height)
                    targets.add(texture.view)
                    layerIndices.add(layer++)
                    pass = beginPass(encoder, texture.view, TRANSPARENT)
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
                        pass = beginPass(encoder, mixed.view, TRANSPARENT)
                        draw(pass, blendPipeline, layerOpacities.group, texture.group, index, 1, outer.group)
                        layerTextures[below] = mixed
                        targets[below + 1] = mixed.view
                        spareTexture = outer
                    } else {
                        pass = beginPass(encoder, targets[targets.size - 1], null)
                        draw(pass, layerPipeline, layerOpacities.group, texture.group, index, 1)
                    }
                }
            }
        }
        endPass(pass)
        submit(encoder)
        context.checkErrors()
    }

    private fun draw(
        pass: WGPURenderPassEncoder,
        pipeline: WGPURenderPipeline,
        instances: WGPUBindGroup?,
        texture: WGPUBindGroup?,
        first: Int,
        count: Int,
        backdrop: WGPUBindGroup? = null,
    ) {
        wgpuRenderPassEncoderSetPipeline(pass, pipeline)
        wgpuRenderPassEncoderSetBindGroup(pass, 0u, instances, 0u, null)
        if (texture != null) wgpuRenderPassEncoderSetBindGroup(pass, 1u, texture, 0u, null)
        if (backdrop != null) wgpuRenderPassEncoderSetBindGroup(pass, 2u, backdrop, 0u, null)
        wgpuRenderPassEncoderDraw(pass, 6u, count.convert(), 0u, first.convert())
    }

    private fun beginPass(
        encoder: WGPUCommandEncoder,
        view: WGPUTextureView,
        clear: FloatArray?,
        depth: WGPUTextureView? = null,
    ): WGPURenderPassEncoder =
        memScoped {
            val attachment = zeroed<WGPURenderPassColorAttachment>()
            attachment.view = view
            attachment.depthSlice = WGPU_DEPTH_SLICE_UNDEFINED
            attachment.loadOp = if (clear != null) WGPULoadOp_Clear else WGPULoadOp_Load
            attachment.storeOp = WGPUStoreOp_Store
            if (clear != null) {
                attachment.clearValue.r = clear[0].toDouble()
                attachment.clearValue.g = clear[1].toDouble()
                attachment.clearValue.b = clear[2].toDouble()
                attachment.clearValue.a = clear[3].toDouble()
            }
            val descriptor = zeroed<WGPURenderPassDescriptor>()
            descriptor.colorAttachmentCount = 1u
            descriptor.colorAttachments = attachment.ptr
            if (depth != null) {
                // Cleared to the furthest; no stencil in the format, so its operations stay unset.
                val depthAttachment = zeroed<WGPURenderPassDepthStencilAttachment>()
                depthAttachment.view = depth
                depthAttachment.depthLoadOp = WGPULoadOp_Clear
                depthAttachment.depthStoreOp = WGPUStoreOp_Discard
                depthAttachment.depthClearValue = 1f
                descriptor.depthStencilAttachment = depthAttachment.ptr
            }
            wgpuCommandEncoderBeginRenderPass(encoder, descriptor.ptr)!!
        }

    private fun endPass(pass: WGPURenderPassEncoder) {
        wgpuRenderPassEncoderEnd(pass)
        wgpuRenderPassEncoderRelease(pass)
    }

    private fun submit(encoder: WGPUCommandEncoder) = memScoped {
        val commands = allocArray<WGPUCommandBufferVar>(1)
        commands[0] = wgpuCommandEncoderFinish(encoder, null)
        wgpuQueueSubmit(queue, 1u, commands)
        wgpuCommandBufferRelease(commands[0])
        wgpuCommandEncoderRelease(encoder)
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
                pageTextures[page.id].texture, page.pixels, first, last - first, atlas.pageSize * bytes,
                dirty[0], dirty[1], dirty[2] - dirty[0], dirty[3] - dirty[1],
            )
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
        val made = texture(width, height, WGPUTextureFormat_RGBA8Unorm, WGPUTextureUsage_TextureBinding or WGPUTextureUsage_CopyDst)
        writeTexture(made.texture, store.pixels(id), 0, width * height * 4, width * 4, 0, 0, width, height)
        imageTextures[id] = made
        return made
    }

    private fun writeTexture(
        texture: WGPUTexture,
        pixels: ByteArray,
        offset: Int,
        size: Int,
        bytesPerRow: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ) = memScoped {
        val destination = zeroed<WGPUTexelCopyTextureInfo>()
        destination.texture = texture
        destination.origin.x = x.convert()
        destination.origin.y = y.convert()
        destination.aspect = WGPUTextureAspect_All
        val layout = zeroed<WGPUTexelCopyBufferLayout>()
        layout.bytesPerRow = bytesPerRow.convert()
        layout.rowsPerImage = height.convert()
        val extent = zeroed<WGPUExtent3D>()
        extent.width = width.convert()
        extent.height = height.convert()
        extent.depthOrArrayLayers = 1u
        pixels.usePinned {
            wgpuQueueWriteTexture(queue, destination.ptr, it.addressOf(offset), size.convert(), layout.ptr, extent.ptr)
        }
    }

    private fun newPageTexture(page: GlyphAtlas.Page): Texture = texture(
        atlas.pageSize, atlas.pageSize,
        if (page.color) WGPUTextureFormat_RGBA8Unorm else WGPUTextureFormat_R8Unorm,
        WGPUTextureUsage_TextureBinding or WGPUTextureUsage_CopyDst,
    )

    /** The view of the depth buffer, made again when the frame's size changes. */
    private fun depthView(width: Int, height: Int): WGPUTextureView {
        depthView?.let { if (depthWidth == width && depthHeight == height) return it }
        releaseDepth()
        val (texture, view) = createTexture(context, width, height, WGPUTextureFormat_Depth32Float, WGPUTextureUsage_RenderAttachment)
        depthTexture = texture
        depthView = view
        depthWidth = width
        depthHeight = height
        return view
    }

    private fun releaseDepth() {
        depthView?.let { wgpuTextureViewRelease(it) }
        depthTexture?.let { wgpuTextureRelease(it) }
        depthView = null
        depthTexture = null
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
        texture(width, height, format, WGPUTextureUsage_RenderAttachment or WGPUTextureUsage_TextureBinding)

    /** What a layer that mixes with the one around it is drawn into. */
    private fun spareTexture(width: Int, height: Int): Texture {
        spareTexture?.let {
            if (it.width == width && it.height == height) return it
            release(it)
        }
        return layerTexture(width, height).also { spareTexture = it }
    }

    private fun texture(width: Int, height: Int, format: WGPUTextureFormat, usage: WGPUTextureUsage): Texture {
        val (texture, view) = createTexture(context, width, height, format, usage)
        return Texture(texture, view, textureGroup(view), width, height)
    }

    private fun release(texture: Texture) {
        wgpuBindGroupRelease(texture.group)
        wgpuTextureViewRelease(texture.view)
        wgpuTextureRelease(texture.texture)
    }

    // -----------------------------------------------------------------------------------------
    // Objects
    // -----------------------------------------------------------------------------------------

    private fun buffer(size: Long, usage: WGPUBufferUsage): WGPUBuffer = memScoped {
        val descriptor = zeroed<WGPUBufferDescriptor>()
        descriptor.usage = usage
        descriptor.size = size.convert()
        wgpuDeviceCreateBuffer(device, descriptor.ptr)!!
    }

    private fun write(buffer: WGPUBuffer, data: FloatArray, floats: Int) {
        // The queue copies what it is given before it returns.
        data.usePinned { wgpuQueueWriteBuffer(queue, buffer, 0u, it.addressOf(0), (floats * 4L).convert()) }
    }

    private fun MemScope.bindGroupLayout(entries: CArrayPointer<WGPUBindGroupLayoutEntry>, count: Int): WGPUBindGroupLayout {
        val descriptor = zeroed<WGPUBindGroupLayoutDescriptor>()
        descriptor.entryCount = count.convert()
        descriptor.entries = entries
        return wgpuDeviceCreateBindGroupLayout(device, descriptor.ptr)!!
    }

    private fun MemScope.pipelineLayout(vararg groups: WGPUBindGroupLayout): WGPUPipelineLayout {
        val list = allocArray<WGPUBindGroupLayoutVar>(groups.size)
        for ((i, group) in groups.withIndex()) list[i] = group
        val descriptor = zeroed<WGPUPipelineLayoutDescriptor>()
        descriptor.bindGroupLayoutCount = groups.size.convert()
        descriptor.bindGroupLayouts = list
        return wgpuDeviceCreatePipelineLayout(device, descriptor.ptr)!!
    }

    private fun pipeline(
        layout: WGPUPipelineLayout,
        vertex: String,
        fragment: String,
        depth: Boolean = false,
    ): WGPURenderPipeline = memScoped {
        // Premultiplied colours over what is there, as the CPU reference and Skia blend.
        val blend = zeroed<WGPUBlendState>()
        blend.color.operation = WGPUBlendOperation_Add
        blend.color.srcFactor = WGPUBlendFactor_One
        blend.color.dstFactor = WGPUBlendFactor_OneMinusSrcAlpha
        blend.alpha.operation = WGPUBlendOperation_Add
        blend.alpha.srcFactor = WGPUBlendFactor_One
        blend.alpha.dstFactor = WGPUBlendFactor_OneMinusSrcAlpha
        val target = zeroed<WGPUColorTargetState>()
        target.format = format
        target.blend = blend.ptr
        target.writeMask = WGPUColorWriteMask_All
        val fragmentState = zeroed<WGPUFragmentState>()
        fragmentState.module = module
        set(fragmentState.entryPoint, fragment)
        fragmentState.targetCount = 1u
        fragmentState.targets = target.ptr
        val descriptor = zeroed<WGPURenderPipelineDescriptor>()
        descriptor.layout = layout
        descriptor.vertex.module = module
        set(descriptor.vertex.entryPoint, vertex)
        descriptor.primitive.topology = WGPUPrimitiveTopology_TriangleList
        descriptor.primitive.frontFace = WGPUFrontFace_CCW
        descriptor.primitive.cullMode = WGPUCullMode_None
        descriptor.multisample.count = 1u
        descriptor.multisample.mask = UInt.MAX_VALUE
        descriptor.fragment = fragmentState.ptr
        if (depth) {
            // The nearest wins, the later of two as near; stencil is left alone.
            val state = zeroed<WGPUDepthStencilState>()
            state.format = WGPUTextureFormat_Depth32Float
            state.depthWriteEnabled = WGPUOptionalBool_True
            state.depthCompare = WGPUCompareFunction_LessEqual
            state.stencilReadMask = UInt.MAX_VALUE
            state.stencilWriteMask = UInt.MAX_VALUE
            for (face in listOf(state.stencilFront, state.stencilBack)) {
                face.compare = WGPUCompareFunction_Always
                face.failOp = WGPUStencilOperation_Keep
                face.depthFailOp = WGPUStencilOperation_Keep
                face.passOp = WGPUStencilOperation_Keep
            }
            descriptor.depthStencil = state.ptr
        }
        wgpuDeviceCreateRenderPipeline(device, descriptor.ptr)!!
    }

    /** The viewport and a buffer of instances, as bindings 0 and 1 of group 0. */
    private fun bufferGroup(instances: WGPUBuffer): WGPUBindGroup = memScoped {
        val entries = zeroed<WGPUBindGroupEntry>(2)
        entries[0].binding = 0u
        entries[0].buffer = viewport
        entries[0].size = 16u
        entries[1].binding = 1u
        entries[1].buffer = instances
        entries[1].size = WGPU_WHOLE_SIZE
        val descriptor = zeroed<WGPUBindGroupDescriptor>()
        descriptor.layout = instanceLayout
        descriptor.entryCount = 2u
        descriptor.entries = entries
        wgpuDeviceCreateBindGroup(device, descriptor.ptr)!!
    }

    private fun textureGroup(view: WGPUTextureView): WGPUBindGroup = memScoped {
        val entries = zeroed<WGPUBindGroupEntry>(1)
        entries[0].binding = 0u
        entries[0].textureView = view
        val descriptor = zeroed<WGPUBindGroupDescriptor>()
        descriptor.layout = textureLayout
        descriptor.entryCount = 1u
        descriptor.entries = entries
        wgpuDeviceCreateBindGroup(device, descriptor.ptr)!!
    }

    fun close() {
        for (texture in pageTextures) release(texture)
        for (texture in layerTextures) release(texture)
        spareTexture?.let { release(it) }
        for (texture in imageTextures) texture?.let { release(it) }
        for (instances in listOf(quads, shadows, glyphs, pictures, triangles, pictureTriangles, finishTriangles, layerOpacities)) {
            instances.buffer?.let {
                wgpuBindGroupRelease(instances.group)
                wgpuBufferRelease(it)
            }
        }
        wgpuBufferRelease(viewport)
        releaseDepth()
        val pipelines = listOf(
            quadPipeline, shadowPipeline, glyphPipeline, colorGlyphPipeline, imagePipeline, trianglePipeline,
            depthTrianglePipeline, pictureTrianglePipeline, depthPictureTrianglePipeline,
            finishTrianglePipeline, depthFinishTrianglePipeline, layerPipeline, blendPipeline,
        )
        for (pipeline in pipelines) {
            wgpuRenderPipelineRelease(pipeline)
        }
        wgpuPipelineLayoutRelease(plainLayout)
        wgpuPipelineLayoutRelease(texturedLayout)
        wgpuPipelineLayoutRelease(blendLayout)
        wgpuBindGroupLayoutRelease(instanceLayout)
        wgpuBindGroupLayoutRelease(textureLayout)
        wgpuShaderModuleRelease(module)
    }

    private companion object {
        val TRANSPARENT = floatArrayOf(0f, 0f, 0f, 0f)
    }
}
