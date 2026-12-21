package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryTab
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** G4 of APPS-ROADMAP.md: the albums keep their place when an album is closed, as Samsung's Gallery does. */
class GalleryAlbumScrollTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.images.clear()
    }

    // A short window, so that the six made-up albums need scrolling.
    private fun open(): Pair<HeadlessWindow, GalleryModel> {
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleMedia(), SampleDates(), EmptyCoroutineContext)
        window = HeadlessWindow(390, 480, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.topOf(key: String): Float? =
        window.find { it.key == key && it.isVisible }.firstOrNull()?.bounds?.y

    @Test
    fun closingAnAlbumGoesBackToWhereTheListWas() {
        val (window, model) = open()
        window.click("tab-albums")
        window.advance(0)
        window.renderFrame()
        assertEquals(GalleryTab.Albums, model.tab)
        val last = model.albums.last()
        val key = "album-${last.key}"
        // Down to the last album.
        repeat(6) {
            window.window.scroll(195f, 300f, 0f, 200f)
            window.advance(0)
            window.renderFrame()
        }
        val before = window.topOf(key)
        assertTrue(before != null, "the last album is in view after scrolling")
        assertTrue(window.topOf("album-${model.albums.first().key}") == null, "the first is scrolled away")

        window.click(key)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(last, model.album)
        // A while in the album, and a photo of it opened and closed.
        repeat(5) {
            window.advance(1000)
            window.renderFrame()
        }
        window.click("media-${last.items.first().id}")
        window.advance(1000)
        window.renderFrame()
        assertTrue(model.back())
        window.advance(1000)
        window.renderFrame()
        window.click("album-back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        assertEquals(before, window.topOf(key), "the list is where it was, not at its top")
    }

    @Test
    fun theAlbumsKeepTheirPlaceAcrossTheOtherTab() {
        val (window, model) = open()
        window.click("tab-albums")
        window.advance(0)
        window.renderFrame()
        val key = "album-${model.albums.last().key}"
        repeat(6) {
            window.window.scroll(195f, 300f, 0f, 200f)
            window.advance(0)
            window.renderFrame()
        }
        val before = window.topOf(key)
        assertTrue(before != null)
        window.click("tab-photos")
        window.advance(1000)
        window.renderFrame()
        window.click("tab-albums")
        window.advance(0)
        window.renderFrame()
        window.advance(0)
        window.renderFrame()
        assertEquals(before, window.topOf(key), "the albums are where they were")
    }

    @Test
    fun thePhotosKeepTheirPlaceAcrossTheAlbums() {
        val (window, model) = open()
        window.renderFrame()
        repeat(4) {
            window.window.scroll(195f, 300f, 0f, 400f)
            window.advance(0)
            window.renderFrame()
        }
        val shown = window.window.find { it.isVisible && it.key.toString().startsWith("media-") }.minBy { it.bounds.y }
        val key = shown.key.toString()
        val before = window.topOf(key)
        assertTrue(model.media.first().id.toString() !in key, "scrolled away from the newest")
        window.click("tab-albums")
        window.advance(1000)
        window.renderFrame()
        assertTrue(window.topOf(key) == null, "the albums show")
        window.click("tab-photos")
        window.advance(0)
        window.renderFrame()
        window.advance(0)
        window.renderFrame()
        assertEquals(before, window.topOf(key), "the photos are where they were")
    }
}
