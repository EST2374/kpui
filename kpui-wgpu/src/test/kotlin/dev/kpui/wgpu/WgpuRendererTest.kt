package dev.kpui.wgpu

import dev.kpui.BoxShadow
import dev.kpui.Corners
import dev.kpui.Edges
import dev.kpui.Image
import dev.kpui.Path
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.TextStyle
import dev.kpui.components.Icons
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.SceneBatcher
import dev.kpui.gpu.SkiaGlyphRasterizer
import dev.kpui.gpu.SkiaPathRasterizer
import dev.kpui.gpu.skiaImageStore
import dev.kpui.linearGradient
import dev.kpui.rgb
import dev.kpui.rgba
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The GPU renderer against the CPU run of the same shaders: what the GPU draws must be what
 * [CpuRenderer] computes, which `kpui-gpu`'s tests hold against Skia. Skipped where there is no
 * WebGPU adapter.
 */
class WgpuRendererTest {
    private val context = WgpuContext.open()
    private val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
    private val images = skiaImageStore()
    private val batcher = SceneBatcher(atlas, images)
    private val text = SkiaTextSystem()
    private val renderer = context?.let { WgpuRenderer(it, atlas, images = images) }

    @AfterTest
    fun close() {
        renderer?.close()
        context?.close()
    }

    private class Difference(val worst: Int, val over: Int, val mean: Double)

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
            if (d > 2) over++
            sum += d
        }
        return Difference(worst, over, sum.toDouble() / a.size)
    }

    private fun save(name: String, pixels: IntArray, width: Int, height: Int) {
        val image = java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, width, height, pixels, 0, width)
        val dir = File("build/wgpu").apply { mkdirs() }
        javax.imageio.ImageIO.write(image, "png", File(dir, "$name.png"))
    }

    private fun check(name: String, scene: Scene, width: Int, height: Int, scale: Float) {
        val context = context ?: return println("WGPU no adapter: $name skipped")
        val renderer = renderer!!
        val frame = GpuFrame()
        batcher.batch(scene, scale, width, height, frame)
        val cpu = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        CpuRenderer(atlas, images).render(frame, cpu)
        val gpu = OffscreenTarget(context, width, height).use { target ->
            renderer.render(frame, target.view, clear = floatArrayOf(1f, 1f, 1f, 1f))
            target.read()
        }
        save("$name-cpu", cpu, width, height)
        save("$name-gpu", gpu, width, height)
        val difference = compare(cpu, gpu)
        val mean = "%.4f".format(difference.mean)
        println("WGPU $name: worst ${difference.worst}, ${difference.over} pixels over 2, mean $mean")
        assertTrue(difference.worst <= 2, "$name: the GPU differs from the CPU by up to ${difference.worst}")
    }

    @Test
    fun primitives() {
        val scene = Scene().apply {
            quad(Rect(10f, 10f, 80f, 40f), Corners.all(8f), rgb(0xD63B30))
            val borders = Edges(1f, 3f, 5f, 2f)
            quad(Rect(100f, 10f, 80f, 40f), Corners(12f, 0f, 12f, 0f), rgb(0xF0F1F3), borders, rgb(0x1B1D21))
            quad(Rect(190f, 10f, 120f, 40f), Corners.all(4f), linearGradient(30f, rgb(0x7C3AED), rgba(0xDB277740)))
            shadow(Rect(20f, 80f, 60f, 60f), Corners.all(8f), BoxShadow(rgba(0, 0, 0, 0.4f), 0f, 4f, 12f, 0f))
            quad(Rect(20f, 80f, 60f, 60f), Corners.all(8f), rgb(0xFFFFFF))
            pushClip(Rect(100f, 80f, 120f, 70f), Corners.all(16f))
            quad(Rect(90f, 70f, 200f, 200f), Corners.Zero, rgb(0x0F9D6E))
            text(text.layout("clipped text", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 110f, 100f)
            popClip()
            pushLayer(0.5f)
            quad(Rect(230f, 80f, 80f, 32f), Corners.all(6f), rgb(0x2F6FEB))
            text(text.layout("Layer", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 250f, 88f)
            popLayer()
        }
        for (scale in listOf(1f, 1.5f, 2f)) {
            check("primitives-$scale", scene, (320 * scale).toInt(), (160 * scale).toInt(), scale)
        }
    }

    @Test
    fun linesThinnerThanAPixel() {
        // An underline at a scale of 1: 0.7 pixels, between two rows of pixels.
        val scene = Scene().apply {
            for (i in 0 until 8) quad(Rect(4f, 4f + i * 4.13f, 60f, 0.7f), Corners.Zero, rgb(0x1B1D21))
            quad(Rect(70.4f, 4f, 0.6f, 30f), Corners.Zero, rgb(0x1B1D21))
        }
        check("lines", scene, 80, 40, 1f)
    }

    @Test
    fun pathsAndImages() {
        val photo = checkerboard(48, 32)
        val scene = Scene().apply {
            vector(Path.svg(Icons.Check), 10f, 10f, 0.75f, 0.75f, null, rgb(0x2F6FEB), 2.5f)
            vector(Path.svg(Icons.Close), 40.3f, 10.6f, 0.75f, 0.75f, null, rgb(0x1B1D21), 2f)
            val star = Path().moveTo(12f, 0f).lineTo(15f, 9f).lineTo(24f, 9f).lineTo(17f, 14f)
                .lineTo(20f, 23f).lineTo(12f, 17f).lineTo(4f, 23f).lineTo(7f, 14f).lineTo(0f, 9f).close()
            vector(star, 80f, 6f, 1.5f, 1.5f, rgb(0xE0672B), rgb(0x1B1D21), 1f)
            picture(photo, Rect(130f, 10f, 48f, 32f), Rect(0f, 0f, 48f, 32f), Corners.Zero)
            picture(photo, Rect(190.5f, 6.25f, 120f, 80f), Rect(0f, 0f, 48f, 32f), Corners.all(12f))
            picture(photo, Rect(10f, 60f, 60f, 60f), Rect(8f, 8f, 16f, 16f), Corners.all(30f))
            pushClip(Rect(80f, 70f, 90f, 60f), Corners.all(10f))
            picture(photo, Rect(70f, 60f, 110f, 80f), Rect(0f, 0f, 48f, 32f), Corners.Zero)
            popClip()
            pushLayer(0.5f)
            picture(photo, Rect(190f, 100f, 48f, 32f), Rect(0f, 0f, 48f, 32f), Corners.all(4f))
            vector(star, 250f, 100f, 1f, 1f, rgb(0x0F9D6E), null, 0f)
            popLayer()
        }
        for (scale in listOf(1f, 1.5f, 2f)) {
            check("paths-images-$scale", scene, (320 * scale).toInt(), (150 * scale).toInt(), scale)
        }
    }

    /** A checkerboard of eight pixels, its right quarter half transparent. */
    private fun checkerboard(width: Int, height: Int): Image {
        val surface = Surface.makeRaster(ImageInfo.makeN32Premul(width, height))
        val paint = Paint()
        for (y in 0 until height step 8) {
            for (x in 0 until width step 8) {
                val alpha = if (x >= width * 3 / 4) 0x80 else 0xFF
                paint.color = (alpha shl 24) or (if ((x / 8 + y / 8) % 2 == 0) 0x2F6FEB else 0xE0672B)
                surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x.toFloat(), y.toFloat(), 8f, 8f), paint)
            }
        }
        return Image(width, height, surface.makeImageSnapshot())
    }

    /** The gallery as the screenshots show it: light, dark, and at the width of a phone. */
    @Test
    fun theGallery() {
        gallery("gallery", 1100, 760, ThemeMode.Light)
        gallery("gallery-dark", 1100, 760, ThemeMode.Dark)
        gallery("gallery-phone", 390, 800, ThemeMode.Light)
    }

    private fun gallery(name: String, width: Int, height: Int, mode: ThemeMode) {
        ThemeManager.mode = mode
        val host = HeadlessWindow(width, height, scale = 2f) { GalleryView() }
        try {
            host.renderPng()
            check(name, host.window.scene, width * 2, height * 2, 2f)
        } finally {
            host.dispose()
            ThemeManager.mode = ThemeMode.System
        }
    }
}
