package dev.kpui.wgpu

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemoryLayout
import java.lang.foreign.MemorySegment
import java.lang.foreign.StructLayout
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandle
import java.nio.file.Path
import kotlin.math.max

// C types as wgpu-native's header uses them, on the 64-bit platforms it ships for.
internal val U16: ValueLayout = ValueLayout.JAVA_SHORT
internal val U32: ValueLayout = ValueLayout.JAVA_INT
internal val U64: ValueLayout = ValueLayout.JAVA_LONG
internal val F32: ValueLayout = ValueLayout.JAVA_FLOAT
internal val F64: ValueLayout = ValueLayout.JAVA_DOUBLE
internal val PTR: ValueLayout = ValueLayout.ADDRESS
internal val SIZE: ValueLayout = ValueLayout.JAVA_LONG

/** `WGPUBool`, enums and `uint32_t` are all four bytes. */
internal val BOOL = U32
internal val ENUM = U32

/** The `WGPUFlags` of usages, stages and masks are eight. */
internal val FLAGS = U64

/**
 * A C struct, laid out as a C compiler does: every field at a multiple of its own alignment, the
 * whole a multiple of the largest. Fields are reached by name, nested ones as `outer.inner`.
 */
internal class CStruct(vararg fields: Pair<String, Any>) {
    private val offsets = HashMap<String, Long>()

    /** The names of the fields, in order, as the tests compare them with `webgpu.h`. */
    val names: List<String> = fields.map { it.first }
    val size: Long
    val align: Long
    val layout: StructLayout

    init {
        var offset = 0L
        var largest = 1L
        val elements = ArrayList<MemoryLayout>()
        for ((name, type) in fields) {
            val (size, align, layout) = when (type) {
                is ValueLayout -> Triple(type.byteSize(), type.byteAlignment(), type as MemoryLayout)
                is CStruct -> Triple(type.size, type.align, type.layout as MemoryLayout)
                else -> error("Not a C type: $type")
            }
            val padding = (align - offset % align) % align
            if (padding > 0) elements.add(MemoryLayout.paddingLayout(padding))
            offset += padding
            offsets[name] = offset
            if (type is CStruct) for ((inner, at) in type.offsets) offsets["$name.$inner"] = offset + at
            elements.add(layout.withName(name))
            offset += size
            largest = max(largest, align)
        }
        val tail = (largest - offset % largest) % largest
        if (tail > 0) elements.add(MemoryLayout.paddingLayout(tail))
        size = offset + tail
        align = largest
        layout = MemoryLayout.structLayout(*elements.toTypedArray())
    }

    fun at(name: String): Long = offsets[name] ?: error("No field $name")

    /** A zeroed instance in [arena]; zero is what most of wgpu's `INIT` macros set, too. */
    fun allocate(arena: Arena, count: Long = 1): MemorySegment = arena.allocate(size * count, align)
}

/** Writes into a struct of [struct] at [segment], element [index] of an array of them. */
internal class StructWriter(val struct: CStruct, val segment: MemorySegment, index: Long = 0) {
    private val base = index * struct.size

    private fun at(name: String) = base + struct.at(name)

    fun int(name: String, value: Int) = apply { segment.set(ValueLayout.JAVA_INT, at(name), value) }
    fun long(name: String, value: Long) = apply { segment.set(ValueLayout.JAVA_LONG, at(name), value) }
    fun float(name: String, value: Float) = apply { segment.set(ValueLayout.JAVA_FLOAT, at(name), value) }
    fun double(name: String, value: Double) = apply { segment.set(ValueLayout.JAVA_DOUBLE, at(name), value) }
    fun short(name: String, value: Short) = apply { segment.set(ValueLayout.JAVA_SHORT, at(name), value) }
    fun ptr(name: String, value: MemorySegment) = apply { segment.set(ValueLayout.ADDRESS, at(name), value) }

    /** A `WGPUStringView` field: the UTF-8 bytes of [value] and their count, allocated in [arena]. */
    fun string(name: String, value: String, arena: Arena) = apply {
        val bytes = value.encodeToByteArray()
        val data = arena.allocate(bytes.size.toLong() + 1)
        MemorySegment.copy(bytes, 0, data, ValueLayout.JAVA_BYTE, 0, bytes.size)
        ptr("$name.data", data)
        long("$name.length", bytes.size.toLong())
    }
}

internal fun CStruct.write(segment: MemorySegment, index: Long = 0) = StructWriter(this, segment, index)

/** The structs of `webgpu.h` (wgpu-native v29) that kpui uses, field for field. */
internal object Structs {
    val StringView = CStruct("data" to PTR, "length" to SIZE)
    val ChainedStruct = CStruct("next" to PTR, "sType" to ENUM)
    val Future = CStruct("id" to U64)

    val InstanceDescriptor = CStruct(
        "nextInChain" to PTR, "requiredFeatureCount" to SIZE, "requiredFeatures" to PTR, "requiredLimits" to PTR,
    )

    // From wgpu.h, wgpu-native's own header. The handle's `data` is a union of display handles,
    // stood in for by its largest member: a pointer and an int.
    val NativeDisplayHandle = CStruct("type" to ENUM, "data" to CStruct("display" to PTR, "screen" to U32))
    val InstanceExtras = CStruct(
        "chain" to ChainedStruct, "backends" to FLAGS, "flags" to FLAGS, "dx12ShaderCompiler" to ENUM,
        "gles3MinorVersion" to ENUM, "glFenceBehaviour" to ENUM, "dxcPath" to StringView, "dxcMaxShaderModel" to ENUM,
        "dx12PresentationSystem" to ENUM, "budgetForDeviceCreation" to PTR, "budgetForDeviceLoss" to PTR,
        "displayHandle" to NativeDisplayHandle,
    )

    val RequestAdapterOptions = CStruct(
        "nextInChain" to PTR, "featureLevel" to ENUM, "powerPreference" to ENUM,
        "forceFallbackAdapter" to BOOL, "backendType" to ENUM, "compatibleSurface" to PTR,
    )
    val CallbackInfo = CStruct(
        "nextInChain" to PTR, "mode" to ENUM, "callback" to PTR, "userdata1" to PTR, "userdata2" to PTR,
    )
    val UncapturedErrorCallbackInfo = CStruct(
        "nextInChain" to PTR, "callback" to PTR, "userdata1" to PTR, "userdata2" to PTR,
    )
    val QueueDescriptor = CStruct("nextInChain" to PTR, "label" to StringView)
    val DeviceDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "requiredFeatureCount" to SIZE, "requiredFeatures" to PTR,
        "requiredLimits" to PTR, "defaultQueue" to QueueDescriptor, "deviceLostCallbackInfo" to CallbackInfo,
        "uncapturedErrorCallbackInfo" to UncapturedErrorCallbackInfo,
    )
    val AdapterInfo = CStruct(
        "nextInChain" to PTR, "vendor" to StringView, "architecture" to StringView, "device" to StringView,
        "description" to StringView, "backendType" to ENUM, "adapterType" to ENUM, "vendorID" to U32,
        "deviceID" to U32, "subgroupMinSize" to U32, "subgroupMaxSize" to U32,
    )

    val ShaderModuleDescriptor = CStruct("nextInChain" to PTR, "label" to StringView)
    val ShaderSourceWGSL = CStruct("chain" to ChainedStruct, "code" to StringView)
    val BufferDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "usage" to FLAGS, "size" to U64, "mappedAtCreation" to BOOL,
    )
    val Extent3D = CStruct("width" to U32, "height" to U32, "depthOrArrayLayers" to U32)
    val Origin3D = CStruct("x" to U32, "y" to U32, "z" to U32)
    val TextureDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "usage" to FLAGS, "dimension" to ENUM, "size" to Extent3D,
        "format" to ENUM, "mipLevelCount" to U32, "sampleCount" to U32, "viewFormatCount" to SIZE,
        "viewFormats" to PTR,
    )

    val BufferBindingLayout = CStruct(
        "nextInChain" to PTR, "type" to ENUM, "hasDynamicOffset" to BOOL, "minBindingSize" to U64,
    )
    val SamplerBindingLayout = CStruct("nextInChain" to PTR, "type" to ENUM)
    val TextureBindingLayout = CStruct(
        "nextInChain" to PTR, "sampleType" to ENUM, "viewDimension" to ENUM, "multisampled" to BOOL,
    )
    val StorageTextureBindingLayout = CStruct(
        "nextInChain" to PTR, "access" to ENUM, "format" to ENUM, "viewDimension" to ENUM,
    )
    val BindGroupLayoutEntry = CStruct(
        "nextInChain" to PTR, "binding" to U32, "visibility" to FLAGS, "bindingArraySize" to U32,
        "buffer" to BufferBindingLayout, "sampler" to SamplerBindingLayout, "texture" to TextureBindingLayout,
        "storageTexture" to StorageTextureBindingLayout,
    )
    val BindGroupLayoutDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "entryCount" to SIZE, "entries" to PTR,
    )
    val PipelineLayoutDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "bindGroupLayoutCount" to SIZE, "bindGroupLayouts" to PTR,
        "immediateSize" to U32,
    )

    val VertexState = CStruct(
        "nextInChain" to PTR, "module" to PTR, "entryPoint" to StringView, "constantCount" to SIZE,
        "constants" to PTR, "bufferCount" to SIZE, "buffers" to PTR,
    )
    val PrimitiveState = CStruct(
        "nextInChain" to PTR, "topology" to ENUM, "stripIndexFormat" to ENUM, "frontFace" to ENUM,
        "cullMode" to ENUM, "unclippedDepth" to BOOL,
    )
    val MultisampleState = CStruct(
        "nextInChain" to PTR, "count" to U32, "mask" to U32, "alphaToCoverageEnabled" to BOOL,
    )
    val BlendComponent = CStruct("operation" to ENUM, "srcFactor" to ENUM, "dstFactor" to ENUM)
    val BlendState = CStruct("color" to BlendComponent, "alpha" to BlendComponent)
    val ColorTargetState = CStruct("nextInChain" to PTR, "format" to ENUM, "blend" to PTR, "writeMask" to FLAGS)
    val FragmentState = CStruct(
        "nextInChain" to PTR, "module" to PTR, "entryPoint" to StringView, "constantCount" to SIZE,
        "constants" to PTR, "targetCount" to SIZE, "targets" to PTR,
    )
    val StencilFaceState = CStruct("compare" to ENUM, "failOp" to ENUM, "depthFailOp" to ENUM, "passOp" to ENUM)
    val DepthStencilState = CStruct(
        "nextInChain" to PTR, "format" to ENUM, "depthWriteEnabled" to ENUM, "depthCompare" to ENUM,
        "stencilFront" to StencilFaceState, "stencilBack" to StencilFaceState, "stencilReadMask" to U32,
        "stencilWriteMask" to U32, "depthBias" to U32, "depthBiasSlopeScale" to F32, "depthBiasClamp" to F32,
    )
    val RenderPipelineDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "layout" to PTR, "vertex" to VertexState,
        "primitive" to PrimitiveState, "depthStencil" to PTR, "multisample" to MultisampleState,
        "fragment" to PTR,
    )

    val BindGroupEntry = CStruct(
        "nextInChain" to PTR, "binding" to U32, "buffer" to PTR, "offset" to U64, "size" to U64,
        "sampler" to PTR, "textureView" to PTR,
    )
    val BindGroupDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "layout" to PTR, "entryCount" to SIZE, "entries" to PTR,
    )

    val Color = CStruct("r" to F64, "g" to F64, "b" to F64, "a" to F64)
    val RenderPassColorAttachment = CStruct(
        "nextInChain" to PTR, "view" to PTR, "depthSlice" to U32, "resolveTarget" to PTR, "loadOp" to ENUM,
        "storeOp" to ENUM, "clearValue" to Color,
    )
    val RenderPassDepthStencilAttachment = CStruct(
        "nextInChain" to PTR, "view" to PTR, "depthLoadOp" to ENUM, "depthStoreOp" to ENUM,
        "depthClearValue" to F32, "depthReadOnly" to BOOL, "stencilLoadOp" to ENUM, "stencilStoreOp" to ENUM,
        "stencilClearValue" to U32, "stencilReadOnly" to BOOL,
    )
    val RenderPassDescriptor = CStruct(
        "nextInChain" to PTR, "label" to StringView, "colorAttachmentCount" to SIZE, "colorAttachments" to PTR,
        "depthStencilAttachment" to PTR, "occlusionQuerySet" to PTR, "timestampWrites" to PTR,
    )

    val TexelCopyTextureInfo = CStruct(
        "texture" to PTR, "mipLevel" to U32, "origin" to Origin3D, "aspect" to ENUM,
    )
    val TexelCopyBufferLayout = CStruct("offset" to U64, "bytesPerRow" to U32, "rowsPerImage" to U32)
    val TexelCopyBufferInfo = CStruct("layout" to TexelCopyBufferLayout, "buffer" to PTR)

    val SurfaceDescriptor = CStruct("nextInChain" to PTR, "label" to StringView)
    val SurfaceSourceXlibWindow = CStruct("chain" to ChainedStruct, "display" to PTR, "window" to U64)
    val SurfaceSourceWindowsHWND = CStruct("chain" to ChainedStruct, "hinstance" to PTR, "hwnd" to PTR)
    val SurfaceCapabilities = CStruct(
        "nextInChain" to PTR, "usages" to FLAGS, "formatCount" to SIZE, "formats" to PTR,
        "presentModeCount" to SIZE, "presentModes" to PTR, "alphaModeCount" to SIZE, "alphaModes" to PTR,
    )
    val SurfaceConfiguration = CStruct(
        "nextInChain" to PTR, "device" to PTR, "format" to ENUM, "usage" to FLAGS, "width" to U32, "height" to U32,
        "viewFormatCount" to SIZE, "viewFormats" to PTR, "alphaMode" to ENUM, "presentMode" to ENUM,
    )
    val SurfaceTexture = CStruct("nextInChain" to PTR, "texture" to PTR, "status" to ENUM)
}

/** Values of the enums and flags of `webgpu.h` that kpui uses. */
@Suppress("ConstPropertyName")
internal object Enums {
    const val SType_ShaderSourceWGSL = 2
    const val SType_InstanceExtras = 0x00030004

    const val InstanceBackend_Vulkan = 1L shl 0
    const val InstanceBackend_GL = 1L shl 1
    const val InstanceBackend_Metal = 1L shl 2
    const val InstanceBackend_DX12 = 1L shl 3
    const val CallbackMode_AllowSpontaneous = 3
    const val RequestStatus_Success = 1
    const val MapAsyncStatus_Success = 1

    const val BufferUsage_MapRead = 0x1L
    const val BufferUsage_CopySrc = 0x4L
    const val BufferUsage_CopyDst = 0x8L
    const val BufferUsage_Uniform = 0x40L
    const val BufferUsage_Storage = 0x80L

    const val TextureUsage_CopySrc = 0x1L
    const val TextureUsage_CopyDst = 0x2L
    const val TextureUsage_TextureBinding = 0x4L
    const val TextureUsage_RenderAttachment = 0x10L

    const val MapMode_Read = 0x1L
    const val ShaderStage_Vertex = 0x1L
    const val ShaderStage_Fragment = 0x2L
    const val ColorWriteMask_All = 0xFL

    const val TextureDimension_2D = 2
    const val TextureViewDimension_2D = 2
    const val TextureAspect_All = 1
    const val TextureFormat_R8Unorm = 0x01
    const val TextureFormat_RGBA8Unorm = 0x16
    const val TextureFormat_Depth32Float = 0x30

    const val BufferBindingType_Uniform = 2
    const val BufferBindingType_ReadOnlyStorage = 4
    const val TextureSampleType_Float = 2

    const val BlendOperation_Add = 1
    const val BlendFactor_One = 2
    const val BlendFactor_OneMinusSrcAlpha = 6

    const val PrimitiveTopology_TriangleList = 4
    const val FrontFace_CCW = 1
    const val CullMode_None = 1

    const val LoadOp_Load = 1
    const val LoadOp_Clear = 2
    const val StoreOp_Store = 1
    const val StoreOp_Discard = 2

    const val OptionalBool_True = 1
    const val CompareFunction_LessEqual = 4
    const val CompareFunction_Always = 8
    const val StencilOperation_Keep = 1

    const val SType_SurfaceSourceWindowsHWND = 5
    const val SType_SurfaceSourceXlibWindow = 6
    const val TextureFormat_BGRA8Unorm = 0x1B
    const val PresentMode_Fifo = 1
    const val CompositeAlphaMode_Auto = 0
    const val CompositeAlphaMode_Opaque = 1
    const val SurfaceTexture_SuccessOptimal = 1
    const val SurfaceTexture_SuccessSuboptimal = 2

    const val DEPTH_SLICE_UNDEFINED = -1
    const val WHOLE_SIZE = -1L

    val backendNames = mapOf(
        1 to "Null", 2 to "WebGPU", 3 to "D3D11", 4 to "D3D12", 5 to "Metal", 6 to "Vulkan", 7 to "OpenGL",
        8 to "OpenGLES",
    )
}

/**
 * The functions of wgpu-native, as method handles into the library at [path]. Each is called
 * with plain values: pointers as [MemorySegment]s, enums as `Int`, flags and sizes as `Long`.
 */
internal class WgpuLibrary(path: Path) {
    private val linker = Linker.nativeLinker()
    private val symbols = SymbolLookup.libraryLookup(path, Arena.global())

    private fun function(name: String, result: MemoryLayout?, vararg args: MemoryLayout): MethodHandle {
        val address = symbols.find(name).orElseThrow { IllegalStateException("wgpu-native has no $name") }
        val descriptor = if (result == null) FunctionDescriptor.ofVoid(*args) else FunctionDescriptor.of(result, *args)
        return linker.downcallHandle(address, descriptor)
    }

    private val future = Structs.Future.layout
    private val callbackInfo = Structs.CallbackInfo.layout

    val createInstance = function("wgpuCreateInstance", PTR, PTR)
    val instanceRequestAdapter = function("wgpuInstanceRequestAdapter", future, PTR, PTR, callbackInfo)
    val instanceProcessEvents = function("wgpuInstanceProcessEvents", null, PTR)
    val adapterRequestDevice = function("wgpuAdapterRequestDevice", future, PTR, PTR, callbackInfo)
    val adapterGetInfo = function("wgpuAdapterGetInfo", ENUM, PTR, PTR)
    val adapterInfoFreeMembers = function("wgpuAdapterInfoFreeMembers", null, Structs.AdapterInfo.layout)
    val deviceGetQueue = function("wgpuDeviceGetQueue", PTR, PTR)
    val devicePoll = function("wgpuDevicePoll", BOOL, PTR, BOOL, PTR)

    val deviceCreateShaderModule = function("wgpuDeviceCreateShaderModule", PTR, PTR, PTR)
    val deviceCreateBuffer = function("wgpuDeviceCreateBuffer", PTR, PTR, PTR)
    val deviceCreateTexture = function("wgpuDeviceCreateTexture", PTR, PTR, PTR)
    val textureCreateView = function("wgpuTextureCreateView", PTR, PTR, PTR)
    val deviceCreateBindGroupLayout = function("wgpuDeviceCreateBindGroupLayout", PTR, PTR, PTR)
    val deviceCreatePipelineLayout = function("wgpuDeviceCreatePipelineLayout", PTR, PTR, PTR)
    val deviceCreateRenderPipeline = function("wgpuDeviceCreateRenderPipeline", PTR, PTR, PTR)
    val deviceCreateBindGroup = function("wgpuDeviceCreateBindGroup", PTR, PTR, PTR)
    val deviceCreateCommandEncoder = function("wgpuDeviceCreateCommandEncoder", PTR, PTR, PTR)

    val commandEncoderBeginRenderPass = function("wgpuCommandEncoderBeginRenderPass", PTR, PTR, PTR)
    val commandEncoderCopyTextureToBuffer = function("wgpuCommandEncoderCopyTextureToBuffer", null, PTR, PTR, PTR, PTR)
    val commandEncoderFinish = function("wgpuCommandEncoderFinish", PTR, PTR, PTR)
    val renderPassSetPipeline = function("wgpuRenderPassEncoderSetPipeline", null, PTR, PTR)
    val renderPassSetBindGroup = function("wgpuRenderPassEncoderSetBindGroup", null, PTR, U32, PTR, SIZE, PTR)
    val renderPassDraw = function("wgpuRenderPassEncoderDraw", null, PTR, U32, U32, U32, U32)
    val renderPassEnd = function("wgpuRenderPassEncoderEnd", null, PTR)

    val queueSubmit = function("wgpuQueueSubmit", null, PTR, SIZE, PTR)
    val queueWriteBuffer = function("wgpuQueueWriteBuffer", null, PTR, PTR, U64, PTR, SIZE)
    val queueWriteTexture = function("wgpuQueueWriteTexture", null, PTR, PTR, PTR, SIZE, PTR, PTR)
    val bufferMapAsync = function("wgpuBufferMapAsync", future, PTR, FLAGS, SIZE, SIZE, callbackInfo)
    val bufferGetConstMappedRange = function("wgpuBufferGetConstMappedRange", PTR, PTR, SIZE, SIZE)
    val bufferUnmap = function("wgpuBufferUnmap", null, PTR)

    val instanceCreateSurface = function("wgpuInstanceCreateSurface", PTR, PTR, PTR)
    val surfaceGetCapabilities = function("wgpuSurfaceGetCapabilities", ENUM, PTR, PTR, PTR)
    val surfaceCapabilitiesFreeMembers =
        function("wgpuSurfaceCapabilitiesFreeMembers", null, Structs.SurfaceCapabilities.layout)
    val surfaceConfigure = function("wgpuSurfaceConfigure", null, PTR, PTR)
    val surfaceGetCurrentTexture = function("wgpuSurfaceGetCurrentTexture", null, PTR, PTR)
    val surfacePresent = function("wgpuSurfacePresent", ENUM, PTR)
    val surfaceUnconfigure = function("wgpuSurfaceUnconfigure", null, PTR)
    val surfaceRelease = function("wgpuSurfaceRelease", null, PTR)

    // Every object is released with a function of its own type.
    val instanceRelease = function("wgpuInstanceRelease", null, PTR)
    val adapterRelease = function("wgpuAdapterRelease", null, PTR)
    val deviceRelease = function("wgpuDeviceRelease", null, PTR)
    val queueRelease = function("wgpuQueueRelease", null, PTR)
    val shaderModuleRelease = function("wgpuShaderModuleRelease", null, PTR)
    val bufferRelease = function("wgpuBufferRelease", null, PTR)
    val textureRelease = function("wgpuTextureRelease", null, PTR)
    val textureViewRelease = function("wgpuTextureViewRelease", null, PTR)
    val bindGroupLayoutRelease = function("wgpuBindGroupLayoutRelease", null, PTR)
    val pipelineLayoutRelease = function("wgpuPipelineLayoutRelease", null, PTR)
    val renderPipelineRelease = function("wgpuRenderPipelineRelease", null, PTR)
    val bindGroupRelease = function("wgpuBindGroupRelease", null, PTR)
    val commandEncoderRelease = function("wgpuCommandEncoderRelease", null, PTR)
    val commandBufferRelease = function("wgpuCommandBufferRelease", null, PTR)
    val renderPassRelease = function("wgpuRenderPassEncoderRelease", null, PTR)

    fun upcall(target: MethodHandle, descriptor: FunctionDescriptor): MemorySegment =
        linker.upcallStub(target, descriptor, Arena.global())
}
