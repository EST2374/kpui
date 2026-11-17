package dev.kpui.benchmarks

import dev.kpui.desktop.HeadlessWindow
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.SceneBatcher
import dev.kpui.gpu.SkiaGlyphRasterizer
import dev.kpui.gpu.SkiaPathRasterizer
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * What batching costs in each frame, on the scene of the `textHeavy` benchmark: 200 lines of 120
 * columns of coloured tokens, some 24 000 glyphs. Batching runs in every frame the GPU renderer
 * draws, so a frame like the one before must allocate nothing, as the rest of a frame does not.
 */
class BatchingCostTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Test
    fun batchingAFrameLikeTheOneBeforeAllocatesNothing() {
        val host = HeadlessWindow(1040, 200 * LINE_HEIGHT, scale = 2f) { EditorView(5_000, 120) }
        try {
            host.renderFrame()
            val scene = host.window.scene
            val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
            val batcher = SceneBatcher(atlas)
            val frame = GpuFrame()
            // The first run draws the glyphs into the atlas and grows the arrays.
            repeat(20) { batcher.batch(scene, 2f, 2080, 6400, frame) }
            val thread = Thread.currentThread().threadId()
            val before = threads.getThreadAllocatedBytes(thread)
            val started = System.nanoTime()
            val rounds = 50
            repeat(rounds) { batcher.batch(scene, 2f, 2080, 6400, frame) }
            val nanos = (System.nanoTime() - started) / rounds
            val allocated = (threads.getThreadAllocatedBytes(thread) - before) / rounds
            println(
                "BATCHING ${scene.size} operations, ${frame.glyphs.count} glyphs, ${frame.quads.count} quads: " +
                    "${frame.drawCalls} draw calls, ${"%.2f".format(nanos / 1e6)} ms, $allocated bytes per frame",
            )
            assertTrue(allocated < 1_000, "batching allocated $allocated bytes per frame")
        } finally {
            host.dispose()
        }
    }
}
