package dev.kpui.gpu

import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.Corners
import dev.kpui.FontId
import dev.kpui.GlyphRun
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.rgb
import kotlin.test.Test
import kotlin.test.assertEquals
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

class BatchingTest {
    private val rasterizer = BlockRasterizer()
    private val atlas = GlyphAtlas(rasterizer, pageSize = 256)
    private val batcher = SceneBatcher(atlas)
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

    /** The commands as letters: Q, S, G with their instance counts, [ and ] for layers. */
    private fun commands(): String = (0 until frame.commandCount).joinToString(" ") {
        val kind = frame.kind(it)
        listOf("Q", "S", "G", "[", "]")[kind] + (if (kind <= GpuFrame.DRAW_GLYPHS) "${frame.count(it)}" else "")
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
    fun aGlyphWithoutPixelsDrawsNothing() {
        batch { glyphs(run(3, firstGlyph = 0), 10f, 30f, black) }
        // Glyph 0 (a space) is asked for once and remembered as empty; 1 and 2 are drawn.
        assertEquals(2, frame.glyphs.count)
        batch { glyphs(run(3, firstGlyph = 0), 10f, 30f, black) }
        assertEquals(3, rasterizer.requests.size)
    }
}
