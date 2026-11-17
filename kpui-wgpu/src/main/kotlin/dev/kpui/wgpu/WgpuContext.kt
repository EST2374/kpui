package dev.kpui.wgpu

import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * What wgpu-native's callbacks report. They arrive on the calling thread for the requests kpui
 * makes (mode `AllowSpontaneous`), except errors, which can come from any thread.
 */
internal object Callbacks {
    @Volatile @JvmStatic var done = false
    @Volatile @JvmStatic var status = 0
    @Volatile @JvmStatic var handle: MemorySegment = MemorySegment.NULL
    @Volatile @JvmStatic var message = ""
    val errors = ConcurrentLinkedQueue<String>()

    @JvmStatic
    fun requested(
        status: Int,
        handle: MemorySegment,
        message: MemorySegment,
        user1: MemorySegment,
        user2: MemorySegment,
    ) {
        this.status = status
        this.handle = handle
        this.message = text(message)
        done = true
    }

    @JvmStatic
    fun mapped(status: Int, message: MemorySegment, user1: MemorySegment, user2: MemorySegment) {
        this.status = status
        this.message = text(message)
        done = true
    }

    @JvmStatic
    fun uncapturedError(
        device: MemorySegment,
        type: Int,
        message: MemorySegment,
        user1: MemorySegment,
        user2: MemorySegment,
    ) {
        errors.add("error $type: ${text(message)}")
    }

    /** The text of a `WGPUStringView` passed by value. */
    fun text(view: MemorySegment): String {
        val data = view.get(ValueLayout.ADDRESS, 0)
        val length = view.get(ValueLayout.JAVA_LONG, 8)
        if (data == MemorySegment.NULL || length <= 0 || length == Long.MAX_VALUE) return ""
        val bytes = data.reinterpret(length).toArray(ValueLayout.JAVA_BYTE)
        return bytes.decodeToString()
    }
}

/**
 * A WebGPU device of wgpu-native, opened through Java's foreign function interface: the
 * instance, the adapter it picked (Metal, Vulkan or D3D12) and a device with its queue.
 * Errors the device reports are collected and thrown by [checkErrors].
 */
class WgpuContext private constructor(
    internal val lib: WgpuLibrary,
    internal val instance: MemorySegment,
    internal val adapter: MemorySegment,
    internal val device: MemorySegment,
    internal val queue: MemorySegment,
    /** The graphics API the adapter uses: Vulkan, Metal, D3D12, ... */
    val backend: String,
    /** The name of the GPU. */
    val adapterName: String,
    /** Whether the adapter is a GPU, not software that stands in for one. */
    val isHardware: Boolean,
) : AutoCloseable {

    /** Waits until the GPU has done all that was submitted. */
    fun finish() {
        lib.devicePoll.invoke(device, 1, MemorySegment.NULL)
        checkErrors()
    }

    /** Drives wgpu's callbacks until [Callbacks.done]; [wait] blocks on the GPU in between. */
    internal fun waitForCallback(wait: Boolean) {
        var rounds = 0
        while (!Callbacks.done) {
            lib.devicePoll.invoke(device, if (wait) 1 else 0, MemorySegment.NULL)
            lib.instanceProcessEvents.invoke(instance)
            check(++rounds < 100_000) { "wgpu never answered" }
        }
    }

    /** Throws if the device reported an error since the last call. */
    fun checkErrors() {
        val first = Callbacks.errors.poll() ?: return
        Callbacks.errors.clear()
        throw IllegalStateException("WebGPU: $first")
    }

    override fun close() {
        lib.queueRelease.invoke(queue)
        lib.deviceRelease.invoke(device)
        lib.adapterRelease.invoke(adapter)
        lib.instanceRelease.invoke(instance)
    }

    companion object {
        /**
         * Where the library is: the system property `kpui.wgpu.library` if it is set, else the copy
         * in this module's jar, unpacked into a temporary directory once per process.
         */
        fun defaultLibrary(): Path? {
            System.getProperty("kpui.wgpu.library")?.let { return Path.of(it).takeIf { path -> Files.exists(path) } }
            return unpacked
        }

        private val unpacked: Path? by lazy {
            val os = System.getProperty("os.name").lowercase()
            val name = when {
                os.contains("win") -> "wgpu_native.dll"
                os.contains("mac") -> "libwgpu_native.dylib"
                else -> "libwgpu_native.so"
            }
            val resource = WgpuContext::class.java.getResourceAsStream("/dev/kpui/wgpu/native/$name")
                ?: return@lazy null
            val directory = Files.createTempDirectory("kpui-wgpu")
            val file = directory.resolve(name)
            resource.use { Files.copy(it, file) }
            file.toFile().deleteOnExit()
            directory.toFile().deleteOnExit()
            file
        }

        /**
         * Opens a device, or returns `null` if the library is missing or no adapter is there (a
         * machine without a GPU and without a software one).
         */
        fun open(library: Path? = defaultLibrary()): WgpuContext? {
            if (library == null) return null
            val lib = WgpuLibrary(library)
            val lookup = MethodHandles.lookup()
            val view = Structs.StringView.layout
            val requested = lib.upcall(
                lookup.findStatic(
                    Callbacks::class.java, "requested",
                    MethodType.methodType(
                        Void.TYPE, Int::class.javaPrimitiveType, MemorySegment::class.java, MemorySegment::class.java,
                        MemorySegment::class.java, MemorySegment::class.java,
                    ),
                ),
                FunctionDescriptor.ofVoid(ENUM, PTR, view, PTR, PTR),
            )
            val uncaptured = lib.upcall(
                lookup.findStatic(
                    Callbacks::class.java, "uncapturedError",
                    MethodType.methodType(
                        Void.TYPE, MemorySegment::class.java, Int::class.javaPrimitiveType, MemorySegment::class.java,
                        MemorySegment::class.java, MemorySegment::class.java,
                    ),
                ),
                FunctionDescriptor.ofVoid(PTR, ENUM, view, PTR, PTR),
            )
            Arena.ofConfined().use { arena ->
                val instance = lib.createInstance.invoke(MemorySegment.NULL) as MemorySegment
                if (instance == MemorySegment.NULL) return null

                val options = Structs.RequestAdapterOptions.allocate(arena)
                val info = Structs.CallbackInfo.allocate(arena)
                Structs.CallbackInfo.write(info)
                    .int("mode", Enums.CallbackMode_AllowSpontaneous).ptr("callback", requested)
                Callbacks.done = false
                lib.instanceRequestAdapter.invoke(arena, instance, options, info)
                while (!Callbacks.done) lib.instanceProcessEvents.invoke(instance)
                if (Callbacks.status != Enums.RequestStatus_Success || Callbacks.handle == MemorySegment.NULL) {
                    lib.instanceRelease.invoke(instance)
                    return null
                }
                val adapter = Callbacks.handle

                val adapterInfo = Structs.AdapterInfo.allocate(arena)
                lib.adapterGetInfo.invoke(adapter, adapterInfo)
                val backendType = adapterInfo.get(ValueLayout.JAVA_INT, Structs.AdapterInfo.at("backendType"))
                val backend = Enums.backendNames[backendType] ?: "unknown"
                val deviceName = adapterInfo.asSlice(Structs.AdapterInfo.at("device"), Structs.StringView.size)
                val name = Callbacks.text(deviceName)
                // 1 and 2 are discrete and integrated GPUs, 3 the CPU.
                val type = adapterInfo.get(ValueLayout.JAVA_INT, Structs.AdapterInfo.at("adapterType"))
                lib.adapterInfoFreeMembers.invoke(adapterInfo)

                val descriptor = Structs.DeviceDescriptor.allocate(arena)
                Structs.DeviceDescriptor.write(descriptor).ptr("uncapturedErrorCallbackInfo.callback", uncaptured)
                Callbacks.done = false
                lib.adapterRequestDevice.invoke(arena, adapter, descriptor, info)
                while (!Callbacks.done) lib.instanceProcessEvents.invoke(instance)
                check(Callbacks.status == Enums.RequestStatus_Success) { "No WebGPU device: ${Callbacks.message}" }
                val device = Callbacks.handle
                val queue = lib.deviceGetQueue.invoke(device) as MemorySegment
                return WgpuContext(lib, instance, adapter, device, queue, backend, name, type == 1 || type == 2)
            }
        }
    }
}
