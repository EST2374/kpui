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

    /** The values of [tile] in its page, row after row. */
    private fun values(atlas: GlyphAtlas, tile: Int): List<Int> {
        val page = atlas.pages[atlas.tilePage(tile)]
        return (0 until atlas.tileHeight(tile)).flatMap { row ->
            (0 until atlas.tileWidth(tile)).map { column ->
                page.pixels[(atlas.tileY(tile) + row) * atlas.pageSize + atlas.tileX(tile) + column].toInt() and 0xFF
            }
        }
    }

    @Test
    fun aGlyphsShadowIsItsShapeBlurredWithRoomForTheBlur() {
        val rasterizer = BlockRasterizer()
        val atlas = GlyphAtlas(rasterizer, pageSize = 256)
        val font = FontId(0)
        // A blur of 2 pixels is a Gaussian of 1, which reaches 3 pixels: the block of 4 by 6
        // becomes a tile of 10 by 12, three pixels further up and to the left.
        val narrow = atlas.shadowTile(font, 1, 10f, 2f)
        assertEquals(listOf(10, 12, -3, -9), listOf(atlas.tileWidth(narrow), atlas.tileHeight(narrow), atlas.tileLeft(narrow), atlas.tileTop(narrow)))
        val soft = values(atlas, narrow)
        // Nothing of the shape is lost or made: it is spread out.
        assertTrue(kotlin.math.abs(soft.sum() - 24 * 255) < 24 * 255 * 0.03, "${soft.sum()} of ${24 * 255}")
        assertTrue(soft.max() < 255 && soft[5 * 10 + 4] > soft[2 * 10 + 4] && soft[2 * 10 + 4] > soft[0], "it fades from the middle outwards")
        for (row in 0 until 12) for (column in 0 until 10) {
            assertEquals(soft[row * 10 + column], soft[row * 10 + 9 - column], "the same to the left and to the right")
            assertEquals(soft[row * 10 + column], soft[(11 - row) * 10 + column], "the same upwards and downwards")
        }

        // A wide blur is three runs of an average: 12 pixels are a Gaussian of 6.
        val wide = atlas.shadowTile(font, 1, 10f, 12f)
        val reach = -atlas.tileLeft(wide)
        assertTrue(reach in 15..20, "a reach of $reach")
        val haze = values(atlas, wide)
        assertTrue(kotlin.math.abs(haze.sum() - 24 * 255) < 24 * 255 * 0.08, "${haze.sum()} of ${24 * 255}")
        // Where a block of 4 by 6 is spread over a Gaussian of 6, its middle keeps 24 / (2 pi 36).
        val middle = haze[(reach + 3) * atlas.tileWidth(wide) + reach + 2]
        assertTrue(middle in 22..30, "the middle is $middle")
        assertTrue(haze.first() <= 1 && haze.last() <= 1, "nothing is left at the corners")
    }

    @Test
    fun aShadowIsBlurredOncePerGlyphSizeAndBlur() {
        val rasterizer = BlockRasterizer()
        val atlas = GlyphAtlas(rasterizer, pageSize = 256, keepFrames = 2)
        val font = FontId(0)
        atlas.beginFrame()
        val tile = atlas.shadowTile(font, 1, 10f, 4f)
        assertEquals(tile, atlas.shadowTile(font, 1, 10f, 4f))
        // To half a pixel: 4.2 is 4, 4.3 is 4.5.
        assertEquals(tile, atlas.shadowTile(font, 1, 10f, 4.2f))
        assertNotEquals(tile, atlas.shadowTile(font, 1, 10f, 4.3f))
        assertNotEquals(tile, atlas.shadowTile(font, 1, 12f, 4f))
        assertNotEquals(tile, atlas.shadowTile(font, 2, 10f, 4f))
        assertNotEquals(tile, atlas.tile(font, 1, 10f, 0, 0), "the glyph itself is another tile")
        assertEquals(-1, atlas.shadowTile(font, 0, 10f, 4f), "what has no pixels casts no shadow")
        assertEquals(listOf("1@0.0/0", "1@0.0/0", "1@0.0/0", "2@0.0/0", "1@0.0/0", "0@0.0/0"), rasterizer.requests)
        assertEquals(-1, atlas.shadowTile(font, 0, 10f, 4f))
        assertEquals(6, rasterizer.requests.size, "and is asked for once")

        // Too large for a page: not drawn, and a renderer is told so beforehand.
        assertTrue(atlas.blursShadow(17f, 31f))
        assertTrue(!atlas.blursShadow(200f, 40f) && !atlas.blursShadow(20f, 150f))
        assertEquals(-1, atlas.shadowTile(font, 1, 10f, 200f))
    }

    @Test
    fun aPageThatIsEmptiedTakesItsShadowsAlong() {
        val rasterizer = BlockRasterizer()
        // A shadow with a blur of 4 is a tile of 12 by 14; a page of 64 holds 16 at most.
        val atlas = GlyphAtlas(rasterizer, pageSize = 64, keepFrames = 2)
        val font = FontId(0)
        atlas.beginFrame()
        var glyph = 1
        while (atlas.pages.size < 2) atlas.shadowTile(font, glyph++, 10f, 4f)
        assertTrue(glyph in 8..18, "${glyph - 2} shadows on the first page")
        // Three frames on, the first page was not used for long enough: it is emptied when the
        // second is full, and its shadows are blurred again when they are asked for.
        repeat(3) { atlas.beginFrame() }
        repeat(glyph) { atlas.shadowTile(font, 100 + it, 10f, 4f) }
        assertEquals(2, atlas.pages.size)
        val before = rasterizer.requests.size
        assertTrue(atlas.shadowTile(font, 1, 10f, 4f) >= 0)
        assertEquals(before + 1, rasterizer.requests.size)
    }

    @Test
    fun aColourGlyphCastsTheShadowOfItsShape() {
        val emoji = object : GlyphRasterizer {
            override fun rasterize(font: FontId, glyph: Int, size: Float, subpixelX: Float, luminance: Int, into: GlyphBitmap): Boolean {
                into.reset(2, 2, color = true)
                into.left = 0
                into.top = -2
                // Red, half clear green, and two clear pixels.
                byteArrayOf(-1, 0, 0, -1, 0, 64, 0, 127).copyInto(into.pixels)
                return true
            }
        }
        val atlas = GlyphAtlas(emoji, pageSize = 64)
        val tile = atlas.shadowTile(FontId(0), 1, 10f, 1f)
        assertTrue(!atlas.pages[atlas.tilePage(tile)].color, "a shadow has no colours of its own")
        val soft = values(atlas, tile)
        assertTrue(kotlin.math.abs(soft.sum() - (255 + 127)) < 20, "${soft.sum()}")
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
