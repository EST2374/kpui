package dev.kpui.native

import dev.kpui.BlendMode
import dev.kpui.BoxShadow
import dev.kpui.ColorMatrix
import dev.kpui.Corners
import dev.kpui.Edges
import dev.kpui.Icons
import dev.kpui.Image
import dev.kpui.Path
import dev.kpui.Finish
import dev.kpui.PictureRepeat
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.TextStyle
import dev.kpui.ThemeManager
import dev.kpui.ThemeMode
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import dev.kpui.examples.gallery.GalleryView
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import dev.kpui.linearGradient
import dev.kpui.rgb
import dev.kpui.rgba
import dev.kpui.native.sdl.SDL_CreateDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A GPU renderer as [RendererTest] sees it, drawing with an atlas and images of its test. */
internal interface TestGpu {
    /** The API it draws with. */
    val backend: String
    val adapterName: String

    /** The pixels of [frame] drawn over white, as [CpuRenderer] gives them. */
    fun draw(frame: GpuFrame, width: Int, height: Int): IntArray

    fun close()
}

/**
 * A GPU renderer on Kotlin/Native against the CPU run of the same shaders, as kpui-wgpu's test
 * does on the JVM: what the GPU draws must be what [CpuRenderer] computes. Skipped where there is
 * nothing to draw with. The pictures are in `kpui-native/build/`[directory]. [edges] is how many
 * times as many pixels on the edges of triangles may differ as with WebGPU.
 */
abstract class RendererTest(private val directory: String, private val edges: Int = 1) {
    /** The renderer, or null where this machine has none. */
    internal abstract fun open(atlas: GlyphAtlas, images: ImageStore): TestGpu?

    private val atlas = GlyphAtlas(FreeTypeGlyphRasterizer(), paths = FreeTypePathRasterizer())
    private val images = ImageStore { it.platformImage as? ByteArray }
    private val batcher = SceneBatcher(atlas, images)
    private val text = NativeTextSystem()

    // One renderer for the atlas: it uploads what changed in the pages, so a second one would
    // lack the glyphs the first one was given.
    private val context by lazy { open(atlas, images) }

    @AfterTest
    fun close() {
        context?.close()
    }

    private class Difference(val worst: Int, val over: Int, val mean: Double)

    /** How far [gpu] is from [cpu], or from what lies between it and [others]. */
    private fun compare(cpu: IntArray, gpu: IntArray, others: List<IntArray>): Difference {
        var worst = 0
        var over = 0
        var sum = 0L
        for (i in cpu.indices) {
            var d = 0
            for (shift in 0 until 32 step 8) {
                var low = (cpu[i] ushr shift) and 0xFF
                var high = low
                for (other in others) {
                    val value = (other[i] ushr shift) and 0xFF
                    low = minOf(low, value)
                    high = maxOf(high, value)
                }
                val drawn = (gpu[i] ushr shift) and 0xFF
                d = maxOf(d, low - drawn, drawn - high)
            }
            worst = maxOf(worst, d)
            if (d > 2) over++
            sum += d
        }
        return Difference(worst, over, sum.toDouble() / cpu.size)
    }

    /**
     * The GPU against the CPU, within 2 per channel. [edgePixels] may differ by more: GPUs snap
     * the corners of triangles to a fraction of a pixel, so the centre of a pixel that close to
     * the edge of a triangle can fall on either side of it.
     *
     * [oneStepOff] are scenes like this one with a colour one step of 255 off, which a GPU may
     * well compute for a gradient: what lies between the CPU's pictures of them is right too.
     */
    private fun check(name: String, scene: Scene, width: Int, height: Int, scale: Float, edgePixels: Int = 0, oneStepOff: List<Scene> = emptyList()) {
        val context = context ?: return println("GPU no adapter: $name skipped")
        val frame = GpuFrame()
        fun onTheCpu() = IntArray(width * height) { 0xFFFFFFFF.toInt() }.also { CpuRenderer(atlas, images).render(frame, it) }
        val others = oneStepOff.map { other ->
            batcher.batch(other, scale, width, height, frame)
            onTheCpu()
        }
        batcher.batch(scene, scale, width, height, frame)
        val cpu = onTheCpu()
        val gpu = context.draw(frame, width, height)
        SDL_CreateDirectory("build/$directory")
        writePng("build/$directory/$name-cpu.png", Pixels(width, height, cpu))
        writePng("build/$directory/$name-gpu.png", Pixels(width, height, gpu))
        val difference = compare(cpu, gpu, others)
        println("GPU $name on ${context.backend} (${context.adapterName}): worst ${difference.worst}, ${difference.over} pixels over 2")
        assertTrue(
            difference.worst <= 2 || difference.over <= edgePixels,
            "$name: the GPU differs from the CPU by up to ${difference.worst} in ${difference.over} pixels",
        )
    }

    /** Pictures come and go in a store with room for none: each frame must show its own, not one drawn before. */
    @Test
    fun forgottenPictures() {
        val few = ImageStore(maxUnusedBytes = 0) { it.platformImage as? ByteArray }
        val context = open(atlas, few) ?: return println("GPU no adapter: forgotten pictures skipped")
        val batcher = SceneBatcher(atlas, few)
        val frame = GpuFrame()
        for (n in 0 until 40) {
            val shade = n * 6
            val picture = Image(16, 16, ByteArray(16 * 16 * 4) { if (it % 4 == 3) -1 else shade.toByte() })
            batcher.batch(Scene().apply { picture(picture, Rect(0f, 0f, 64f, 64f), Rect(0f, 0f, 16f, 16f), Corners.Zero) }, 1f, 64, 64, frame)
            assertEquals(shade, context.draw(frame, 64, 64)[32 * 64 + 32] and 0xFF, "picture $n")
        }
        assertTrue(few.count <= 2, "${few.count} numbers")
        context.close()
    }

    @Test
    fun primitives() {
        val scene = Scene().apply {
            quad(Rect(10f, 10f, 80f, 40f), Corners.all(8f), rgb(0xD63B30))
            quad(Rect(100f, 10f, 80f, 40f), Corners(12f, 0f, 12f, 0f), rgb(0xF0F1F3), Edges(1f, 3f, 5f, 2f), rgb(0x1B1D21))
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

    /**
     * Some modes make a lot of a little: Hue gives what is below the gradient's hue, which is hardly
     * any near its grey middle, and Color Dodge is steep where it reaches white. One step of the
     * gradient's colour moves a pixel by up to eleven there. GPUs compute the gradient up to a step
     * off the CPU's, each in pixels of its own, so what a gradient one step off gives counts as right.
     */
    @Test
    fun blendedLayers() {
        val oneStepOff = listOf(-1, 1).flatMap { listOf(blended(red = it), blended(green = it), blended(blue = it)) }
        for (scale in listOf(1f, 1.5f)) {
            check("blended-layers-$scale", blended(), (320 * scale).toInt(), (250 * scale).toInt(), scale, oneStepOff = oneStepOff)
        }
    }

    /** Layers that mix with the one around them, which the shader reads back, their gradients off by some steps of a colour. */
    private fun blended(red: Int = 0, green: Int = 0, blue: Int = 0): Scene = Scene().apply {
        val gradient = linearGradient(
            60f, rgb(0xE0672B + (red shl 16) + (green shl 8) + blue), rgb(0x4C9BE8 + (red shl 16) + (green shl 8) + blue),
        )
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
            quad(Rect(x, y, 34f, 58f), Corners.all(6f), gradient)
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
        quad(Rect(250f, 145f, 60f, 45f), Corners.Zero, gradient)
        pushLayer(1f, BlendMode.Mask)
        quad(Rect(255f, 150f, 40f, 30f), Corners.all(12f), rgb(0x1B1D21))
        quad(Rect(290f, 160f, 30f, 20f), Corners.Zero, rgba(0xFFFFFF80))
        popLayer()
        popLayer()
        // The other ways to cut: what is covered goes, and both by how bright it is.
        for ((i, cut) in listOf(BlendMode.Cut, BlendMode.MaskByBrightness, BlendMode.CutByBrightness).withIndex()) {
            val x = 10f + 100f * i
            pushLayer(1f)
            quad(Rect(x, 205f, 90f, 40f), Corners.Zero, gradient)
            pushLayer(1f, cut)
            quad(Rect(x + 5f, 210f, 50f, 30f), Corners.all(12f), rgb(0x4C9BE8))
            quad(Rect(x + 40f, 215f, 45f, 20f), Corners.Zero, rgba(0xFFFFFF80))
            popLayer()
            popLayer()
        }
    }

    @Test
    fun turnedLayers() {
        // Layers put into the frame turned: the shader's filter between the layer's pixels and
        // its clip, against the CPU's.
        val scene = Scene().apply {
            quad(Rect(0f, 0f, 320f, 160f), Corners.Zero, rgb(0xF0F1F3))
            pushLayer(1f, 1f, 70f, 70f, 30f)
            quad(Rect(20f, 64f, 100f, 12f), Corners.all(6f), rgb(0xD63B30))
            popLayer()
            pushLayer(0.5f, 1f, 190f, 70f, 90f)
            quad(Rect(140f, 50f, 100f, 40f), Corners.all(6f), rgb(0x2F6FEB))
            text(text.layout("Layer", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 160f, 60f)
            popLayer()
            pushLayer(1f, 0.75f, 300f, 20f, -45f)
            quad(Rect(240f, 20f, 60f, 24f), Corners.all(4f), rgb(0x0F9D6E))
            popLayer()
            pushClip(Rect(20f, 100f, 120f, 50f), Corners.all(12f))
            quad(Rect(20f, 100f, 120f, 50f), Corners.Zero, rgb(0xFFFFFF))
            pushLayer(0.8f, 1f, 80f, 125f, 20f)
            quad(Rect(10f, 115f, 140f, 20f), Corners.Zero, rgb(0x7C3AED))
            pushLayer(1f, 1f, 80f, 125f, 45f)
            quad(Rect(70f, 115f, 20f, 20f), Corners.Zero, rgb(0xE0672B))
            popLayer()
            popLayer()
            popClip()
        }
        for (scale in listOf(1f, 1.5f, 2f)) {
            check("turned-layers-$scale", scene, (320 * scale).toInt(), (160 * scale).toInt(), scale)
        }
    }

    @Test
    fun pathsAndImages() {
        val photo = checkerboard(48, 32)
        val scene = Scene().apply {
            vector(Path.svg(Icons.Check), 10f, 10f, 0.75f, 0.75f, null, rgb(0x2F6FEB), 2.5f)
            val star = Path().moveTo(12f, 0f).lineTo(15f, 9f).lineTo(24f, 9f).lineTo(17f, 14f)
                .lineTo(20f, 23f).lineTo(12f, 17f).lineTo(4f, 23f).lineTo(7f, 14f).lineTo(0f, 9f).close()
            vector(star, 80f, 6f, 1.5f, 1.5f, rgb(0xE0672B), rgb(0x1B1D21), 1f)
            picture(photo, Rect(130f, 10f, 48f, 32f), Rect(0f, 0f, 48f, 32f), Corners.Zero)
            picture(photo, Rect(190.5f, 6.25f, 120f, 80f), Rect(0f, 0f, 48f, 32f), Corners.all(12f))
            // Its shape alone, in one colour and in a faint one.
            picture(photo, Rect(15f, 125f, 30f, 20f), Rect(0f, 0f, 48f, 32f), Corners.all(6f), rgb(0x0F9D6E))
            picture(photo, Rect(250.5f, 110.25f, 60f, 36f), Rect(0f, 0f, 48f, 32f), Corners.Zero, rgba(0xD63B3080))
            // Through a colour matrix, solid and see-through.
            picture(photo, Rect(50f, 125f, 30f, 20f), Rect(0f, 0f, 48f, 32f), Corners.all(6f), ColorMatrix.Sepia)
            picture(photo, Rect(100.5f, 132.25f, 24f, 16f), Rect(0f, 0f, 48f, 32f), Corners.Zero, ColorMatrix.hue(140f).then(ColorMatrix.contrast(0.4f)))
            pushLayer(0.5f)
            picture(photo, Rect(190f, 100f, 48f, 32f), Rect(0f, 0f, 48f, 32f), Corners.all(4f))
            popLayer()
        }
        for (scale in listOf(1f, 2f)) {
            check("paths-images-$scale", scene, (320 * scale).toInt(), (150 * scale).toInt(), scale)
        }
    }

    /**
     * Triangles with a finish (K17), lit at each pixel: a sheet that leans away, of metal, of
     * lacquer in the light of a lamp, with pictures of its colour, its shares, its relief and its
     * glow, in fog, in a rounded clip and in a layer; then two with depths that cut through each
     * other and through one without a finish.
     */
    private fun finishesOnTriangles(): Scene {
        val board = checkerboard(48, 32)
        val grid = checkerboard(32, 32, clear = true)
        // The corners of the sheet as the camera sees them, and 60 pixels to a unit at a distance of 4.
        val corners = arrayOf(floatArrayOf(-0.9f, 0.8f, -3.2f), floatArrayOf(1.1f, 0.7f, -4.4f), floatArrayOf(1f, -0.9f, -4f), floatArrayOf(-1f, -0.8f, -3.1f))
        val places = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(1.4f, 0f), floatArrayOf(1.4f, 1.2f), floatArrayOf(0f, 1.2f))
        val order = intArrayOf(0, 1, 2, 0, 2, 3)
        val plain = IntArray(6) { rgb(0x2F6FEB).argb }
        fun xy(back: Float) = FloatArray(12) { i ->
            val c = corners[order[i / 2]]
            35f + 110f * (if (i % 2 == 0) c[0] else -c[1]) / (back - c[2])
        }
        fun lit(finish: Finish?, picture: TrianglePicture? = null, fog: Boolean = false, color: Int = rgb(0xD9A441).argb) = TrianglePictures(2).also {
            it.finish()
            val light = it.finishLight!!.numbers
            floatArrayOf(
                0.36f, 0.48f, 0.8f, 1f, 0.8f, 0.78f, 0.7f, if (fog) 1f else 0f, 0.3f, 0.32f, 0.36f, 3f, 0.6f, 0.7f, 0.8f, 6f, 0.1f, 0.98f, 0.17f, 0f,
                0.5f, 0.6f, 0.9f, 0f, 0.8f, 0.8f, 0.8f, 0f, 0.3f, 0.25f, 0.2f, 0f, 0.6f, -0.3f, -2.6f, 3f, 1f, 0.5f, 0.2f, 0f,
            ).copyInto(light)
            // A spot on the middle of the sheet, 14 degrees to its rim and half of that bright.
            light[3] = 2f
            floatArrayOf(-0.1f, 0.2f, -1f, 6f, 0.3f, 0.5f, 0.6f, 44.94f).copyInto(light, 4 * 10)
            floatArrayOf(0.0995f, -0.0995f, -0.99f, -44.61f).copyInto(light, 4 * 17)
            for (t in 0 until 2) {
                it.finishes[t] = finish
                it.pictures[t] = picture
                for (k in 0 until 3) {
                    val corner = order[3 * t + k]
                    corners[corner].copyInto(it.faces, 18 * t + 6 * k)
                    // Bent a little, so that a highlight has somewhere to be.
                    val x = corners[corner][0] * 0.4f - 0.2f
                    val y = corners[corner][1] * 0.4f
                    val z = kotlin.math.sqrt(1f - x * x - y * y)
                    floatArrayOf(x, y, z).copyInto(it.faces, 18 * t + 6 * k + 3)
                    places[corner].copyInto(it.places, 6 * t + 2 * k)
                    it.tints[3 * t + k] = color
                    it.light[3 * t + k] = -1
                }
            }
        }
        val picture = TrianglePicture(board)
        val fence = TrianglePicture(grid, PictureRepeat.Mirror, PictureRepeat.Clamp, smooth = false)
        val gold = Finish(metallic = 1f, roughness = 0.3f)
        val lacquer = Finish(metallic = 0f, roughness = 0.2f, glow = rgb(0x300810))
        val all = Finish(
            metallic = 0.9f, roughness = 0.6f, glow = rgb(0x204060), glowStrength = 1.5f,
            roughMetalPicture = picture, normalPicture = TrianglePicture(board, smooth = false), normalScale = 0.4f, glowPicture = fence,
        )
        val depths = FloatArray(6) { 0.5f }
        val across = floatArrayOf(0.3f, 0.7f, 0.7f, 0.3f, 0.7f, 0.3f)
        return Scene().apply {
            triangles(xy(0f), plain, 2, 0f, 5f, null, lit(gold))
            triangles(xy(0f), plain, 2, 70f, 5f, null, lit(lacquer, color = rgb(0xB03030).argb))
            triangles(xy(0f), plain, 2, 140f, 5f, null, lit(all, picture, color = -1))
            triangles(xy(0f), plain, 2, 210f, 5f, null, lit(all, fence, fog = true, color = rgba(0xFFFFFFC0).argb))
            pushClip(Rect(10f, 85f, 50f, 50f), Corners.all(18f))
            triangles(xy(0f), plain, 2, 0f, 75f, null, lit(gold, fence))
            popClip()
            triangles(xy(0f), plain, 2, 70f, 75f, depths, lit(gold, fence))
            pushLayer(0.6f)
            quad(Rect(150f, 100f, 60f, 30f), Corners.all(6f), rgb(0x1B1D21))
            triangles(xy(0f), plain, 2, 140f, 75f, across, lit(lacquer, picture))
            popLayer()
            pushLayer(0.5f)
            triangles(xy(1f), plain, 2, 215f, 80f, null, lit(all, fog = true))
            popLayer()
        }
    }

    @Test
    fun finishesOnTrianglesAsTheCpuDrawsThem() {
        val scene = finishesOnTriangles()
        for (scale in listOf(1f, 1.5f, 2f)) {
            val width = (290 * scale).toInt()
            val height = (150 * scale).toInt()
            check("finishes-on-triangles-$scale", scene, width, height, scale, edgePixels = width * height / 1000)
        }
    }

    /**
     * A checkerboard of eight pixels, its right quarter half transparent, or with [clear] every
     * other field gone; RGBA, premultiplied.
     */
    private fun checkerboard(width: Int, height: Int, clear: Boolean = false): Image {
        val pixels = ByteArray(width * height * 4)
        for (y in 0 until height) for (x in 0 until width) {
            val color = if ((x / 8 + y / 8) % 2 == 0) 0x2F6FEB else 0xE0672B
            val alpha = if (clear) { if ((x / 8 + y / 8) % 2 == 0) 0xFF else 0 } else if (x >= width * 3 / 4) 0x80 else 0xFF
            val at = 4 * (y * width + x)
            pixels[at] = ((color ushr 16 and 0xFF) * alpha / 255).toByte()
            pixels[at + 1] = ((color ushr 8 and 0xFF) * alpha / 255).toByte()
            pixels[at + 2] = ((color and 0xFF) * alpha / 255).toByte()
            pixels[at + 3] = alpha.toByte()
        }
        return Image(width, height, pixels)
    }

    /**
     * Triangles that carry pictures (K17): repeated, mirrored and with their edge going on,
     * smooth and not, large and far smaller than the picture, in a rounded clip and in a layer;
     * then with depths, two pictures and plain triangles in one depth buffer, that cut through
     * each other and let what is behind through where a picture is clear.
     */
    private fun picturesOnTriangles(): Scene {
        val board = checkerboard(48, 32)
        // Clear in every other field, for what is behind to show.
        val grid = checkerboard(32, 32, clear = true)
        val sides = floatArrayOf(0f, 0f, 70.3f, 5.4f, 0.2f, 60.7f, 70.3f, 5.4f, 66.1f, 67.9f, 0.2f, 60.7f)
        val plain = intArrayOf(
            rgb(0xD63B30).argb, rgb(0xE0672B).argb, rgb(0xD63B30).argb, rgb(0x2F6FEB).argb, rgb(0x2F6FEB).argb, rgb(0x0F9D6E).argb,
        )
        fun carrying(u: Float, v: Float, vararg pictures: TrianglePicture?) = TrianglePictures(pictures.size).also {
            for ((t, picture) in pictures.withIndex()) {
                it.pictures[t] = picture
                val places = if (t % 2 == 0) floatArrayOf(0f, 0f, u, 0f, 0f, v) else floatArrayOf(u, 0f, u, v, 0f, v)
                places.copyInto(it.places, 6 * t)
                intArrayOf(-1, rgb(0x808890).argb, rgba(0xFFFFFFC0).argb).copyInto(it.light, 3 * t)
            }
        }
        val smooth = TrianglePicture(board)
        val pixels = TrianglePicture(board, smooth = false)
        val mirrored = TrianglePicture(board, PictureRepeat.Mirror, PictureRepeat.Clamp)
        val fence = TrianglePicture(grid)
        val small = FloatArray(12) { sides[it] / 5f }
        // One leaning back to the right, one to the left, then two upright ones across both.
        val crossing = floatArrayOf(0f, 0f, 80f, 10f, 0f, 60f, 80f, 0f, 80f, 60f, 0f, 30f, 10f, 5f, 70f, 5f, 10f, 62f, 72f, 4f, 72f, 60f, 12f, 60f)
        val depths = floatArrayOf(0.1f, 0.9f, 0.1f, 0.1f, 0.1f, 0.9f, 0.413f, 0.413f, 0.413f, 0.467f, 0.467f, 0.467f)
        return Scene().apply {
            triangles(sides, plain, 2, 10.3f, 10.6f, null, carrying(1f, 1f, smooth, smooth))
            triangles(sides, plain, 2, 90f, 10f, null, carrying(-1.6f, 2.3f, pixels, pixels))
            triangles(sides, plain, 2, 170f, 10f, null, carrying(1.7f, 1.4f, mirrored, null))
            triangles(small, plain, 2, 250f, 10f, null, carrying(1f, 1f, smooth, fence))
            triangles(small, plain, 2, 250f, 40f, null, carrying(8f, 8f, smooth, mirrored))
            pushClip(Rect(12f, 90f, 60f, 60f), Corners.all(18f))
            triangles(sides, plain, 2, 10f, 90f, null, carrying(1f, 1f, fence, smooth))
            popClip()
            triangles(crossing, plain + plain, 4, 90.3f, 90.6f, depths, carrying(1f, 1f, smooth, null, fence, pixels))
            pushLayer(0.6f)
            quad(Rect(190f, 100f, 60f, 40f), Corners.all(6f), rgb(0x1B1D21))
            triangles(crossing, plain + plain, 4, 185f, 90f, depths, carrying(1f, 1f, null, fence, fence, null))
            popLayer()
        }
    }

    @Test
    fun picturesOnTrianglesAsTheCpuDrawsThem() {
        val scene = picturesOnTriangles()
        for (scale in listOf(1f, 1.5f, 2f)) {
            val width = (290 * scale).toInt()
            val height = (165 * scale).toInt()
            // Twelve at scale 1 on an NVIDIA card, on edges and between two fields of the board.
            check("pictures-on-triangles-$scale", scene, width, height, scale, edgePixels = width * height / 3000 * edges)
        }
    }

    /** The gallery as the screenshots show it, light and dark. */
    @Test
    fun theGallery() {
        for ((name, mode) in listOf("gallery" to ThemeMode.Light, "gallery-dark" to ThemeMode.Dark)) {
            ThemeManager.mode = mode
            val host = HeadlessWindow(1100, 760, scale = 2f) { GalleryView() }
            try {
                host.render()
                // The 3D card's triangles are in view since the gallery balances its columns: a
                // few pixels on their edges may fall on either side (see [check]).
                check(name, host.window.scene, 2200, 1520, 2f, edgePixels = 8)
            } finally {
                host.dispose()
                ThemeManager.mode = ThemeMode.System
            }
        }
    }
}

/** [RendererTest] with WebGPU. */
class WgpuRendererTest : RendererTest("wgpu") {
    override fun open(atlas: GlyphAtlas, images: ImageStore): TestGpu? = WgpuContext.shared?.let { context ->
        object : TestGpu {
            private val renderer = WgpuRenderer(context, atlas, images = images)
            override val backend get() = context.backend
            override val adapterName get() = context.adapterName

            override fun draw(frame: GpuFrame, width: Int, height: Int): IntArray {
                val target = OffscreenTarget(context, width, height)
                renderer.render(frame, target, clear = floatArrayOf(1f, 1f, 1f, 1f))
                return target.read().also { target.close() }
            }

            override fun close() = renderer.close()
        }
    }

    @Test
    fun theSharedDeviceIsOpenedOnce() {
        // Whoever asks first opens it; a window that comes later draws with the same one.
        val first = WgpuContext.shared
        var opened = false
        val again = WgpuContext.shared {
            opened = true
            null
        }
        assertSame(first, again)
        assertFalse(opened, "the device was opened a second time")
    }

    @Test
    fun aDeviceThatOpensCanDraw() {
        // Opening refuses an adapter the renderer's shaders cannot run on (no storage buffers in
        // the vertex stage); one it took must give no error when the pipelines are made.
        val own = WgpuContext.open() ?: return println("WGPU no adapter: skipped")
        val drawing = WgpuRenderer(own, GlyphAtlas(FreeTypeGlyphRasterizer(), paths = FreeTypePathRasterizer()))
        own.checkErrors()
        drawing.close()
        own.close()
    }
}
