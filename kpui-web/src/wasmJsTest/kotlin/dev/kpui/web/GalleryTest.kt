package dev.kpui.web

import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.examples.gallery.GalleryView
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The gallery drawn in the browser against the JVM's screenshots in `screenshots/`, as
 * kpui-native's `GalleryTest` holds the native desktop against them: the same layout, text and
 * pixels, within what two text engines differ by. The pictures of each run are in
 * `kpui-web/build/web-gallery`.
 *
 * The threshold is M5's, per colour channel from 0 to 255: on average at most [MEAN] (M5's 0.3 with
 * a little room, as in kpui-native's test: the mean grows with the text in view, since nearly
 * every glyph edge differs a little; the theme card's "Right to left" row took the dark and the
 * scrolled pictures from just under 0.3 to 0.300 and 0.304), more than 8
 * in at most [SHARE] of the pixels, and the worst single pixel at most [WORST], except for up to
 * [EDGES] pixels on the edges of the 3D section's triangles: they are not anti-aliased, so a pixel
 * whose middle lies on an edge is wholly in or out, and Skia, which places vertices on sixteenths
 * of a pixel, can decide it apart from a renderer that does not. [EDGES] was 64 until the
 * section got its walking figure (K17), whose 1400 small triangles took the scrolled shot from
 * 60 such pixels to 68.
 *
 * [MEAN] is 0.32 rather than M5's 0.3: the scrolled text shot, the page with the most text,
 * was at 0.299 with the browser's own hinting, and the soft rims of the 3D section's shadows
 * (K16), wide gradients in a layer, which Skia and the GPU pipelines round a step apart, add
 * 0.004 over it; no pixel of them is more than 8 apart. The theme card's "Right to left" row
 * took the dark picture from 0.296 to 0.300 in the same way, with the same worst pixels.
 */
class GalleryTest {
    class Difference(val worst: Int, val over: Int, val total: Int, val mean: Double, val worstAt: Int, val width: Int, val beyond: Int) {
        override fun toString() =
            "worst $worst at (${worstAt % width}, ${worstAt / width}), ${over * 10000L / total / 100.0}% over 8, " +
                "mean ${(mean * 10000).toLong() / 10000.0}, $beyond over $WORST"
    }

    private fun compare(a: IntArray, b: IntArray, width: Int): Difference {
        var worst = 0
        var over = 0
        var sum = 0L
        var worstAt = 0
        var beyond = 0
        for (i in a.indices) {
            var d = 0
            for (shift in 0 until 32 step 8) {
                d = maxOf(d, abs(((a[i] ushr shift) and 0xFF) - ((b[i] ushr shift) and 0xFF)))
            }
            if (d > worst) { worst = d; worstAt = i }
            if (d > 8) over++
            if (d > WORST) beyond++
            sum += d
        }
        return Difference(worst, over, a.size, sum.toDouble() / a.size, worstAt, width, beyond)
    }

    private suspend fun gallery(
        name: String,
        width: Int,
        height: Int,
        mode: ThemeMode,
        gpu: WebGpuContext? = null,
        gl: WebGlContext? = null,
        interact: (HeadlessWindow) -> Unit = {},
    ): Difference {
        ThemeManager.mode = mode
        val host = HeadlessWindow(machineFonts(), width, height, scale = 2f, gpu = gpu, gl = gl) { GalleryView() }
        try {
            // As the JVM's screenshots are made (examples/desktop, Screenshots.kt).
            val drawn = if (gpu != null) {
                gpu.checked {
                    host.render()
                    interact(host)
                    host.render()
                }
            } else {
                host.render()
                interact(host)
                host.render()
            }
            // WebGL reports what it rejects only when asked.
            if (gl != null) assertEquals(0, gl.error(), "WebGL error")
            val actual = if (gpu != null) host.readGpu() else if (gl != null) host.readGl() else drawn
            val kept = if (gpu != null) "$name-webgpu" else if (gl != null) "$name-webgl" else name
            keepPicture(kept, host.pixelWidth, host.pixelHeight, actual)
            val expected = assertNotNull(screenshot(name), "screenshots/$name.png (run :examples:desktop:screenshots)")
            assertEquals(expected.width, host.pixelWidth)
            assertEquals(expected.height, host.pixelHeight)
            val difference = compare(expected.argb, actual, expected.width)
            println("WEB $kept: $difference")
            return difference
        } finally {
            host.dispose()
            ThemeManager.mode = ThemeMode.System
        }
    }

    @Test
    fun theGallery() = runTest(timeout = 10.minutes) {
        val results = listOf(
            gallery("gallery-light", 1100, 760, ThemeMode.Light),
            gallery("gallery-dark", 1100, 760, ThemeMode.Dark),
            gallery("gallery-phone", 390, 800, ThemeMode.Light),
            gallery("gallery-text", 1100, 760, ThemeMode.Light) { it.window.scroll(550f, 400f, 0f, 2000f) },
            gallery("gallery-selection", 1100, 760, ThemeMode.Light) {
                it.clickText("Your name")
                it.window.textInput("abc שלום def")
                it.window.keyDown(Keys.Home)
                repeat(6) { _ -> it.window.keyDown(Keys.Right, Modifiers(shift = true)) }
            },
            gallery("gallery-composition", 1100, 760, ThemeMode.Light) {
                it.clickText("Your name")
                it.window.textInput("東京で")
                it.window.setComposition("にほんご", cursor = 2)
            },
            gallery("gallery-interaction", 1100, 760, ThemeMode.Light) {
                it.window.keyDown(Keys.Tab)
                it.window.keyDown(Keys.Enter)
                it.window.keyDown(Keys.Enter)
                it.advance(300)
            },
        )
        for (difference in results) {
            assertTrue(difference.mean <= MEAN, difference.toString())
            assertTrue(difference.over <= difference.total * SHARE, difference.toString())
            assertTrue(difference.beyond <= EDGES, difference.toString())
        }
    }

    /**
     * The gallery drawn with the browser's WebGPU (in a headless Chrome, SwiftShader's Vulkan),
     * against the same screenshots and threshold: the shaders are those of the native desktop,
     * so only the text engine differs, as above.
     */
    @Test
    fun theGalleryWithWebGpu() = runTest(timeout = 10.minutes) {
        val gpu = assertNotNull(WebGpuContext.create(), "no WebGPU adapter (Chrome needs --enable-unsafe-webgpu)")
        try {
            val results = listOf(
                gallery("gallery-light", 1100, 760, ThemeMode.Light, gpu),
                gallery("gallery-dark", 1100, 760, ThemeMode.Dark, gpu),
                gallery("gallery-phone", 390, 800, ThemeMode.Light, gpu),
            )
            for (difference in results) {
                assertTrue(difference.mean <= MEAN, difference.toString())
                assertTrue(difference.over <= difference.total * SHARE, difference.toString())
                assertTrue(difference.beyond <= EDGES, difference.toString())
            }
        } finally {
            gpu.close()
        }
    }

    /**
     * The gallery drawn with WebGL 2, what a browser without WebGPU draws with (in a headless
     * Chrome, ANGLE on SwiftShader), against the same screenshots and threshold: the shaders are
     * the WGSL ones written again in GLSL, the instances in textures. The scrolled, selected and
     * composed pictures bring the paths WebGPU's test leaves out: clips, layers, images.
     */
    @Test
    fun theGalleryWithWebGl() = runTest(timeout = 10.minutes) {
        val gl = assertNotNull(WebGlContext.create(), "no WebGL 2")
        try {
            val results = listOf(
                gallery("gallery-light", 1100, 760, ThemeMode.Light, gl = gl),
                gallery("gallery-dark", 1100, 760, ThemeMode.Dark, gl = gl),
                gallery("gallery-phone", 390, 800, ThemeMode.Light, gl = gl),
                gallery("gallery-text", 1100, 760, ThemeMode.Light, gl = gl) { it.window.scroll(550f, 400f, 0f, 2000f) },
                gallery("gallery-interaction", 1100, 760, ThemeMode.Light, gl = gl) {
                    it.window.keyDown(Keys.Tab)
                    it.window.keyDown(Keys.Enter)
                    it.window.keyDown(Keys.Enter)
                    it.advance(300)
                },
            )
            for (difference in results) {
                assertTrue(difference.mean <= MEAN, difference.toString())
                assertTrue(difference.over <= difference.total * SHARE, difference.toString())
                assertTrue(difference.beyond <= EDGES, difference.toString())
            }
        } finally {
            gl.close()
        }
    }

    private companion object {
        const val MEAN = 0.32
        const val SHARE = 0.01
        const val WORST = 112
        const val EDGES = 96
    }
}
