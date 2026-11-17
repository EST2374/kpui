package dev.kpui.gpu

import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.Corners
import dev.kpui.Edges
import dev.kpui.FontWeight
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.TextAlign
import dev.kpui.TextStyle
import dev.kpui.DrawOp
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaSceneRenderer
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.linearGradient
import dev.kpui.rgb
import dev.kpui.rgba
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Each pipeline of the GPU renderer, run on the CPU ([CpuRenderer]), against the Skia renderer:
 * the same scene through both must give the same pixels, within what anti-aliasing differs by.
 *
 * The threshold, per colour channel from 0 to 255: on average at most [MEAN] over the whole
 * picture, more than 8 in at most [SHARE] of the pixels, and nowhere more than [WORST].
 * Straight edges, fills, gradients, text and the inside of shadows come out within a step or
 * two. What is left is on curves: Skia rasterises a rounded corner as a chain of straight
 * pieces, up to about a fifth of a pixel inside the true arc, while the pipelines measure the
 * distance to the arc itself. That moves the edge pixels of small, tight corners by up to 75.
 * The pictures of each run are in `kpui-gpu/build/pipelines`.
 */
class PipelinesTest {
    private val atlas = GlyphAtlas(SkiaGlyphRasterizer())
    private val batcher = SceneBatcher(atlas)
    private val renderer = CpuRenderer(atlas)
    private val text = SkiaTextSystem()

    /** The scene through Skia, as premultiplied ARGB. */
    private fun skia(scene: Scene, width: Int, height: Int, scale: Float): IntArray {
        val surface = Surface.makeRaster(ImageInfo.makeN32Premul(width, height))
        surface.canvas.clear(0xFFFFFFFF.toInt())
        surface.canvas.save()
        surface.canvas.scale(scale, scale)
        SkiaSceneRenderer(surface.canvas).render(scene)
        surface.canvas.restore()
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo.makeN32Premul(width, height))
        surface.readPixels(bitmap, 0, 0)
        val bytes = bitmap.readPixels()!!
        return IntArray(width * height) { i ->
            ((bytes[4 * i + 3].toInt() and 0xFF) shl 24) or ((bytes[4 * i + 2].toInt() and 0xFF) shl 16) or
                ((bytes[4 * i + 1].toInt() and 0xFF) shl 8) or (bytes[4 * i].toInt() and 0xFF)
        }
    }

    /** The scene through the batcher and the CPU run of the pipelines. */
    private fun gpu(scene: Scene, width: Int, height: Int, scale: Float, frame: GpuFrame = GpuFrame()): IntArray {
        batcher.batch(scene, scale, width, height, frame)
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        renderer.render(frame, pixels)
        return pixels
    }

    class Difference(val worst: Int, val over: Int, val total: Int, val mean: Double) {
        override fun toString() =
            "worst $worst, ${"%.3f".format(100.0 * over / total)}% over 8, mean ${"%.4f".format(mean)}"
    }

    private fun compare(a: IntArray, b: IntArray): Difference {
        var worst = 0
        var over = 0
        var sum = 0L
        for (i in a.indices) {
            var d = 0
            for (shift in 0 until 32 step 8) {
                d = maxOf(d, abs(((a[i] ushr shift) and 0xFF) - ((b[i] ushr shift) and 0xFF)))
            }
            worst = maxOf(worst, d)
            if (d > 8) over++
            sum += d
        }
        return Difference(worst, over, a.size, sum.toDouble() / a.size)
    }

    private fun save(name: String, pixels: IntArray, width: Int, height: Int) {
        val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, width, height, pixels, 0, width)
        val dir = File("build/pipelines").apply { mkdirs() }
        javax.imageio.ImageIO.write(image, "png", File(dir, "$name.png"))
    }

    private fun check(name: String, width: Int, height: Int, build: Scene.() -> Unit): GpuFrame {
        val frame = GpuFrame()
        for (scale in listOf(1f, 1.5f, 2f)) {
            val scene = Scene().apply(build)
            val w = ceil(width * scale).toInt()
            val h = ceil(height * scale).toInt()
            assertSame(scene, w, h, scale, "$name at $scale", frame)
        }
        return frame
    }

    private fun assertSame(scene: Scene, w: Int, h: Int, scale: Float, name: String, frame: GpuFrame) {
        val expected = skia(scene, w, h, scale)
        val actual = gpu(scene, w, h, scale, frame)
        val difference = compare(expected, actual)
        println("PIPELINE $name: $difference, ${frame.drawCalls} draw calls")
        save("$name-skia".replace(' ', '-'), expected, w, h)
        save("$name-gpu".replace(' ', '-'), actual, w, h)
        assertTrue(difference.mean <= MEAN, "$name: $difference")
        assertTrue(difference.over <= difference.total * SHARE, "$name: $difference")
        assertTrue(difference.worst <= WORST, "$name: $difference")
    }

    @Test
    fun quads() { check("quads", 320, 200) {
        quad(Rect(10f, 10f, 80f, 40f), Corners.Zero, rgb(0x2F6FEB))
        quad(Rect(100f, 10f, 80f, 40f), Corners.all(8f), rgb(0xD63B30))
        quad(Rect(190f, 10.5f, 80.25f, 40f), Corners.all(20f), rgba(0x2F6FEB80))
        quad(Rect(10f, 60f, 80f, 40f), Corners.all(6f), rgb(0xFFFFFF), Edges.all(1f), rgb(0xD5D8DE))
        quad(Rect(100f, 60f, 80f, 40f), Corners(12f, 0f, 12f, 0f), rgb(0xF0F1F3), Edges(1f, 3f, 5f, 2f), rgb(0x1B1D21))
        quad(Rect(190f, 60f, 60f, 60f), Corners.all(30f), null, Edges.all(4f), rgb(0x0F9D6E))
        quad(Rect(10f, 120f, 120f, 30f), Corners.all(6f), linearGradient(0f, rgb(0x7C3AED), rgb(0xDB2777)))
        quad(
            Rect(140f, 120f, 120f, 60f), Corners.all(4f),
            dev.kpui.linearGradient(45f, 0f to rgb(0x2F6FEB), 0.5f to rgb(0xFFFFFF), 1f to rgba(0xE0672B40)),
        )
        quad(Rect(270f, 120f, 40f, 70f), Corners.Zero, linearGradient(90f, rgb(0x000000), rgb(0xFFFFFF)))
        // Lines thinner than a pixel, as underlines are at a scale of 1, between pixels.
        quad(Rect(10f, 185.3f, 120f, 0.7f), Corners.Zero, rgb(0x1B1D21))
        quad(Rect(140.5f, 160f, 0.6f, 30f), Corners.Zero, rgb(0x1B1D21))
        quad(Rect(150f, 170.25f, 100f, 1.5f), Corners.all(0.75f), rgb(0x2F6FEB))
    } }

    @Test
    fun shadows() { check("shadows", 320, 200) {
        for ((i, blur) in listOf(0f, 2f, 8f, 20f).withIndex()) {
            val box = Rect(20f + i * 75f, 30f, 50f, 50f)
            shadow(box, Corners.all(8f), BoxShadow(rgba(0, 0, 0, 0.4f), 0f, 4f, blur, 0f))
            quad(box, Corners.all(8f), rgb(0xFFFFFF))
        }
        val card = Rect(30f, 120f, 120f, 50f)
        shadow(card, Corners.all(6f), BoxShadow(rgba(0, 0, 0, 0.10f), 0f, 4f, 8f, -1f))
        shadow(card, Corners.all(6f), BoxShadow(rgba(0, 0, 0, 0.06f), 0f, 2f, 4f, -1f))
        quad(card, Corners.all(6f), rgb(0xFFFFFF))
        val ring = Rect(190f, 125f, 90f, 32f)
        shadow(ring, Corners.all(6f), BoxShadow(rgb(0x2F6FEB).withAlpha(0.35f), 0f, 0f, 0f, 2f))
        quad(ring, Corners.all(6f), rgb(0xFFFFFF), Edges.all(1f), rgb(0x2F6FEB))
    } }

    @Test
    fun glyphs() { check("glyphs", 320, 160) {
        quad(Rect(0f, 80f, 320f, 80f), Corners.Zero, rgb(0x1C1D21))
        val lines = listOf(
            "Hello world, office waffle" to TextStyle(fontSize = 14f),
            "Caption text in grey" to TextStyle(fontSize = 12f, color = rgb(0x6A707C)),
            "Heading" to TextStyle(fontSize = 24f, fontWeight = FontWeight.SemiBold),
        )
        var y = 4f
        for ((content, style) in lines) {
            val layout = text.layout(content, style)
            text(layout, 8.25f, y)
            y += layout.height
        }
        val light = text.layout("Light on dark: Dark mode 1234", TextStyle(fontSize = 14f, color = rgb(0xE3E5EA)))
        text(light, 8f, 90f)
        val white = rgb(0xFFFFFF)
        val medium = TextStyle(fontSize = 14f, color = white, fontWeight = FontWeight.Medium)
        val accent = text.layout("Accent button", medium)
        quad(Rect(8f, 115f, 140f, 32f), Corners.all(6f), rgb(0x4C8DFF))
        text(accent, 20f, 122f)
        val centred = text.layout("centred", TextStyle(fontSize = 14f, color = white, align = TextAlign.Center), 120f)
        text(centred, 180f, 122f)
    } }

    @Test
    fun clips() { check("clips", 320, 200) {
        pushClip(Rect(20.5f, 20.5f, 100f, 60f))
        quad(Rect(0f, 0f, 200f, 200f), Corners.Zero, rgb(0x2F6FEB))
        popClip()
        pushClip(Rect(150f, 20f, 120f, 80f), Corners.all(16f))
        quad(Rect(140f, 10f, 200f, 200f), Corners.Zero, rgb(0x0F9D6E))
        val white = TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))
        text(text.layout("clipped text runs out of its box", white), 160f, 50f)
        popClip()
        // A scrolling list in a rounded card: the inner clip keeps no rounded corner.
        pushClip(Rect(20f, 110f, 200f, 80f), Corners.all(12f))
        quad(Rect(20f, 110f, 200f, 80f), Corners.Zero, rgb(0xF0F1F3))
        pushClip(Rect(30f, 120f, 180f, 60f))
        for (i in 0 until 4) {
            quad(Rect(30f, 115f + i * 20f, 180f, 18f), Corners.Zero, if (i % 2 == 0) rgb(0xDDE0E5) else rgb(0xB4B9C2))
        }
        popClip()
        popClip()
    } }

    @Test
    fun layers() {
        val frame = check("layers", 320, 120, layerScene)
        // The first layer is no layer any more; the other two are, as they overlap within.
        val kinds = (0 until frame.commandCount).map { frame.kind(it) }
        assertEquals(2, kinds.count { it == GpuFrame.BEGIN_LAYER })
        assertEquals(2, kinds.count { it == GpuFrame.END_LAYER })
        assertEquals(0.5f, frame.quads.data[QuadInstance.STOP_COLORS + 3])
    }

    private val layerScene: Scene.() -> Unit = {
        // Nothing overlaps: each instance takes the opacity.
        pushLayer(0.5f)
        quad(Rect(10f, 10f, 60f, 30f), Corners.all(4f), rgb(0x2F6FEB))
        quad(Rect(80f, 10f, 60f, 30f), Corners.all(4f), rgb(0xD63B30))
        popLayer()
        // A disabled button: text over its box, which needs a layer of its own.
        pushLayer(0.5f)
        quad(Rect(160f, 10f, 120f, 32f), Corners.all(6f), rgb(0x2F6FEB))
        text(text.layout("Continue", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 190f, 18f)
        popLayer()
        pushLayer(0.6f)
        quad(Rect(10f, 60f, 100f, 40f), Corners.Zero, rgb(0x0F9D6E))
        quad(Rect(60f, 70f, 100f, 40f), Corners.Zero, rgb(0x7C3AED))
        popLayer()
    }

    @Test
    fun theGallery() {
        // The whole gallery, but for its icons: paths are the next part of the milestone.
        ThemeManager.mode = ThemeMode.Light
        val host = HeadlessWindow(1100, 760, scale = 2f) { GalleryView() }
        try {
            host.renderPng()
            val scene = Scene()
            var icons = 0
            for (op in host.window.scene.ops) if (op is DrawOp.Vector) icons++ else scene.add(op)
            val frame = GpuFrame()
            assertSame(scene, 2200, 1520, 2f, "gallery", frame)
            assertEquals(0, frame.skipped)
            println("PIPELINE gallery: ${scene.size} operations, $icons icons left out, ${frame.drawCalls} draw calls")
            assertTrue(frame.drawCalls <= 24, "${frame.drawCalls} draw calls")
        } finally {
            host.dispose()
            ThemeManager.mode = ThemeMode.System
        }
    }

    private companion object {
        const val MEAN = 0.3
        const val SHARE = 0.01
        const val WORST = 96
    }
}
