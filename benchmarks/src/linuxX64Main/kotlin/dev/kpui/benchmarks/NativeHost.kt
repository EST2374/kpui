@file:OptIn(NativeRuntimeApi::class, ExperimentalStdlibApi::class)

package dev.kpui.benchmarks

import dev.kpui.Cursor
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import dev.kpui.native.FreeTypeGlyphRasterizer
import dev.kpui.native.FreeTypePathRasterizer
import dev.kpui.native.HeadlessWindow
import dev.kpui.native.NativeTextSystem
import dev.kpui.native.OffscreenTarget
import dev.kpui.native.Pixels
import dev.kpui.native.WgpuContext
import dev.kpui.native.WgpuRenderer
import dev.kpui.native.writePng
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.time.TimeSource

/**
 * What the native hosts share: the clock, collecting garbage and the collector's pauses. The
 * native runtime counts no allocated bytes, so `alloc/frame` is unknown here.
 */
abstract class NativeBenchmarkHost : BenchmarkHost {
    private val origin = TimeSource.Monotonic.markNow()

    /** What replays the scenes, for the report. */
    abstract val description: String

    override fun nanoTime(): Long = origin.elapsedNow().inWholeNanoseconds

    override fun allocatedBytes(): Long = -1L

    override fun collectGarbage() = GC.collect()

    // The runtime keeps the statistics of the last collection only. Polled around each frame,
    // this sees every collection unless two end during one frame; then both are counted (by
    // their epochs) and only the last one's pause.
    private var epoch = GC.lastGCInfo?.epoch ?: -1L
    private var count = 0L
    private var pauseNanos = 0L

    override fun collections(): Collections {
        val last = GC.lastGCInfo
        if (last != null && last.epoch != epoch) {
            count += if (epoch < 0L) 1L else last.epoch - epoch
            epoch = last.epoch
            pauseNanos += pause(last.firstPauseStartTimeNs, last.firstPauseEndTimeNs) +
                pause(last.secondPauseStartTimeNs, last.secondPauseEndTimeNs)
        }
        return Collections(count, pauseNanos)
    }

    private fun pause(start: Long?, end: Long?): Long = if (start != null && end != null) end - start else 0L

    /** Writes a picture of what [window] shows, as this host draws it, to [path] as PNG. */
    abstract fun screenshot(window: BenchmarkWindow, path: String): Boolean

    open fun close() {}
}

/**
 * Replays with the GPU renderer through wgpu-native, as `GpuBenchmarkHost` does on the JVM:
 * batched by `kpui-gpu`, drawn into a texture as large as the window and waited for. Text is
 * shaped by HarfBuzz and rasterised by FreeType, as in a native window. One device, atlas and
 * renderer serve all windows.
 */
class NativeGpuBenchmarkHost private constructor(private val context: WgpuContext) : NativeBenchmarkHost() {
    private val atlas = GlyphAtlas(FreeTypeGlyphRasterizer(), paths = FreeTypePathRasterizer())
    private val images = ImageStore { it.platformImage as? ByteArray }
    private val batcher = SceneBatcher(atlas, images)
    private val renderer = WgpuRenderer(context, atlas, images = images)
    private val frame = GpuFrame()

    override val description: String get() = "WebGPU on ${context.adapterName} (${context.backend})"

    override fun open(width: Int, height: Int, root: () -> View): BenchmarkWindow = Target(width, height, root)

    override fun screenshot(window: BenchmarkWindow, path: String): Boolean {
        val target = window as Target
        var frames = 0
        do target.renderFrame() while (target.frameRequested && ++frames < 60)
        return writePng(path, Pixels(target.width, target.height, target.target.read()))
    }

    override fun close() {
        renderer.close()
        context.close()
    }

    /** An off-screen window whose frames the GPU draws. */
    private inner class Target(val width: Int, val height: Int, root: () -> View) : BenchmarkWindow, WindowHost {
        // Before the window: it may ask for a frame while it is made.
        override var frameRequested = true
            private set
        override val textSystem = NativeTextSystem()
        override var clipboardText: String? = null
        override val window = Window(this, root())

        // Made here, not in the first frame, so that measuring a first frame does not count it.
        val target = OffscreenTarget(context, width, height)

        override fun requestFrame() { frameRequested = true }
        override fun requestFrameAfter(delayMillis: Long) {}
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}

        override var waitNanos = 0L
            private set

        override fun renderFrame() {
            frameRequested = false
            val scene = window.draw(width.toFloat(), height.toFloat(), 1f, 0L)
            batcher.batch(scene, 1f, width, height, frame)
            check(frame.skipped == 0) { "The GPU renderer left ${frame.skipped} operations out; the numbers would flatter it" }
            renderer.render(frame, target, WHITE)
            // Waited for and reported apart, as a window would present the frame and go on.
            val started = TimeSource.Monotonic.markNow()
            context.finish()
            waitNanos = started.elapsedNow().inWholeNanoseconds
        }

        override fun dispose() {
            target.close()
            window.dispose()
        }
    }

    companion object {
        private val WHITE = floatArrayOf(1f, 1f, 1f, 1f)

        /** A host on the first WebGPU adapter, or `null` where there is none. */
        fun open(): NativeGpuBenchmarkHost? = WgpuContext.open()?.let { NativeGpuBenchmarkHost(it) }
    }
}

/**
 * Replays with the GPU renderer's pipelines run on the CPU, through `kpui-native`'s
 * [HeadlessWindow]: the reference the GPU is checked against, not a renderer to compare with
 * Skia's. Its replay is slow by design; the phases inside `Window.draw` are the same as above.
 */
class NativeCpuBenchmarkHost : NativeBenchmarkHost() {
    override val description: String get() = "kpui-gpu's CPU reference (HeadlessWindow)"

    override fun open(width: Int, height: Int, root: () -> View): BenchmarkWindow = Target(HeadlessWindow(width, height, root = root))

    override fun screenshot(window: BenchmarkWindow, path: String): Boolean = writePng(path, (window as Target).headless.render())

    private class Target(val headless: HeadlessWindow) : BenchmarkWindow {
        override val window: Window get() = headless.window
        override val frameRequested: Boolean get() = headless.frameRequested

        override fun renderFrame() { headless.renderFrame() }

        override fun dispose() = headless.dispose()
    }
}
