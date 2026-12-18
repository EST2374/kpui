package dev.kpui.native

import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.examples.gallery.GalleryView
import platform.posix.mkdir
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The gallery drawn natively against the JVM's screenshots in `screenshots/`: the same layout,
 * text and pixels, within what two text engines differ by. The pictures of each run are in
 * `kpui-native/build/native-gallery`.
 *
 * The threshold is M5's (`PipelinesTest` in kpui-gpu), per colour channel from 0 to 255: on
 * average at most [MEAN], more than 8 in at most [SHARE] of the pixels. The worst single pixel
 * may differ by up to [WORST] rather than 96: it is on the edge of a glyph, where Skia corrects
 * its masks for the brightness of the text and FreeType's coverage is used as it is. Beyond that,
 * up to [EDGES] pixels may differ by more: the edges of the 3D section's triangles, which are not
 * anti-aliased, so that a pixel whose middle lies on an edge is wholly in or out, and Skia, which
 * places vertices on sixteenths of a pixel, and the GPU, which does not, can decide it apart.
 */
class GalleryTest {
    class Difference(val worst: Int, val over: Int, val total: Int, val mean: Double, val worstAt: Int, val beyond: Int) {
        override fun toString() = "worst $worst, ${over * 10000L / total / 100.0}% over 8, mean ${(mean * 10000).toLong() / 10000.0}, worst at pixel $worstAt, $beyond over $WORST"
    }

    private fun compare(a: IntArray, b: IntArray): Difference {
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
        return Difference(worst, over, a.size, sum.toDouble() / a.size, worstAt, beyond)
    }

    private fun gallery(
        name: String,
        width: Int,
        height: Int,
        mode: ThemeMode,
        interact: (HeadlessWindow) -> Unit = {},
    ): Difference {
        ThemeManager.mode = mode
        val host = HeadlessWindow(width, height, scale = 2f) { GalleryView() }
        try {
            // As the JVM's screenshots are made (examples/desktop, Screenshots.kt).
            host.render()
            interact(host)
            val actual = host.render()
            mkdir("build/native-gallery", 0x1EDu)
            writePng("build/native-gallery/$name.png", actual)
            val expected = assertNotNull(readPng("../screenshots/$name.png"), "../screenshots/$name.png")
            assertEquals(expected.width, actual.width)
            assertEquals(expected.height, actual.height)
            val difference = compare(expected.argb, actual.argb)
            println("NATIVE $name: $difference")
            return difference
        } finally {
            host.dispose()
            ThemeManager.mode = ThemeMode.System
        }
    }

    @Test
    fun theGallery() {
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

    private companion object {
        const val MEAN = 0.3
        const val SHARE = 0.01
        const val WORST = 112
        const val EDGES = 64
    }
}
