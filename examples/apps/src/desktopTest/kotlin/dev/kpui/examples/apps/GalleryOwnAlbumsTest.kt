package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Album
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryScreen
import dev.kpui.examples.apps.gallery.GalleryTab
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.OwnAlbum
import dev.kpui.examples.apps.gallery.SampleMedia
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Albums of one's own in the gallery (G4): made with a name, filled from the photos or from a
 * selection, a photo in several, taken out with a way back, renamed and deleted without
 * touching a photo, and kept in the settings in a way that finds the photos again when the
 * library numbers them anew.
 */
class GalleryOwnAlbumsTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun fresh() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        Kpui.images.clear()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        Kpui.images.clear()
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(settings: SettingsStore = SettingsStore.inMemory(), source: SampleMedia = SampleMedia()): Pair<HeadlessWindow, GalleryModel> {
        host?.dispose()
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, SampleDates(), EmptyCoroutineContext, settings)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        host = window
        model.resume()
        window.settle()
        return window to model
    }

    private fun HeadlessWindow.settle() {
        advance(0)
        renderFrame()
        advance(400)
        renderFrame()
    }

    private fun HeadlessWindow.tap(key: String) {
        click(key)
        settle()
    }

    private fun HeadlessWindow.name(text: String) {
        window.textInput(text)
        settle()
        tap("name-done")
    }

    // -----------------------------------------------------------------------------------------
    // The list
    // -----------------------------------------------------------------------------------------

    private fun photo(id: Long, taken: Long = id * 1000, name: String = "IMG_$id.jpg") = MediaItem(id, taken, name = name)

    @Test
    fun aPhotoIsFoundAgainUnderAnotherNumber() {
        val media = (9L downTo 1L).map { photo(it) }
        val album = OwnAlbum("own:1", "Trip", emptyList()).with(listOf(media[2], media[5]), media)
        assertEquals(listOf(media[2], media[5]), album.items(media), "in the library's order")
        // The system built its index again: every photo has another number, some an old one.
        val anew = media.map { it.copy(id = it.id + 3) }
        assertEquals(listOf(anew[2], anew[5]), album.items(anew))
        // Edited or renamed it is still the same photo, but its number on another photo is not.
        assertEquals(1, album.items(listOf(media[2].copy(taken = 5))).size)
        assertEquals(1, album.items(listOf(media[2].copy(name = "Beach.jpg"))).size)
        assertEquals(0, album.items(listOf(media[2].copy(name = "Beach.jpg", taken = 5))).size)
        // Taken out by its new number, it stays out by the old one.
        assertEquals(listOf(media[5]), album.without(listOf(anew[2])).items(media))
        // A copy of the file elsewhere, with the same name and time, was not put in.
        assertEquals(listOf(media[2], media[5]), album.items(media + media[2].copy(id = 77)))
        // A number given to another photo can be put in as that one.
        val other = photo(media[2].id, taken = 1, name = "other.jpg")
        assertEquals(listOf(other), album.with(listOf(other), listOf(other)).items(listOf(other)))
    }

    @Test
    fun whatIsNotInTheLibraryNowComesBackWithIt() {
        val media = (5L downTo 1L).map { photo(it) }
        val album = OwnAlbum("own:1", "Trip", emptyList()).with(media.take(3), media)
        val less = album.items(media.drop(1))
        assertEquals(2, less.size)
        val more = album.with(listOf(media[4]), media.drop(1))
        assertEquals(listOf(5L, 4L, 3L, 1L), more.items(media).map { it.id })
    }

    // -----------------------------------------------------------------------------------------
    // The model
    // -----------------------------------------------------------------------------------------

    @Test
    fun albumsAreKeptAndCleanedUpInTheSettings() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings)
        val photos = model.media.take(4)
        val trip = assertNotNull(model.createAlbum("  Trip\n", photos))
        assertEquals("Trip", trip.name)
        assertEquals(photos, trip.items)
        assertEquals(listOf("Recent", "Favourites", "Trip"), model.albums.take(3).map { it.name })
        // A name there is already, whoever's, is not given twice.
        assertNull(model.createAlbum("trip"))
        assertNull(model.createAlbum("Camera"))
        assertNull(model.createAlbum("  "))
        // A photo can be in two.
        val best = assertNotNull(model.createAlbum("Best", photos.take(1)))
        assertEquals(listOf("Trip", "Best"), model.ownAlbums.map { it.name })
        model.pinAlbum(best, true)
        model.openAlbum(best)
        model.open(best.items.first())
        model.chooseCover(true)
        model.back()
        assertFalse(model.renameAlbum(best, "Trip"))
        assertTrue(model.renameAlbum(best, "Best of"))
        assertTrue(model.renameAlbum(model.ownAlbums[1], "best of"), "its own name in other letters")
        window.settle()

        val (_, next) = open(settings)
        assertEquals(listOf("Trip", "best of"), next.ownAlbums.map { it.name })
        assertEquals(photos.map { it.id }, next.ownAlbums[0].items.map { it.id })
        assertEquals(listOf(best.key), next.albumOrder.pinned)
        // The search finds an album's photos by its name.
        next.query = "trip"
        assertEquals(photos.map { it.id }, next.found.map { it.id })
        assertEquals(listOf("Trip"), next.foundAlbums.map { it.name })

        val all = next.media
        next.openAlbum(next.ownAlbums[1])
        next.deleteAlbum(next.ownAlbums[1])
        assertEquals(GalleryScreen.Library, next.nav.top)
        assertEquals(all, next.media, "the photos stay")
        assertEquals(emptyList(), next.albumOrder.pinned)
        // The next one gets the same number and nothing of the one before.
        val again = assertNotNull(next.createAlbum("Again"))
        assertEquals(best.key, again.key)
        assertEquals(0, again.items.size)
        assertNull(next.coverOf(again))
    }

    @Test
    fun twoGalleriesAtOnceDoNotLoseEachOthersAlbums() {
        val settings = SettingsStore.inMemory()
        val (_, first) = open(settings)
        val trip = assertNotNull(first.createAlbum("Trip", first.media.take(1)))
        // The gallery another app opened a photo with, which has not seen what comes next.
        val second = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, SampleMedia(), SampleDates(), EmptyCoroutineContext, settings)
        first.addToAlbum(trip, first.media.drop(1).take(1))
        second.createAlbum("Best")
        first.resume()
        assertEquals(listOf("Trip", "Best"), first.ownAlbums.map { it.name })
        assertEquals(2, first.ownAlbums[0].items.size)
    }

    // -----------------------------------------------------------------------------------------
    // The screens
    // -----------------------------------------------------------------------------------------

    @Test
    fun aNewAlbumOpensEmptyAndIsFilledFromAllPhotos() {
        val (window, model) = open()
        model.show(GalleryTab.Albums)
        window.settle()
        window.tap("new-album")
        window.name("Trip")
        assertEquals("Trip", model.album?.name)
        assertTrue(window.shows("Nothing in this album yet."))

        window.tap("album-fill")
        assertEquals("Trip", model.picking?.name)
        // Taps select from the first one on.
        val (a, b) = model.media
        window.tap("media-${a.id}")
        window.tap("media-${b.id}")
        assertNull(model.viewing)
        assertTrue(window.shows("2 selected"))
        window.tap("pick-add")
        assertEquals(listOf(a, b), model.album?.items)
        assertTrue(window.shows("2 photos added to Trip"))
        assertFalse(model.selecting)

        // The next time only the others are offered, and back leaves with nothing added.
        window.tap("album-add")
        assertTrue(window.find { it.key == "media-${a.id}" }.isEmpty())
        window.tap("media-${model.media[2].id}")
        assertTrue(model.back())
        window.settle()
        assertEquals(2, model.album?.items?.size)
        assertFalse(model.selecting)
        // The line about what was added goes by itself.
        window.advance(5_000)
        window.renderFrame()
        assertNull(model.notice)
    }

    @Test
    fun aSelectionGoesIntoAnAlbumAndOutOfIt() {
        val (window, model) = open()
        val photos = model.media.take(3)
        photos.forEach(model::select)
        window.settle()
        // Without an album yet it asks for the new one's name.
        window.tap("selection-album")
        window.name("Trip")
        assertEquals(photos, model.ownAlbums.single().items)
        assertFalse(model.selecting)

        val more = model.media.slice(2..4)
        more.forEach(model::select)
        window.settle()
        window.tap("selection-album")
        assertTrue(window.shows("Add to an album"))
        window.tap("choose-${model.ownAlbums.single().key}")
        assertEquals(model.media.take(5), model.ownAlbums.single().items)
        // One of the three was in it before, and Undo leaves it there.
        window.tap("snackbar-action")
        assertEquals(photos, model.ownAlbums.single().items)

        model.openAlbum(model.ownAlbums.single())
        model.select(photos[0])
        window.settle()
        window.tap("selection-remove")
        assertEquals(photos.drop(1), model.album?.items)
        assertTrue(photos[0] in model.media)
        window.tap("snackbar-action")
        assertEquals(photos, model.album?.items)
        // In a folder's album there is nothing to take out of.
        model.back()
        model.openAlbum(model.albums.first { it.name == "Camera" })
        model.select(model.album!!.items.first())
        window.settle()
        assertTrue(window.find { it.key == "selection-remove" }.isEmpty())
    }

    @Test
    fun theViewerTakesAPhotoOutAndGoesOnToTheNext() {
        val (window, model) = open()
        val photos = model.media.filter { !it.video }.take(2)
        model.openAlbum(assertNotNull(model.createAlbum("Trip", photos)))
        model.open(photos[0])
        window.settle()
        window.tap("viewer-more")
        window.clickText("Take out of this album")
        window.settle()
        assertEquals(photos[1], model.viewing)
        window.tap("viewer-more")
        window.clickText("Take out of this album")
        window.settle()
        // The last one: the album stays open, empty, and can be filled again.
        assertNull(model.viewing)
        assertEquals("Trip", model.album?.name)
        assertTrue(window.shows("Nothing in this album yet."))
    }

    @Test
    fun anAlbumIsRenamedAndDeletedFromItsMenu() {
        val (window, model) = open()
        model.openAlbum(assertNotNull(model.createAlbum("Trip", model.media.take(2))))
        window.settle()
        window.tap("album-more")
        window.clickText("Rename")
        window.settle()
        // The old name is selected, so typing replaces it; one that is taken says so.
        window.window.textInput("Camera")
        window.settle()
        assertTrue(window.shows("There is an album \"Camera\" already."))
        window.window.textInput("man")
        window.settle()
        window.tap("name-done")
        assertEquals("Cameraman", model.album?.name)
        window.tap("album-more")
        window.clickText("Delete album")
        window.settle()
        assertEquals(1, model.ownAlbums.size, "it asks first")
        window.tap("confirm-action")
        assertEquals(emptyList<Album>(), model.ownAlbums)
        assertNull(model.album)
    }

    @Test
    fun choosingPhotosComesBackAfterAndroidDroppedTheApp() {
        val settings = SettingsStore.inMemory()
        val (_, model) = open(settings)
        val trip = assertNotNull(model.createAlbum("Trip"))
        model.openAlbum(trip)
        model.pickFor(trip)
        val saved = SavedState()
        model.stateSaver().save(saved)
        val (_, next) = open(settings)
        next.stateSaver().restore(saved)
        assertEquals("Trip", next.picking?.name)
        next.back()
        assertEquals("Trip", next.album?.name)
    }
}
