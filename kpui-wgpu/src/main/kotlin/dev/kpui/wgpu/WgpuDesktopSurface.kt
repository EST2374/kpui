package dev.kpui.wgpu

import dev.kpui.Color
import dev.kpui.Window
import dev.kpui.desktop.DesktopSurface
import dev.kpui.desktop.DesktopSurfaceFactory
import dev.kpui.desktop.desktopScale
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.SceneBatcher
import dev.kpui.gpu.SkiaGlyphRasterizer
import dev.kpui.gpu.SkiaPathRasterizer
import dev.kpui.gpu.skiaImageStore
import java.awt.Canvas
import java.awt.Component
import java.awt.Graphics
import java.awt.im.InputMethodRequests
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.util.concurrent.atomic.AtomicBoolean
import javax.accessibility.AccessibleContext
import javax.swing.SwingUtilities
import kotlin.math.roundToInt

/**
 * Lets desktop windows draw with WebGPU: `KPUI_RENDERER=gpu`. Found by the desktop host through
 * `META-INF/services`. Needs Linux with X11 (or XWayland) or Windows for now, a WebGPU adapter,
 * and these JVM options, which give access to the window behind an AWT component:
 *
 * ```
 * --enable-native-access=ALL-UNNAMED
 * --add-opens=java.desktop/java.awt=ALL-UNNAMED
 * --add-exports=java.desktop/sun.awt.X11=ALL-UNNAMED      (Linux)
 * --add-exports=java.desktop/sun.awt.windows=ALL-UNNAMED  (Windows)
 * ```
 *
 * The JVM warns about an export of a package its OS does not have, so pass only the OS's own.
 */
class WgpuSurfaceFactory : DesktopSurfaceFactory {
    override val name = "gpu"

    override fun create(window: Window, background: Color): DesktopSurface? {
        if (NativeOs.current == NativeOs.Other) {
            System.err.println("kpui: the WebGPU renderer draws into windows on Linux and Windows only so far")
            return null
        }
        val context = shared ?: return null
        // Without Vulkan wgpu's adapter is OpenGL, which shows something only in windows of the
        // display its instance was opened for. This instance knows none: the X11 connection is
        // each surface's own.
        if (NativeOs.current == NativeOs.Linux && context.backend.startsWith("OpenGL")) {
            System.err.println("kpui: no Vulkan here, and ${context.adapterName} (${context.backend}) cannot draw into the window")
            return null
        }
        return WgpuDesktopSurface(context, window, background)
    }

    private companion object {
        // One device for all windows of the process, opened by the first.
        val shared: WgpuContext? by lazy { WgpuContext.open() }
    }
}

/**
 * Draws a window's frames with WebGPU into an AWT [Canvas]: a surface on the canvas's native
 * window (X11 on Linux, an `HWND` on Windows), presented in step with the display (vsync).
 * Frames are drawn on the UI thread.
 */
class WgpuDesktopSurface internal constructor(
    private val context: WgpuContext,
    private val window: Window,
    background: Color,
) : DesktopSurface {
    private val lib = context.lib
    private val clear = floatArrayOf(
        background.red / 255f * background.alpha / 255f, background.green / 255f * background.alpha / 255f,
        background.blue / 255f * background.alpha / 255f, background.alpha / 255f,
    )
    override var inputMethodRequests: InputMethodRequests? = null
    override var accessibleContext: AccessibleContext? = null

    private val canvas = object : Canvas() {
        // AWT asks a canvas to paint when it was covered or resized; the frame does all of it.
        override fun paint(g: Graphics?) = requestFrame()
        override fun update(g: Graphics?) = requestFrame()
        override fun getInputMethodRequests(): InputMethodRequests? = this@WgpuDesktopSurface.inputMethodRequests
        override fun getAccessibleContext(): AccessibleContext = this@WgpuDesktopSurface.accessibleContext ?: super.getAccessibleContext()
    }
    override val component: Component get() = canvas
    override val hasDepthBuffer: Boolean get() = true

    private val pending = AtomicBoolean(false)
    private val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
    private val images = skiaImageStore()
    private val batcher = SceneBatcher(atlas, images)
    private val frame = GpuFrame()
    private var renderer: WgpuRenderer? = null

    private var display: MemorySegment = MemorySegment.NULL
    private var surface: MemorySegment = MemorySegment.NULL
    private var format = Enums.TextureFormat_BGRA8Unorm
    private var alphaMode = Enums.CompositeAlphaMode_Auto
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var failed = false

    init {
        canvas.ignoreRepaint = false
    }

    override fun requestFrame() {
        if (pending.compareAndSet(false, true)) {
            SwingUtilities.invokeLater {
                pending.set(false)
                draw()
            }
        }
    }

    private fun draw() {
        if (failed || !canvas.isShowing) return
        // The surface has AWT's pixels; kpui's scale can be larger (see desktopScale).
        val pixels = canvas.graphicsConfiguration?.defaultTransform?.scaleX?.toFloat() ?: 1f
        val scale = desktopScale(canvas)
        val width = (canvas.width * pixels).roundToInt()
        val height = (canvas.height * pixels).roundToInt()
        if (width <= 0 || height <= 0) return
        if (surface == MemorySegment.NULL && !createSurface()) return
        if (width != configuredWidth || height != configuredHeight) configure(width, height)

        Arena.ofConfined().use { scope ->
            val current = Structs.SurfaceTexture.allocate(scope)
            lib.surfaceGetCurrentTexture.invoke(surface, current)
            val status = current.get(ValueLayout.JAVA_INT, Structs.SurfaceTexture.at("status"))
            val texture = current.get(ValueLayout.ADDRESS, Structs.SurfaceTexture.at("texture"))
            if (status != Enums.SurfaceTexture_SuccessOptimal && status != Enums.SurfaceTexture_SuccessSuboptimal) {
                // The window changed under the surface (resized, moved to another screen): set it up anew.
                if (texture != MemorySegment.NULL) lib.textureRelease.invoke(texture)
                configure(width, height)
                requestFrame()
                return
            }
            val view = lib.textureCreateView.invoke(texture, MemorySegment.NULL) as MemorySegment
            val scene = window.draw(width / scale, height / scale, scale)
            batcher.batch(scene, scale, width, height, frame)
            renderer!!.render(frame, view, clear)
            lib.surfacePresent.invoke(surface)
            lib.textureViewRelease.invoke(view)
            lib.textureRelease.invoke(texture)
        }
    }

    private fun createSurface(): Boolean {
        Arena.ofConfined().use { scope ->
            val source = if (NativeOs.current == NativeOs.Windows) windowsSource(scope) else x11Source(scope)
            if (source == null) {
                failed = true
                return false
            }
            val descriptor = Structs.SurfaceDescriptor.allocate(scope)
            Structs.SurfaceDescriptor.write(descriptor).ptr("nextInChain", source)
            surface = lib.instanceCreateSurface.invoke(context.instance, descriptor) as MemorySegment

            val capabilities = Structs.SurfaceCapabilities.allocate(scope)
            lib.surfaceGetCapabilities.invoke(surface, context.adapter, capabilities)
            val formats = list(capabilities, "formatCount", "formats")
            val alphaModes = list(capabilities, "alphaModeCount", "alphaModes")
            lib.surfaceCapabilitiesFreeMembers.invoke(capabilities)
            // No format: the adapter cannot show anything in this window, as OpenGL on a machine
            // without Vulkan, whose instance does not know the window's display. Configuring such
            // a surface ends the JVM.
            if (formats.isEmpty()) {
                lib.surfaceRelease.invoke(surface)
                surface = MemorySegment.NULL
                System.err.println(
                    "kpui: ${context.adapterName} (${context.backend}) cannot draw into this window; " +
                        "run without KPUI_RENDERER=gpu, which draws with Skia",
                )
                failed = true
                return false
            }
            // Without conversion to sRGB, as the Skia renderer blends: the same pixels.
            format = when {
                Enums.TextureFormat_BGRA8Unorm in formats -> Enums.TextureFormat_BGRA8Unorm
                Enums.TextureFormat_RGBA8Unorm in formats -> Enums.TextureFormat_RGBA8Unorm
                else -> formats.first()
            }
            alphaMode = if (Enums.CompositeAlphaMode_Opaque in alphaModes) Enums.CompositeAlphaMode_Opaque
            else alphaModes.firstOrNull() ?: Enums.CompositeAlphaMode_Auto
        }
        renderer = WgpuRenderer(context, atlas, format, images)
        context.checkErrors()
        return true
    }

    /** The canvas's X11 window, through an X11 connection of the surface's own, or `null` (reason printed). */
    private fun x11Source(scope: Arena): MemorySegment? {
        val xid = AwtWindows.x11Window(canvas) ?: return null
        display = X11.openDisplay()
        if (display == MemorySegment.NULL) {
            System.err.println("kpui: no X11 display to draw the WebGPU surface on")
            return null
        }
        val source = Structs.SurfaceSourceXlibWindow.allocate(scope)
        Structs.SurfaceSourceXlibWindow.write(source).int("chain.sType", Enums.SType_SurfaceSourceXlibWindow)
            .ptr("display", display).long("window", xid)
        return source
    }

    /**
     * The canvas's `HWND`, a child window that AWT's toolkit thread owns, or `null` (reason
     * printed). The instance handle is the program's: D3D12 does not use it, and Vulkan wants
     * a module of the process the window belongs to.
     */
    private fun windowsSource(scope: Arena): MemorySegment? {
        val hwnd = AwtWindows.windowsHwnd(canvas) ?: return null
        val source = Structs.SurfaceSourceWindowsHWND.allocate(scope)
        Structs.SurfaceSourceWindowsHWND.write(source).int("chain.sType", Enums.SType_SurfaceSourceWindowsHWND)
            .ptr("hinstance", Win32.moduleHandle()).ptr("hwnd", MemorySegment.ofAddress(hwnd))
        return source
    }

    private fun list(capabilities: MemorySegment, count: String, items: String): List<Int> {
        val n = capabilities.get(ValueLayout.JAVA_LONG, Structs.SurfaceCapabilities.at(count))
        val pointer = capabilities.get(ValueLayout.ADDRESS, Structs.SurfaceCapabilities.at(items)).reinterpret(4 * n)
        return List(n.toInt()) { pointer.getAtIndex(ValueLayout.JAVA_INT, it.toLong()) }
    }

    private fun configure(width: Int, height: Int) = Arena.ofConfined().use { scope ->
        val configuration = Structs.SurfaceConfiguration.allocate(scope)
        Structs.SurfaceConfiguration.write(configuration).ptr("device", context.device).int("format", format)
            .long("usage", Enums.TextureUsage_RenderAttachment).int("width", width).int("height", height)
            .int("alphaMode", alphaMode).int("presentMode", Enums.PresentMode_Fifo)
        lib.surfaceConfigure.invoke(surface, configuration)
        configuredWidth = width
        configuredHeight = height
        context.checkErrors()
    }

    override fun dispose() {
        renderer?.close()
        if (surface != MemorySegment.NULL) {
            lib.surfaceUnconfigure.invoke(surface)
            lib.surfaceRelease.invoke(surface)
        }
        if (display != MemorySegment.NULL) X11.closeDisplay(display)
        surface = MemorySegment.NULL
        display = MemorySegment.NULL
    }
}

/** The OSes whose windows the WebGPU surface can draw into, and the rest. */
internal enum class NativeOs {
    Linux, Windows, Other;

    companion object {
        val current: NativeOs = System.getProperty("os.name").lowercase().let {
            when {
                it.contains("linux") -> Linux
                it.startsWith("windows") -> Windows
                else -> Other
            }
        }
    }
}

/** The native windows behind AWT components, found in AWT's internals: there is no public API. */
internal object AwtWindows {
    private fun peer(component: Component): Any {
        val field = Component::class.java.getDeclaredField("peer")
        field.isAccessible = true
        return field.get(component) ?: error("the component has no native window yet")
    }

    /** The X11 window of [component], or `null` (with a reason printed) if it cannot be reached. */
    fun x11Window(component: Component): Long? = try {
        Class.forName("sun.awt.X11.XBaseWindow").getMethod("getWindow").invoke(peer(component)) as Long
    } catch (failure: Exception) {
        System.err.println(
            "kpui: cannot reach the X11 window of an AWT component ($failure). Run with " +
                "--add-opens=java.desktop/java.awt=ALL-UNNAMED --add-exports=java.desktop/sun.awt.X11=ALL-UNNAMED",
        )
        null
    }

    /**
     * The `HWND` of [component] (`WComponentPeer.getHWnd`), or `null` (with a reason printed) if
     * it cannot be reached.
     */
    fun windowsHwnd(component: Component): Long? = try {
        val peer = peer(component)
        val hwnd = Class.forName("sun.awt.windows.WComponentPeer").getMethod("getHWnd").invoke(peer) as Long
        check(hwnd != 0L) { "the component's window is not created yet" }
        hwnd
    } catch (failure: Exception) {
        System.err.println(
            "kpui: cannot reach the HWND of an AWT component ($failure). Run with " +
                "--add-opens=java.desktop/java.awt=ALL-UNNAMED --add-exports=java.desktop/sun.awt.windows=ALL-UNNAMED",
        )
        null
    }
}

/** The one function of the Win32 API kpui needs. */
internal object Win32 {
    private val getModuleHandle by lazy {
        val kernel32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global())
        Linker.nativeLinker().downcallHandle(kernel32.find("GetModuleHandleW").orElseThrow(), FunctionDescriptor.of(PTR, PTR))
    }

    /** The `HINSTANCE` of the program that runs the JVM (`java.exe`). */
    fun moduleHandle(): MemorySegment = getModuleHandle.invoke(MemorySegment.NULL) as MemorySegment
}

/** The two functions of Xlib kpui needs: a connection of its own to the X server. */
internal object X11 {
    private val linker = Linker.nativeLinker()
    private val library by lazy { SymbolLookup.libraryLookup("libX11.so.6", Arena.global()) }
    private val open by lazy {
        linker.downcallHandle(library.find("XOpenDisplay").orElseThrow(), FunctionDescriptor.of(PTR, PTR))
    }
    private val close by lazy {
        linker.downcallHandle(library.find("XCloseDisplay").orElseThrow(), FunctionDescriptor.of(U32, PTR))
    }

    /** The display `DISPLAY` names. */
    fun openDisplay(): MemorySegment = open.invoke(MemorySegment.NULL) as MemorySegment

    fun closeDisplay(display: MemorySegment) {
        close.invoke(display)
    }
}
