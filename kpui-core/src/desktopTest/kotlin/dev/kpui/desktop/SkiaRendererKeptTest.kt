package dev.kpui.desktop

import dev.kpui.*
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Surface

/**
 * A window keeps its Skia renderer from frame to frame, with the paint and the filters it has
 * made. It used to make a new one for every frame, which the benchmarks never saw: they draw
 * through `HeadlessWindow`, which always kept its own.
 */
class SkiaRendererKeptTest {
    // What a page of cards asks of the renderer: shadows (a blur each), outlines with corners.
    private class Cards : View() {
        override fun render(): Element = div {
            sizeFull(); flex(); wrap(); gap(8.px); p(8.px); bg(rgb(0xF4F4F2))
            for (i in 0 until 60) div {
                w(72.px); h(48.px); bg(rgb(0xFFFFFF)); rounded(if (i % 2 == 0) 12.px else 6.px)
                border(1.px, rgb(0xDDDDDD))
                when (i % 3) { 0 -> shadowSm(); 1 -> shadowMd(); else -> shadowLg() }
                text("Card $i") { size(12.px) }
            }
        }
    }

    private fun allocatedBytes(): Long {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return bean.getThreadAllocatedBytes(Thread.currentThread().id)
    }

    private fun pixels(surface: Surface): ByteArray {
        val bitmap = Bitmap().apply { allocN32Pixels(surface.width, surface.height) }
        surface.readPixels(bitmap, 0, 0)
        return bitmap.readPixels()!!
    }

    @Test
    fun aKeptRendererDrawsTheSamePictureAndMakesLessForEachFrame() {
        val host = HeadlessWindow(680, 420) { Cards() }
        try {
            host.renderFrame()
            val scene = host.window.scene
            val fresh = Surface.makeRasterN32Premul(680, 420)
            val kept = Surface.makeRasterN32Premul(680, 420)
            val one = SkiaSceneRenderer(kept.canvas)

            fun freshFrame() {
                fresh.canvas.clear(0xFFFFFFFF.toInt())
                SkiaSceneRenderer(fresh.canvas).render(scene)
            }
            fun keptFrame() {
                kept.canvas.clear(0xFFFFFFFF.toInt())
                // As a window does it, which is handed its canvas with each frame.
                one.drawOn(kept.canvas).render(scene)
            }

            repeat(30) { freshFrame(); keptFrame() }
            assertContentEquals(pixels(fresh), pixels(kept), "a kept renderer draws what a new one draws")

            fun bytesAFrame(frame: () -> Unit): Long {
                val samples = LongArray(41)
                for (i in samples.indices) {
                    val before = allocatedBytes()
                    frame()
                    samples[i] = allocatedBytes() - before
                }
                samples.sort()
                return samples[samples.size / 2]
            }
            fun millisAFrame(frame: () -> Unit): Double {
                val samples = DoubleArray(201)
                for (i in samples.indices) {
                    val started = System.nanoTime()
                    frame()
                    samples[i] = (System.nanoTime() - started) / 1e6
                }
                samples.sort()
                return samples[samples.size / 2]
            }

            val freshBytes = bytesAFrame(::freshFrame)
            val keptBytes = bytesAFrame(::keptFrame)
            // Two rounds each, in turn, so that neither has the warmer machine.
            val freshMillis = minOf(millisAFrame(::freshFrame), millisAFrame(::keptFrame).let { millisAFrame(::freshFrame) })
            val keptMillis = minOf(millisAFrame(::keptFrame), millisAFrame(::freshFrame).let { millisAFrame(::keptFrame) })
            println(
                "[renderer] a frame of 60 cards: new for each frame $freshBytes B and ${"%.3f".format(freshMillis)} ms, " +
                    "kept $keptBytes B and ${"%.3f".format(keptMillis)} ms",
            )
            // What a new renderer makes for a frame of these cards: its paint, a filter for each
            // of the three blurs and their boxes. That is 5.7 kB at first and 1.8 kB once the JVM has
            // compiled the frame and keeps the short-lived ones off the heap; either may be measured
            // here. What both allocate beside that depends on what else ran in this JVM, so the
            // difference is held, not the ratio. A kept renderer that made them anew saves nothing.
            assertTrue(freshBytes - keptBytes >= 1_000, "kept $keptBytes B a frame, new for each frame $freshBytes B")
            fresh.close(); kept.close()
        } finally {
            host.dispose()
        }
    }
}
