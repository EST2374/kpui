package dev.kpui.gpu

import dev.kpui.Image
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

class ImageStoreTest {
    private var reads = 0

    /** Room for two pictures of 256 by 256 that no frame draws, with what each counts besides its pixels. */
    private val store = ImageStore(maxUnusedBytes = 2 * (256 * 256 * 4 + 65536L)) { reads++; ByteArray(it.width * it.height * 4) }
    private val textures = ArrayList<String>()
    private val held = ImageTextures(store, make = { _, id -> "texture ${textures.size} of $id".also(textures::add) }, release = { textures.remove(it) })

    private fun picture() = Image(256, 256, "picture")

    /** A frame that draws [images], as the batcher and a renderer go through it. */
    private fun frame(vararg images: Image): List<Int> {
        val ids = images.map(store::id)
        store.endFrame()
        held.releaseForgotten()
        ids.forEach(held::prepare)
        return ids
    }

    @Test
    fun picturesNoLongerDrawnAreForgotten() {
        repeat(100) { frame(picture()) }
        assertEquals(3, textures.size, "the one drawn and the two there is room for")
        assertEquals(4, store.count, "numbers are given again")
    }

    @Test
    fun whatAFrameDrawsStaysHoweverMuchItIs() {
        val many = Array(10) { picture() }
        val first = frame(*many)
        repeat(5) { assertEquals(first, frame(*many)) }
        assertEquals(10, reads)
        assertEquals(10, textures.size)
    }

    @Test
    fun theLongestUnusedGoesFirst() {
        val (a, b, c, d) = List(4) { picture() }
        for (image in listOf(a, b, a, c, d)) frame(image)
        // b is gone, a and c are not.
        assertEquals(4, reads)
        frame(a); frame(c)
        assertEquals(4, reads)
        frame(b)
        assertEquals(5, reads, "a forgotten picture is read again")
    }

    @Test
    fun aNumberGivenAgainGetsANewTexture() {
        val first = picture()
        val id = frame(first).single()
        val before = held[id]
        val version = store.version(id)
        var again = -1
        while (again != id) again = frame(picture()).single()
        assertNotEquals(version, store.version(id))
        assertNotEquals(before, held[id])
    }

    @Test
    fun smallPicturesDoNotPileUp() {
        repeat(5000) { frame(Image(16, 16, "icon")) }
        assertEquals(true, textures.size < 12, "${textures.size} textures")
    }

    @Test
    fun picturesWithoutPixelsAreAskedForOnceAndForgottenToo() {
        var asked = 0
        val none = ImageStore(maxUnusedBytes = 0) { asked++; null }
        val image = picture()
        repeat(3) { assertEquals(-1, none.id(image)); none.endFrame() }
        assertEquals(1, asked)
        none.endFrame()
        assertEquals(-1, none.id(image))
        assertEquals(2, asked)
        assertEquals(0, none.count)
    }

    @Test
    fun thePictureOfTrianglesGoesWithItsImage() {
        val image = picture()
        store.id(image)
        val sheet = store.sizes(image)!!.id
        store.endFrame()
        repeat(4) { frame(picture()) }
        assertNotEquals(0, store.version(sheet))
        assertEquals(0, store.sizes(image)!!.parts[0])
    }

    @Test
    fun theSheetOfAFinishIsForgottenLikeAnImage() {
        val images = listOf(picture(), null, picture(), null)
        val first = store.sheet(images)!!
        store.endFrame()
        repeat(3) {
            assertSame(first, store.sheet(images), "one that is drawn stays")
            frame(picture())
        }
        val version = store.version(first.id)
        repeat(4) { frame(picture()) }
        assertNotEquals(version, store.version(first.id))
        val again = store.sheet(images)!!
        assertNotSame(first, again)
        assertEquals(again.id, again.pictures[0]!!.id)
        assertEquals(store.width(again.id) * store.height(again.id) * 4, store.pixels(again.id).size)
    }

    @Test
    fun aRendererWithoutImagesHasNoTextures() {
        val none = ImageTextures<String>(null, { _, _ -> error("no image to make") }, {})
        none.releaseForgotten()
        none.prepare(0)
        assertNull(none[0])
    }
}
