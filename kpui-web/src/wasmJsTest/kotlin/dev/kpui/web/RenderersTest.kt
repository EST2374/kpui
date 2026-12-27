package dev.kpui.web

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
import dev.kpui.TextShadow
import dev.kpui.TextStyle
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import dev.kpui.gpu.CpuRenderer
import dev.kpui.gpu.GlyphAtlas
import dev.kpui.gpu.GpuFrame
import dev.kpui.gpu.ImageStore
import dev.kpui.gpu.SceneBatcher
import dev.kpui.linearGradient
import dev.kpui.rgb
import dev.kpui.rgba
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * The browser's two GPU renderers against the CPU run of the same shaders, as `WgpuRendererTest`
 * holds the JVM's: what WebGL 2 draws from the GLSL shaders, and what WebGPU draws from the WGSL
 * ones, must be what [CpuRenderer] computes, within 2 per colour channel. The scenes are those
 * of `WgpuRendererTest`: every kind of instance, plain, clipped by a rounded box and in a layer.
 * The pictures are in `kpui-web/build/web-gallery` (`renderers-*`).
 */
class RenderersTest {
    private class Difference(val worst: Int, val over: Int)

    private fun compare(a: IntArray, b: IntArray): Difference {
        var worst = 0
        var over = 0
        for (i in a.indices) {
            var d = 0
            for (shift in 0 until 32 step 8) {
                d = maxOf(d, abs(((a[i] ushr shift) and 0xFF) - ((b[i] ushr shift) and 0xFF)))
            }
            worst = maxOf(worst, d)
            if (d > 2) over++
        }
        return Difference(worst, over)
    }

    /** What a test draws with: the fonts, one atlas and both GPUs, for the scenes of one test. */
    private class Renderers(val fonts: WebFonts, val gl: WebGlContext, val gpu: WebGpuContext) {
        val text = WebTextSystem(fonts)
        val atlas = GlyphAtlas(WebGlyphRasterizer(fonts), paths = WebPathRasterizer())
        val images = ImageStore { it.platformImage as? ByteArray }
        val batcher = SceneBatcher(atlas, images)
        val cpu = CpuRenderer(atlas, images)
        val webGl = WebGlRenderer(gl, atlas, images)

        fun close() {
            webGl.close()
            gl.close()
            gpu.close()
        }
    }

    private suspend fun renderers() = Renderers(
        machineFonts(),
        assertNotNull(WebGlContext.create(), "no WebGL 2"),
        assertNotNull(WebGpuContext.create(), "no WebGPU adapter (Chrome needs --enable-unsafe-webgpu)"),
    )

    /**
     * [scene] drawn by the CPU, by WebGL and by WebGPU. [edgePixels] may differ by more than 2:
     * triangles are not anti-aliased, and a pixel whose centre lies on the edge of one is in for
     * one rasteriser and out for the next. SwiftShader, which a headless Chrome draws both with,
     * decides a handful of them apart from [CpuRenderer], the same ones with WebGL and WebGPU.
     */
    private suspend fun check(with: Renderers, name: String, scene: Scene, width: Int, height: Int, scale: Float, edgePixels: Int = 0, isBehind: ((Any) -> Boolean)? = null) {
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val frame = GpuFrame()
        with.batcher.isBehind = isBehind
        with.batcher.batch(scene, scale, width, height, frame)
        val cpu = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        with.cpu.render(frame, cpu)
        keepPicture("renderers-$name-cpu", width, height, cpu)

        val glTarget = WebGlTarget(with.gl, width, height)
        val webGl = try {
            with.webGl.render(frame, glTarget, white)
            assertEquals(0, with.gl.error(), "$name: WebGL error")
            glTarget.read()
        } finally {
            glTarget.close()
        }
        keepPicture("renderers-$name-webgl", width, height, webGl)

        // A renderer uploads what its atlas counts as changed and then calls it uploaded, so two
        // cannot share one: WebGPU's gets an atlas, and so a frame, of its own.
        val gpuAtlas = GlyphAtlas(WebGlyphRasterizer(with.fonts), paths = WebPathRasterizer())
        val gpuFrame = GpuFrame()
        SceneBatcher(gpuAtlas, with.images).apply { this.isBehind = isBehind }.batch(scene, scale, width, height, gpuFrame)
        val gpuTarget = OffscreenTarget(with.gpu, width, height)
        val gpuRenderer = WebGpuRenderer(with.gpu, gpuAtlas, with.images)
        val webGpu = try {
            with.gpu.checked { gpuRenderer.render(gpuFrame, gpuTarget, white) }
            gpuTarget.read()
        } finally {
            gpuRenderer.close()
            gpuTarget.close()
        }
        keepPicture("renderers-$name-webgpu", width, height, webGpu)

        for ((renderer, pixels) in listOf("WebGL" to webGl, "WebGPU" to webGpu)) {
            val difference = compare(cpu, pixels)
            println("WEB RENDERERS $name, $renderer: worst ${difference.worst}, ${difference.over} pixels over 2")
            assertTrue(
                difference.worst <= 2 || difference.over <= edgePixels,
                "$name: $renderer differs from the CPU by up to ${difference.worst} in ${difference.over} pixels",
            )
        }
    }

    /** Holes for views behind the canvas ([SceneBatcher.isBehind]): clipped, at uneven places and with something over them. */
    @Test
    fun holes() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val scene = Scene().apply {
                quad(Rect(0f, 0f, 160f, 100f), Corners.Zero, rgb(0x2F6FEB))
                platformView("video", Rect(10.3f, 10.6f, 60.5f, 40.2f))
                quad(Rect(20f, 30f, 80f, 12f), Corners.all(6f), rgba(0, 0, 0, 0.5f))
                pushClip(Rect(80f, 10f, 60f, 60f), Corners.all(20f))
                platformView("other", Rect(70f, 0f, 80f, 60f))
                popClip()
                pushLayer(0.5f)
                platformView("video", Rect(20f, 60f, 40f, 30f))
                quad(Rect(20f, 60f, 40f, 30f), Corners.all(4f), rgb(0xD63B30))
                popLayer()
            }
            for (scale in listOf(1f, 1.5f)) {
                check(with, "holes-$scale", scene, (160 * scale).toInt(), (100 * scale).toInt(), scale, isBehind = { true })
            }
        } finally {
            with.close()
        }
    }

    /** Pictures come and go in a store with room for none: each frame must show its own, not one drawn before. */
    @Test
    fun forgottenPictures() = runTest(timeout = 5.minutes) {
        val gl = assertNotNull(WebGlContext.create(), "no WebGL 2")
        val gpu = assertNotNull(WebGpuContext.create(), "no WebGPU adapter (Chrome needs --enable-unsafe-webgpu)")
        val atlas = GlyphAtlas(WebGlyphRasterizer(machineFonts()), paths = WebPathRasterizer())
        val few = ImageStore(maxUnusedBytes = 0) { it.platformImage as? ByteArray }
        val batcher = SceneBatcher(atlas, few)
        val webGl = WebGlRenderer(gl, atlas, few)
        val webGpu = WebGpuRenderer(gpu, atlas, few)
        val glTarget = WebGlTarget(gl, 64, 64)
        val gpuTarget = OffscreenTarget(gpu, 64, 64)
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val frame = GpuFrame()
        for (n in 0 until 40) {
            val shade = n * 6
            val picture = Image(16, 16, ByteArray(16 * 16 * 4) { if (it % 4 == 3) -1 else shade.toByte() })
            batcher.batch(Scene().apply { picture(picture, Rect(0f, 0f, 64f, 64f), Rect(0f, 0f, 16f, 16f), Corners.Zero) }, 1f, 64, 64, frame)
            webGl.render(frame, glTarget, white)
            assertEquals(shade, glTarget.read()[32 * 64 + 32] and 0xFF, "WebGL, picture $n")
            gpu.checked { webGpu.render(frame, gpuTarget, white) }
            assertEquals(shade, gpuTarget.read()[32 * 64 + 32] and 0xFF, "WebGPU, picture $n")
        }
        assertEquals(0, gl.error())
        assertTrue(few.count <= 2, "${few.count} numbers")
        webGl.close(); webGpu.close(); glTarget.close(); gpuTarget.close(); gl.close(); gpu.close()
    }

    @Test
    fun primitives() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val text = with.text
            val scene = Scene().apply {
                quad(Rect(10f, 10f, 80f, 40f), Corners.all(8f), rgb(0xD63B30))
                val borders = Edges(1f, 3f, 5f, 2f)
                quad(Rect(100f, 10f, 80f, 40f), Corners(12f, 0f, 12f, 0f), rgb(0xF0F1F3), borders, rgb(0x1B1D21))
                quad(Rect(190f, 10f, 120f, 40f), Corners.all(4f), linearGradient(30f, rgb(0x7C3AED), rgba(0xDB277740)))
                shadow(Rect(20f, 80f, 60f, 60f), Corners.all(8f), BoxShadow(rgba(0, 0, 0, 0.4f), 0f, 4f, 12f, 0f))
                quad(Rect(20f, 80f, 60f, 60f), Corners.all(8f), rgb(0xFFFFFF))
                pushClip(Rect(100f, 80f, 120f, 70f), Corners.all(16f))
                quad(Rect(90f, 70f, 200f, 200f), Corners.Zero, rgb(0x0F9D6E))
                text(text.layout("clipped text 😀", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 110f, 100f)
                popClip()
                pushLayer(0.5f)
                quad(Rect(230f, 80f, 80f, 32f), Corners.all(6f), rgb(0x2F6FEB))
                text(text.layout("Layer", TextStyle(fontSize = 14f, color = rgb(0xFFFFFF))), 250f, 88f)
                // A layer in a layer: the inner one is drawn into the outer one's texture.
                pushLayer(0.5f)
                quad(Rect(250f, 120f, 50f, 30f), Corners.all(15f), rgb(0xD63B30))
                popLayer()
                popLayer()
            }
            for (scale in listOf(1f, 1.5f, 2f)) {
                check(with, "primitives-$scale", scene, (320 * scale).toInt(), (160 * scale).toInt(), scale)
            }

            // An underline at a scale of 1: 0.7 pixels, between two rows of pixels.
            val lines = Scene().apply {
                for (i in 0 until 8) quad(Rect(4f, 4f + i * 4.13f, 60f, 0.7f), Corners.Zero, rgb(0x1B1D21))
                quad(Rect(70.4f, 4f, 0.6f, 30f), Corners.Zero, rgb(0x1B1D21))
            }
            check(with, "lines", lines, 80, 40, 1f)
        } finally {
            with.close()
        }
    }

    /**
     * A text's soft shadow comes from the atlas as blurred glyphs, tiles far larger than a glyph's
     * that are uploaded like any other: small text over a wide blur, at one pixel per point and
     * at a phone's 2.6.
     */
    @Test
    fun softTextShadows() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val text = with.text
            val scene = Scene().apply {
                quad(Rect(0f, 0f, 240f, 120f), Corners.Zero, rgb(0x2F6FB8))
                val haze = TextShadow(rgba(0, 0, 0, 0.6f), 0f, 2f, 12f)
                text(text.layout("Tuesday, 22 December", TextStyle(fontSize = 17f, color = rgb(0xFFFFFF), shadow = haze)), 16f, 14f)
                val near = TextShadow(rgba(0, 0, 0, 0.5f), 0f, 1f, 3f)
                text(text.layout("A close shadow 😀", TextStyle(fontSize = 13f, color = rgb(0xFFFFFF), shadow = near)), 16.5f, 52f)
                val glow = TextShadow(rgb(0xFFE080), 0f, 0f, 6f)
                text(text.layout("glow", TextStyle(fontSize = 22f, color = rgb(0x203040), shadow = glow)), 16f, 80f)
            }
            for (scale in listOf(1f, 2.6f)) {
                check(with, "text-shadows-$scale", scene, (240 * scale).toInt(), (120 * scale).toInt(), scale)
            }
        } finally {
            with.close()
        }
    }

    /** Layers that mix with the one around them, which each shader reads back. */
    @Test
    fun blendedLayers() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val scene = Scene().apply {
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
            for (scale in listOf(1f, 1.5f)) {
                check(with, "blended-layers-$scale", scene, (320 * scale).toInt(), (250 * scale).toInt(), scale)
            }
        } finally {
            with.close()
        }
    }

    /**
     * Layers put into the frame turned and at another size: each shader's filter between the
     * layer's pixels, and the clip around the layer, which cuts its picture.
     */
    @Test
    fun turnedLayers() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val text = with.text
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
                // Only smaller, which WebGL left out before it could turn.
                pushLayer(0.7f, 0.5f, 290f, 110f)
                quad(Rect(260f, 80f, 60f, 60f), Corners.all(8f), rgb(0x1B1D21))
                quad(Rect(270f, 90f, 40f, 40f), Corners.all(20f), rgb(0xE0672B))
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
                check(with, "turned-layers-$scale", scene, (320 * scale).toInt(), (160 * scale).toInt(), scale)
            }
        } finally {
            with.close()
        }
    }

    /** More instances than a row of the instance texture holds: WebGL's `at` must find the next rows. */
    @Test
    fun manyInstances() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val scene = Scene().apply {
                // 600 quads are 7,800 texels, almost eight rows; the colours tell them apart.
                for (i in 0 until 600) {
                    val color = rgb(((i * 37 % 256) shl 16) or ((i * 91 % 256) shl 8) or (i * 53 % 256))
                    quad(Rect(4f + (i % 30) * 10f, 4f + (i / 30) * 7f, 8.5f, 5.5f), Corners.all(2f), color)
                }
            }
            check(with, "many", scene, 308, 148, 1f)
        } finally {
            with.close()
        }
    }

    @Test
    fun pathsAndImages() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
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
                // Its shape alone, in one colour and in a faint one.
                picture(photo, Rect(15f, 125f, 30f, 20f), Rect(0f, 0f, 48f, 32f), Corners.all(6f), rgb(0x0F9D6E))
                picture(photo, Rect(250.5f, 110.25f, 60f, 36f), Rect(0f, 0f, 48f, 32f), Corners.Zero, rgba(0xD63B3080))
                // Through a colour matrix, solid and see-through.
                picture(photo, Rect(50f, 125f, 30f, 20f), Rect(0f, 0f, 48f, 32f), Corners.all(6f), ColorMatrix.Sepia)
                picture(photo, Rect(100.5f, 132.25f, 24f, 16f), Rect(0f, 0f, 48f, 32f), Corners.Zero, ColorMatrix.hue(140f).then(ColorMatrix.contrast(0.4f)))
                pushClip(Rect(80f, 70f, 90f, 60f), Corners.all(10f))
                picture(photo, Rect(70f, 60f, 110f, 80f), Rect(0f, 0f, 48f, 32f), Corners.Zero)
                popClip()
                pushLayer(0.5f)
                picture(photo, Rect(190f, 100f, 48f, 32f), Rect(0f, 0f, 48f, 32f), Corners.all(4f))
                vector(star, 250f, 100f, 1f, 1f, rgb(0x0F9D6E), null, 0f)
                popLayer()
            }
            for (scale in listOf(1f, 1.5f, 2f)) {
                check(with, "paths-images-$scale", scene, (320 * scale).toInt(), (150 * scale).toInt(), scale)
            }
        } finally {
            with.close()
        }
    }

    /** A fan sharing edges, colours blended across, a rounded clip and a layer. */
    @Test
    fun triangles() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val fan = FloatArray(6 * 8)
            val colours = IntArray(3 * 8)
            for (t in 0 until 8) {
                val a0 = (t * 45.0) * PI / 180.0
                val a1 = ((t + 1) * 45.0) * PI / 180.0
                fan[6 * t] = 0f; fan[6 * t + 1] = 0f
                fan[6 * t + 2] = (40.0 * cos(a0)).toFloat(); fan[6 * t + 3] = (40.0 * sin(a0)).toFloat()
                fan[6 * t + 4] = (40.0 * cos(a1)).toFloat(); fan[6 * t + 5] = (40.0 * sin(a1)).toFloat()
                colours[3 * t] = rgb(0xFFFFFF).argb
                colours[3 * t + 1] = rgb(if (t % 2 == 0) 0xD63B30 else 0x2F6FEB).argb
                colours[3 * t + 2] = rgb(if (t % 2 == 0) 0x2F6FEB else 0xD63B30).argb
            }
            val pair = floatArrayOf(0f, 0f, 60.3f, 0.4f, 0.2f, 40.7f, 60.3f, 0.4f, 60.1f, 40.9f, 0.2f, 40.7f)
            val faded = intArrayOf(
                rgba(0x0F9D6EFF).argb, rgba(0x0F9D6E80).argb, rgba(0x0F9D6E20).argb,
                rgba(0x0F9D6E80).argb, rgba(0x1B1D21FF).argb, rgba(0x0F9D6E20).argb,
            )
            val scene = Scene().apply {
                triangles(fan, colours, 8, 55.5f, 50.25f)
                pushClip(Rect(110f, 10f, 70f, 70f), Corners.all(18f))
                triangles(fan, colours, 8, 145f, 45f)
                popClip()
                triangles(pair, faded, 2, 195.3f, 15.6f)
                pushLayer(0.5f)
                triangles(pair, faded, 2, 240f, 40f)
                triangles(fan, colours, 4, 270f, 60f)
                popLayer()
            }
            for (scale in listOf(1f, 1.5f, 2f)) {
                val width = (320 * scale).toInt()
                val height = (110 * scale).toInt()
                check(with, "triangles-$scale", scene, width, height, scale, edgePixels = width * height / 4000)
            }
        } finally {
            with.close()
        }
    }

    /**
     * Triangles with depths (K16): two that cut through each other meet where they cross, in
     * a rounded clip and in a layer over a box, with WebGPU and with WebGL 2.
     */
    @Test
    fun depthTriangles() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            // A red triangle leaning back to the right, a blue one leaning back to the left.
            val crossing = floatArrayOf(0f, 0f, 80f, 10f, 0f, 60f, 80f, 0f, 80f, 60f, 0f, 30f)
            val colours = intArrayOf(
                rgb(0xD63B30).argb, rgb(0xE0672B).argb, rgb(0xD63B30).argb,
                rgb(0x2F6FEB).argb, rgb(0x2F6FEB).argb, rgb(0x0F9D6E).argb,
            )
            val depths = floatArrayOf(0.1f, 0.9f, 0.1f, 0.1f, 0.1f, 0.9f)
            val scene = Scene().apply {
                triangles(crossing, colours, 2, 10.3f, 10.6f, depths)
                pushClip(Rect(100f, 10f, 70f, 60f), Corners.all(16f))
                triangles(crossing, colours, 2, 100f, 10f, depths)
                popClip()
                pushLayer(0.6f)
                quad(Rect(190f, 20f, 60f, 40f), Corners.all(6f), rgb(0x1B1D21))
                triangles(crossing, colours, 2, 200f, 15f, depths)
                popLayer()
            }
            for (scale in listOf(1f, 1.5f, 2f)) {
                val width = (290 * scale).toInt()
                val height = (80 * scale).toInt()
                check(with, "depth-triangles-$scale", scene, width, height, scale, edgePixels = width * height / 4000)
            }
        } finally {
            with.close()
        }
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
    fun picturesOnTrianglesAsTheCpuDrawsThem() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val scene = picturesOnTriangles()
            for (scale in listOf(1f, 1.5f, 2f)) {
                val width = (290 * scale).toInt()
                val height = (165 * scale).toInt()
                // SwiftShader places a corner less finely than the CPU, which also moves the place
                // in the picture: enough to look at the next pixel of it at the edge of a field.
                check(with, "pictures-on-triangles-$scale", scene, width, height, scale, edgePixels = width * height / 300)
            }
        } finally {
            with.close()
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
    fun finishesOnTrianglesAsTheCpuDrawsThem() = runTest(timeout = 5.minutes) {
        val with = renderers()
        try {
            val scene = finishesOnTriangles()
            for (scale in listOf(1f, 1.5f, 2f)) {
                val width = (290 * scale).toInt()
                val height = (150 * scale).toInt()
                check(with, "finishes-on-triangles-$scale", scene, width, height, scale, edgePixels = width * height / 300)
            }
        } finally {
            with.close()
        }
    }

    /**
     * A checkerboard of eight pixels, its right quarter half transparent, or with [clear] every
     * other field gone: RGBA, premultiplied.
     */
    private fun checkerboard(width: Int, height: Int, clear: Boolean = false): Image {
        val bytes = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val alpha = if (clear) { if ((x / 8 + y / 8) % 2 == 0) 0xFF else 0 } else if (x >= width * 3 / 4) 0x80 else 0xFF
                val color = if ((x / 8 + y / 8) % 2 == 0) 0x2F6FEB else 0xE0672B
                val at = (y * width + x) * 4
                bytes[at] = (((color shr 16) and 0xFF) * alpha / 255).toByte()
                bytes[at + 1] = (((color shr 8) and 0xFF) * alpha / 255).toByte()
                bytes[at + 2] = ((color and 0xFF) * alpha / 255).toByte()
                bytes[at + 3] = alpha.toByte()
            }
        }
        return Image(width, height, bytes)
    }
}
