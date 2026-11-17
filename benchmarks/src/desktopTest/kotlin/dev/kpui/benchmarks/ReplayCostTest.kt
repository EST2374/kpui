package dev.kpui.benchmarks

import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaSceneRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.SceneBatcher
import dev.kpui.gpu.SkiaGlyphRasterizer
import dev.kpui.gpu.SkiaPathRasterizer
import dev.kpui.wgpu.OffscreenTarget
import dev.kpui.wgpu.WgpuContext
import dev.kpui.wgpu.WgpuRenderer
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Roadmap M5's measure of success: the scene of the `textHeavy` benchmark, 200 lines of 120
 * columns, drawn by the GPU renderer at least twice as fast as by Skia's CPU rasteriser, which
 * is what the benchmarks replay with today. Timed until the GPU is done, batching included.
 */
class ReplayCostTest {
    @Test
    fun textHeavyDrawsAtLeastTwiceAsFastAsSkia() {
        val context = WgpuContext.open() ?: return println("WGPU no adapter: skipped")
        val host = HeadlessWindow(1040, 200 * LINE_HEIGHT, scale = 2f) { EditorView(5_000, 120) }
        val width = 2080
        val height = 400 * LINE_HEIGHT
        try {
            host.renderFrame()
            val scene = host.window.scene

            val surface = Surface.makeRaster(ImageInfo.makeN32Premul(width, height))
            val skia = SkiaSceneRenderer(surface.canvas)
            fun skiaFrame() {
                surface.canvas.clear(0xFFFFFFFF.toInt())
                surface.canvas.save()
                surface.canvas.scale(2f, 2f)
                skia.render(scene)
                surface.canvas.restore()
                surface.flushAndSubmit()
            }

            val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
            val batcher = SceneBatcher(atlas)
            val frame = GpuFrame()
            val renderer = WgpuRenderer(context, atlas)
            val target = OffscreenTarget(context, width, height)
            val white = floatArrayOf(1f, 1f, 1f, 1f)
            fun gpuFrame() {
                batcher.batch(scene, 2f, width, height, frame)
                renderer.render(frame, target.view, white)
                context.finish()
            }

            fun time(rounds: Int, draw: () -> Unit): Double {
                repeat(5) { draw() }
                val started = System.nanoTime()
                repeat(rounds) { draw() }
                return (System.nanoTime() - started) / 1e6 / rounds
            }
            val skiaMillis = time(20, ::skiaFrame)
            val gpuMillis = time(20, ::gpuFrame)
            println(
                "WGPU textHeavy on ${context.adapterName} (${context.backend}): " +
                    "Skia ${"%.2f".format(skiaMillis)} ms, GPU ${"%.2f".format(gpuMillis)} ms with batching, " +
                    "${frame.glyphs.count} glyphs in ${frame.drawCalls} draw calls",
            )
            target.close()
            renderer.close()
            surface.close()
            if (context.isHardware) assertTrue(gpuMillis * 2 <= skiaMillis, "GPU $gpuMillis ms, Skia $skiaMillis ms")
        } finally {
            host.dispose()
            context.close()
        }
    }
}
