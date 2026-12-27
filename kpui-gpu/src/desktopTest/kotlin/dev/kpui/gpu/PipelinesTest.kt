package dev.kpui.gpu

import dev.kpui.BlendMode
import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.ColorMatrix
import dev.kpui.Corners
import dev.kpui.DrawOp
import dev.kpui.Edges
import dev.kpui.FontWeight
import dev.kpui.Icons
import dev.kpui.Image
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathClip
import dev.kpui.PathGradient
import dev.kpui.PathPaint
import dev.kpui.Finish
import dev.kpui.PictureRepeat
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.TextAlign
import dev.kpui.TextShadow
import dev.kpui.TextStyle
import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaSceneRenderer
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.linearGradient
import dev.kpui.rgb
import dev.kpui.rgba
import dev.kpui.canvas
import dev.kpui.px
import dev.kpui.size
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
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
    private val atlas = GlyphAtlas(SkiaGlyphRasterizer(), paths = SkiaPathRasterizer())
    private val images = skiaImageStore()
    private val batcher = SceneBatcher(atlas, images)
    private val renderer = CpuRenderer(atlas, images)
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

    private fun check(
        name: String, width: Int, height: Int, mean: Double = MEAN, worst: Int = WORST, share: Double = SHARE,
        build: Scene.() -> Unit,
    ): GpuFrame {
        val frame = GpuFrame()
        for (scale in listOf(1f, 1.5f, 2f)) {
            val scene = Scene().apply(build)
            val w = ceil(width * scale).toInt()
            val h = ceil(height * scale).toInt()
            assertSame(scene, w, h, scale, "$name at $scale", frame, worst = worst, mean = mean, share = share)
        }
        return frame
    }

    private fun assertSame(
        scene: Scene, w: Int, h: Int, scale: Float, name: String, frame: GpuFrame,
        worst: Int = WORST, mean: Double = MEAN, share: Double = SHARE,
    ) {
        val expected = skia(scene, w, h, scale)
        val actual = gpu(scene, w, h, scale, frame)
        val difference = compare(expected, actual)
        println("PIPELINE $name: $difference, ${frame.drawCalls} draw calls")
        save("$name-skia".replace(' ', '-'), expected, w, h)
        save("$name-gpu".replace(' ', '-'), actual, w, h)
        assertTrue(difference.mean <= mean, "$name: $difference")
        assertTrue(difference.over <= difference.total * share, "$name: $difference")
        assertTrue(difference.worst <= worst, "$name: $difference")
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

    // A text's soft shadow is each glyph blurred by itself and laid over its neighbours', where
    // Skia blurs the line as one shape: where the hazes of several glyphs meet, theirs add up
    // and these cover each other, a few steps lighter over a wide area. So the mean is allowed
    // more here, and the worst pixel much less: faint copies of the sharp glyphs, which is
    // what this replaced, differed by 169 in the worst pixel, with a mean of 4.9.
    @Test
    fun softTextShadows() { check("text-shadows", 320, 200, mean = 1.0, worst = 32) {
        quad(Rect(0f, 0f, 320f, 200f), Corners.Zero, rgb(0x2F6FB8))
        // Small text over a wide blur, as a date on a picture has it: the blur is several
        // times as wide as the strokes are thick.
        val haze = TextShadow(rgba(0, 0, 0, 0.6f), 0f, 2f, 12f)
        val date = text.layout("Tuesday, 22 December", TextStyle(fontSize = 17f, color = rgb(0xFFFFFF), shadow = haze))
        text(date, 16f, 16f)
        val near = TextShadow(rgba(0, 0, 0, 0.5f), 0f, 1f, 3f)
        text(text.layout("A close shadow under a caption", TextStyle(fontSize = 13f, color = rgb(0xFFFFFF), shadow = near)), 16.5f, 60f)
        val hard = TextShadow(rgb(0x102040), 1f, 1f, 0f)
        text(text.layout("And one without a blur", TextStyle(fontSize = 13f, color = rgb(0xFFFFFF), shadow = hard)), 16f, 90f)
        val large = TextShadow(rgba(0, 0, 0, 0.45f), 0f, 4f, 16f)
        text(text.layout("21:47", TextStyle(fontSize = 56f, fontWeight = FontWeight.SemiBold, color = rgb(0xFFFFFF), shadow = large)), 16f, 116f)
        val glow = TextShadow(rgb(0xFFE080), 0f, 0f, 6f)
        text(text.layout("glow", TextStyle(fontSize = 20f, color = rgb(0x203040), shadow = glow)), 230f, 60f)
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
        val frame = check("layers", 320, 120, build = layerScene)
        // The first layer is no layer any more; the other two are, as they overlap within.
        val kinds = (0 until frame.commandCount).map { frame.kind(it) }
        assertEquals(2, kinds.count { it == GpuFrame.BEGIN_LAYER })
        assertEquals(2, kinds.count { it == GpuFrame.END_LAYER })
        assertEquals(0.5f, frame.quads.data[QuadInstance.STOP_COLORS + 3])
    }

    @Test
    fun grownLayers() {
        // A menu half way into place: scaled around the edge facing its anchor, half faded. The
        // GPU path scales the layer's picture, Skia draws it scaled, so every edge differs a
        // little (a quarter more on average than elsewhere; nowhere more than half of WORST).
        val frame = check("grown-layers", 320, 160, mean = 0.4) {
            quad(Rect(0f, 0f, 320f, 160f), Corners.Zero, rgb(0xF0F1F3))
            pushLayer(0.7f, 0.96f, 80f, 10f)
            quad(Rect(20f, 10f, 120f, 120f), Corners.all(8f), rgb(0xFFFFFF), Edges.all(1f), rgb(0xD5D8DE))
            quad(Rect(28f, 18f, 104f, 28f), Corners.all(4f), rgb(0x2F6FEB))
            quad(Rect(28f, 54f, 104f, 28f), Corners.all(4f), rgb(0xDDE0E5))
            popLayer()
            // Half its size, around its middle.
            pushLayer(1f, 0.5f, 240f, 80f)
            quad(Rect(180f, 20f, 120f, 120f), Corners.Zero, rgb(0x0F9D6E))
            quad(Rect(200f, 40f, 80f, 80f), Corners.all(40f), rgb(0x7C3AED))
            popLayer()
        }
        val kinds = (0 until frame.commandCount).map { frame.kind(it) }
        assertEquals(2, kinds.count { it == GpuFrame.BEGIN_LAYER })
    }

    @Test
    fun blendedLayers() {
        check("blended-layers", 320, 250) {
            quad(Rect(0f, 0f, 320f, 250f), Corners.Zero, rgb(0xF0F1F3))
            // Every mode over stripes and over nothing, a third of them faded, with soft corners.
            val stripes = listOf(0xD63B30, 0x0F9D6E, 0x2F6FEB, 0xF5C542, 0x1B1D21, 0xC8CCD4)
            pushLayer(1f)
            for (row in 0 until 2) for ((i, color) in stripes.withIndex()) {
                quad(Rect(0f, 8f + 70f * row + 8f * i, 320f, 8f), Corners.Zero, rgb(color))
            }
            for (mode in 1..BlendMode.Add.ordinal) {
                val x = 4f + 39f * ((mode - 1) % 8)
                val y = 4f + 70f * ((mode - 1) / 8)
                pushLayer(if (mode % 3 == 0) 0.6f else 1f, BlendMode.entries[mode])
                quad(Rect(x, y, 34f, 58f), Corners.all(6f), linearGradient(60f, rgb(0xE0672B), rgb(0x4C9BE8)))
                quad(Rect(x + 12f, y, 10f, 58f), Corners.Zero, rgba(0xFFFFFF80))
                popLayer()
            }
            popLayer()
            // A mode within a group with a mode of its own, and what is drawn after each.
            pushLayer(1f)
            quad(Rect(10f, 150f, 200f, 40f), Corners.Zero, rgb(0xF5C542))
            pushLayer(0.9f, BlendMode.Multiply)
            quad(Rect(20f, 145f, 100f, 40f), Corners.all(8f), rgb(0x4C9BE8))
            pushLayer(1f, BlendMode.Difference)
            quad(Rect(60f, 140f, 100f, 40f), Corners.all(8f), rgb(0xE0672B))
            popLayer()
            quad(Rect(70f, 150f, 20f, 20f), Corners.Zero, rgb(0x0F9D6E))
            popLayer()
            quad(Rect(180f, 160f, 60f, 20f), Corners.Zero, rgb(0x7C3AED))
            popLayer()
            // A group cut by another: what is outside of it goes, and what it half covers goes by half.
            pushLayer(1f)
            quad(Rect(250f, 145f, 60f, 45f), Corners.Zero, linearGradient(60f, rgb(0xE0672B), rgb(0x4C9BE8)))
            pushLayer(1f, BlendMode.Mask)
            quad(Rect(255f, 150f, 40f, 30f), Corners.all(12f), rgb(0x1B1D21))
            quad(Rect(290f, 160f, 30f, 20f), Corners.Zero, rgba(0xFFFFFF80))
            popLayer()
            popLayer()
            // The other ways to cut: what is covered goes, and both by how bright it is.
            for ((i, cut) in listOf(BlendMode.Cut, BlendMode.MaskByBrightness, BlendMode.CutByBrightness).withIndex()) {
                val x = 10f + 100f * i
                pushLayer(1f)
                quad(Rect(x, 205f, 90f, 40f), Corners.Zero, linearGradient(60f, rgb(0xE0672B), rgb(0x4C9BE8)))
                pushLayer(1f, cut)
                quad(Rect(x + 5f, 210f, 50f, 30f), Corners.all(12f), rgb(0x4C9BE8))
                quad(Rect(x + 40f, 215f, 45f, 20f), Corners.Zero, rgba(0xFFFFFF80))
                popLayer()
                popLayer()
            }
        }
    }

    @Test
    fun turnedLayers() {
        // A layer's picture is made upright and put into the frame turned, with a filter between
        // its pixels, where Skia draws the shapes turned: edges and letters differ by a part of
        // a pixel everywhere, so the mean is that of grownLayers and more pixels are over 8.
        // At 1.5 the card's text has its baseline on a half pixel, which the upright picture and
        // Skia, drawing the word turned, round to different sides: the whole word stands one
        // pixel aside, and its edge differs by up to 105.
        val frame = check("turned-layers", 320, 200, mean = 0.6, share = 0.02, worst = 110) {
            quad(Rect(0f, 0f, 320f, 200f), Corners.Zero, rgb(0xF0F1F3))
            // A compass needle, a twelfth of a turn around its middle.
            pushLayer(1f, 1f, 70f, 70f, 30f)
            quad(Rect(20f, 64f, 100f, 12f), Corners.all(6f), rgb(0xD63B30))
            quad(Rect(64f, 64f, 12f, 12f), Corners.all(6f), rgb(0xFFFFFF))
            popLayer()
            // A card on its side, half faded, with text in it. A quarter turn keeps the pixels.
            pushLayer(0.5f, 1f, 190f, 70f, 90f)
            quad(Rect(140f, 50f, 100f, 40f), Corners.all(6f), rgb(0x2F6FEB))
            text(text.layout("Continue", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 160f, 60f)
            popLayer()
            // Turned the other way and smaller, around a point outside of it.
            pushLayer(1f, 0.75f, 300f, 20f, -45f)
            quad(Rect(240f, 20f, 60f, 24f), Corners.all(4f), rgb(0x0F9D6E))
            popLayer()
            // In a rounded clip, which stays upright and cuts the turned picture; what comes
            // after the layer is cut by it as before.
            pushClip(Rect(20f, 130f, 120f, 60f), Corners.all(12f))
            quad(Rect(20f, 130f, 120f, 60f), Corners.Zero, rgb(0xFFFFFF))
            pushLayer(1f, 1f, 80f, 160f, 20f)
            quad(Rect(10f, 150f, 140f, 20f), Corners.Zero, rgb(0x7C3AED))
            // A clip inside the layer turns with it.
            pushClip(Rect(60f, 140f, 40f, 40f))
            quad(Rect(40f, 145f, 80f, 30f), Corners.Zero, rgb(0xE0672B))
            popClip()
            popLayer()
            quad(Rect(0f, 180f, 320f, 6f), Corners.Zero, rgb(0x1B1D21))
            popClip()
            // A turn inside a turn: three eighths in all for the inner square.
            pushLayer(1f, 1f, 230f, 160f, 45f)
            quad(Rect(190f, 140f, 80f, 40f), Corners.all(4f), rgb(0xDDE0E5), Edges.all(1f), rgb(0x1B1D21))
            pushLayer(0.8f, 1f, 250f, 160f, 90f)
            quad(Rect(235f, 155f, 30f, 10f), Corners.Zero, rgb(0xD63B30))
            popLayer()
            popLayer()
        }
        val kinds = (0 until frame.commandCount).map { frame.kind(it) }
        assertEquals(6, kinds.count { it == GpuFrame.BEGIN_LAYER })
        assertEquals(6, kinds.count { it == GpuFrame.END_LAYER })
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
    fun paths() {
        check("paths", 320, 200) {
            // The icons of the components: outlines with round caps and joins.
            val check = Path.svg(Icons.Check)
            val close = Path.svg(Icons.Close)
            vector(check, 10f, 10f, 0.5f, 0.5f, null, rgb(0x2F6FEB), 3f)
            vector(close, 30.3f, 10.6f, 0.75f, 0.75f, null, rgb(0x1B1D21), 2.5f)
            vector(Path.svg(Icons.Plus), 60f, 10f, 1f, 1f, null, rgb(0xD63B30), 2f)
            // Filled shapes: a star, and a circle of arcs, partly transparent.
            val star = Path().moveTo(12f, 0f).lineTo(15f, 9f).lineTo(24f, 9f).lineTo(17f, 14f)
                .lineTo(20f, 23f).lineTo(12f, 17f).lineTo(4f, 23f).lineTo(7f, 14f).lineTo(0f, 9f).close()
            vector(star, 100f, 10f, 2f, 2f, rgb(0xE0672B), rgb(0x1B1D21), 1f)
            val circle = Path().moveTo(0f, 20f).arcTo(20f, 20f, 0f, false, true, 40f, 20f)
                .arcTo(20f, 20f, 0f, false, true, 0f, 20f).close()
            vector(circle, 170.5f, 12.25f, 1f, 1f, rgba(0x7C3AED99), null, 0f)
            // A hairline, as a canvas draws its lines.
            vector(Path().moveTo(0f, 0f).lineTo(300f, 0f), 10f, 80.5f, 1f, 1f, null, rgb(0x6A707C), 1f)
            // Inside a rounded clip.
            pushClip(Rect(220f, 10f, 80f, 60f), Corners.all(12f))
            vector(star, 210f, 0f, 4f, 4f, rgb(0x0F9D6E), null, 0f)
            popClip()
            // Wider than an atlas page at a scale of 2: drawn in pieces.
            vector(Path().moveTo(0f, 0f).lineTo(600f, 30f), 10f, 120f, 1f, 1f, null, rgb(0x2F6FEB), 4f)
        }
    }

    /** Fills by the even-odd rule: rings, a star that crosses itself, its stroke, and paths to cut with. */
    @Test
    fun evenOddPaths() {
        fun rings() = Path().apply {
            for (r in listOf(40f, 28f, 16f, 5f)) {
                moveTo(50f - r, 50f).arcTo(r, r, 0f, false, true, 50f + r, 50f).arcTo(r, r, 0f, false, true, 50f - r, 50f).close()
            }
        }
        fun star() = Path().moveTo(50f, 8f).lineTo(75f, 85f).lineTo(10f, 38f).lineTo(90f, 38f).lineTo(25f, 85f).close()
        val sunset = listOf(LinearGradient.Stop(0f, rgb(0xFAC74D)), LinearGradient.Stop(1f, rgb(0x59338C)))
        check("even-odd", 320, 200) {
            vector(rings().evenOdd(), 0f, 0f, 1f, 1f, rgb(0x2F6FEB), null, 0f)
            vector(star().evenOdd(), 100f, 0f, 1f, 1f, rgb(0xD63B30), null, 0f)
            // Beside it by the rule it starts with, and as a line, which knows no rule.
            vector(star(), 200f, 0f, 1f, 1f, rgb(0xD63B30), null, 0f)
            vector(star().evenOdd(), 0f, 100f, 1f, 1f, null, rgb(0x1B1D21), 2f)
            val page = Path().moveTo(105f, 105f).lineTo(195f, 105f).lineTo(195f, 195f).lineTo(105f, 195f).close()
            val cut = Path().apply { for (r in listOf(40f, 20f)) moveTo(150f - r, 150f).lineTo(150f, 150f - r).lineTo(150f + r, 150f).lineTo(150f, 150f + r).close() }
            path(page, 0f, 0f, PathPaint(PathGradient.linear(105f, 105f, 195f, 195f, sunset), listOf(PathClip(listOf(cut.evenOdd())))))
            path(star().evenOdd(), 210f, 100f, PathPaint(PathGradient.linear(0f, 0f, 100f, 100f, sunset)))
        }
    }

    /**
     * What a canvas draws hundreds of in a frame, without a path or an atlas mask for any. This
     * picture is little but edges, on which the two smooth differently (Skia by how much of a
     * pixel is covered in a few samples, the triangles by how far its centre is), so more of it
     * may differ than of the others.
     */
    @Test
    fun linesAndCircles() {
        val frame = check("lines", 320, 200, mean = 0.4, share = 0.02) {
            // Rain, as the weather app draws it: slanted, thin and half transparent.
            for (i in 0 until 40) {
                val x = 10f + i * 7.3f
                val y = 8f + i * 13.7f % 50f
                line(x, y, x + 3f + i * 0.1f, y + 12f + i * 0.4f, rgb(0x2F6FEB).withAlpha(0.2f + i * 0.02f), 0.6f + i * 0.03f)
            }
            // Level, upright and at every angle, thin and wide.
            line(10f, 90.5f, 100f, 90.5f, rgb(0x6A707C), 1f)
            line(110f, 85f, 110f, 110f, rgb(0xD63B30), 3f)
            for (i in 0 until 12) {
                val angle = i * 0.55f
                line(180f, 130f, 180f + cos(angle) * 40f, 130f + sin(angle) * 40f, rgb(0x0F9D6E), 1f + i * 0.25f)
            }
            line(20f, 180f, 120f, 140f, rgb(0x7C3AED), 16f)
            // A line of no length is a dot.
            line(140f, 180f, 140f, 180f, rgb(0x1B1D21), 8f)
            // Wide and see-through: nothing of it may be laid over itself.
            line(240f, 100f, 300f, 170f, rgba(0xE0672B80), 24f)
            for (i in 0 until 8) circle(20f + i * 13.3f, 120.4f, 0.8f + i * 0.7f, rgba(0x1B1D21AA))
        }
        assertEquals(0, frame.skipped)
        assertEquals(0, frame.glyphs.count, "no line is a mask in the atlas")
        assertTrue(frame.triangles.count < 40 * 30 + 14 * 100, "${frame.triangles.count} triangles")
    }

    /** Paths with a soft edge, filled, stroked, scaled and cutting others: blurred on the CPU, into the atlas. */
    @Test
    fun softPaths() {
        fun box(x: Float, y: Float, w: Float, h: Float) =
            Path().moveTo(x, y).lineTo(x + w, y).lineTo(x + w, y + h).lineTo(x, y + h).close()
        fun star() = Path().moveTo(50f, 8f).lineTo(75f, 85f).lineTo(10f, 38f).lineTo(90f, 38f).lineTo(25f, 85f).close()
        val sunset = listOf(LinearGradient.Stop(0f, rgb(0xFAC74D)), LinearGradient.Stop(1f, rgb(0x59338C)))
        val blue = rgb(0x2F6FEB)
        // Skia blurs with averages of its own, a few steps of 255 off a Gaussian here and there.
        val frame = check("soft-paths", 400, 300, mean = 1.0, worst = 24) {
            for ((i, blur) in listOf(1f, 3f, 8f, 24f).withIndex()) vector(star().blurred(blur), 100f * i, 0f, 1f, 1f, rgb(0xD63B30), null, 0f)
            // Its outline alone, a small path drawn large, and an even-odd one.
            vector(star().blurred(4f), 0f, 100f, 1f, 1f, null, rgb(0x1B1D21), 3f)
            vector(box(1f, 1f, 6f, 6f).blurred(1f), 110f, 105f, 10f, 10f, rgb(0x0F9D6E), null, 0f)
            path(star().evenOdd().blurred(6f), 200f, 100f, PathPaint(PathGradient.linear(0f, 0f, 100f, 100f, sunset)))
            // Cut by a sharp clip, which stays sharp.
            path(box(315f, 115f, 70f, 70f).blurred(16f), 0f, 0f, PathPaint(blue, clips = listOf(PathClip(listOf(box(300f, 100f, 50f, 90f))))))
            // Clips that are soft themselves: a shape, a hole, two shapes, a shape and a hole, a soft and a sharp one.
            val page = { x: Float -> box(x, 210f, 64f, 80f) }
            fun cut(x: Float, vararg clips: PathClip) = path(page(x), 0f, 0f, PathPaint(PathGradient.linear(x, 210f, x + 64f, 290f, sunset), clips.toList()))
            cut(8f, PathClip(listOf(box(20f, 225f, 40f, 50f).blurred(12f))))
            cut(88f, PathClip(holes = listOf(box(100f, 225f, 40f, 50f).blurred(12f))))
            cut(168f, PathClip(listOf(box(175f, 220f, 25f, 40f).blurred(8f), box(200f, 240f, 25f, 40f).blurred(8f))))
            cut(248f, PathClip(listOf(box(270f, 240f, 20f, 20f)), listOf(box(258f, 225f, 44f, 50f).blurred(10f))))
            cut(328f, PathClip(listOf(box(335f, 220f, 50f, 60f).blurred(10f))), PathClip(holes = listOf(box(350f, 200f, 10f, 100f))))
        }
        assertEquals(0, frame.skipped)
    }

    /** Paths with a gradient or cut by others (Lottie): the atlas finishes their masks on the CPU. */
    @Test
    fun paintedPaths() {
        fun disc(x: Float, y: Float, r: Float): Path {
            val k = r * 0.5523f
            return Path().moveTo(x, y - r).cubicTo(x + k, y - r, x + r, y - k, x + r, y).cubicTo(x + r, y + k, x + k, y + r, x, y + r)
                .cubicTo(x - k, y + r, x - r, y + k, x - r, y).cubicTo(x - r, y - k, x - k, y - r, x, y - r).close()
        }
        fun box(x: Float, y: Float, w: Float, h: Float) =
            Path().moveTo(x, y).lineTo(x + w, y).lineTo(x + w, y + h).lineTo(x, y + h).close()
        val sunset = listOf(
            LinearGradient.Stop(0f, rgb(0xFAC74D)), LinearGradient.Stop(0.5f, rgb(0xE8574F)), LinearGradient.Stop(1f, rgba(0x59338C40)),
        )
        val frame = check("painted-paths", 320, 200) {
            path(box(10f, 10f, 80f, 60f), 0f, 0f, PathPaint(PathGradient.linear(10f, 10f, 90f, 70f, sunset)))
            path(disc(0f, 0f, 35f), 140.3f, 45.6f, PathPaint(PathGradient.radial(-10f, -10f, 45f, sunset)))
            // Squeezed and turned with its shape, and one that has no length to run over.
            path(disc(230f, 45f, 35f), 0f, 0f, PathPaint(PathGradient.radial(0f, 0f, 1f, sunset).mapped(30f, 20f, -8f, 12f, 230f, 45f)))
            path(box(280f, 10f, 30f, 60f), 0f, 0f, PathPaint(PathGradient.linear(5f, 5f, 5f, 5f, sunset)))
            // Cut out, cut away, both, two of one kind, and cut to nothing.
            val blue = rgb(0x2F6FEB)
            path(box(10f, 90f, 60f, 60f), 0f, 0f, PathPaint(blue, clips = listOf(PathClip(listOf(disc(40f, 120f, 26f))))))
            path(box(80f, 90f, 60f, 60f), 0f, 0f, PathPaint(blue, clips = listOf(PathClip(holes = listOf(disc(110f, 120f, 26f))))))
            path(
                box(150f, 90f, 60f, 60f), 0f, 0f,
                PathPaint(blue, clips = listOf(PathClip(listOf(disc(170f, 120f, 18f), disc(195f, 120f, 18f))), PathClip(holes = listOf(box(175f, 80f, 8f, 90f))))),
            )
            path(
                box(220f, 90f, 60f, 60f), 0f, 0f,
                PathPaint(
                    PathGradient.linear(220f, 90f, 280f, 150f, sunset),
                    listOf(PathClip(listOf(disc(250f, 120f, 10f)), listOf(disc(250f, 120f, 24f)))),
                ),
            )
            path(box(290f, 90f, 20f, 60f), 0f, 0f, PathPaint(blue, clips = listOf(PathClip(listOf(disc(40f, 120f, 26f))))))
            // Faded as a group, and wholly within another's clip.
            pushLayer(0.5f)
            path(box(10f, 160f, 120f, 30f), 0f, 0f, PathPaint(PathGradient.linear(10f, 0f, 130f, 0f, sunset)))
            popLayer()
            pushClip(Rect(150f, 165f, 100f, 20f), Corners.all(10f))
            path(box(140f, 160f, 120f, 30f), 0f, 0f, PathPaint(PathGradient.linear(140f, 0f, 260f, 0f, sunset)))
            popClip()
        }
        assertEquals(0, frame.skipped)
    }

    @Test
    fun pictures() {
        val photo = testImage(64, 48)
        val frame = check("images", 320, 200) {
            // As large as it is, on whole and on fractional pixels.
            picture(photo, Rect(10f, 10f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero)
            picture(photo, Rect(84.5f, 10.25f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero)
            // Enlarged and reduced, so that the samples fall between texels.
            picture(photo, Rect(160f, 10f, 150f, 110f), Rect(0f, 0f, 64f, 48f), Corners.all(16f))
            picture(photo, Rect(10f, 70f, 40f, 30f), Rect(0f, 0f, 64f, 48f), Corners.Zero)
            // Part of it, enlarged: nothing from beyond the part may bleed in.
            picture(photo, Rect(60f, 70f, 80f, 80f), Rect(16f, 8f, 20f, 20f), Corners.all(40f))
            // Under a rounded clip and in a layer.
            pushClip(Rect(10f, 130f, 120f, 60f), Corners.all(14f))
            picture(photo, Rect(0f, 120f, 140f, 80f), Rect(0f, 0f, 64f, 48f), Corners.Zero)
            popClip()
            pushLayer(0.5f)
            picture(photo, Rect(160f, 130f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.all(6f))
            popLayer()
        }
        assertEquals(0, frame.skipped)
        val tinted = check("tinted-images", 320, 200) {
            // Its shape alone in one colour, over a ground that shows through where it is clear.
            quad(Rect(0f, 0f, 160f, 200f), Corners.Zero, rgb(0xFFE08A))
            picture(photo, Rect(10f, 10f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero, rgb(0x0F9D6E))
            picture(photo, Rect(90.5f, 10.25f, 150f, 110f), Rect(0f, 0f, 64f, 48f), Corners.all(16f), rgba(0xD63B3080))
            picture(photo, Rect(250f, 10f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero)
            pushLayer(0.5f)
            picture(photo, Rect(10f, 130f, 64f, 48f), Rect(32f, 0f, 32f, 48f), Corners.all(6f), rgb(0x2F6FEB))
            popLayer()
        }
        assertEquals(0, tinted.skipped)
        val filtered = check("filtered-images", 320, 200) {
            // Its colours changed, over a ground that shows through where it is clear.
            quad(Rect(0f, 0f, 160f, 200f), Corners.Zero, rgb(0xFFE08A))
            picture(photo, Rect(10f, 10f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero, ColorMatrix.Grayscale)
            picture(photo, Rect(90.5f, 10.25f, 150f, 110f), Rect(0f, 0f, 64f, 48f), Corners.all(16f), ColorMatrix.Sepia)
            picture(photo, Rect(250f, 10f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero, ColorMatrix.hue(140f))
            picture(photo, Rect(250f, 70f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.Zero, ColorMatrix.contrast(0.6f).then(ColorMatrix.warmth(1f)))
            // The clear parts come out solid, and the solid ones clear.
            val turned = ColorMatrix.Identity.toFloatArray().also { it[18] = -1f; it[19] = 1f; it[4] = 0.5f }
            picture(photo, Rect(90f, 130f, 64f, 48f), Rect(0f, 0f, 64f, 48f), Corners.all(12f), ColorMatrix(turned))
            pushLayer(0.5f)
            picture(photo, Rect(10f, 130f, 64f, 48f), Rect(32f, 0f, 32f, 48f), Corners.all(6f), ColorMatrix.Invert)
            popLayer()
        }
        assertEquals(0, filtered.skipped)
        // All of them one image: one draw call, but for the layer, whose opacity they take.
        val kinds = (0 until frame.commandCount).map { frame.kind(it) }
        assertEquals(listOf(GpuFrame.DRAW_IMAGES), kinds.distinct())
    }

    /**
     * An image with sharp edges between colours and transparent parts, so that what the sampling
     * does shows: a checkerboard of eight pixels, its light squares shaded from square to square,
     * and its right quarter half transparent.
     */
    private fun testImage(width: Int, height: Int): Image {
        val surface = Surface.makeRaster(ImageInfo.makeN32Premul(width, height))
        val paint = Paint()
        for (y in 0 until height step 8) {
            for (x in 0 until width step 8) {
                val dark = (x / 8 + y / 8) % 2 == 0
                val alpha = if (x >= width * 3 / 4) 0x80 else 0xFF
                val rgb = if (dark) 0x2F6FEB else ((0xC0 + y) shl 16) or ((0x40 + 2 * x) shl 8) or 0x2B
                paint.color = (alpha shl 24) or (rgb and 0xFFFFFF)
                surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x.toFloat(), y.toFloat(), 8f, 8f), paint)
            }
        }
        val image = surface.makeImageSnapshot()
        return Image(width, height, image)
    }

    /**
     * 3D in a canvas (K16): a lit, turned cube and a lathe on a floor, with a soft shadow and a
     * lamp, at three scales. The triangles are not anti-aliased in either renderer; the edge
     * pixels where Skia's rule and the CPU's differ by a hair are what is left: Skia rounds
     * corners to a sixteenth of a pixel, so a pixel centre that close to an edge can fall on
     * either side of it, and the pixel is the colour of one side or the other. Few enough
     * ([SHARE]), but such a pixel can differ by anything, so the worst is not held to [WORST].
     */
    @Test
    fun triangles() {
        for (scale in listOf(1f, 1.5f, 2f)) {
            val host = HeadlessWindow(320, 200, scale = scale) { ThreeDView() }
            try {
                host.renderPng()
                val frame = GpuFrame()
                assertSame(host.window.scene, ceil(320 * scale).toInt(), ceil(200 * scale).toInt(), scale, "triangles at $scale", frame, worst = 255)
                assertTrue(frame.triangles.count > 100, "${frame.triangles.count} triangles")
                // The sky, then the triangles, which follow each other: two draw calls.
                assertEquals(2, frame.drawCalls)
            } finally {
                host.dispose()
            }
        }
    }

    /**
     * Triangles that carry a picture (K17): larger and smaller than it is, repeated, mirrored
     * and with its edge going on, in light of its own per corner, clear in places, clipped and
     * in a layer. Pixels at the triangles' edges may differ fully, as for [triangles]. Where a
     * triangle is smaller than its picture, Skia on the CPU does not take a smaller one by how
     * large the triangle is, so that is not compared here ([picturesFromAfar]).
     */
    @Test
    fun picturesOnTriangles() {
        val board = testImage(32, 32)
        val sides = floatArrayOf(0f, 0f, 90f, 6f, 0f, 80f, 90f, 6f, 84f, 88f, 0f, 80f)
        fun carrying(picture: TrianglePicture, u: Float, v: Float, vararg light: Int) = TrianglePictures(2).also {
            it.pictures.fill(picture)
            floatArrayOf(0f, 0f, u, 0f, 0f, v, u, 0f, u, v, 0f, v).copyInto(it.places)
            for (corner in 0 until 6) it.light[corner] = light[corner % light.size]
        }
        val plain = IntArray(6) { rgb(0xFF00FF).argb }
        val white = -1
        val dim = rgb(0x808890).argb
        val faded = rgba(0xFFFFFF40).argb
        val scene = Scene().apply {
            triangles(sides, plain, 2, 10f, 10f, null, carrying(TrianglePicture(board), 1f, 1f, white))
            triangles(sides, plain, 2, 110f, 10f, null, carrying(TrianglePicture(board, smooth = false), 1f, 1f, white, dim, faded))
            triangles(sides, plain, 2, 210f, 10f, null, carrying(TrianglePicture(board, PictureRepeat.Mirror, PictureRepeat.Clamp), 1.7f, 1.4f, white, dim))
            pushClip(Rect(15f, 115f, 70f, 70f), Corners.all(20f))
            triangles(sides, plain, 2, 10f, 110f, null, carrying(TrianglePicture(board), -1.4f, 1.6f, white))
            popClip()
            pushLayer(0.5f)
            triangles(sides, plain, 2, 110f, 110f, null, carrying(TrianglePicture(board), 1f, 1f, white, dim, dim))
            popLayer()
        }
        for (scale in listOf(1f, 1.5f, 2f)) {
            val frame = GpuFrame()
            assertSame(scene, ceil(310 * scale).toInt(), ceil(210 * scale).toInt(), scale, "pictures on triangles at $scale", frame, worst = 255)
            assertEquals(10, frame.pictureTriangles.count)
            assertEquals(0, frame.triangles.count)
        }
    }

    /**
     * Balls and a box with a finish (K17), lit at each pixel by the sun, a lamp and a spot, in front of
     * one without: metal, lacquer, chalk and one that glows, in fog.
     */
    @Test
    fun finishes() {
        for (scale in listOf(1f, 2f)) {
            val host = HeadlessWindow(320, 200, scale = scale) { FinishView() }
            try {
                host.renderPng()
                val frame = GpuFrame()
                assertSame(host.window.scene, ceil(320 * scale).toInt(), ceil(200 * scale).toInt(), scale, "finishes at $scale", frame, worst = 255)
                assertTrue(frame.finishTriangles.count > 1000, "${frame.finishTriangles.count} triangles")
                assertTrue(frame.triangles.count >= 2, "the ground")
                // The sky, what has a finish and what has none.
                assertTrue(frame.drawCalls <= 4, "${frame.drawCalls} draw calls")
            } finally {
                host.dispose()
            }
        }
    }

    private class FinishView : dev.kpui.View() {
        private val finishes = listOf(
            Finish(metallic = 1f, roughness = 0.1f), Finish(metallic = 1f, roughness = 0.5f), Finish(metallic = 0f, roughness = 0.2f),
            Finish(metallic = 0f, roughness = 1f), Finish(roughness = 0.4f, glow = rgb(0x204060), glowStrength = 1.4f),
        )

        override fun render(): dev.kpui.Element = dev.kpui.canvas({ size(320.px, 200.px) }) {
            quad(Rect(0f, 0f, width, height), rgb(0xE4E9EC))
            val lighting = dev.kpui.Lighting(
                points = listOf(
                    dev.kpui.PointLight(dev.kpui.Point3D(1f, 1.5f, 2f), rgb(0xFFC070), 4f),
                    dev.kpui.SpotLight(dev.kpui.Point3D(-3f, 2f, 3f), dev.kpui.Point3D(-0.5f, 0.6f, 0f), rgb(0x60A0FF), 9f, angle = 18f),
                ),
                fog = dev.kpui.Fog(rgb(0xE8F1FA), 5f, 16f),
            )
            scene3d(dev.kpui.Camera(dev.kpui.Point3D(1f, 1.5f, 7f), target = dev.kpui.Point3D.Origin, fieldOfView = 36f), lighting) {
                ground(dev.kpui.Mesh.plane(12f, 12f, rgb(0x8DBF6A)))
                for ((i, finish) in finishes.withIndex()) {
                    val ball = dev.kpui.Mesh.sphere(0.6f, rgb(0xD9A441), segments = 40, rings = 20).also { it.finish = finish }
                    mesh(ball, dev.kpui.Transform3D().translate(i * 1.1f - 2.2f, 0.6f, -0.3f * i))
                }
                val box = dev.kpui.Mesh.box(3f, 0.6f, 0.4f, rgb(0xB03030)).also { it.finish = finishes[2] }
                mesh(box, dev.kpui.Transform3D().translate(0.2f, 0f, 1.2f).rotateY(20f))
            }
        }
    }

    /** A picture of fine columns, far smaller on the screen than it is: an even grey, not some of the columns. */
    @Test
    fun picturesFromAfar() {
        val columns = Image(256, 256, ByteArray(0))
        val store = ImageStore { ByteArray(256 * 256 * 4) { if (it % 4 == 3 || (it / 4) % 2 == 0) -1 else 0 } }
        val pictures = TrianglePictures(2).also {
            it.pictures.fill(TrianglePicture(columns))
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 1f, 1f, 0f, 1f).copyInto(it.places)
            it.light.fill(-1)
        }
        val scene = Scene().apply { triangles(floatArrayOf(0f, 0f, 37f, 0f, 0f, 41f, 37f, 0f, 37f, 41f, 0f, 41f), IntArray(6), 2, 0f, 0f, null, pictures) }
        val frame = GpuFrame()
        SceneBatcher(atlas, store).batch(scene, 1f, 37, 41, frame)
        val pixels = IntArray(37 * 41)
        CpuRenderer(atlas, store).render(frame, pixels)
        for (pixel in pixels) assertTrue(((pixel ushr 16) and 0xFF) in 127..129, Integer.toHexString(pixel))
    }

    /**
     * Shadows cast (K16): the same scene with the cube and the lathe throwing their outlines
     * on the floor, opaque in a layer that is not, which the GPU draws into a texture of its own,
     * with soft rims that fade outwards.
     */
    @Test
    fun castShadows() {
        for (scale in listOf(1f, 2f)) {
            val host = HeadlessWindow(320, 200, scale = scale) { ThreeDView(cast = true) }
            try {
                host.renderPng()
                val frame = GpuFrame()
                assertSame(host.window.scene, ceil(320 * scale).toInt(), ceil(200 * scale).toInt(), scale, "cast shadows at $scale", frame, worst = 255)
                assertTrue(frame.triangles.count > 100, "${frame.triangles.count} triangles")
            } finally {
                host.dispose()
            }
        }
    }

    /** What [triangles] draws, and with [cast], [castShadows]. */
    private class ThreeDView(private val cast: Boolean = false) : dev.kpui.View() {
        override fun render(): dev.kpui.Element = dev.kpui.div {
            canvas({ size(320.px, 200.px) }) {
                quad(Rect(0f, 0f, width, height), dev.kpui.linearGradient(90f, rgb(0x9CC7F0), rgb(0xE8F1FA)))
                val camera = dev.kpui.Camera(dev.kpui.Point3D(3f, 2.5f, 5f), target = dev.kpui.Point3D(0f, 0.6f, 0f), fieldOfView = 40f)
                val lighting = dev.kpui.Lighting(
                    direction = dev.kpui.Point3D(-0.5f, 1f, 0.4f),
                    ambient = rgb(0x6A6F7A),
                    points = listOf(dev.kpui.PointLight(dev.kpui.Point3D(1.5f, 1.2f, 1.5f), rgb(0xFFC070), 3f)),
                    fog = dev.kpui.Fog(rgb(0xE8F1FA), 6f, 14f),
                    shadows = dev.kpui.CastShadows(softness = if (cast) 0.3f else 0f),
                )
                scene3d(camera, lighting) {
                    smoothEdges = cast
                    ground(dev.kpui.Mesh.plane(12f, 12f, rgb(0x8DBF6A)))
                    if (!cast) softShadow(-0.6f, 0f, 0.9f)
                    mesh(CUBE, dev.kpui.Transform3D().translate(-0.6f, 0f, 0f).rotateY(30f), castsShadow = cast)
                    if (!cast) softShadow(1.1f, 0.3f, 0.6f)
                    mesh(VASE, dev.kpui.Transform3D().translate(1.1f, 0f, 0.3f), castsShadow = cast)
                }
            }
        }

        companion object {
            val CUBE = dev.kpui.Mesh.box(1f, 1f, 1f, rgb(0xD9603B))
            val VASE = dev.kpui.Mesh.lathe(
                listOf(
                    dev.kpui.Point(0f, 0f), dev.kpui.Point(0.35f, 0f), dev.kpui.Point(0.5f, 0.4f),
                    dev.kpui.Point(0.25f, 1f), dev.kpui.Point(0.35f, 1.3f), dev.kpui.Point(0f, 1.3f),
                ),
                rgb(0x3B7DD8),
                segments = 20,
            )
        }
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
            val scene = host.window.scene
            val frame = GpuFrame()
            // The 3D card's triangles are in view since the gallery balances its columns, and
            // their edges are not anti-aliased in either renderer (see [triangles]): a pixel on
            // an edge may differ fully, so only the mean and the share of differing pixels hold.
            assertSame(scene, width * 2, height * 2, 2f, name, frame, worst = 255)
            // Everything the gallery draws, its icons included.
            assertEquals(0, frame.skipped)
            println("PIPELINE $name: ${scene.size} operations, ${frame.drawCalls} draw calls")
            // Icons are masks on pages of their own (see GlyphAtlas.mask), so where an icon sits
            // in a button next to its label, the two take a draw call each. The theme card's
            // part in the other theme (D3) is one more: its boxes come after text above them.
            // The design pass (DR7) added a few more of those: the segmented theme switch, the
            // rings of the accent swatches and the progress row, and the balanced columns
            // bring the 3D card into the first screen (25 draw calls before, 32 after). Its
            // triangles carry depths, and each such operation has a depth buffer and so a draw
            // call of its own: one more. The theme card's "Right to left" row is two more, as
            // every row of a label and a switch is: the switch's boxes come after the label's
            // text, and the next row's text after them.
            assertTrue(frame.drawCalls <= 35, "$name: ${frame.drawCalls} draw calls")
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
