package dev.kpui.native

import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.*
import dev.kpui.native.sdl.SDL_setenv_unsafe
import dev.kpui.native.sdl.SDL_unsetenv_unsafe
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [RendererTest] with OpenGL ES 3.0 (roadmap M11, part 4), on a context that SDL's offscreen driver
 * gives; skipped where it gives none. On Linux Mesa's `LIBGL_ALWAYS_SOFTWARE=1` runs it without a GPU.
 *
 * OpenGL counts the rows from the bottom, so the centre of a pixel that lies right on a level edge
 * between two triangles belongs to the other one of them than with WebGPU: a row of pixels more.
 */
class GlesRendererTest : RendererTest("gles", edges = 3) {
    override fun open(atlas: GlyphAtlas, images: ImageStore): TestGpu? {
        EventLoop.start(videoDriver = "offscreen")
        val context = GlesContext.open() ?: return null
        return object : TestGpu {
            private val renderer = GlesRenderer(context, atlas, images)
            override val backend get() = context.version
            override val adapterName get() = context.rendererName

            override fun draw(frame: GpuFrame, width: Int, height: Int): IntArray {
                val target = GlesTarget(context, width, height)
                renderer.render(frame, target, clear = floatArrayOf(1f, 1f, 1f, 1f))
                return target.read().also { target.close() }
            }

            override fun close() {
                renderer.close()
                context.close()
            }
        }
    }

    private class Box : View() {
        var color by state(rgb(0xD63B30))
        override fun render(): Element = div {
            size(100.percent)
            div { size(100.px); bg(color) }
        }
    }

    @Test
    fun openGlDrawsOnlyWhereItIsTheBetterWay() {
        // A GPU with Vulkan keeps WebGPU.
        assertFalse(takesGles(found = true, software = false, openGl = false, glesSoftware = false))
        // A phone whose GPU only OpenGL ES reaches, with Mesa's Vulkan on the CPU installed.
        assertTrue(takesGles(found = true, software = true, openGl = false, glesSoftware = false))
        // Both on the CPU, as on a server or in CI: WebGPU, as before.
        assertFalse(takesGles(found = true, software = true, openGl = false, glesSoftware = true))
        // wgpu on OpenGL ES, or without anything (Mali's drivers): kpui's own renderer.
        assertTrue(takesGles(found = true, software = false, openGl = true, glesSoftware = false))
        assertTrue(takesGles(found = false, software = false, openGl = false, glesSoftware = true))
    }

    /** Two windows, each with a context of its own, drawn in turn: each keeps its own picture. */
    @Test
    fun windowsDrawWithOpenGlWhenAskedTo() {
        val loop = EventLoop.start(videoDriver = "offscreen")
        GlesContext.open()?.close() ?: return println("GLES no context: windows skipped")
        val windows = mutableListOf<SdlWindow>()
        SDL_setenv_unsafe("KPUI_RENDERER", "gles", 1)
        try {
            val views = List(2) { Box() }
            for (view in views) windows += ApplicationScope(loop).window(title = "gles", width = 200, height = 200) { view }
            loop.step(0)
            for (window in windows) assertTrue(window.drawsWithGpu)
            views[1].color = rgb(0x0F9D6E)
            loop.step(0)
            assertEquals(listOf(0xFFD63B30.toInt(), 0xFFFFFFFF.toInt()), windows[0].glesPixels(50 to 50, 150 to 150))
            assertEquals(listOf(0xFF0F9D6E.toInt(), 0xFFFFFFFF.toInt()), windows[1].glesPixels(50 to 50, 150 to 150))
        } finally {
            for (window in windows) window.close()
            SDL_unsetenv_unsafe("KPUI_RENDERER")
        }
    }
}
