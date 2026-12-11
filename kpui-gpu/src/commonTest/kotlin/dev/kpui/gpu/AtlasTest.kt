package dev.kpui.gpu

import dev.kpui.FontId
import dev.kpui.Path
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AtlasTest {
    private class Placed(val x: Int, val y: Int, val w: Int, val h: Int)

    @Test
    fun rectanglesDoNotOverlapAndStayInsideThePage() {
        val packer = AtlasPacker(512, 512)
        val random = Random(7)
        val placed = ArrayList<Placed>()
        while (true) {
            val w = 4 + random.nextInt(28)
            val h = 8 + random.nextInt(24)
            val at = packer.allocate(w, h)
            if (at < 0) break
            placed.add(Placed(at ushr 16, at and 0xFFFF, w, h))
        }
        for (p in placed) assertTrue(p.x >= 0 && p.y >= 0 && p.x + p.w <= 512 && p.y + p.h <= 512)
        for (i in placed.indices) {
            for (j in i + 1 until placed.size) {
                val a = placed[i]
                val b = placed[j]
                assertTrue(a.x + a.w <= b.x || b.x + b.w <= a.x || a.y + a.h <= b.y || b.y + b.h <= a.y, "overlap")
            }
        }
        // Glyph-sized rectangles fill most of a page before one does not fit.
        val used = placed.sumOf { it.w * it.h }
        assertTrue(used > 512 * 512 * 0.8, "only ${100 * used / (512 * 512)} % used")
    }

    @Test
    fun aFullPageTakesNothingMoreUntilItIsCleared() {
        val packer = AtlasPacker(64, 64)
        repeat(16) { assertTrue(packer.allocate(16, 16) >= 0) }
        assertEquals(-1, packer.allocate(16, 16))
        assertEquals(-1, AtlasPacker(64, 64).allocate(65, 1))
        packer.clear()
        assertEquals(0, packer.allocate(64, 64))
    }

    @Test
    fun aGlyphIsDrawnOncePerSizePositionAndBrightness() {
        val rasterizer = BlockRasterizer()
        val atlas = GlyphAtlas(rasterizer, pageSize = 64)
        val font = FontId(0)
        val tile = atlas.tile(font, 1, 10f, 0, 0xFF000000.toInt())
        assertEquals(tile, atlas.tile(font, 1, 10f, 0, 0xFF000000.toInt()))
        // Another dark colour is the same brightness step: the same tile.
        assertEquals(tile, atlas.tile(font, 1, 10f, 0, 0xFF101010.toInt()))
        assertNotEquals(tile, atlas.tile(font, 1, 10f, 1, 0xFF000000.toInt()))
        assertNotEquals(tile, atlas.tile(font, 1, 12f, 0, 0xFF000000.toInt()))
        assertNotEquals(tile, atlas.tile(font, 1, 10f, 0, 0xFFFFFFFF.toInt()))
        assertEquals(4, rasterizer.requests.size)
        // What was drawn is in the page, and the page says what changed.
        val page = atlas.pages[atlas.tilePage(tile)]
        assertEquals(0xFF.toByte(), page.pixels[atlas.tileY(tile) * 64 + atlas.tileX(tile)])
        assertTrue(page.dirty[2] > page.dirty[0])
        atlas.markUploaded()
        assertEquals(listOf(0, 0, 0, 0), page.dirty.toList())
    }

    @Test
    fun aPageNotUsedForLongIsEmptiedForNewGlyphs() {
        val rasterizer = BlockRasterizer()
        // A page of 16 by 16 holds 6 glyphs of 4 by 6 with their margin of one pixel: 3 by 2.
        val atlas = GlyphAtlas(rasterizer, pageSize = 16, keepFrames = 2)
        val font = FontId(0)
        atlas.beginFrame()
        for (glyph in 1..6) assertTrue(atlas.tile(font, glyph, 10f, 0, 0) >= 0)
        assertEquals(1, atlas.pages.size)
        // The page is used in this frame: a new glyph goes on a second page.
        atlas.tile(font, 7, 10f, 0, 0)
        assertEquals(2, atlas.pages.size)
        // Three frames later the first page has not been used for long enough: when the second
        // one is full, the first is emptied instead of a third being added.
        repeat(3) { atlas.beginFrame() }
        for (glyph in 7..13) atlas.tile(font, glyph, 10f, 0, 0)
        assertEquals(2, atlas.pages.size)
        // The glyphs that were on it are drawn again when they are asked for.
        val before = rasterizer.requests.size
        atlas.tile(font, 1, 10f, 0, 0)
        assertEquals(before + 1, rasterizer.requests.size)
    }

    @Test
    fun pathMasksHavePagesOfTheirOwnThatAreEmptiedSooner() {
        val paths = BlockPathRasterizer()
        // A page of 16 by 16 holds one mask of 8 by 8 with its margin, so each needs a page.
        val atlas = GlyphAtlas(BlockRasterizer(), pageSize = 16, keepFrames = 60, paths = paths)
        val a = Path().moveTo(0f, 0f).lineTo(8f, 8f)
        val b = Path().moveTo(0f, 8f).lineTo(8f, 0f)
        val c = Path().moveTo(0f, 4f).lineTo(8f, 4f)
        atlas.beginFrame()
        val glyph = atlas.tile(FontId(0), 1, 10f, 0, 0)
        val tiles = atlas.mask(a, 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)!!
        assertEquals(1, tiles.size)
        assertTrue(atlas.pages[atlas.tilePage(tiles[0])].masks)
        assertTrue(!atlas.pages[atlas.tilePage(glyph)].masks)
        atlas.beginFrame()
        atlas.mask(b, 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)
        assertEquals(3, atlas.pages.size)
        // Three frames without drawing a: its page is taken for c, where a glyph page would be kept.
        repeat(3) { atlas.beginFrame() }
        atlas.mask(c, 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)
        assertEquals(3, atlas.pages.size)
        assertEquals(3, paths.requests)
        atlas.mask(a, 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)
        assertEquals(4, paths.requests)
    }

    @Test
    fun anEmptyPathIsDrawnOnceWhileItIsAskedForAndForgottenAfterwards() {
        // A path that covers no pixel has no tile, so no emptied page takes it along. Kept for
        // ever, a canvas that makes such a path in every frame would keep every one of them.
        var requests = 0
        val nothing = object : PathRasterizer {
            override fun rasterize(
                path: Path, scaleX: Float, scaleY: Float, subpixelX: Float, subpixelY: Float,
                stroke: Boolean, strokeWidth: Float, into: GlyphBitmap,
            ): Boolean {
                requests++
                return false
            }
        }
        val atlas = GlyphAtlas(BlockRasterizer(), pageSize = 16, paths = nothing)
        val path = Path().moveTo(0f, 0f).lineTo(8f, 0f)
        repeat(40) {
            atlas.beginFrame()
            assertEquals(null, atlas.mask(path, 1f, 1f, 0, 0, stroke = false, strokeWidth = 0f))
        }
        assertEquals(1, requests)
        // Not asked for in a while: forgotten, and drawn again when it comes back.
        repeat(40) { atlas.beginFrame() }
        atlas.mask(path, 1f, 1f, 0, 0, stroke = false, strokeWidth = 0f)
        assertEquals(2, requests)
        assertEquals(0, atlas.pages.size)
    }

    @Test
    fun aPageOfSeveralMasksIsEmptiedInOneGo() {
        // On Kotlin/Native a map's entries do not outlive a removal from it: emptying a page of
        // several masks threw while the gallery scrolled (found with touch, roadmap M11).
        val paths = BlockPathRasterizer()
        // 32 by 32 holds three by three masks of 8 by 8 with their margins.
        val atlas = GlyphAtlas(BlockRasterizer(), pageSize = 32, keepFrames = 60, paths = paths)
        val drawn = List(9) { Path().moveTo(0f, it.toFloat()).lineTo(8f, 8f) }
        atlas.beginFrame()
        for (path in drawn) atlas.mask(path, 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)
        assertEquals(1, atlas.pages.size)
        repeat(3) { atlas.beginFrame() }
        val next = atlas.mask(Path().moveTo(8f, 0f).lineTo(0f, 8f), 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)!!
        assertEquals(1, atlas.pages.size)
        assertEquals(0, atlas.tilePage(next[0]))
        // Every mask of the emptied page is drawn again when it is asked for.
        atlas.mask(drawn[4], 1f, 1f, 0, 0, stroke = true, strokeWidth = 1f)
        assertEquals(11, paths.requests)
    }
}
