package dev.kpui.gpu

import dev.kpui.BlendMode
import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.ColorMatrix
import dev.kpui.Corners
import dev.kpui.Finish
import dev.kpui.FontId
import dev.kpui.GlyphRun
import dev.kpui.Image
import dev.kpui.Path
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.TextShadow
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import dev.kpui.rgb
import dev.kpui.rgba
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Every glyph is a block of 4 by 6 pixels standing on the baseline; glyph 0 has no pixels. */
internal class BlockRasterizer : GlyphRasterizer {
    val requests = ArrayList<String>()

    override fun rasterize(
        font: FontId,
        glyph: Int,
        size: Float,
        subpixelX: Float,
        luminance: Int,
        into: GlyphBitmap,
    ): Boolean {
        requests.add("$glyph@$subpixelX/$luminance")
        if (glyph == 0) return false
        into.reset(4, 6, color = false)
        into.left = 0
        into.top = -6
        into.pixels.fill(0xFF.toByte(), 0, 24)
        return true
    }
}

/** Every path mask is a block of 8 by 8 pixels; it counts what it is asked for. */
internal class BlockPathRasterizer : PathRasterizer {
    var requests = 0

    override fun rasterize(
        path: Path,
        scaleX: Float,
        scaleY: Float,
        subpixelX: Float,
        subpixelY: Float,
        stroke: Boolean,
        strokeWidth: Float,
        into: GlyphBitmap,
    ): Boolean {
        requests++
        into.reset(8, 8, color = false)
        into.left = 0
        into.top = 0
        into.pixels.fill(0xFF.toByte(), 0, 64)
        return true
    }
}

class BatchingTest {
    private val rasterizer = BlockRasterizer()
    private val paths = BlockPathRasterizer()
    private val atlas = GlyphAtlas(rasterizer, pageSize = 256, paths = paths)
    private val photo = Image(4, 4, "photo")
    private val icon = Image(2, 2, "icon")
    private val images = ImageStore { ByteArray(it.width * it.height * 4) }
    private val batcher = SceneBatcher(atlas, images)
    private val frame = GpuFrame()
    private val black = Color.Black

    /** A run of [count] glyphs 5 pixels apart, at 10 pixels. */
    private fun run(count: Int, firstGlyph: Int = 1) = GlyphRun(
        "x".repeat(count), 0, count, FontId(0), 10f, 0,
        glyphs = IntArray(count) { firstGlyph + it },
        positions = FloatArray(2 * count) { if (it % 2 == 0) (it / 2) * 5f else 0f },
        clusters = IntArray(count) { it },
        advance = count * 5f,
    )

    private fun batch(scale: Float = 1f, build: Scene.() -> Unit) {
        batcher.batch(Scene().apply(build), scale, 400, 300, frame)
    }

    /**
     * The commands as letters: Q, S, G, I, T (triangles), D (triangles with depths), P (triangles
     * with a picture), E (those with depths), L and M (the same, lit at each pixel), H (holes) with their instance counts, [ and ] for layers; a +
     * before one that goes on with the depth buffer of the one before.
     */
    private fun commands(): String = (0 until frame.commandCount).joinToString(" ") {
        val kind = frame.kind(it)
        (if (frame.sharesDepth(it)) "+" else "") + listOf("Q", "S", "G", "I", "[", "]", "T", "D", "P", "E", "L", "M", "H")[kind] + (if (GpuFrame.isDraw(kind)) "${frame.count(it)}" else "")
    }

    @Test
    fun boxesAndLabelsThatDoNotOverlapBecomeOneDrawCallEach() {
        // Three buttons, each a box with a label on it: box, text, box, text, box, text.
        batch {
            for (i in 0 until 3) {
                quad(Rect(10f + i * 100f, 10f, 80f, 30f), Corners.all(4f), rgb(0x2F6FEB))
                glyphs(run(4), 20f + i * 100f, 30f, black)
            }
        }
        assertEquals("Q3 G12", commands())
        assertEquals(2, frame.drawCalls)
        // The boxes are in the order they were drawn in.
        assertEquals(listOf(10f, 110f, 210f), (0 until 3).map { frame.quads.data[it * QuadInstance.SIZE] })
    }

    @Test
    fun whatIsDrawnOverSomethingStaysAfterIt() {
        batch {
            quad(Rect(0f, 0f, 100f, 50f), Corners.Zero, rgb(0xFFFFFF))
            glyphs(run(4), 10f, 30f, black)
            // A box over the text: it may not join the first box, which is under the text.
            quad(Rect(5f, 20f, 40f, 20f), Corners.Zero, rgb(0xFF0000))
            // Text far away from all of it joins the first text.
            glyphs(run(2), 300f, 200f, black)
        }
        assertEquals("Q1 G6 Q1", commands())
    }

    @Test
    fun aViewBehindThePictureLeavesAHoleInWhatIsUnderIt() {
        val build: Scene.() -> Unit = {
            quad(Rect(0f, 0f, 200f, 200f), Corners.Zero, rgb(0x2F6FEB))
            pushClip(Rect(0f, 0f, 200f, 60f), Corners.Zero)
            platformView("video", Rect(20f, 20f, 100f, 80f))
            popClip()
            platformView("elsewhere", Rect(20f, 120f, 100f, 40f))
            // Its controls: not joined to the box under the hole.
            quad(Rect(30f, 40f, 20f, 10f), Corners.Zero, rgb(0xFF0000))
            // Of a layer nothing is on the canvas yet.
            pushLayer(0.5f)
            platformView("video", Rect(0f, 0f, 50f, 50f))
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            quad(Rect(10f, 10f, 5f, 5f), Corners.Zero, rgb(0xFFFFFF))
            popLayer()
        }
        batch(build = build)
        assertEquals("Q2 [ Q2 ]", commands(), "without a host that shows views behind it")

        batcher.isBehind = { it == "video" }
        batch(build = build)
        assertEquals("Q1 H1 Q1 [ Q2 ]", commands())

        val pixels = IntArray(400 * 300) { 0xFFFFFFFF.toInt() }
        CpuRenderer(atlas, images).render(frame, pixels)
        fun at(x: Int, y: Int) = pixels[y * 400 + x]
        assertEquals(0, at(80, 30), "see-through")
        assertEquals(0xFF2F6FEB.toInt(), at(80, 70), "but not beyond the clip")
        assertEquals(0xFF2F6FEB.toInt(), at(80, 130))
        assertEquals(0xFFFF0000.toInt(), at(40, 45), "what is painted later shows over it")
    }

    @Test
    fun shadowsReachAsFarAsTheirBlur() {
        batch {
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFFFFFF))
            // 30 pixels to the right, but its blur of 20 (three times a sigma of 10) reaches back.
            shadow(Rect(80f, 0f, 50f, 50f), Corners.Zero, BoxShadow(black, blur = 20f))
            quad(Rect(80f, 0f, 50f, 50f), Corners.Zero, rgb(0xFFFFFF))
            // Further away, the next box may join the first one.
            quad(Rect(300f, 200f, 50f, 50f), Corners.Zero, rgb(0xFFFFFF))
        }
        assertEquals("Q1 S1 Q2", commands())
        assertEquals(10f, frame.shadows.data[ShadowInstance.SIGMA])
    }

    @Test
    fun clipsTravelWithTheInstancesAndCutOffWhatIsOutside() {
        batch {
            pushClip(Rect(10f, 10f, 100f, 100f), Corners.all(10f))
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            // Entirely outside the clip: left out.
            quad(Rect(200f, 0f, 50f, 50f), Corners.Zero, rgb(0x00FF00))
            // A list inside the rounded box: its corners are not the box's, so they are square.
            pushClip(Rect(20f, 20f, 50f, 50f))
            quad(Rect(20f, 20f, 80f, 80f), Corners.Zero, rgb(0x0000FF))
            popClip()
            // A clip as large as the box keeps the box's corners where they meet.
            pushClip(Rect(10f, 10f, 100f, 50f))
            quad(Rect(10f, 10f, 100f, 100f), Corners.Zero, rgb(0x0000FF))
            popClip()
            popClip()
            quad(Rect(300f, 0f, 50f, 50f), Corners.Zero, rgb(0x00FF00))
        }
        assertEquals(4, frame.quads.count)
        fun clip(i: Int) = (0 until 8).map { frame.quads.data[i * QuadInstance.SIZE + QuadInstance.CLIP_RECT + it] }
        assertEquals(listOf(10f, 10f, 110f, 110f, 10f, 10f, 10f, 10f), clip(0))
        assertEquals(listOf(20f, 20f, 70f, 70f, 0f, 0f, 0f, 0f), clip(1))
        assertEquals(listOf(10f, 10f, 110f, 60f, 10f, 10f, 0f, 0f), clip(2))
        // Outside all clips: a clip that reaches beyond any window.
        assertTrue(clip(3)[0] < -1e8f && clip(3)[2] > 1e8f)
        // Clips do not end a batch.
        assertEquals("Q4", commands())
    }

    @Test
    fun aLayerIsLeftOutWhenNothingInItOverlaps() {
        batch {
            pushLayer(0.5f)
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            quad(Rect(60f, 0f, 50f, 50f), Corners.Zero, rgb(0x00FF00))
            popLayer()
        }
        assertEquals("Q2", commands())
        for (i in 0 until 2) assertEquals(0.5f, frame.quads.data[i * QuadInstance.SIZE + QuadInstance.STOP_COLORS + 3])
    }

    @Test
    fun aLayerWhoseContentOverlapsIsDrawnAsOne() {
        batch {
            quad(Rect(0f, 0f, 200f, 200f), Corners.Zero, rgb(0xFFFFFF))
            pushLayer(0.4f)
            quad(Rect(10f, 10f, 80f, 30f), Corners.all(4f), rgb(0x2F6FEB))
            glyphs(run(4), 20f, 30f, black)
            popLayer()
            // After the layer, nothing joins what is inside it, nor what is before it.
            quad(Rect(150f, 150f, 20f, 20f), Corners.Zero, rgb(0x00FF00))
        }
        assertEquals("Q1 [ Q1 G4 ] Q1", commands())
        assertEquals(0.4f, frame.opacity(1))
        // Inside a layer that is drawn as one, the instances keep their own opacity.
        assertEquals(1f, frame.quads.data[QuadInstance.SIZE + QuadInstance.STOP_COLORS + 3])
    }

    @Test
    fun aLayerWithALayerInsideIsKept() {
        batch {
            pushLayer(0.5f)
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            pushLayer(0.5f)
            quad(Rect(100f, 0f, 50f, 50f), Corners.Zero, rgb(0x00FF00))
            glyphs(run(2), 110f, 30f, black)
            popLayer()
            popLayer()
        }
        assertEquals("[ Q1 [ Q1 G2 ] ]", commands())
    }

    @Test
    fun aGrowingLayerIsKeptAndCarriesItsScaleAndOriginInDevicePixels() {
        batch(scale = 2f) {
            // Nothing inside overlaps, which would leave a plain layer out: one that grows stays.
            pushLayer(0.5f, 0.96f, 30f, 24f)
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            popLayer()
        }
        assertEquals("[ Q1 ]", commands())
        assertEquals(0.5f, frame.opacity(0))
        assertEquals(0.96f, frame.layerScale(0))
        assertEquals(60f, frame.layerOriginX(0))
        assertEquals(48f, frame.layerOriginY(0))
        // The quad inside keeps its own opacity; the layer brings it.
        assertEquals(1f, frame.quads.data[QuadInstance.STOP_COLORS + 3])
    }

    @Test
    fun aLayerThatMixesIsKeptWithTheOneAroundIt() {
        batch {
            pushLayer(1f)
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            pushLayer(0.5f, BlendMode.Multiply)
            quad(Rect(100f, 0f, 50f, 50f), Corners.Zero, rgb(0x00FF00))
            popLayer()
            popLayer()
            // With nothing around it that could be read back it is a plain layer.
            pushLayer(1f, BlendMode.Screen)
            quad(Rect(0f, 100f, 50f, 50f), Corners.Zero, rgb(0x0000FF))
            popLayer()
        }
        assertEquals("[ Q1 [ Q1 ] ] Q1", commands())
        assertEquals(BlendMode.Normal, frame.layerBlend(0))
        assertEquals(BlendMode.Multiply, frame.layerBlend(2))
        val layer = FloatArray(GpuFrame.LAYER_FLOATS)
        frame.layerInstance(2, layer, 0)
        assertEquals(0.5f, layer[0])
        assertEquals(BlendMode.Multiply.ordinal.toFloat(), layer[GpuFrame.LAYER_BLEND])
    }

    @Test
    fun aTurnedLayerIsKeptAndTakesTheClipAroundItWhileWhatIsInsideStartsWithoutOne() {
        batch(scale = 2f) {
            pushClip(Rect(10f, 10f, 100f, 60f), Corners.all(4f))
            // Nothing inside overlaps, which would leave a plain layer out: a turned one stays.
            pushLayer(1f, 1f, 30f, 24f, 90f)
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            pushClip(Rect(70f, 20f, 10f, 10f))
            quad(Rect(60f, 0f, 50f, 50f), Corners.Zero, rgb(0x00FF00))
            popClip()
            popLayer()
            quad(Rect(0f, 0f, 200f, 200f), Corners.Zero, rgb(0x0000FF))
        }
        assertEquals("[ Q2 ] Q1", commands())
        assertEquals(90f, frame.layerRotation(0))
        val layer = FloatArray(GpuFrame.LAYER_FLOATS)
        frame.layerInstance(0, layer, 0)
        // Opacity, scale and the point it turns around; a quarter turn is exactly (0, 1).
        assertEquals(listOf(1f, 1f, 60f, 48f, 0f, 1f), layer.take(6))
        // The clip that was around the layer cuts its picture, upright, with its corners.
        assertEquals(listOf(20f, 20f, 220f, 140f), layer.slice(8 until 12))
        assertEquals(listOf(8f, 8f, 8f, 8f), layer.slice(12 until 16))
        fun clip(i: Int) = (0 until 4).map { frame.quads.data[i * QuadInstance.SIZE + QuadInstance.CLIP_RECT + it] }
        // Inside, the clip around does not cut: it would do so before the turn.
        assertTrue(clip(0)[0] < -1e8f && clip(0)[2] > 1e8f)
        // A clip of the layer's own is as it was written, and turns with the picture.
        assertEquals(listOf(140f, 40f, 160f, 60f), clip(1))
        // After the layer, the clip around it is back.
        assertEquals(listOf(20f, 20f, 220f, 140f), clip(2))
    }

    @Test
    fun aLayerThatIsNotTurnedHasNoClipOfItsOwn() {
        batch {
            pushClip(Rect(10f, 10f, 100f, 60f))
            pushLayer(0.5f, 0.9f, 30f, 24f)
            quad(Rect(0f, 0f, 50f, 50f), Corners.Zero, rgb(0xFF0000))
            popLayer()
            popClip()
        }
        val layer = FloatArray(GpuFrame.LAYER_FLOATS)
        frame.layerInstance(0, layer, 0)
        assertEquals(listOf(0.5f, 0.9f, 30f, 24f, 1f, 0f), layer.take(6))
        assertTrue(layer[8] < -1e8f && layer[10] > 1e8f)
        // The quad inside is cut itself, as before.
        assertEquals(10f, frame.quads.data[QuadInstance.CLIP_RECT])
    }

    @Test
    fun coordinatesAreInDevicePixels() {
        batch(scale = 2f) {
            quad(Rect(10f, 20f, 30f, 40f), Corners.all(5f), rgb(0xFF0000))
            shadow(Rect(10f, 20f, 30f, 40f), Corners.Zero, BoxShadow(black, blur = 4f, spread = 1f))
        }
        val q = frame.quads.data
        assertEquals(listOf(20f, 40f, 60f, 80f, 10f), (0 until 5).map { q[it] })
        val s = frame.shadows.data
        assertEquals(listOf(18f, 38f, 64f, 84f), (0 until 4).map { s[it] })
        assertEquals(4f, s[ShadowInstance.SIGMA])
    }

    @Test
    fun glyphsArePlacedOnQuartersOfAPixel() {
        // At 10.3 a glyph is drawn as at 10.25: pixel 10 and a quarter; at 10.4 as at 10.5.
        batch { glyphs(run(1), 10.3f, 30.2f, black) }
        batch { glyphs(run(1), 10.4f, 30.6f, black) }
        assertEquals(listOf("1@0.25/0", "1@0.5/0"), rasterizer.requests)
        // The tile stands on the baseline at pixel row 31.
        assertEquals(10f, frame.glyphs.data[0])
        assertEquals(25f, frame.glyphs.data[1])
        // Drawn once, then taken from the atlas.
        batch { glyphs(run(1), 10.3f, 30.2f, black) }
        assertEquals(2, rasterizer.requests.size)
    }

    @Test
    fun aSoftTextShadowIsOneBlurredTilePerGlyph() {
        val shade = Color(0x80000000.toInt())
        batch(scale = 2f) { glyphShadow(run(3), 10f, 30f, TextShadow(shade, 1f, 2f, 3f)) }
        assertEquals("G3", commands(), "three instances, not copies of each glyph")
        // 3 points are 6 pixels of blur, a Gaussian of 3, which three averages spread over 7
        // pixels: the block of 4 by 6 on the baseline at (22, 64) becomes 18 by 20 from (15, 51).
        val d = frame.glyphs.data
        assertEquals(listOf(15f, 51f, 18f, 20f), listOf(d[0], d[1], d[2], d[3]))
        assertEquals(15f + 10f, d[GlyphInstance.SIZE], "the next glyph, five points on")
        assertEquals(listOf("1@0.0/0", "2@0.0/0", "3@0.0/0"), rasterizer.requests)

        // Without a blur worth the name it is the glyphs themselves, moved.
        batch { glyphShadow(run(1), 10f, 30f, TextShadow(shade, 1f, 2f, 0.4f)) }
        assertEquals(listOf(11f, 26f, 4f, 6f), listOf(d[0], d[1], d[2], d[3]))
        // Out of the frame nothing is blurred at all.
        val before = rasterizer.requests.size
        batch { glyphShadow(run(2, firstGlyph = 7), 900f, 30f, TextShadow(shade, 0f, 0f, 3f)) }
        assertEquals(0, frame.glyphs.count)
        assertEquals(before, rasterizer.requests.size)
        // A blur too wide for a tile falls back on copies of the sharp glyph: 17 of them.
        batch { glyphShadow(run(1), 200f, 150f, TextShadow(shade, 0f, 0f, 140f)) }
        assertEquals(17, frame.glyphs.count)
    }

    @Test
    fun aGlyphWithoutPixelsDrawsNothing() {
        batch { glyphs(run(3, firstGlyph = 0), 10f, 30f, black) }
        // Glyph 0 (a space) is asked for once and remembered as empty; 1 and 2 are drawn.
        assertEquals(2, frame.glyphs.count)
        batch { glyphs(run(3, firstGlyph = 0), 10f, 30f, black) }
        assertEquals(3, rasterizer.requests.size)
    }

    @Test
    fun picturesOfOneImageShareADrawCall() {
        batch {
            picture(photo, Rect(10f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero)
            picture(icon, Rect(60f, 10f, 20f, 20f), Rect(0f, 0f, 2f, 2f), Corners.Zero)
            picture(photo, Rect(90f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.all(4f))
        }
        assertEquals("I2 I1", commands())
        assertEquals(images.id(photo), frame.texture(0))
        assertEquals(images.id(icon), frame.texture(1))
        // In device pixels, with the source in texels as it was given.
        batch(scale = 2f) { picture(photo, Rect(10f, 10f, 40f, 40f), Rect(1f, 1f, 2f, 2f), Corners.all(4f)) }
        val d = frame.images.data
        assertEquals(listOf(20f, 20f, 80f, 80f, 1f, 1f, 2f, 2f, 8f), (0..8).map { d[it] })
        assertEquals(1f, d[ImageInstance.OPACITY])
        assertEquals(-1f, d[ImageInstance.TINT], "in its own colours")
        // The same image in one colour is no draw call of its own.
        batch {
            picture(photo, Rect(10f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero)
            picture(photo, Rect(60f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero, rgba(0xFF000080))
        }
        assertEquals("I2", commands())
        val at = ImageInstance.SIZE
        assertEquals(listOf(128 / 255f, 1f, 0f, 0f), (ImageInstance.OPACITY..ImageInstance.TINT + 2).map { d[at + it] })
        // Nor is it with its colours changed: the matrix is in the instance, what it adds behind its rows.
        batch {
            picture(photo, Rect(10f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero, ColorMatrix(FloatArray(20) { it.toFloat() }))
            picture(photo, Rect(60f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero)
        }
        assertEquals("I2", commands())
        val filter = frame.images.data
        assertEquals(-2f, filter[ImageInstance.TINT])
        assertEquals(
            listOf(0f, 1f, 2f, 3f, 5f, 6f, 7f, 8f, 10f, 11f, 12f, 13f, 15f, 16f, 17f, 18f, 4f, 9f, 14f, 19f),
            (0 until 20).map { filter[ImageInstance.FILTER + it] },
        )
        assertEquals(listOf(-1f, 0f), listOf(ImageInstance.TINT, ImageInstance.FILTER + 19).map { filter[at + it] })
    }

    @Test
    fun picturesTakeTheOpacityOfALayerAroundThem() {
        batch {
            pushLayer(0.5f)
            picture(photo, Rect(10f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero)
            popLayer()
        }
        assertEquals("I1", commands())
        assertEquals(0.5f, frame.images.data[ImageInstance.OPACITY])
        // Over a box inside the layer, the picture needs the layer.
        batch {
            pushLayer(0.5f)
            quad(Rect(0f, 0f, 60f, 60f), Corners.Zero, black)
            picture(photo, Rect(10f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero)
            popLayer()
        }
        assertEquals("[ Q1 I1 ]", commands())
    }

    @Test
    fun withoutPixelsAPictureIsSkipped() {
        SceneBatcher(atlas).batch(
            Scene().apply { picture(photo, Rect(10f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero) },
            1f, 400, 300, frame,
        )
        assertEquals(0, frame.commandCount)
        assertEquals(1, frame.skipped)
    }

    @Test
    fun pathMasksAreKeptUntilThePathChanges() {
        val check = Path().moveTo(0f, 4f).lineTo(3f, 7f).lineTo(8f, 0f)
        batch { vector(check, 10f, 10f, 1f, 1f, null, black, 2f) }
        assertEquals("G1", commands())
        assertEquals(1, paths.requests)
        // The same path at the same place and size: the mask is in the atlas already.
        batch { vector(check, 10f, 10f, 1f, 1f, null, black, 2f) }
        assertEquals(1, paths.requests)
        // Another quarter of a pixel, another size, a fill: each a mask of its own.
        batch {
            vector(check, 10.25f, 10f, 1f, 1f, null, black, 2f)
            vector(check, 10f, 40f, 2f, 2f, null, black, 2f)
            vector(check, 10f, 80f, 1f, 1f, black, null, 0f)
        }
        assertEquals(4, paths.requests)
        // A path that changed is drawn anew, though it is the same object.
        check.lineTo(8f, 8f)
        batch { vector(check, 10f, 10f, 1f, 1f, null, black, 2f) }
        assertEquals(5, paths.requests)
    }

    @Test
    fun withoutAPathRasterizerPathsAreSkipped() {
        SceneBatcher(GlyphAtlas(rasterizer, pageSize = 256)).batch(
            Scene().apply { vector(Path().moveTo(0f, 0f).lineTo(8f, 8f), 10f, 10f, 1f, 1f, null, black, 1f) },
            1f, 400, 300, frame,
        )
        assertEquals(0, frame.commandCount)
        assertEquals(1, frame.skipped)
    }

    @Test
    fun whatIsOutsideTheFrameIsNotDrawnIntoTheAtlas() {
        // Runs, paths and pictures far below the frame and beside a clip, as in a long list.
        batch {
            for (i in 0 until 50) glyphs(run(4, firstGlyph = 1 + i * 4), 10f, 1000f + i * 20f, black)
            vector(Path().moveTo(0f, 0f).lineTo(8f, 8f), 10f, 2000f, 1f, 1f, null, black, 2f)
            pushClip(Rect(0f, 0f, 100f, 100f), Corners.Zero)
            glyphs(run(4, firstGlyph = 300), 200f, 50f, black)
            picture(photo, Rect(200f, 10f, 40f, 40f), Rect(0f, 0f, 4f, 4f), Corners.Zero)
            popClip()
        }
        assertEquals(0, frame.commandCount)
        assertEquals(0, rasterizer.requests.size)
        assertEquals(0, paths.requests)
        assertEquals(0, images.count)
        // A run that reaches into the frame from just below its edge is drawn.
        batch { glyphs(run(2), 10f, 302f, black) }
        assertEquals(2, rasterizer.requests.size)
    }

    @Test
    fun triangleOperationsWithDepthsEachGetADrawCallAndDepthBufferOfTheirOwn() {
        // Two triangles that cross: the red one leans back to the right, the blue one to the left.
        val crossing = floatArrayOf(0f, 0f, 80f, 10f, 0f, 60f, 80f, 0f, 80f, 60f, 0f, 30f)
        val red = rgb(0xD63B30).argb
        val blue = rgb(0x2F6FEB).argb
        val colours = intArrayOf(red, red, red, blue, blue, blue)
        val depths = floatArrayOf(0.1f, 0.9f, 0.1f, 0.1f, 0.1f, 0.9f)
        batch {
            triangles(crossing, colours, 2, 10f, 10f, depths)
            // Beside the first, still a draw call of its own; without depths, it joins the plain ones.
            triangles(crossing, colours, 2, 200f, 10f, depths)
            triangles(crossing, colours, 2, 10f, 100f)
            triangles(crossing, colours, 2, 200f, 100f)
        }
        assertEquals("D2 D2 T4", commands())
        assertEquals(0.9f, frame.triangles.data[TriangleInstance.DEPTHS + 1])

        // On the CPU, each shows where it is nearer: the red at the left, the blue at the right.
        val pixels = IntArray(400 * 300)
        CpuRenderer(atlas, images).render(frame, pixels)
        fun at(x: Int, y: Int) = pixels[y * 400 + x] and 0xFFFFFF
        assertEquals(red and 0xFFFFFF, at(10 + 20, 10 + 30))
        assertEquals(blue and 0xFFFFFF, at(10 + 60, 10 + 30))
        // Without depths the later one covers the earlier one wherever they overlap.
        assertEquals(blue and 0xFFFFFF, at(10 + 20, 100 + 30))
    }

    // A right triangle [size] wide at ([x], [y]), as six numbers.
    private fun corner(x: Float, y: Float, size: Float = 20f) = floatArrayOf(x, y, x + size, y, x, y + size)

    private fun carrying(vararg pictures: TrianglePicture?): TrianglePictures = TrianglePictures(pictures.size).also {
        for ((t, picture) in pictures.withIndex()) {
            it.pictures[t] = picture
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f).copyInto(it.places, 6 * t)
            for (corner in 0 until 3) it.light[3 * t + corner] = -1
        }
    }

    @Test
    fun trianglesOfOneOperationShareTheirDepthBufferAcrossPictures() {
        val a = TrianglePicture(Image(4, 4, "a"))
        val b = TrianglePicture(Image(4, 4, "b"))
        val apart = corner(0f, 0f) + corner(40f, 0f) + corner(80f, 0f) + corner(120f, 0f)
        val colours = IntArray(12) { -1 }
        val depths = FloatArray(12) { 0.5f }
        batch {
            // Apart from each other, each joins those with its picture; nothing joins across operations.
            triangles(apart, colours, 4, 10f, 10f, depths, carrying(a, null, a, null))
            triangles(apart, colours, 4, 10f, 50f, depths, carrying(a, b, null, b))
            triangles(apart, colours, 4, 10f, 90f, null, carrying(a, null, a, b))
        }
        assertEquals("E2 +D2 E1 +E2 +D1 P2 T1 P1", commands())
        assertEquals(listOf(true, false, true, true, false, true, false, true), (0 until 8).map { frame.drawsImage(it) })
    }

    @Test
    fun picturesThatTakeTurnsOverEachOtherDoNotTakeADrawCallEach() {
        val a = TrianglePicture(Image(4, 4, "a"))
        val b = TrianglePicture(Image(4, 4, "b"))
        val count = 100
        val pile = FloatArray(6 * count) { corner(0f, 0f, 50f)[it % 6] }
        val depths = FloatArray(3 * count) { 1f - (it / 3) / 100f }
        val pictures = carrying(*Array(count) { if (it % 2 == 0) a else b })
        // The store's pixels are clear: with those the order holds. Its own are opaque.
        batch { triangles(pile, IntArray(3 * count) { -1 }, count, 0f, 0f, depths, pictures) }
        assertEquals(count, frame.drawCalls)
        val solid = ImageStore { ByteArray(it.width * it.height * 4) { -1 } }
        val scene = Scene().apply { triangles(pile, IntArray(3 * count) { -1 }, count, 0f, 0f, depths, pictures) }
        SceneBatcher(atlas, solid).batch(scene, 1f, 400, 300, frame)
        assertEquals(8, frame.drawCalls)
        assertEquals(count, (0 until frame.commandCount).sumOf { frame.count(it) })
    }

    @Test
    fun aPictureIsKeptHalvedAgainAndAgain() {
        // Black and white columns, whose halves are all the same grey.
        val store = ImageStore { image -> ByteArray(image.width * image.height * 4) { if (it % 4 == 3 || (it / 4) % 2 == 0) -1 else 0 } }
        val sizes = store.sizes(Image(8, 4, "columns"))!!
        assertEquals(
            listOf(listOf(0, 0, 8, 4), listOf(0, 4, 4, 2), listOf(4, 4, 2, 1), listOf(6, 4, 1, 1)),
            (0 until sizes.count).map { size -> (0 until 4).map { sizes.part(size, it) } },
        )
        assertEquals(8, store.width(sizes.id))
        assertEquals(6, store.height(sizes.id))
        assertTrue(sizes.opaque)
        val pixels = store.pixels(sizes.id)
        for (x in 0 until 7) assertEquals(128, pixels[4 * (4 * 8 + x)].toInt() and 0xFF, "column $x")
        assertEquals(255, pixels[0].toInt() and 0xFF)
        assertEquals(0, pixels[4].toInt() and 0xFF)
        // Upright, they stand beside it; one too large begins at half its size.
        val tall = store.sizes(Image(3, 9, "tall"))!!
        assertEquals(listOf(4, 9), listOf(store.width(tall.id), store.height(tall.id)))
        val small = ImageStore(maxSize = 64) { ByteArray(it.width * it.height * 4) }
        val large = small.sizes(Image(100, 50, "large"))!!
        assertEquals(listOf(50, 25), listOf(large.part(0, 2), large.part(0, 3)))
        assertFalse(large.opaque)
    }

    @Test
    fun aTriangleLooksAtTheSizeOfItsPictureThatFitsTheScreen() {
        val picture = TrianglePicture(Image(64, 64, "p"))
        fun width(size: Float, scale: Float = 1f): Float {
            batch(scale) { triangles(corner(0f, 0f, size), IntArray(3) { -1 }, 1, 0f, 0f, null, carrying(picture)) }
            return frame.pictureTriangles.data[PictureTriangleInstance.PART + 2]
        }
        assertEquals(64f, width(200f))
        assertEquals(64f, width(50f))
        assertEquals(32f, width(40f))
        assertEquals(64f, width(40f, scale = 2f))
        assertEquals(16f, width(16f))
        assertEquals(1f, width(0.6f))
    }

    @Test
    fun aLayersOpacityGoesIntoTheLightOnAPicture() {
        val picture = TrianglePicture(Image(4, 4, "p"))
        batch {
            pushLayer(0.5f)
            triangles(corner(0f, 0f), IntArray(3) { -1 }, 1, 0f, 0f, null, carrying(picture))
            popLayer()
        }
        assertEquals("P1", commands())
        assertEquals(0.5f, frame.pictureTriangles.data[TriangleInstance.COLORS + 3])
        // Two over each other need the layer.
        batch {
            pushLayer(0.5f)
            triangles(corner(0f, 0f) + corner(5f, 5f), IntArray(6) { -1 }, 2, 0f, 0f, null, carrying(picture, picture))
            popLayer()
        }
        assertEquals("[ P2 ]", commands())
    }

    /** One triangle for each of [finishes], in the light of a sun whose brightness is [sun]. */
    private fun finished(vararg finishes: Finish?, sun: Float = 1f): TrianglePictures = carrying(*arrayOfNulls(finishes.size)).also {
        it.finish()
        it.finishLight!!.numbers[4] = sun
        for ((t, finish) in finishes.withIndex()) {
            it.finishes[t] = finish
            for (corner in 0 until 3) {
                floatArrayOf(corner.toFloat(), 0f, -2f, 0f, 0f, 1f).copyInto(it.faces, 18 * t + 6 * corner)
                it.tints[3 * t + corner] = rgb(0x336699).argb
            }
        }
    }

    @Test
    fun trianglesWithAFinishAreOneCallWhateverItsNumbersAre() {
        val metal = Finish(metallic = 1f, roughness = 0.2f)
        val glowing = Finish(roughness = 0.7f, glow = rgb(0xFF0000), glowStrength = 2f)
        val xy = corner(0f, 0f) + corner(5f, 5f) + corner(10f, 10f)
        batch { triangles(xy, IntArray(9) { -1 }, 3, 0f, 0f, null, finished(metal, glowing, metal)) }
        assertEquals("L3", commands())
        val d = frame.finishTriangles.data
        val second = FinishTriangleInstance.SIZE
        assertEquals(listOf(1f, 0.2f), listOf(d[FinishTriangleInstance.METALLIC], d[FinishTriangleInstance.ROUGHNESS]))
        assertEquals(listOf(0f, 0.7f, 2f), listOf(second + FinishTriangleInstance.METALLIC, second + FinishTriangleInstance.ROUGHNESS, second + FinishTriangleInstance.GLOW).map { d[it] })
        assertEquals(listOf(5f, 5f, 0.2f, 0.4f, 0.6f, 1f), (0..1).map { d[second + it] } + (0..3).map { d[second + TriangleInstance.COLORS + it] })
        // Those without one, or whose pictures cannot be had, stay what they were.
        batch { triangles(xy, IntArray(9) { -1 }, 3, 0f, 0f, null, finished(metal, null, metal)) }
        assertEquals("L1 T1 L1", commands())
        SceneBatcher(atlas).batch(Scene().apply { triangles(xy, IntArray(9) { -1 }, 3, 0f, 0f, null, finished(metal, metal, metal)) }, 1f, 400, 300, frame)
        assertEquals("T3", commands())
    }

    @Test
    fun theLightsFollowTheTrianglesTheyShineOn() {
        val metal = Finish(metallic = 1f)
        batch {
            triangles(corner(0f, 0f) + corner(50f, 0f), IntArray(6) { -1 }, 2, 0f, 0f, null, finished(metal, metal, sun = 0.25f))
            triangles(corner(100f, 0f), IntArray(3) { -1 }, 1, 0f, 0f, null, finished(metal, sun = 0.75f))
            // Nothing of it shows, and it brings no light.
            triangles(corner(-900f, 0f), IntArray(3) { -1 }, 1, 0f, 0f, null, finished(null, sun = 0.5f))
        }
        assertEquals("L3", commands())
        val d = frame.finishTriangles.data
        assertEquals(5, frame.finishTriangles.count, "three triangles and two lights")
        val suns = (0 until 3).map { d[4 * d[it * FinishTriangleInstance.SIZE + FinishTriangleInstance.LIGHT].toInt() + 4] }
        assertEquals(listOf(0.25f, 0.25f, 0.75f), suns)
    }

    @Test
    fun aFinishWithDepthsSharesTheBufferAndTakesALayersOpacity() {
        val metal = Finish(metallic = 1f)
        val depths = FloatArray(6) { 0.5f }
        batch { triangles(corner(0f, 0f) + corner(5f, 5f), IntArray(6) { -1 }, 2, 0f, 0f, depths, finished(metal, null)) }
        assertEquals("M1 +D1", commands())
        assertTrue(frame.drawsDepth(0) && frame.drawsDepth(1) && frame.drawsImage(0) && !frame.drawsImage(1))
        batch {
            pushLayer(0.5f)
            triangles(corner(0f, 0f), IntArray(3) { -1 }, 1, 0f, 0f, null, finished(metal))
            popLayer()
        }
        assertEquals("L1", commands())
        assertEquals(0.5f, frame.finishTriangles.data[TriangleInstance.COLORS + 3])
        batch {
            pushLayer(0.5f)
            triangles(corner(0f, 0f) + corner(5f, 5f), IntArray(6) { -1 }, 2, 0f, 0f, null, finished(metal, metal))
            popLayer()
        }
        assertEquals("[ L2 ]", commands())
    }

    @Test
    fun thePicturesOfAFinishShareATexture() {
        val asked = ArrayList<String>()
        val store = ImageStore(maxSize = 64) { image ->
            asked.add(image.platformImage as String)
            ByteArray(image.width * image.height * 4) { (image.platformImage as String).length.toByte() }
        }
        val a = Image(16, 16, "a")
        val b = Image(32, 32, "bb")
        val c = Image(8, 4, "ccc")
        val sheet = store.sheet(listOf(a, null, b, c))!!
        assertTrue(store.sheet(listOf(a, null, b, c)) === sheet)
        assertEquals(listOf("a", "bb", "ccc"), asked)
        assertEquals(null, sheet.pictures[1])
        // Each is where its size says, and none lies on another.
        val owners = HashMap<Int, Int>()
        for ((n, value) in listOf(0 to 1, 2 to 2, 3 to 3)) {
            val sizes = sheet.pictures[n]!!
            assertEquals(sheet.id, sizes.id)
            for (size in 0 until sizes.count) {
                for (y in 0 until sizes.part(size, 3)) for (x in 0 until sizes.part(size, 2)) {
                    val texel = (sizes.part(size, 1) + y) * store.width(sheet.id) + sizes.part(size, 0) + x
                    assertEquals(value, store.pixels(sheet.id)[4 * texel].toInt(), "picture $n, size $size, $x, $y")
                    assertEquals(null, owners.put(texel, n))
                }
            }
        }
        assertTrue(store.width(sheet.id) <= 64 && store.height(sheet.id) <= 64)
        // Four that do not fit begin at half their size; one of white pixels stands for none.
        val large = List(4) { Image(40, 40, "large$it") }
        val halved = store.sheet(large)!!
        assertEquals(List(4) { 20 }, halved.pictures.map { it!!.part(0, 2) })
        val none = store.sheet(listOf(null, null, null, null))!!
        assertEquals(listOf(1, 1, -1), listOf(store.width(none.id), store.height(none.id), store.pixels(none.id)[0].toInt()))
        assertEquals(null, ImageStore { null }.sheet(listOf(a, null, null, null)))
    }
}
