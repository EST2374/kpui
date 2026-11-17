package dev.kpui.benchmarks

import dev.kpui.Cursor
import dev.kpui.View
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.SceneBatcher
import dev.kpui.gpu.SkiaGlyphRasterizer
import dev.kpui.gpu.SkiaPathRasterizer
import dev.kpui.gpu.skiaImageStore
import dev.kpui.wgpu.OffscreenTarget
import dev.kpui.wgpu.WgpuContext
import dev.kpui.wgpu.WgpuRenderer
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.imageio.ImageIO

/**
 * Runs the scenarios with the GPU renderer replaying the scenes: batched by `kpui-gpu`, drawn
 * by WebGPU into a texture as large as the window, and waited for, so that a frame holds what
 * the GPU took. The replay column is the work on the UI thread (batching, uploading, recording
 * and submitting), the wait column the time until the GPU was done. One device, atlas and
 * renderer serve all windows, as Skia's glyph cache serves all windows of
 * [DesktopBenchmarkHost].
 *
 * Text is shaped by Skia, as in the Skia host: only the replay differs.
 */
class GpuBenchmarkHost private constructor(
    private val context: WgpuContext,
) : BenchmarkHost by DesktopBenchmarkHost(), AutoCloseable {
    private val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
    private val images = skiaImageStore()
    private val batcher = SceneBatcher(atlas, images)
    private val renderer = WgpuRenderer(context, atlas, images = images)
    private val frame = GpuFrame()

    /** What draws, for the report: the GPU and the graphics API behind WebGPU. */
    val description: String get() = "WebGPU on ${context.adapterName} (${context.backend})"

    override fun open(width: Int, height: Int, root: () -> View): BenchmarkWindow = GpuBenchmarkWindow(width, height, root)

    override fun close() {
        renderer.close()
        context.close()
    }

    /** An off-screen window whose frames the GPU draws, the counterpart of `HeadlessWindow`. */
    inner class GpuBenchmarkWindow(
        private val width: Int,
        private val height: Int,
        root: () -> View,
    ) : BenchmarkWindow, WindowHost {
        // Before the window: it may ask for a frame while it is made.
        override var frameRequested = true
            private set
        override val textSystem = SkiaTextSystem()
        override var clipboardText: String? = null
        override val window = Window(this, root())

        // Made here, not in the first frame, so that measuring a first frame does not count it.
        private val target = OffscreenTarget(context, width, height)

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
            renderer.render(frame, target.view, WHITE)
            // Waited for, so that the frame holds what the GPU took; reported apart from the
            // rest, as a window presents the frame instead and goes on.
            val started = System.nanoTime()
            context.finish()
            waitNanos = System.nanoTime() - started
        }

        /** Draws until nothing asks for another frame (at most 60) and writes the picture as PNG. */
        fun screenshot(file: File) {
            var frames = 0
            do renderFrame() while (frameRequested && ++frames < 60)
            // The target's pixels are premultiplied ARGB, which is what this kind of image holds.
            val picture = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
            target.read().copyInto((picture.raster.dataBuffer as DataBufferInt).data)
            file.parentFile?.mkdirs()
            ImageIO.write(picture, "png", file)
        }

        override fun dispose() {
            target.close()
            window.dispose()
        }
    }

    companion object {
        private val WHITE = floatArrayOf(1f, 1f, 1f, 1f)

        /** A host on the first WebGPU adapter, or `null` where there is none. */
        fun open(): GpuBenchmarkHost? = WgpuContext.open()?.let { GpuBenchmarkHost(it) }
    }
}
