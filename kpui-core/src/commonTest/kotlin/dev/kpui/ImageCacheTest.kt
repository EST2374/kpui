package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout

/**
 * The limit of [ImageLoader] on every platform: `ImageLoadingTest` has the rest, with Skia. Kotlin's
 * own maps, which Kotlin/Native and the browser use, refuse an entry once the map has changed.
 */
class ImageCacheTest {
    private val clock = VirtualClock()

    @AfterTest
    fun reset() {
        Kpui.hostDispatcher = null
    }

    private class Made(override val key: Any) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image = Image(width, height, "picture")
    }

    private class Empty : View() {
        override fun render(): Element = div { }
    }

    /** A loader with room for [pictures] of 10 by 10 pixels. */
    private fun loader(pictures: Int): ImageLoader {
        Kpui.uiDispatcher = clock
        return ImageLoader(maxBytes = pictures * 400L)
    }

    private fun ImageLoader.show(vararg keys: String) {
        val window = Window(FakeHost(), Empty())
        for (key in keys) want(Made(key), 10, 10, ImageLoader.Waiter(window, ElementId(null, "picture")))
        clock.advance(0)
        window.dispose()
    }

    @Test
    fun aFullCacheGivesUpTheOldestPicture() {
        val images = loader(3)
        for (key in listOf("a", "b", "c", "d", "e")) images.show(key)
        assertEquals(3, images.keptCount)
        assertNull(images.cached("b"))
        for (key in listOf("c", "d", "e")) assertNotNull(images.cached(key), key)
    }

    /** A picture from a network that does not answer, asked for as one would. */
    private class Unanswered(override val key: Any) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image? = withTimeout(1_000) { awaitCancellation() }
        override suspend fun loadAnimation(): AnimatedImage? = withTimeout(1_000) { awaitCancellation() }
    }

    @Test
    fun picturesThatTimeOutMakeRoomForTheNext() {
        val images = loader(3)
        val window = Window(FakeHost(), Empty())
        fun waiter(key: String) = ImageLoader.Waiter(window, ElementId(null, key))
        // More than are loaded at once, still and moving ones.
        for (key in listOf("a", "b", "c", "d", "e")) {
            images.want(Unanswered(key), 10, 10, waiter(key))
            images.animation(Unanswered("$key moving"), waiter("$key moving"))
        }
        clock.advance(0)
        images.want(Made("fine"), 10, 10, waiter("fine"))
        clock.advance(500)
        assertNull(images.cached("fine"), "it waits for its turn")
        clock.advance(5_000)
        assertNotNull(images.cached("fine"))
        window.dispose()
    }

    @Test
    fun aLowerLimitGivesUpSeveralAtOnce() {
        val images = loader(8)
        images.show("a", "b", "c", "d", "e", "f")
        images.maxBytes = 800
        assertEquals(2, images.keptCount)
        assertEquals(800, images.keptBytes)
        images.maxBytes = 0
        assertEquals(0, images.keptCount)
    }
}
