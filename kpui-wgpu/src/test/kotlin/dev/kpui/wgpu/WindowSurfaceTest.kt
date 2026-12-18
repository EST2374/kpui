package dev.kpui.wgpu

import dev.kpui.Color
import dev.kpui.Cursor
import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.Window
import dev.kpui.WindowHost
import dev.kpui.desktop.DesktopSurface
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaDesktopSurface
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.desktop.desktopScale
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.SceneBatcher
import dev.kpui.gpu.SkiaGlyphRasterizer
import dev.kpui.gpu.SkiaPathRasterizer
import dev.kpui.gpu.skiaImageStore
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The gallery in a real window drawn with WebGPU against the same window drawn with Skia, as
 * the screen shows them, before and after the window is resized (roadmap M5 and M5b). It needs
 * a display, a GPU and a screen nothing else covers, so it runs only when asked for:
 * `./gradlew :kpui-wgpu:test -Pkpui.windowTest`, or `-Pkpui.windowTest=2` to draw at a scale of 2
 * whatever the screen's (`kpui.scale`). The pictures go to `build/window/`.
 */
class WindowSurfaceTest {
    private class Host : WindowHost {
        override val textSystem = SkiaTextSystem()
        var surface: DesktopSurface? = null
        override fun requestFrame() {
            surface?.requestFrame()
        }
        // Animations run to their end, as in DesktopWindow, so both windows show the gallery at rest.
        override fun requestFrameAfter(delayMillis: Long) {
            javax.swing.Timer(delayMillis.coerceAtLeast(1L).toInt()) { surface?.requestFrame() }
                .apply { isRepeats = false }.start()
        }
        override fun setCursor(cursor: Cursor) {}
        override fun setTextInputActive(active: Boolean) {}
        override var clipboardText: String? = null
    }

    private class Shown(val frame: JFrame, val surface: DesktopSurface, val host: Host)

    private fun show(gpu: Boolean, context: WgpuContext, width: Int, height: Int): Shown {
        lateinit var shown: Shown
        SwingUtilities.invokeAndWait {
            val host = Host()
            val window = Window(host, GalleryView())
            val surface = if (gpu) WgpuDesktopSurface(context, window, Color.White) else SkiaDesktopSurface(window, Color.White)
            host.surface = surface
            val frame = JFrame(if (gpu) "kpui gpu" else "kpui skia")
            frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
            frame.isUndecorated = true
            frame.isAlwaysOnTop = true
            frame.contentPane.preferredSize = awtSize(frame, width, height)
            frame.contentPane.layout = java.awt.BorderLayout()
            frame.contentPane.add(surface.component, java.awt.BorderLayout.CENTER)
            frame.pack()
            frame.setLocation(40, 40)
            frame.isVisible = true
            surface.requestFrame()
            shown = Shown(frame, surface, host)
        }
        settle()
        return shown
    }

    /** [width] × [height] logical pixels in AWT units, which differ where kpui's scale is not AWT's. */
    private fun awtSize(frame: JFrame, width: Int, height: Int): Dimension {
        val units = desktopScale(frame) / frame.graphicsConfiguration.defaultTransform.scaleX.toFloat()
        return Dimension((width * units).roundToInt(), (height * units).roundToInt())
    }

    private fun resize(shown: Shown, width: Int, height: Int) {
        SwingUtilities.invokeAndWait {
            shown.frame.contentPane.preferredSize = awtSize(shown.frame, width, height)
            shown.frame.pack()
            shown.surface.requestFrame()
        }
        settle()
    }

    /** Waits for the frames AWT and the surfaces draw, and for the compositor to show them. */
    private fun settle() {
        repeat(3) {
            Thread.sleep(400)
            SwingUtilities.invokeAndWait {}
        }
    }

    /** The component as the screen shows it, in the screen's pixels. */
    private fun capture(shown: Shown): BufferedImage {
        lateinit var bounds: Rectangle
        SwingUtilities.invokeAndWait {
            val component = shown.surface.component
            bounds = Rectangle(component.locationOnScreen, component.size)
        }
        val variants = Robot().createMultiResolutionScreenCapture(bounds).resolutionVariants
        val image = variants.maxBy { it.getWidth(null) }
        val out = BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { drawImage(image, 0, 0, null); dispose() }
        return out
    }

    private fun close(shown: Shown) = SwingUtilities.invokeAndWait {
        shown.host.surface = null
        shown.frame.dispose()
        shown.surface.dispose()
    }

    /** The gallery drawn offscreen at [width] × [height] pixels, by Skia and by WebGPU, at rest. */
    private fun offscreen(context: WgpuContext, width: Int, height: Int, scale: Float): Pair<BufferedImage, BufferedImage> {
        val host = HeadlessWindow((width / scale).roundToInt(), (height / scale).roundToInt(), scale = scale) { GalleryView() }
        try {
            val skia = ImageIO.read(ByteArrayInputStream(host.renderPng()))
            val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
            val images = skiaImageStore()
            val frame = GpuFrame()
            SceneBatcher(atlas, images).batch(host.window.scene, scale, width, height, frame)
            val pixels = WgpuRenderer(context, atlas, images = images).use { renderer ->
                OffscreenTarget(context, width, height).use { target ->
                    renderer.render(frame, target.view, clear = floatArrayOf(1f, 1f, 1f, 1f))
                    target.read()
                }
            }
            val gpu = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            gpu.setRGB(0, 0, width, height, pixels, 0, width)
            return skia to gpu
        } finally {
            host.dispose()
        }
    }

    /** The mean difference per channel, of 255. */
    private fun difference(a: BufferedImage, b: BufferedImage): Double {
        assertEquals(a.width to a.height, b.width to b.height, "the two windows are not equally large")
        var sum = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getRGB(x, y)
            val q = b.getRGB(x, y)
            for (shift in 0 until 24 step 8) sum += abs(((p ushr shift) and 0xFF) - ((q ushr shift) and 0xFF))
        }
        return sum.toDouble() / (a.width.toLong() * a.height * 3)
    }

    @Test
    fun theGalleryInAWindow() {
        if (System.getProperty("kpui.windowTest") == null) return
        check(!GraphicsEnvironment.isHeadless()) { "the window test needs a display" }
        check(NativeOs.current != NativeOs.Other) { "WebGPU windows are drawn on Linux and Windows only" }
        val context = WgpuContext.open() ?: error("no WebGPU adapter")
        println("Window test on ${context.adapterName} (${context.backend})")
        ThemeManager.mode = ThemeMode.Light
        val dir = File("build/window").apply { mkdirs() }
        var scale = 1f
        try {
            // Logical sizes: at a scale of 2 the large one still fits on a screen of 1920 × 1080.
            val sizes = listOf("large" to Dimension(900, 480), "small" to Dimension(560, 440))
            val pictures = HashMap<String, BufferedImage>()
            for (gpu in listOf(true, false)) {
                val renderer = if (gpu) "gpu" else "skia"
                val (_, first) = sizes[0]
                val shown = show(gpu, context, first.width, first.height)
                SwingUtilities.invokeAndWait { scale = desktopScale(shown.surface.component) }
                try {
                    for ((index, size) in sizes.withIndex()) {
                        if (index > 0) resize(shown, size.second.width, size.second.height)
                        val picture = capture(shown)
                        ImageIO.write(picture, "png", File(dir, "$renderer-${size.first}.png"))
                        pictures["$renderer-${size.first}"] = picture
                    }
                } finally {
                    close(shown)
                }
            }
            for ((name, _) in sizes) {
                val gpu = pictures.getValue("gpu-$name")
                val skia = pictures.getValue("skia-$name")
                // The same frame offscreen, at the window's size and scale: what the window would
                // show if the surface added nothing of its own.
                val (offscreenSkia, offscreenGpu) = offscreen(context, gpu.width, gpu.height, scale)
                ImageIO.write(offscreenGpu, "png", File(dir, "offscreen-gpu-$name.png"))
                ImageIO.write(offscreenSkia, "png", File(dir, "offscreen-skia-$name.png"))
                val windows = difference(gpu, skia)
                val surface = difference(gpu, offscreenGpu)
                val renderers = difference(offscreenGpu, offscreenSkia)
                println(
                    "Window test, $name (${gpu.width} × ${gpu.height} at $scale), on average of 255 per channel: " +
                        "WebGPU window against Skia's %.4f, against WebGPU offscreen %.4f; offscreen WebGPU against Skia %.4f"
                            .format(windows, surface, renderers),
                )
                assertTrue(surface < 0.001, "$name: the WebGPU window is on average $surface of 255 from the same frame offscreen")
                // The roadmap's 0.005 holds at a scale of 2, at which the renderer is compared with
                // Skia. At 1 the edges of small circles and lines thinner than a pixel cover a larger
                // share of the picture, and the two renderers' coverage of them differs a little more
                // (0.004 to 0.008 on Windows, M5b).
                val limit = if (scale >= 2f) 0.005 else 0.01
                assertTrue(windows < limit, "$name: the WebGPU window is on average $windows of 255 from Skia's")
            }
        } finally {
            ThemeManager.mode = ThemeMode.System
            context.close()
        }
    }
}
