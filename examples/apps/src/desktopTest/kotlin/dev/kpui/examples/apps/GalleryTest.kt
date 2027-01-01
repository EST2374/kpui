package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Adjustment
import dev.kpui.examples.apps.gallery.Album
import dev.kpui.examples.apps.gallery.GalleryScreen
import dev.kpui.examples.apps.gallery.GalleryTab
import dev.kpui.examples.apps.gallery.albumCount
import dev.kpui.examples.apps.gallery.albumsOf
import dev.kpui.examples.apps.gallery.Aspect
import dev.kpui.examples.apps.gallery.ColourShift
import dev.kpui.examples.apps.gallery.Corner
import dev.kpui.examples.apps.gallery.CropBox
import dev.kpui.examples.apps.gallery.EditTool
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.MAX_TILT
import dev.kpui.examples.apps.gallery.PhotoColour
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.PhotoFilter
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.balancedLight
import dev.kpui.examples.apps.gallery.countedMedia
import dev.kpui.examples.apps.gallery.shrunk
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.galleryThemes
import dev.kpui.examples.apps.gallery.GridRow
import dev.kpui.examples.apps.gallery.DOUBLE_TAP_ZOOM
import dev.kpui.examples.apps.gallery.MAX_ZOOM
import dev.kpui.examples.apps.gallery.PhotoZoom
import dev.kpui.examples.apps.gallery.exifOffset
import dev.kpui.examples.apps.gallery.fitted
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSnapshot
import dev.kpui.examples.apps.gallery.MediaSource
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.SamplePermissions
import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** G1 of APPS-ROADMAP.md: the phone's photos and videos as a grid by day. */
class GalleryTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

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

    private fun square(width: Int, height: Int): Image {
        val surface = Surface.makeRasterN32Premul(width, height)
        surface.canvas.clear(0xFF6699CC.toInt())
        return Image(width, height, surface.makeImageSnapshot())
    }

    private fun skia(p: Pixels): Image {
        val bytes = ByteBuffer.allocate(p.argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asIntBuffer().put(p.argb)
        val image = org.jetbrains.skia.Image.makeRaster(ImageInfo(p.width, p.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL), bytes.array(), p.width * 4)
        return Image(p.width, p.height, image)
    }

    private fun editable() = SampleMedia(picture = { _, w, h -> square(w, h) }, toImage = ::skia)

    private fun open(
        source: MediaSource = SampleMedia(picture = { _, w, h -> square(w, h) }),
        grant: (String) -> PermissionState = { PermissionState.Granted },
        width: Int = 390,
        settings: SettingsStore = SettingsStore.inMemory(),
        themes: Themes = galleryThemes(),
    ): Pair<HeadlessWindow, GalleryModel> {
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, dates, EmptyCoroutineContext, settings)
        window = HeadlessWindow(width, 800, clock = VirtualClock()) { GalleryView(model, themes) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith(grant)) else r.fallback
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun theViewersSignsAndWordsReadOnAWhitePhoto() {
        val source = SampleMedia(picture = { _, w, h ->
            val surface = Surface.makeRasterN32Premul(w, h)
            surface.canvas.clear(0xFFFFFFFF.toInt())
            Image(w, h, surface.makeImageSnapshot())
        })
        val (window, model) = open(source)
        // As upright as the window, so that they lie under the bars too.
        source.add(MediaItem(id = 9001, taken = 1, width = 390, height = 800))
        source.add(MediaItem(id = 9002, taken = 2, width = 390, height = 800, video = true, durationMillis = 42_000))
        window.advance(0)
        for (id in listOf(9001L, 9002L)) {
            model.open(model.media.first { it.id == id })
            repeat(3) {
                window.renderFrame()
                window.advance(400)
            }
            model.video?.pause()
            val shot = org.jetbrains.skia.Image.makeFromEncoded(window.renderPng())
            val pixels = org.jetbrains.skia.Bitmap.makeFromImage(shot)
            val scale = shot.width / 390f
            // How white stands out from what is painted at a place of the window (WCAG).
            fun whiteOn(x: Float, y: Float): Double {
                val c = pixels.getColor((x * scale).toInt(), (y * scale).toInt())
                fun part(shift: Int) = ((c shr shift and 0xFF) / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
                return 1.05 / (0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0) + 0.05)
            }
            assertTrue(whiteOn(195f, 400f) < 1.1, "the photo itself is white")
            val signs = listOf("viewer-back", "viewer-more", "viewer-favourite", "viewer-share", "viewer-trash") +
                if (id == 9002L) listOf("video-toggle", "video-mute") else emptyList()
            for (key in signs) {
                val b = window.boundsOf(key)
                val contrast = whiteOn(b.x + 6f, b.y + b.height / 2)
                assertTrue(contrast >= 4.5, "$key on $id: $contrast")
            }
            // Beside the day and the time in the top bar, and beside the video's times.
            val back = window.boundsOf("viewer-back")
            assertTrue(whiteOn(back.right + 6f, back.y + 6f) >= 4.5, "the top bar")
            if (id == 9002L) {
                val sound = window.boundsOf("video-mute")
                assertTrue(whiteOn(sound.x - 4f, sound.y + sound.height / 2) >= 4.5, "the video's length")
            }
        }
    }

    @Test
    fun rowsAreDaysNewestFirstWithAsManyCellsAsColumns() {
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, SampleMedia(), dates)
        val day = SampleDates.DAY
        val now = dates.now()
        val media = listOf(
            MediaItem(1, now - 60_000L),
            MediaItem(2, now - 120_000L),
            MediaItem(3, now - day),
            MediaItem(4, now - 3 * day),
            MediaItem(5, now - 3 * day - 60_000L),
            MediaItem(6, now - 3 * day - 120_000L),
            MediaItem(7, now - 3 * day - 180_000L),
            MediaItem(8, now - 3 * day - 240_000L),
            MediaItem(9, now - 400 * day),
        )
        // The rows of made-up media, through a model of their own.
        val built = rowsOf(media, 4)
        assertEquals(
            listOf("Today", "1 2", "Yesterday", "3", "3 Dec", "4 5 6 7", "8", "1 Nov 2025", "9"),
            built.map {
                when (it) {
                    is GridRow.Header -> it.label
                    is GridRow.Cells -> it.items.joinToString(" ") { item -> item.id.toString() }
                }
            },
        )
        assertTrue(model.rows(4) === model.rows(4), "built once for the same media and columns")
    }

    private fun rowsOf(media: List<MediaItem>, columns: Int): List<GridRow> {
        val source = object : dev.kpui.examples.apps.gallery.MediaSource by SampleMedia() {
            override suspend fun media(previous: dev.kpui.examples.apps.gallery.MediaSnapshot?) =
                dev.kpui.examples.apps.gallery.MediaSnapshot(media)
        }
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, dates)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        model.resume()
        window.advance(0)
        val rows = model.rows(columns)
        window.dispose()
        return rows
    }

    /** Draws a frame, lets the thumbnails it asked for come, and gives the pictures of the next. */
    private fun HeadlessWindow.pictures(): List<DrawOp.Picture> {
        renderFrame()
        advance(0)
        advance(0)
        return renderFrame().ops.filterIsInstance<DrawOp.Picture>()
    }

    @Test
    fun theAlbumAndThePhotoComeBackAfterAndroidDroppedTheApp() {
        // Issue #28: the tab, the album over it and the photo shown full screen.
        val (window, model) = open()
        model.show(GalleryTab.Albums)
        val album = model.albums.first()
        model.openAlbum(album)
        val photo = album.items[1]
        model.open(photo)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val saver = model.stateSaver()
        window.dispose()

        // Given back before the library is read again: the photo shows once it is.
        lateinit var again: HeadlessWindow
        val restored = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = again.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleMedia(picture = { _, w, h -> square(w, h) }), dates, EmptyCoroutineContext)
        again = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(restored) }
        host = again
        saver.saveInto(restored.stateSaver())
        assertEquals(GalleryTab.Albums, restored.tab)
        assertEquals(listOf(GalleryScreen.Library, GalleryScreen.OpenAlbum(album.key)), restored.nav.stack)
        restored.resume()
        again.advance(0)
        assertEquals(photo.id, restored.viewing?.id)

        // Read already: at once. Closed, the album is below it.
        val (_, third) = open()
        saver.saveInto(third.stateSaver())
        assertEquals(photo.id, third.viewing?.id)
        assertTrue(third.back())
        assertEquals(null, third.viewing)
        assertEquals(GalleryScreen.OpenAlbum(album.key), third.nav.top)
    }

    @Test
    fun aPhoneHasFourColumnsAndAWideWindowMore() {
        val (phone, model) = open()
        assertTrue(phone.shows("Today"))
        // (390 − 3 gaps of 2) / 4, the first thumbnail top left.
        assertEquals(96f, phone.pictures().first().bounds.width)
        phone.dispose()
        host = null
        val (wide, _) = open(width = 1100)
        // The rail with the tabs leaves 1020; 1020 / 110 = 9 columns.
        // Whole pixels: (1020 − 8 gaps of 2) / 9 = 111.6.
        assertEquals(111.6f, wide.pictures().first().bounds.width, 0.5f)
    }

    @Test
    fun theThumbnailsOfTheCellsInViewLoadAtTheirSize() {
        val asked = ArrayList<String>()
        val source = SampleMedia(picture = { item, w, h -> asked += "${item.id} ${w}x$h"; square(w, h) })
        val (window, model) = open(source)
        window.renderFrame()
        window.advance(0)
        window.renderFrame()
        window.advance(0)
        assertTrue(asked.size in 1..60, "only the cells in view: $asked")
        assertTrue("${model.media.first().id} 96x96" in asked, "$asked")
        assertTrue(window.renderFrame().ops.any { it is DrawOp.Picture })
    }

    @Test
    fun aVideoShowsItsLength() {
        val (window, model) = open()
        val video = model.media.first { it.video }
        assertTrue(window.shows(model.durationOf(video.durationMillis)))
        assertEquals("0:07", model.durationOf(7_000))
        assertEquals("12:40", model.durationOf(760_000))
        assertEquals("1:02:03", model.durationOf(3_723_000))
    }

    @Test
    fun aNewPhotoAppearsAtTheTopWithoutReadingEverythingAgain() {
        val source = SampleMedia(picture = { _, w, h -> square(w, h) })
        val (window, model) = open(source)
        val before = model.media.size
        source.add(MediaItem(10_000, dates.now() - 1_000L))
        window.advance(0)
        assertEquals(before + 1, model.media.size)
        assertEquals(10_000L, model.media.first().id)
        assertEquals(10_000L, (model.rows(4)[1] as GridRow.Cells).items.first().id)
        assertEquals(1, source.incrementalReads, "the second read starts from the first one's snapshot")
    }

    @Test
    fun onlySomePhotosAllowedShowsThemWithAnOfferToAllowAll() {
        val (window, model) = open(grant = { if (it == SamplePermissions.SelectedPhotos) PermissionState.Granted else PermissionState.Denied })
        assertEquals(Access.Partly, model.access.access)
        assertTrue(window.shows("You allowed only some of it."))
        assertTrue(window.shows("Allow all"))
        assertTrue(model.media.isNotEmpty())
    }

    @Test
    fun nothingIsReadBeforeTheAppMay() {
        val source = SampleMedia()
        val (window, model) = open(source, grant = { PermissionState.Denied })
        assertEquals(0, source.reads)
        assertFalse(model.loaded)
        assertTrue(window.shows("Your photos and videos"))
    }

    // G4: albums.

    @Test
    fun albumsAreAllFavouritesThenFoldersWithTheNewestAsCover() {
        fun item(id: Long, bucket: String, favorite: Boolean = false, video: Boolean = false) =
            MediaItem(id, taken = 1000L * id, bucket = bucket, favorite = favorite, video = video)
        // Newest first, as a source gives them.
        val media = listOf(
            item(9, "WhatsApp Images"), item(8, "Screenshots"), item(7, "Camera", favorite = true),
            item(6, "Download", video = true), item(5, "Camera"), item(4, "WhatsApp Images", favorite = true),
            item(3, "Screenshots"),
        )
        val albums = albumsOf(media)
        assertEquals(listOf("Recent", "Favourites", "Camera", "Screenshots", "WhatsApp Images", "Download"), albums.map { it.name })
        assertEquals(media, albums[0].items)
        assertEquals(listOf(7L, 4L), albums[1].items.map { it.id })
        assertEquals(listOf(7L, 5L), albums[2].items.map { it.id })
        assertEquals(7L, albums[2].cover?.id, "the newest is the cover")
        assertEquals("2 photos", albumCount(albums[2]))
        assertEquals("1 video", albumCount(albums.last()))
        assertEquals("6 photos, 1 video", albumCount(albums[0]))

        val none = albumsOf(listOf(item(1, "Camera")))
        assertEquals("No items", albumCount(none[1]), "the favourites are listed before the first one")
    }

    @Test
    fun albumsArePinnedAndHiddenFromTheirMenuAndStaySo() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(settings = settings)
        model.show(GalleryTab.Albums)
        window.settle()
        val before = model.shownAlbums
        assertEquals(model.albums, before)
        val folders = before.filter { it.arrangeable }
        assertTrue(folders.size >= 3, "folders: ${folders.map { it.name }}")

        fun menu(album: Album) {
            val card = window.boundsOf("album-${album.key}")
            window.window.touchDown(0, card.x + 40, card.y + 40, touchAt)
            window.advance(600)
            // The window looks for a long press before a frame.
            window.renderFrame()
            window.window.touchUp(0, card.x + 40, card.y + 40, touchAt)
            window.advance(400)
        }
        // The end of the long press must not open the album.
        val moved = folders[1]
        menu(moved)
        assertNull(model.album)
        window.clickText("Pin to the top")
        window.advance(400)
        assertEquals(moved, model.shownAlbums.first { it.arrangeable })
        assertEquals(before.size, model.shownAlbums.size)

        menu(folders[0])
        window.clickText("Hide album")
        window.advance(400)
        assertEquals(listOf(folders[0]), model.hiddenAlbums)
        assertFalse(folders[0] in model.shownAlbums)
        assertTrue(folders[0].cover in model.media, "its photos stay among the photos")

        // The next start finds them as they were.
        val (again, next) = open(settings = settings)
        next.show(GalleryTab.Albums)
        again.settle()
        assertEquals(model.shownAlbums.map { it.key }, next.shownAlbums.map { it.key })
        assertEquals(1, next.hiddenAlbums.size)
        next.toggleHidden()
        assertTrue(next.showsHidden)
        next.hideAlbum(next.hiddenAlbums.single(), false)
        assertFalse(next.showsHidden, "nothing is hidden any more")
        next.pinAlbum(moved, false)
        assertEquals(before.map { it.key }, next.shownAlbums.map { it.key })
        // All media and the favourites are not the user's to move.
        next.hideAlbum(next.albums.first(), true)
        assertTrue(next.hiddenAlbums.isEmpty())
    }

    @Test
    fun aPhotoIsChosenAsTheCoverOfItsAlbum() {
        val settings = SettingsStore.inMemory()
        val (window, model) = open(editable(), settings = settings)
        fun more(text: String) {
            window.click("viewer-more")
            window.advance(400)
            window.clickText(text)
            window.advance(400)
        }
        // Among all photos there is no album to choose for.
        model.open(model.media[3])
        window.advance(400)
        window.click("viewer-more")
        window.advance(400)
        assertFalse(window.shows("Use as album cover"))
        while (model.back()) window.advance(400)

        val camera = model.albums.first { it.name == "Camera" }
        assertEquals(camera.items.first(), model.coverOf(camera))
        model.openAlbum(camera)
        model.open(camera.items[2])
        window.advance(400)
        more("Use as album cover")
        assertEquals(camera.items[2], model.coverOf(camera))
        val recent = model.albums.first()
        assertEquals(recent.cover, model.coverOf(recent), "only the album it was chosen in")

        // The next start still has it; without the photo the newest is the cover again.
        val (_, next) = open(editable(), settings = settings)
        assertEquals(camera.items[2].id, next.coverOf(next.albums.first { it.name == "Camera" })?.id)
        assertEquals(camera.items[0], model.coverOf(camera.copy(items = camera.items.take(2))))
        more("Newest as album cover")
        assertEquals(camera.items.first(), model.coverOf(camera))
        assertFalse(model.isChosenCover)
    }

    @Test
    fun anAlbumOpensFromItsCardAndTheViewerStaysInsideIt() {
        val (window, model) = open(editable())
        window.click("tab-albums")
        window.advance(0)
        assertEquals(GalleryTab.Albums, model.tab)
        assertTrue(window.shows("Albums"))
        assertTrue(window.shows("Screenshots"))
        val screenshots = model.albums.first { it.name == "Screenshots" }
        assertTrue(window.shows(albumCount(screenshots)))

        window.click("album-${Album.folder("Screenshots")}")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(screenshots, model.album)
        assertTrue(window.shows(albumCount(screenshots)))
        assertFalse(window.shows("Today"), "an album has no day headers")
        val first = screenshots.items.first()
        window.click("media-${first.id}")
        window.advance(0)
        assertEquals(first, model.viewing)
        model.next()
        assertEquals(screenshots.items[1], model.viewing, "the next photo of the album, not of all")

        assertTrue(model.back())
        assertEquals(screenshots, model.album, "back from the photo is the album")
        window.advance(0)
        window.click("album-back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertNull(model.album)
        assertTrue(window.shows("Favourites"))
        assertFalse(model.back(), "the albums are a top page: back leaves the app")

        window.click("tab-photos")
        window.advance(0)
        assertTrue(window.shows("Today"))
    }

    @Test
    fun theOpenAlbumFollowsNewPhotosAndAnEmptyOneDoesNotOpen() {
        val source = editable()
        val (window, model) = open(source)
        model.show(GalleryTab.Albums)
        val favourites = model.albums.first { it.key == Album.FAVOURITES }
        model.openAlbum(model.albums.first { it.name == "Download" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val before = model.album!!.items.size
        source.add(MediaItem(10_000, taken = dates.now(), bucket = "Download", mime = "image/jpeg"))
        window.advance(0)
        assertEquals(before + 1, model.album!!.items.size)
        assertEquals(10_000L, model.album!!.cover?.id)

        model.back()
        assertTrue(favourites.items.isNotEmpty(), "the samples have favourites")
        model.openAlbum(Album("empty", "Empty", emptyList()))
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertNull(model.album)
    }

    @Test
    fun anAlbumWhoseLastPhotoGoesAwayCloses() {
        val source = editable()
        source.add(MediaItem(10_000, taken = dates.now(), bucket = "Scans", mime = "image/jpeg", name = "scan1.jpg"))
        source.add(MediaItem(10_001, taken = dates.now() - 1000, bucket = "Scans", mime = "image/jpeg", name = "scan2.jpg"))
        val (window, model) = open(source)
        model.show(GalleryTab.Albums)
        model.openAlbum(model.albums.first { it.name == "Scans" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Scans"))

        // From the viewer: the first leaves its neighbour, the last leaves no photo of the album.
        model.open(model.album!!.items.first())
        window.advance(0)
        window.click("viewer-trash")
        window.advance(0)
        assertEquals(10_001L, model.viewing?.id)
        window.click("viewer-trash")
        window.advance(0)
        assertNull(model.viewing, "no photo of another album takes its place")
        assertEquals(GalleryScreen.Library, model.nav.top, "back at the albums, not on an empty screen")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Favourites"))
        assertFalse(window.shows("Scans"))

        // From the grid: everything in the album selected and moved to the trash.
        source.add(MediaItem(10_002, taken = dates.now(), bucket = "Scans", mime = "image/jpeg", name = "scan3.jpg"))
        window.advance(0)
        model.openAlbum(model.albums.first { it.name == "Scans" })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        model.toggleAll()
        assertEquals(setOf(10_002L), model.selected)
        model.trashSelected()
        window.advance(0)
        assertEquals(GalleryScreen.Library, model.nav.top)
        assertFalse(model.selecting)

        // A place opened from the search goes back to the search.
        window.click("open-search")
        window.advance(600)
        val place = model.places.last()
        model.openAlbum(place)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(GalleryScreen.OpenAlbum(place.key), model.nav.top)
        model.toggleAll()
        model.trashSelected()
        window.advance(600)
        assertEquals(GalleryScreen.Search, model.nav.top)
        assertTrue(model.places.none { it.key == place.key })
    }

    // G5: share, favourites, trash.

    @Test
    fun theHeartMakesAFavouriteThatTheAlbumShows() {
        val (window, model) = open(editable())
        val item = model.media.first { !it.favorite }
        model.open(item)
        window.advance(0)
        window.click("viewer-favourite")
        window.advance(0)
        assertTrue(model.viewing!!.favorite, "the photo shown is the favourite now")
        assertTrue(model.albums.first { it.key == Album.FAVOURITES }.items.any { it.id == item.id })
        window.click("viewer-favourite")
        window.advance(0)
        assertFalse(model.viewing!!.favorite)
    }

    @Test
    fun trashingShowsTheNextOlderPhotoAndTheTrashGivesItBack() {
        val source = editable()
        val (window, model) = open(source)
        val second = model.media[1]
        val third = model.media[2]
        model.open(second)
        window.advance(0)
        window.click("viewer-trash")
        window.advance(0)
        assertTrue(model.media.none { it.id == second.id })
        assertEquals(third, model.viewing, "the neighbour takes its place")
        assertEquals(1, model.viewingIndex)

        model.back()
        model.show(GalleryTab.Albums)
        window.advance(0)
        window.click("open-trash")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(listOf(second.id), model.trashed.map { it.id })
        assertTrue(window.shows("30 days"), "the days it has left")
        window.click("media-${second.id}")
        window.advance(0)
        assertFalse(model.canEdit, "a photo in the trash is not edited")
        window.click("viewer-restore")
        window.advance(0)
        assertTrue(model.trashed.isEmpty())
        assertNull(model.viewing, "nothing left in the trash to show")
        assertTrue(model.media.any { it.id == second.id }, "back in the library")
        assertTrue(window.shows("The trash is empty."))
    }

    @Test
    fun whatGoesToTheTrashComesBackWithUndo() {
        val (window, model) = open(editable())
        val before = model.media
        // From the viewer, which shows the photo again.
        val second = model.media[1]
        model.open(second)
        window.advance(0)
        window.click("viewer-trash")
        window.advance(0)
        assertTrue(window.shows("1 photo moved to trash"))
        assertTrue(model.media.none { it.id == second.id })
        window.clickText("Undo")
        window.advance(0)
        assertEquals(before.map { it.id }, model.media.map { it.id })
        assertEquals(second.id, model.viewing?.id)
        assertNull(model.notice)
        model.back()

        // From the grid, several at once.
        for (item in before.take(3)) model.select(item)
        window.advance(0)
        window.click("selection-trash")
        window.advance(0)
        assertFalse(model.selecting)
        assertEquals(before.drop(3).map { it.id }, model.media.map { it.id })
        assertTrue(window.shows("${countedMedia(before.take(3))} moved to trash"))
        window.clickText("Undo")
        window.advance(0)
        assertEquals(before.map { it.id }, model.media.map { it.id })
        assertNull(model.viewing, "the grid stays the grid")

        // Refused, where the system asks, nothing is said.
        (model.source as SampleMedia).confirms = false
        model.open(second)
        model.trashShown()
        window.advance(0)
        assertNull(model.notice)
    }

    @Test
    fun aRefusedConfirmationChangesNothing() {
        val source = editable()
        val (window, model) = open(source)
        val first = model.media.first()
        model.open(first)
        source.confirms = false
        model.trashShown()
        model.toggleFavorite()
        window.advance(0)
        assertEquals(first, model.viewing)
        assertEquals(first, model.media.first())
    }

    @Test
    fun deletingForGoodAndEmptyingTheTrash() {
        val source = editable()
        val (window, model) = open(source)
        val gone = model.media.take(3)
        for (item in gone) {
            model.open(model.media.first { it.id == item.id })
            model.trashShown()
            window.advance(0)
        }
        model.back()
        model.openTrash()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(3, model.trashed.size)
        model.open(model.trashed.first())
        model.deleteShown()
        window.advance(0)
        assertEquals(2, model.trashed.size)
        assertEquals(model.trashed.first(), model.viewing, "the next one in the trash")
        model.back()
        window.click("trash-empty")
        window.advance(0)
        assertTrue(window.shows("Empty the trash?"))
        window.click("confirm-action")
        window.advance(0)
        assertTrue(model.trashed.isEmpty())
        assertTrue(model.media.none { m -> gone.any { it.id == m.id } })
    }

    @Test
    fun shareMenuAndDetails() {
        val source = editable()
        val (window, model) = open(source)
        val item = model.media.first { !it.video }
        model.open(item)
        window.advance(0)
        window.click("viewer-share")
        window.advance(0)
        assertEquals(listOf(listOf(item)), source.shared)
        window.click("viewer-more")
        window.advance(0)
        window.clickText("Set as wallpaper")
        window.advance(0)
        assertEquals(listOf("wallpaper:${item.id}"), source.offered)
        window.click("viewer-more")
        window.advance(0)
        window.clickText("Details")
        window.advance(0)
        // The sheet slides up.
        window.renderFrame()
        window.advance(300)
        assertTrue(model.detailsOpen)
        assertTrue(window.shows(item.name))
        assertTrue(window.shows("${item.width} × ${item.height} (12.0 MP)"))
        assertTrue(model.back())
        assertFalse(model.detailsOpen, "back closes the details first")
        assertEquals(item, model.viewing)
    }

    // G7: selection, fast scroller, pinch.

    // A finger's time, from the window's simulated clock.
    private val touchAt: Long get() = host!!.timeNanos / 1_000_000L

    private fun HeadlessWindow.centre(key: String): Pair<Float, Float> {
        val b = boundsOf(key)
        return (b.left + b.width / 2) to (b.top + b.height / 2)
    }

    @Test
    fun aLongPressSelectsAndDraggingSelectsWhatTheFingerPasses() {
        val (window, model) = open(editable())
        val first = model.media[0]
        val third = model.media[2]
        val (x0, y0) = window.centre("media-${first.id}")
        val (x2, y2) = window.centre("media-${third.id}")
        window.window.touchDown(0, x0, y0, touchAt)
        // The window looks for a long press before a frame.
        window.advance(600)
        window.renderFrame()
        assertEquals(setOf(first.id), model.selected, "the long press selects")
        window.window.touchMove(0, (x0 + x2) / 2, (y0 + y2) / 2, touchAt)
        window.window.touchMove(0, x2, y2, touchAt)
        window.window.touchUp(0, x2, y2, touchAt)
        window.advance(0)
        assertEquals(setOf(first.id, model.media[1].id, third.id), model.selected)
        assertTrue(window.shows("3 selected"))
        assertFalse(model.viewing != null, "nothing opened")

        // A tap now adds or removes instead of opening.
        window.click("media-${model.media[1].id}")
        window.advance(0)
        assertEquals(setOf(first.id, third.id), model.selected)
        assertNull(model.viewing)
        assertTrue(model.back(), "back ends selecting")
        assertTrue(model.selected.isEmpty())
        window.advance(0)
        assertTrue(window.shows("Photos"))
    }

    @Test
    fun theGridScrollsUnderASelectingFingerAtItsEdge() {
        val (window, model) = open(editable())
        val grid = window.boundsOf("grid")
        val first = model.media[0]
        val (x, y) = window.centre("media-${first.id}")
        fun wait(millis: Long) = repeat((millis / 16).toInt()) {
            window.advance(16)
            window.renderFrame()
        }
        // The longest run from the first item on that is selected, which has to be all of it.
        fun selected(): Int = model.selected.size.also { count ->
            assertEquals(model.media.take(count).map { it.id }.toSet(), model.selected, "one run from the first on")
        }

        // A long press in the first row, at the grid's upper edge, scrolls nothing by itself.
        window.window.touchDown(0, x, y, touchAt)
        window.advance(600)
        window.renderFrame()
        window.window.touchMove(0, x + 4f, y + 6f, touchAt)
        wait(500)
        assertEquals(1, selected())
        val top = window.centre("media-${first.id}").second

        // The finger goes down to the lower edge and rests there: the grid goes on, and with it
        // the selection, also when the photo pressed is long out of sight.
        window.window.touchMove(0, x, grid.bottom - 200f, touchAt)
        wait(320)
        val inside = selected()
        wait(320)
        assertEquals(inside, selected(), "away from the edges it rests")
        window.window.touchMove(0, x, grid.bottom - 10f, touchAt)
        wait(160)
        val soon = selected()
        assertTrue(soon > inside)
        wait(2_000)
        val later = selected()
        assertTrue(later > soon + 10, "$soon, then $later")
        assertTrue(window.find { it.key == "media-${first.id}" && it.isVisible }.isEmpty(), "the photo pressed is out of sight")

        // Up at the other edge it comes back, and what it passed again is selected no more.
        window.window.touchMove(0, x, grid.top - 30f, touchAt)
        wait(10_000)
        assertEquals(1, selected())
        assertEquals(top, window.centre("media-${first.id}").second, 0.5f, "back at the top")

        // Down once more, and the finger lifts: the grid stops with it.
        window.window.touchMove(0, x, grid.bottom - 10f, touchAt)
        wait(500)
        window.window.touchUp(0, x, grid.bottom - 10f, touchAt)
        wait(100)
        val lifted = selected()
        val at = window.find { (it.key as? String)?.startsWith("media-") == true && it.isVisible }.first()
        wait(1_000)
        assertEquals(lifted, selected())
        assertEquals(at.bounds, window.find { it.key == at.key }.first().bounds, "nothing moves any more")
        assertNull(model.viewing)
    }

    @Test
    fun aDaysCheckSelectsTheDayAndAllSelectsEverything() {
        val (window, model) = open(editable())
        model.select(model.media.first())
        window.advance(0)
        val today = model.dates.day(model.media.first().taken)
        window.click("day-$today")
        window.advance(0)
        val ofToday = model.media.filter { model.dates.day(it.taken) == today }.map { it.id }.toSet()
        assertEquals(ofToday, model.selected)
        assertTrue(model.daySelected(today))
        window.click("select-all")
        window.advance(0)
        assertEquals(model.media.size, model.selected.size)
        window.click("select-all")
        window.advance(0)
        assertFalse(model.selecting, "all again unselects all")
    }

    @Test
    fun theSelectionIsSharedMadeFavouritesAndTrashed() {
        val source = editable()
        val (window, model) = open(source)
        val picked = model.media.filter { !it.favorite }.take(3)
        for (item in picked) model.select(item)
        window.advance(0)
        window.click("selection-share")
        window.advance(0)
        assertEquals(listOf(picked), source.shared)
        window.click("selection-favourite")
        window.advance(0)
        assertFalse(model.selecting, "done, selecting ends")
        assertTrue(model.media.filter { m -> picked.any { it.id == m.id } }.all { it.favorite })
        for (item in picked) model.select(item)
        window.advance(0)
        window.click("selection-trash")
        window.advance(0)
        assertTrue(model.media.none { m -> picked.any { it.id == m.id } })
        model.openTrash()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(picked.map { it.id }.toSet(), model.trashed.map { it.id }.toSet())
    }

    @Test
    fun pinchingChangesTheColumnsBetweenThreeAndSeven() {
        val (window, model) = open(editable())
        assertEquals(4, model.columnsFor(390f, 110f))
        val grid = window.boundsOf("grid")
        val cx = grid.left + grid.width / 2
        val cy = grid.top + 300f
        fun pinch(from: Float, to: Float) {
            window.window.touchDown(0, cx - from, cy, touchAt)
            window.window.touchDown(1, cx + from, cy, touchAt + 5)
            for (k in 1..6) {
                val d = from + (to - from) * k / 6
                window.window.touchMove(0, cx - d, cy, touchAt + 10 + k * 16L)
                window.window.touchMove(1, cx + d, cy, touchAt + 12 + k * 16L)
            }
            window.window.touchUp(0, cx - to, cy, touchAt + 200)
            window.window.touchUp(1, cx + to, cy, touchAt + 205)
            window.advance(1000)
            window.advance(0)
        }
        pinch(60f, 100f)
        assertEquals(3, model.columnsFor(390f, 110f), "spreading the fingers: larger cells")
        pinch(60f, 100f)
        assertEquals(3, model.columnsFor(390f, 110f), "three at the most")
        repeat(6) { pinch(120f, 60f) }
        assertEquals(7, model.columnsFor(390f, 110f), "seven at the least")
        val sevenAcross = model.rows(7).first { it is GridRow.Cells } as GridRow.Cells
        assertEquals(7, sevenAcross.items.size.coerceAtLeast(0).let { model.rows(7).filterIsInstance<GridRow.Cells>().maxOf { it.items.size } })
        assertTrue(runCatching { window.boundsOf("media-${sevenAcross.items.first().id}") }.isSuccess)
    }

    @Test
    fun pinchedColumnsAreKeptInTheSettings() {
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        val settings = SettingsStore.inMemory()
        val model = GalleryModel(asker, SampleMedia(), dates, EmptyCoroutineContext, settings)
        assertTrue(model.pinchColumns(1, 390f, 110f))
        assertEquals("5", settings["columns"])
        // The next start has the columns the user pinched to.
        val again = GalleryModel(asker, SampleMedia(), dates, EmptyCoroutineContext, settings)
        assertEquals(5, again.columnsFor(390f, 110f))
        // A saved value the grid cannot have is brought into its range.
        val odd = GalleryModel(asker, SampleMedia(), dates, EmptyCoroutineContext, SettingsStore.inMemory(mapOf("columns" to "40")))
        assertEquals(7, odd.columnsFor(390f, 110f))
        model.release(); again.release(); odd.release()
    }

    @Test
    fun theFastScrollerJumpsAndShowsTheMonth() {
        val (window, model) = open(editable())
        val strip = window.boundsOf("fast-scroller")
        val x = strip.left + strip.width / 2
        window.window.touchDown(0, x, strip.top + 10, touchAt)
        window.advance(16)
        window.window.touchMove(0, x, strip.top + 40, touchAt)
        window.advance(16)
        window.window.touchMove(0, x, strip.bottom - 5, touchAt)
        window.advance(0)
        window.renderFrame()
        val oldest = model.media.last()
        val month = model.dates.month(model.dates.day(oldest.taken))
        assertTrue(window.shows(month), "the month at the end, beside the thumb")
        window.window.touchUp(0, x, strip.bottom - 5, touchAt)
        window.advance(100)
        window.renderFrame()
        assertNull(model.viewing, "the release after a scrub opens nothing")
        assertTrue(window.shows(model.dayLabel(model.dates.day(oldest.taken))), "scrolled to the oldest photos")
        assertFalse(window.shows(month), "gone when the finger lifts")
    }

    @Test
    fun theGridShowsWhereItIsWhileItScrolls() {
        val (window, _) = open(editable())
        fun place() = window.window.scene.ops.filterIsInstance<DrawOp.Quad>().filter { it.bounds.width == 6f && it.bounds.height == 44f }
        window.renderPng()
        assertEquals(0, place().size, "a grid that lies still has nothing at its edge")
        val strip = window.boundsOf("fast-scroller")
        window.window.scroll(100f, strip.center.y, 0f, 600f)
        repeat(10) { window.advance(20); window.renderFrame() }
        val shown = place().single().bounds
        assertTrue(shown.top > strip.top && shown.bottom < strip.bottom, "$shown in $strip")
        window.window.scroll(100f, strip.center.y, 0f, 100_000f)
        repeat(10) { window.advance(20); window.renderFrame() }
        assertEquals(strip.bottom, place().single().bounds.bottom, 1f)
        repeat(80) { window.advance(20); window.renderFrame() }
        window.renderPng()
        assertEquals(0, place().size, "gone a moment after")
    }

    // G6: the default viewer.

    @Test
    fun aPictureFromAnotherAppShowsOnItsOwnAndBackLeaves() {
        val (window, model) = open(editable())
        var left = 0
        model.onLeave = { left++ }
        model.openExternal("files://chat/holiday.jpg", "image/jpeg")
        window.advance(0)
        val item = model.viewing!!
        assertTrue(item.outside)
        assertTrue(window.shows("holiday.jpg"))
        assertEquals(listOf(item), model.shown, "nothing to step to")
        model.next()
        assertEquals(item, model.viewing)
        assertFalse(model.canEdit, "a file of another app is not edited or deleted here")
        assertFalse(model.canChange)
        assertFalse(model.back(), "back returns to the other app")
        window.click("viewer-back")
        window.advance(0)
        assertEquals(1, left)
    }

    @Test
    fun aPictureOfTheLibraryShowsAmongItsNeighbours() {
        val (window, model) = open(editable())
        // A photo with neighbours on both sides in its folder: it lands over that folder's album.
        val third = model.media.first { item ->
            val folder = model.media.filter { it.bucket == item.bucket }
            folder.indexOf(item) in 1 until folder.lastIndex
        }
        val folder = model.media.filter { it.bucket == third.bucket }
        val at = folder.indexOf(third)
        model.openExternal("sample:${third.id}", "image/jpeg")
        window.advance(0)
        assertEquals(third, model.viewing, "the library's photo, not the file")
        assertFalse(model.viewing!!.outside)
        assertEquals(listOf(GalleryScreen.Library, GalleryScreen.OpenAlbum(Album.folder(third.bucket))), model.nav.stack)
        model.next()
        assertEquals(folder[at + 1], model.viewing, "the next photo of its folder")
        model.previous()
        model.previous()
        assertEquals(folder[at - 1], model.viewing)
        assertFalse(model.back(), "back from a photo another app opened goes back to that app")
    }

    @Test
    fun theSystemBackLeavesALibraryPictureAnotherAppOpened() {
        // The album the photo lies over is a screen of the stack, which takes back while there
        // is one below; here it must not, or the system's back never returns to the other app.
        val (window, model) = open(editable())
        val photo = model.media.first { !it.video }
        model.openExternal("sample:${photo.id}", "image/jpeg")
        window.advance(0)
        window.renderFrame()
        assertEquals(photo, model.viewing)
        assertTrue(model.nav.canPop, "over its album")
        assertFalse(window.window.handlesBack, "back belongs to the system")
        assertFalse(window.window.back())
        assertEquals(photo, model.viewing)
        // The details are the viewer's own: back closes them first, then is the system's again.
        model.openDetails()
        window.advance(0)
        window.renderFrame()
        assertTrue(window.window.handlesBack)
        assertTrue(window.window.back())
        window.advance(0)
        window.renderFrame()
        assertFalse(model.detailsOpen)
        assertFalse(window.window.handlesBack)
    }

    @Test
    fun aPictureOfTheLibraryFoundOnlyOnceTheLibraryIsRead() {
        // Opened before the first read: shown on its own at once, then among its neighbours.
        val source = editable()
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, dates, EmptyCoroutineContext)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r -> if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback }
        host = window
        model.openExternal("sample:5", "image/jpeg")
        window.advance(0)
        assertTrue(model.viewing!!.outside)
        model.resume()
        window.advance(0)
        assertEquals(5L, model.viewing!!.id)
        assertFalse(model.viewing!!.outside)
        assertTrue(model.shown.size > 1)
    }

    // G2: the viewer.

    @Test
    fun tappingACellOpensThePhotoAndBackGoesToTheGrid() {
        val (window, model) = open(editable())
        val first = model.media.first { !it.video }
        window.click("media-${first.id}")
        window.advance(0)
        assertEquals(first, model.viewing)
        assertTrue(window.shows(model.dates.time(first.taken)))
        assertTrue(runCatching { window.boundsOf("viewer-edit") }.isSuccess, "an Edit button")
        window.click("viewer-back")
        window.advance(0)
        assertNull(model.viewing)
        assertTrue(window.shows("Today"))
    }

    @Test
    fun theViewerStepsThroughThePhotosAndStopsAtTheEnds() {
        val (_, model) = open(editable())
        model.open(model.media.first())
        model.previous()
        assertEquals(model.media.first(), model.viewing, "nothing newer than the newest")
        model.next()
        model.next()
        assertEquals(2, model.viewingIndex)
        model.previous()
        assertEquals(1, model.viewingIndex)
        model.open(model.media.last())
        model.next()
        assertEquals(model.media.last(), model.viewing)
    }

    @Test
    fun aVideoIsOnlyShownWhereItsLibraryCannotSaveOne() {
        val (window, model) = open(object : MediaSource by editable() {
            override val canEditVideos get() = false
        })
        model.open(model.media.first { it.video })
        window.advance(0)
        assertFalse(model.canEdit)
        assertTrue(runCatching { window.boundsOf("viewer-edit") }.isFailure, "no Edit button")
        model.edit()
        assertNull(model.editor)
    }

    // G2: pages that follow the finger, zoom, pulls.

    // A landscape photo with photos on both sides, opened as a tap on its cell opens it.
    private fun openLandscape(window: HeadlessWindow, model: GalleryModel): MediaItem {
        val item = (1 until model.media.size - 1).map { model.media[it] }.first { !it.video && it.width > it.height && !model.media[model.media.indexOf(it) + 1].video }
        model.open(item)
        window.settle()
        return item
    }

    // One finger from (x0, y0) to (x1, y1) in [millis]; without [fling] it rests before it lifts.
    private fun HeadlessWindow.drag(x0: Float, y0: Float, x1: Float, y1: Float, millis: Long = 160, fling: Boolean = false) {
        // A finger lands on what the last frame showed.
        renderFrame()
        val t = touchAt
        window.touchDown(0, x0, y0, t)
        for (k in 1..8) window.touchMove(0, x0 + (x1 - x0) * k / 8, y0 + (y1 - y0) * k / 8, t + millis * k / 8)
        if (!fling) window.touchMove(0, x1, y1, t + millis + 150)
        window.touchUp(0, x1, y1, t + millis + if (fling) 8 else 160)
        advance(0)
    }

    private fun HeadlessWindow.tap(x: Float, y: Float) {
        renderFrame()
        val t = touchAt
        window.touchDown(0, x, y, t)
        window.touchUp(0, x, y, t + 40)
        advance(50)
    }

    // The viewer's picture nearest the middle of the screen; the grid's thumbnails under it are smaller.
    private fun HeadlessWindow.photo(): Rect =
        pictures().map { it.bounds }.filter { it.width > 150f }.minBy { kotlin.math.abs(it.center.x - 195f) }

    @Test
    fun zoomKeepsThePointUnderTheFingersAndStaysInsideItsLimits() {
        val stage = Size(390f, 800f)
        val fit = Size(390f, 292.5f)
        val zoomed = PhotoZoom().about(100f, 50f, 2f, fit, stage)
        // The point 100, 50 from the middle is at the same place on the photo before and after.
        assertEquals(100f, zoomed.x + (100f - zoomed.x), 0.01f)
        assertEquals(-100f, zoomed.x, 0.01f)
        assertEquals(0f, zoomed.y, 0.01f, "the photo, still lower than the screen, stays centred")
        assertEquals(MAX_ZOOM, PhotoZoom().about(0f, 0f, 100f, fit, stage).scale)
        assertEquals(1f, zoomed.about(0f, 0f, 0.2f, fit, stage).scale)
        val (atEdge, rest) = zoomed.panned(300f, 0f, fit, stage)
        assertEquals(195f, atEdge.x, 0.01f, "(780 − 390) / 2 to either side")
        assertEquals(5f, rest, 0.01f, "what is left goes to the pages")
        assertEquals(Size(390f, 292.5f), fitted(4000, 3000, stage))
        assertEquals(Size(390f, 520f), fitted(3000, 4000, stage))
    }

    @Test
    fun thePagesFollowTheFingerAndTurnBySwipeOrFlick() {
        val (window, model) = open(editable())
        val item = openLandscape(window, model)
        val index = model.viewingIndex
        assertEquals(195f, window.photo().center.x, 0.5f)
        // Half way through a swipe the photo has moved with the finger.
        val t = touchAt
        window.window.touchDown(0, 300f, 400f, t)
        for (k in 1..5) window.window.touchMove(0, 300f - 20f * k, 400f, t + 16L * k)
        assertEquals(95f, window.photo().center.x, 1f)
        window.window.touchMove(0, 200f, 400f, t + 300)
        window.window.touchUp(0, 200f, 400f, t + 400)
        window.settle()
        assertEquals(index + 1, model.viewingIndex, "100 of 390 is past the turn")
        assertEquals(195f, window.photo().center.x, 0.5f)
        // A short slow drag goes back; the same distance flicked turns.
        window.drag(200f, 400f, 240f, 400f)
        window.settle()
        assertEquals(index + 1, model.viewingIndex)
        window.drag(200f, 400f, 240f, 400f, millis = 40, fling = true)
        window.settle()
        assertEquals(item, model.viewing)
        // At the newest photo, a swipe towards newer ones goes nowhere.
        model.open(model.media.first())
        window.settle()
        window.drag(100f, 400f, 300f, 400f)
        window.settle()
        assertEquals(0, model.viewingIndex)
    }

    @Test
    fun thePagesGoOnAsFastAsTheFinger() {
        val (window, model) = open(editable())
        openLandscape(window, model)
        val index = model.viewingIndex
        window.renderFrame()
        window.window.touchDown(0, 350f, 400f, touchAt)
        for (k in 1..20) {
            window.advance(8)
            window.window.touchMove(0, 350f - 8f * k, 400f, touchAt)
            window.renderFrame()
        }
        val lifted = window.photo().center.x
        window.window.touchUp(0, 190f, 400f, touchAt)
        assertEquals(index + 1, model.viewingIndex)
        window.advance(8)
        window.renderFrame()
        val step = lifted - window.pictures().map { it.bounds.center.x }.minBy { kotlin.math.abs(it - (lifted - 8f)) }
        assertTrue(step in 5f..16f, "8 px a frame are the finger's, was $step")
        window.settle()
        assertEquals(195f, window.photo().center.x, 0.5f)
    }

    @Test
    fun aDoubleTapZoomsAPinchStopsAtTheLimitAndAZoomedPhotoPans() {
        val (window, model) = open(editable())
        val item = openLandscape(window, model)
        window.tap(195f, 400f)
        window.tap(195f, 400f)
        window.settle()
        assertEquals(390f * DOUBLE_TAP_ZOOM, window.photo().width, 1f)
        assertTrue(runCatching { window.boundsOf("viewer-back") }.isSuccess, "a double tap leaves the bars")
        // Zoomed, a drag pans the photo instead of turning the page.
        window.drag(150f, 400f, 250f, 420f)
        window.settle()
        assertEquals(item, model.viewing)
        assertEquals(295f, window.photo().center.x, 1f)
        // Past the edge (292.5 from the middle) the rest of the drag turns the page.
        window.drag(100f, 400f, 380f, 400f)
        window.settle()
        assertEquals(model.media[model.media.indexOf(item) - 1], model.viewing)
        assertEquals(390f, window.photo().width, 1f, "the next photo shows at its fitted size")
        // Spreading two fingers again and again stops at the most zoom.
        repeat(4) {
            val s = touchAt
            window.window.touchDown(0, 145f, 400f, s)
            window.window.touchDown(1, 245f, 400f, s + 5)
            for (k in 1..6) {
                window.window.touchMove(0, 145f - 20f * k, 400f, s + 10 + 16L * k)
                window.window.touchMove(1, 245f + 20f * k, 400f, s + 12 + 16L * k)
            }
            window.window.touchUp(0, 25f, 400f, s + 200)
            window.window.touchUp(1, 365f, 400f, s + 205)
            window.settle()
        }
        assertEquals(390f * MAX_ZOOM, window.photo().width, 1f)
        window.tap(195f, 400f)
        window.tap(195f, 400f)
        window.settle()
        assertEquals(390f, window.photo().width, 1f, "a double tap zoomed in goes back")
    }

    @Test
    fun aZoomedPhotoKeepsItsPictureWhileItsNeighboursAreThereToo() {
        // Seen on a phone (3 pixels to one, 12 MP photos): the zoomed photo and the two beside it
        // take more than the 64 MB that pictures may, and each one that came drove out another,
        // so that the photo flickered between sharp and nothing for as long as it was zoomed.
        val loads = ArrayList<String>()
        val pixels = square(4, 3).platformImage
        val source = SampleMedia(picture = { item, w, h ->
            // As a phone decodes: whole, half or a quarter of the photo, whichever covers the box.
            var sample = 1
            while (item.width / (sample * 2) >= w && item.height / (sample * 2) >= h) sample *= 2
            if (w > 400) loads += "${item.id} ${item.width / sample}"
            Image(item.width / sample, item.height / sample, pixels)
        })
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, dates, EmptyCoroutineContext)
        window = HeadlessWindow(360, 780, scale = 3f, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        host = window
        model.resume()
        window.advance(0)
        val item = openLandscape(window, model)
        window.tap(180f, 390f)
        window.tap(180f, 390f)
        window.settle()
        window.pictures()
        loads.clear()
        // A finger moves the photo a little: every frame paints it again.
        val touched = touchAt
        window.window.touchDown(0, 180f, 390f, touched)
        for (k in 1..30) {
            window.window.touchMove(0, 180f + 2f * k, 390f, touched + 16L * k)
            val shown = window.renderFrame().ops.filterIsInstance<DrawOp.Picture>().maxBy { it.bounds.width }
            assertEquals(item.width, shown.image.width, "the sharp picture in frame $k")
            window.advance(16)
        }
        window.window.touchUp(0, 240f, 390f, touched + 500)
        assertEquals(emptyList<String>(), loads, "nothing is loaded again")
    }

    @Test
    fun aTapHidesTheBarsAPullUpShowsTheDetailsAndAPullDownCloses() {
        val (window, model) = open(editable())
        val item = model.media.filter { !it.video && it.id % 3 == 0L }[1]
        model.open(item)
        window.settle()
        window.tap(195f, 400f)
        window.advance(400)
        assertTrue(runCatching { window.boundsOf("viewer-back") }.isFailure, "a tap hides the bars")
        window.tap(195f, 400f)
        window.advance(400)
        assertTrue(runCatching { window.boundsOf("viewer-back") }.isSuccess, "and another shows them")
        // Pulled up, the details come with what the photo's own data says.
        window.drag(195f, 500f, 195f, 380f)
        window.settle()
        assertTrue(model.detailsOpen)
        assertTrue(window.shows("Sample camera"))
        val at = dev.kpui.examples.apps.gallery.samplePositionOf(item)!!
        assertTrue(window.shows(dev.kpui.examples.apps.gallery.PlaceIndex.exact(at.latitude, at.longitude)))
        model.back()
        window.settle()
        // Pulled down a little, the photo comes back; further, it closes.
        window.drag(195f, 300f, 195f, 360f)
        window.settle()
        assertEquals(item, model.viewing)
        window.drag(195f, 300f, 195f, 500f)
        window.settle()
        assertNull(model.viewing)
        assertTrue(window.shows("Today"), "the grid, scrolled as it was")
    }

    @Test
    fun thePhotoGrowsFromItsCell() {
        val (window, model) = open(editable())
        val item = model.media.first { !it.video && it.width > it.height }
        val cell = window.boundsOf("media-${item.id}")
        window.click("media-${item.id}")
        window.advance(0)
        window.renderFrame()
        window.advance(120)
        // Half way, between the cell's 96 and the screen's 390 (the next photo waits beside the screen).
        val growing = window.pictures().map { it.bounds }.filter { it.width > cell.width + 4f && it.left < 390f }.maxBy { it.width }
        assertTrue(growing.width < 380f, "still growing: $growing")
        window.settle()
        assertEquals(390f, window.photo().width, 1f)
        // Swiped away and back, it shows at once instead of growing out of its cell again.
        window.drag(300f, 400f, 100f, 400f)
        window.settle()
        assertTrue(model.viewing != item)
        window.drag(100f, 400f, 300f, 400f)
        assertEquals(item, model.viewing)
        window.renderFrame()
        window.advance(60)
        val shown = window.pictures().map { it.bounds }.filter { it.width > cell.width + 4f }
        assertTrue(shown.none { it.width < 380f }, "nothing grows: $shown")
    }

    @Test
    fun aPictureThatCannotBeReadSaysSo() {
        lateinit var broken: MediaItem
        val source = SampleMedia(picture = { item, w, h -> if (item.id == broken.id) null else square(w, h) })
        val (window, model) = open(source)
        broken = model.media.first { !it.video }
        model.open(broken)
        window.advance(0)
        window.pictures()
        window.advance(0)
        assertTrue(window.shows("This picture cannot be opened"))
        model.next()
        window.settle()
        window.pictures()
        assertFalse(window.shows("This picture cannot be opened"), "the next photo shows")
    }

    // G9: the edits.

    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val grey = 0xFF808080.toInt()

    // r g b
    // w k x
    private val sample = Pixels(3, 2, intArrayOf(red, green, blue, white, black, grey))

    private fun Pixels.rows(): List<List<Int>> = (0 until height).map { y -> (0 until width).map { x -> this[x, y] } }

    @Test
    fun turningMirroringAndCroppingMovePixelsWhereTheyBelong() {
        val turned = PhotoEdit(quarterTurns = 1).apply(sample)
        assertEquals(listOf(listOf(white, red), listOf(black, green), listOf(grey, blue)), turned.rows())
        val back = PhotoEdit(quarterTurns = 3).apply(sample)
        assertEquals(listOf(listOf(blue, grey), listOf(green, black), listOf(red, white)), back.rows())
        assertEquals(listOf(listOf(grey, black, white), listOf(blue, green, red)), PhotoEdit(quarterTurns = 2).apply(sample).rows())
        assertEquals(listOf(listOf(blue, green, red), listOf(grey, black, white)), PhotoEdit(mirrored = true).apply(sample).rows())
        val cut = PhotoEdit(crop = CropBox(1f / 3f, 0f, 1f, 0.5f)).apply(sample)
        assertEquals(listOf(listOf(green, blue)), cut.rows())
        // Turned and cropped: the crop is in the turned picture.
        assertEquals(listOf(listOf(white, red)), PhotoEdit(quarterTurns = 1, crop = CropBox(0f, 0f, 1f, 1f / 3f)).apply(sample).rows())
        assertTrue(PhotoEdit().isNone)
    }

    @Test
    fun theCropTurnsAndMirrorsWithThePicture() {
        val box = CropBox(0.1f, 0.2f, 0.5f, 0.6f)
        val turnedEdit = PhotoEdit(crop = box, aspect = Aspect.ThreeFour).turned()
        assertEquals(Aspect.FourThree, turnedEdit.aspect)
        // Four turns are the picture as it was.
        var e = PhotoEdit(crop = box)
        repeat(4) { e = e.turned() }
        assertEquals(0, e.quarterTurns)
        assertEquals(box.left, e.crop.left, 1e-6f)
        assertEquals(box.bottom, e.crop.bottom, 1e-6f)
        // The kept pixels are the same whether the crop was set before or after the turn.
        val pixels = Pixels(4, 4, IntArray(16) { it or 0xFF000000.toInt() })
        val before = PhotoEdit(crop = CropBox(0f, 0f, 0.5f, 0.5f)).turned().apply(pixels)
        val after = PhotoEdit(crop = CropBox(0f, 0f, 0.5f, 0.5f)).apply(pixels)
        assertEquals(after.argb.toSet(), before.argb.toSet())
        assertEquals(CropBox(0.5f, 0.2f, 0.9f, 0.6f), box.mirrored().let { CropBox(it.left, it.top, it.right, it.bottom) })
    }

    // A picture of [w] x [h]: white under the line through its middle that falls by [degrees] to the
    // right, black over it.
    private fun horizon(w: Int, h: Int, degrees: Double): Pixels {
        val slope = kotlin.math.tan(degrees * Math.PI / 180)
        return Pixels(w, h, IntArray(w * h) { i -> if (i / w + 0.5 - h / 2.0 > slope * (i % w + 0.5 - w / 2.0)) white else black })
    }

    @Test
    fun aLeaningHorizonIsStraightened() {
        // It falls to the right by 8 degrees; turned back by as much it is level.
        for (size in listOf(200 to 120, 120 to 200)) {
            val (w, h) = size
            val level = PhotoEdit().tilted(-8f).apply(horizon(w, h, 8.0))
            assertEquals(w to h, level.width to level.height, "as large as it was")
            for (x in listOf(0, w / 3, w - 1)) {
                assertEquals(black, level[x, h / 2 - 3], "above at $x of $size")
                assertEquals(white, level[x, h / 2 + 2], "below at $x of $size")
            }
        }
        assertEquals(MAX_TILT, PhotoEdit().tilted(90f).tilt)
        assertFalse(PhotoEdit().tilted(0.5f).isNone)
    }

    @Test
    fun noEmptyCornerIsLeftHoweverFarItIsStraightened() {
        // Bright all over but for two rows and columns at the edges. Two corners of the result
        // reach just there; were the picture enlarged too little, whole corners would be dark.
        val w = 90
        val h = 60
        val source = Pixels(w, h, IntArray(w * h) { i -> if (i % w in 2 until w - 2 && i / w in 2 until h - 2) white else black })
        for (degrees in listOf(-30f, -20f, 20f, 30f)) {
            val out = PhotoEdit().tilted(degrees).apply(source)
            assertTrue(out.argb.count { it != white } < 60, "$degrees: ${out.argb.count { it != white }} pixels")
        }
    }

    @Test
    fun straighteningGoesAlongWithTurnsMirrorsAndTheCrop() {
        val pixels = Pixels(40, 30, IntArray(1200) { i -> (0xFF shl 24) or ((i % 40 * 6) shl 16) or (i / 40 * 8) })
        val edit = PhotoEdit(crop = CropBox(0.25f, 0f, 1f, 0.5f)).tilted(10f)
        fun near(a: Pixels, b: Pixels, what: String) {
            assertEquals(a.width to a.height, b.width to b.height, what)
            for (i in a.argb.indices) for (shift in listOf(0, 16)) {
                val off = (a.argb[i] shr shift and 0xFF) - (b.argb[i] shr shift and 0xFF)
                assertTrue(kotlin.math.abs(off) <= 2, "$what: $off at $i")
            }
        }
        // What is seen is turned or mirrored, whatever was done before.
        val seen = edit.apply(pixels)
        near(PhotoEdit(quarterTurns = 1).apply(seen), edit.turned().apply(pixels), "turned")
        near(PhotoEdit(mirrored = true).apply(seen), edit.flipped().apply(pixels), "mirrored")
        val mirrored = edit.flipped()
        near(PhotoEdit(quarterTurns = 1).apply(mirrored.apply(pixels)), mirrored.turned().apply(pixels), "mirrored, then turned")
        assertEquals(edit, edit.flipped().flipped())
    }

    @Test
    fun theEditorStraightensInOneStepAndBack() {
        val (window, model, _) = openEditor()
        assertTrue(window.shows("Straighten"))
        val editor = model.editor!!
        for (degrees in listOf(0.5f, 1.5f, 2.5f)) {
            editor.straighten(degrees)
            window.advance(0)
        }
        assertTrue(window.shows("+2.5\u00b0"))
        editor.undo()
        window.advance(0)
        assertEquals(0f, editor.edit.tilt, "one drag, one step")
        editor.redo()
        window.advance(0)
        window.click("edit-straight")
        window.advance(0)
        assertTrue(editor.edit.isNone, "a tap on the number takes it back")
    }

    @Test
    fun theSlidersChangeTheColours() {
        val brighter = PhotoEdit().with(Adjustment.Brightness, 0.5f).apply(sample)
        assertTrue((brighter[2, 1] and 0xFF) > (grey and 0xFF))
        val flat = PhotoEdit().with(Adjustment.Contrast, -1f).apply(sample)
        assertEquals(255 * 3 / 4f, (flat[0, 1] and 0xFF).toFloat(), 1f, "white half way to the middle grey")
        val bw = PhotoEdit().with(Adjustment.Saturation, -1f).apply(sample)
        val r = bw[0, 0]
        assertEquals(r shr 16 and 0xFF, r and 0xFF, "no saturation makes red grey")
        assertEquals(sample.argb.toList(), PhotoEdit().apply(sample).argb.toList())
    }

    // A picture from black at the left to white at the right, all of it grey.
    private fun ramp(w: Int, h: Int, from: Float = 0f, to: Float = 1f) = Pixels(w, h, IntArray(w * h) { i ->
        val v = ((from + (to - from) * (i % w) / (w - 1f)) * 255f).toInt()
        0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
    })

    private fun Pixels.light(x: Int, y: Int): Int = this[x, y] and 0xFF

    @Test
    fun highlightsAndShadowsMoveTheirPartOfTheLightAndKeepItsOrder() {
        val scale = ramp(256, 1)
        for (adjustment in listOf(Adjustment.Shadows, Adjustment.Highlights, Adjustment.Exposure)) for (value in listOf(-1f, 1f)) {
            val out = PhotoEdit().with(adjustment, value).apply(scale)
            for (x in 1 until 256) assertTrue(out.light(x, 0) >= out.light(x - 1, 0), "$adjustment $value turns the light around at $x")
        }
        val lifted = PhotoEdit().with(Adjustment.Shadows, 1f).apply(scale)
        assertTrue(lifted.light(40, 0) > 70, "the dark parts: ${lifted.light(40, 0)}")
        assertTrue(lifted.light(230, 0) - 230 < 5, "not the bright ones: ${lifted.light(230, 0)}")
        val calmed = PhotoEdit().with(Adjustment.Highlights, -1f).apply(scale)
        assertTrue(calmed.light(215, 0) < 175, "the bright parts: ${calmed.light(215, 0)}")
        assertTrue(25 - calmed.light(25, 0) < 5, "not the dark ones: ${calmed.light(25, 0)}")
        // Lifted, a dark red is a lighter red and no pink.
        val dark = Pixels(1, 1, intArrayOf(0xFF401008.toInt()))
        val red = PhotoEdit().with(Adjustment.Shadows, 1f).apply(dark)[0, 0]
        assertEquals(4f, (red shr 16 and 0xFF) / (red shr 8 and 0xFF).toFloat(), 0.2f)
    }

    @Test
    fun warmthAndTintMoveGreyTheirWay() {
        fun grey(adjustment: Adjustment, value: Float): List<Int> {
            val c = PhotoEdit().with(adjustment, value).apply(Pixels(1, 1, intArrayOf(grey)))[0, 0]
            return listOf(c shr 16 and 0xFF, c shr 8 and 0xFF, c and 0xFF)
        }
        grey(Adjustment.Warmth, 1f).let { (r, _, b) -> assertTrue(r > 128 && b < 128, "yellow") }
        grey(Adjustment.Warmth, -1f).let { (r, _, b) -> assertTrue(r < 128 && b > 128, "blue") }
        grey(Adjustment.Tint, 1f).let { (r, g, b) -> assertTrue(g < r && g < b, "pink") }
        grey(Adjustment.Tint, -1f).let { (r, g, b) -> assertTrue(g > r && g > b, "green") }
    }

    /** An edge gets steeper or softer, and a flat part stays as it is. */
    @Test
    fun sharpnessAndDefinitionWorkOnEdges() {
        val w = 200
        val edge = Pixels(w, 40, IntArray(w * 40) { if (it % w < w / 2) 0xFF505050.toInt() else 0xFFA0A0A0.toInt() })
        for (adjustment in listOf(Adjustment.Sharpness, Adjustment.Definition)) {
            val more = PhotoEdit().with(adjustment, 1f).apply(edge)
            assertTrue(more.light(w / 2, 20) > 0xA0 && more.light(w / 2 - 1, 20) < 0x50, "$adjustment steeper")
            assertEquals(0x50, more.light(5, 20), "$adjustment, far from the edge")
            val less = PhotoEdit().with(adjustment, -1f).apply(edge)
            assertTrue(less.light(w / 2, 20) < 0xA0 && less.light(w / 2 - 1, 20) > 0x50, "$adjustment softer")
        }
        assertEquals(0x50, edge.light(w / 2 - 1, 20), "the picture itself is left alone")
    }

    /** What the preview shows is what the full picture gets: the same edit at three sizes. */
    @Test
    fun aLargePictureLooksLikeItsPreview() {
        fun picture(w: Int) = Pixels(w, w / 2, IntArray(w * (w / 2)) { i ->
            val x = (i % w) * 40 / w
            val y = (i / w) * 40 / w
            if ((x + y) % 2 == 0) 0xFF406080.toInt() else 0xFFC0A060.toInt()
        })
        var edit = PhotoEdit(crop = CropBox(0.25f, 0f, 1f, 1f), filter = PhotoFilter.Film, filterStrength = 0.7f)
        for (adjustment in Adjustment.entries) if (adjustment != Adjustment.Grain) edit = edit.with(adjustment, 0.4f)
        val small = edit.apply(picture(1440))
        val large = shrunk(edit.apply(picture(4320)), small.width)
        assertEquals(small.width to small.height, large.width to large.height)
        var worst = 0
        for (y in 15 until small.height step 36) for (x in 15 until small.width step 36) {
            for (shift in listOf(0, 8, 16)) worst = maxOf(worst, abs((small[x, y] shr shift and 0xFF) - (large[x, y] shr shift and 0xFF)))
        }
        assertTrue(worst <= 3, "$worst apart")
    }

    /** On the crop panel the picture is whole, and the vignette still belongs to what will be kept. */
    @Test
    fun theVignetteSitsAroundTheCrop() {
        val flat = Pixels(100, 100, IntArray(10_000) { grey })
        val edit = PhotoEdit(crop = CropBox(0.5f, 0.5f, 1f, 1f)).with(Adjustment.Vignette, 1f)
        val whole = edit.apply(flat, cropped = false)
        val cut = edit.apply(flat)
        for ((x, y) in listOf(0 to 0, 25 to 25, 49 to 10)) assertEquals(cut.light(x, y).toFloat(), whole.light(50 + x, 50 + y).toFloat(), 1f)
        assertEquals(128f, cut.light(25, 25).toFloat(), 1f, "the middle stays")
        assertTrue(cut.light(0, 0) < 60, "the corner darkens")
        assertTrue(PhotoEdit().with(Adjustment.Vignette, -1f).apply(flat).light(0, 0) > 200, "or lightens")
    }

    @Test
    fun aFilterIsAsStrongAsItsSlider() {
        val mono = PhotoEdit(filter = PhotoFilter.Mono)
        val c = mono.apply(sample)[0, 0]
        assertEquals(c shr 16 and 0xFF, c and 0xFF, "red is grey")
        assertEquals(sample.argb.toList(), mono.copy(filterStrength = 0f).apply(sample).argb.toList())
        assertTrue(mono.copy(filterStrength = 0f).isNone, "nothing to save")
        val half = mono.copy(filterStrength = 0.5f).apply(sample)[0, 0]
        assertTrue((half shr 16 and 0xFF) in (c shr 16 and 0xFF) + 1..254)
        // Everyday colours: the pure ones of the sample have no room to become more vivid.
        val everyday = Pixels(3, 1, intArrayOf(0xFFB08060.toInt(), 0xFF6080A0.toInt(), 0xFF508050.toInt()))
        for (filter in PhotoFilter.entries) {
            val out = PhotoEdit(filter = filter).apply(everyday)
            assertTrue(out.argb.toList() != everyday.argb.toList(), "$filter does something")
            assertTrue(out.argb.all { it ushr 24 == 0xFF }, "$filter keeps it opaque")
        }
    }

    @Test
    fun autoStretchesAFlatPictureAndLeavesAGoodOne() {
        val flat = ramp(200, 20, from = 0.15f, to = 0.5f)
        val light = balancedLight(flat)
        var edit = PhotoEdit()
        for ((adjustment, value) in light) edit = edit.with(adjustment, value)
        val out = edit.apply(flat)
        assertTrue(out.light(199, 0) > 150, "brighter: ${out.light(199, 0)}")
        assertTrue(out.light(199, 0) - out.light(0, 0) > flat.light(199, 0) - flat.light(0, 0), "and wider")
        assertTrue(balancedLight(Pixels(4, 4, IntArray(16) { grey })).isEmpty(), "one colour has nothing to balance")
        assertTrue(balancedLight(ramp(200, 20)).values.all { abs(it) < 0.12f }, "a whole scale of light is left about as it is")
    }

    @Test
    fun theFiltersPanelLaysOneOverThePhoto() {
        val (window, model, _) = openEditor()
        val editor = model.editor!!
        window.click("edit-tab-filters")
        window.advance(0)
        assertTrue(window.shows("Vivid"))
        assertFalse(window.shows("Vivid  100"), "no strength without a filter")
        window.click("filter-Vivid")
        window.advance(0)
        assertEquals(PhotoFilter.Vivid, editor.edit.filter)
        assertTrue(window.shows("Vivid  100"))
        editor.filterStrength(0.6f)
        editor.filterStrength(0.4f)
        window.advance(0)
        assertTrue(window.shows("Vivid  40"))
        window.click("slider-title")
        window.advance(0)
        assertEquals(1f, editor.edit.filterStrength, "a tap on the name brings it back")
        editor.undo()
        editor.undo()
        editor.undo()
        assertEquals(PhotoEdit(), editor.edit)
        window.click("filter-Warm")
        window.advance(0)
        window.click("filter-None")
        window.advance(0)
        assertTrue(editor.edit.isNone)
    }

    @Test
    fun aPhotoHeldInTheEditorShowsHowItWas() {
        val (window, model, _) = openEditor()
        val editor = model.editor!!
        editor.show(EditTool.Adjust)
        window.advance(0)
        val at = window.boundsOf("edit-picture").center
        window.window.mouseDown(at.x, at.y)
        window.advance(0)
        assertFalse(editor.comparing, "nothing to compare yet")
        window.window.mouseUp(at.x, at.y)
        editor.adjust(Adjustment.Exposure, 0.5f)
        window.advance(0)
        window.window.mouseDown(at.x, at.y)
        window.advance(0)
        assertTrue(editor.comparing)
        assertTrue(window.shows("Before"))
        window.window.mouseUp(at.x, at.y)
        window.advance(0)
        assertFalse(editor.comparing)
        assertEquals(0.5f, editor.edit.value(Adjustment.Exposure), "only looked at")
    }

    @Test
    fun autoIsOneStepAndASecondTapTakesItBack() {
        val (window, model, _) = openEditor()
        val editor = model.editor!!
        editor.adjust(Adjustment.Grain, 0.5f)
        val before = editor.edit
        window.click("edit-tab-adjust")
        window.advance(0)
        window.click("adjust-auto")
        window.advance(0)
        assertTrue(editor.balanced)
        assertEquals(0f, editor.edit.value(Adjustment.Grain), "it starts from the picture")
        editor.undo()
        assertEquals(before, editor.edit)
        assertFalse(editor.balanced)
        editor.redo()
        window.advance(0)
        window.click("adjust-auto")
        window.advance(0)
        assertTrue(editor.edit.light.isEmpty())
    }

    // Pixels of these colours in a row.
    private fun row(vararg colours: Long) = Pixels(colours.size, 1, IntArray(colours.size) { colours[it].toInt() })

    private fun Int.parts() = listOf(this shr 16 and 0xFF, this shr 8 and 0xFF, this and 0xFF)

    @Test
    fun oneColourChangesAndTheOthersStay() {
        // A blue sky, a leaf, skin, a grey wall with a camera's noise in it, white.
        val photo = row(0xFF5A8FD0, 0xFF4F8A45, 0xFFD9A07A, 0xFF82807F, 0xFFFFFFFF)
        val sky = PhotoEdit().with(PhotoColour.Blue, ColourShift(saturation = 1f, brightness = -0.6f)).apply(photo)
        assertEquals(photo.argb.drop(1), sky.argb.drop(1), "only the sky")
        val (r, g, b) = sky[0, 0].parts()
        val (r0, g0, b0) = photo[0, 0].parts()
        assertTrue(b - r > b0 - r0, "stronger: $r $g $b")
        assertTrue(r + g + b < r0 + g0 + b0 - 60, "and darker: $r $g $b")

        val grey = PhotoColour.entries.fold(PhotoEdit()) { edit, colour -> edit.with(colour, ColourShift(saturation = -1f)) }.apply(photo)
        for (pixel in grey.argb) assertTrue(pixel.parts().let { it.max() - it.min() <= 3 }, "all of them away is grey: ${pixel.parts()}")
        val all = PhotoColour.entries.fold(PhotoEdit()) { edit, colour -> edit.with(colour, ColourShift(1f, 1f, 1f)) }.apply(photo)
        for (part in 0..2) assertTrue(abs(all[3, 0].parts()[part] - photo[3, 0].parts()[part]) <= 3, "grey has no colour to change")
        assertEquals(photo[4, 0], all[4, 0])
    }

    @Test
    fun aHueTurnsAsBrightAsItWas() {
        val leaf = row(0xFF6FA040)
        val before = PhotoColour.of(leaf[0, 0])
        assertEquals(PhotoColour.Green, before)
        fun light(c: Int) = c.parts().let { (r, g, b) -> 0.2126f * r + 0.7152f * g + 0.0722f * b }
        for (hue in listOf(-1f, -0.5f, 0.5f, 1f)) {
            val out = PhotoEdit().with(PhotoColour.Yellow, ColourShift(hue)).with(PhotoColour.Green, ColourShift(hue)).apply(leaf)[0, 0]
            assertEquals(light(leaf[0, 0]), light(out), 2f, "$hue")
        }
        val autumn = PhotoEdit().with(PhotoColour.Yellow, ColourShift(-1f)).with(PhotoColour.Green, ColourShift(-1f)).apply(leaf)[0, 0]
        val (r, g, _) = autumn.parts()
        assertTrue(r > g, "a green leaf becomes an autumn one: ${autumn.parts()}")
    }

    /** All the way around the wheel no two neighbours come apart: a sunset must not get an edge. */
    @Test
    fun aSunsetGetsNoEdges() {
        val wheel = Pixels(1536, 1, IntArray(1536) { i ->
            val on = i % 256 * 100 / 256
            val (r, g, b) = when (i / 256) {
                0 -> Triple(100, on, 0)
                1 -> Triple(100 - on, 100, 0)
                2 -> Triple(0, 100, on)
                3 -> Triple(0, 100 - on, 100)
                4 -> Triple(on, 0, 100)
                else -> Triple(100, 0, 100 - on)
            }
            0xFF000000.toInt() or ((r + 80) shl 16) or ((g + 80) shl 8) or (b + 80)
        })
        var edit = PhotoEdit()
        for ((i, colour) in PhotoColour.entries.withIndex()) {
            val to = if (i % 2 == 0) 1f else -1f
            edit = edit.with(colour, ColourShift(to, to, -to))
        }
        val out = edit.apply(wheel)
        for (i in 0 until 1536) {
            val a = out[i, 0].parts()
            val b = out[(i + 1) % 1536, 0].parts()
            // One step of the sunset is a handful here, where every slider is at an end and its
            // neighbours' at the other.
            for (part in 0..2) assertTrue(abs(a[part] - b[part]) <= 24, "$a and $b at $i")
        }
    }

    @Test
    fun theColoursPanelChangesOneAtATime() {
        val (window, model, _) = openEditor()
        val editor = model.editor!!
        window.click("edit-tab-adjust")
        window.advance(0)
        window.click("adjust-colours")
        window.advance(0)
        assertTrue(window.shows("Saturation"))
        window.click("colour-Blue")
        window.advance(0)
        for (value in listOf(0.2f, 0.4f)) editor.shift(editor.edit.shift(PhotoColour.Blue).copy(saturation = value))
        editor.shift(editor.edit.shift(PhotoColour.Blue).copy(brightness = -0.3f))
        window.advance(0)
        assertTrue(window.shows("+40") && window.shows("-30"))
        assertEquals(setOf(PhotoColour.Blue), editor.edit.colours.keys)
        editor.undo()
        assertEquals(ColourShift(saturation = 0.4f), editor.edit.shift(PhotoColour.Blue), "a slider's drag is one step")
        window.advance(0)
        window.click("colour-saturation-name")
        window.advance(0)
        assertTrue(editor.edit.isNone, "a tap on the name brings it back")

        window.click("colour-only")
        window.advance(0)
        assertTrue(editor.edit.keepsOnly(PhotoColour.Blue))
        assertEquals(7, editor.edit.colours.size)
        window.click("colour-only")
        window.advance(0)
        assertTrue(editor.edit.isNone)

        assertTrue(window.window.back())
        window.advance(0)
        assertFalse(editor.mixing, "back goes to the sliders")
        assertNotNull(model.editor, "and not out of the editor")
    }

    @Test
    fun aTapOnThePhotoChoosesItsColour() {
        val (window, model, _) = openEditor()
        val editor = model.editor!!
        window.click("edit-tab-adjust")
        window.advance(0)
        window.click("adjust-colours")
        window.advance(0)
        // The sample is red above and blue below, beside a white strip.
        fun tap(x: Float, y: Float): PhotoColour {
            val at = window.boundsOf("edit-picture")
            window.window.mouseDown(at.x + at.width * x, at.y + at.height * y)
            window.window.mouseUp(at.x + at.width * x, at.y + at.height * y)
            window.advance(0)
            return editor.colour
        }
        assertEquals(PhotoColour.Blue, tap(0.5f, 0.9f))
        assertEquals(PhotoColour.Red, tap(0.2f, 0.2f))
        assertEquals(PhotoColour.Red, tap(0.03f, 0.9f), "white is no colour")
        editor.turn()
        editor.flip()
        window.advance(0)
        assertEquals(PhotoColour.Blue, tap(0.9f, 0.5f), "where it is seen")
    }

    @Test
    fun theGridIsWhereItWasAfterTheEditor() {
        val (window, model) = open(editable())
        val grid = window.boundsOf("grid")
        window.window.scroll(grid.center.x, grid.center.y, 0f, 900f)
        window.advance(400)
        val photo = model.media.filter { !it.video }.first { item ->
            runCatching { window.boundsOf("media-${item.id}") }.getOrNull()?.let { it.y > grid.y + 40f && it.bottom < grid.bottom - 40f } == true
        }
        val before = window.boundsOf("media-${photo.id}")
        assertFalse(window.shows("Today"), "the grid is scrolled")
        window.click("media-${photo.id}")
        window.advance(0)
        window.click("viewer-edit")
        window.advance(0)
        window.advance(0)
        assertNotNull(model.editor)
        // Left without a change, as the phone had it.
        model.closeEditor()
        window.settle()
        window.click("viewer-back")
        window.settle()
        assertNull(model.viewing)
        assertEquals(before, window.boundsOf("media-${photo.id}"), "the photo is where it was in the grid")
    }

    /** The editor is black whatever the app is: the light theme's blue is at 3.4:1 on it. */
    @Test
    fun whatIsChosenInTheEditorCanBeReadInALightAppToo() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            val (window, _, _) = openEditor(galleryThemes(mode))
            val blue = galleryThemes(ThemeMode.Dark).current.palette.accent
            for (key in listOf("edit-tab-crop", "aspect-Free")) {
                assertTrue(blue.drawn in window.coloursIn(window.boundsOf(key)), "$key, $mode")
            }
            window.dispose()
        }
    }

    private fun openEditor(themes: Themes = galleryThemes()): Triple<HeadlessWindow, GalleryModel, SampleMedia> {
        val source = editable()
        val (window, model) = open(source, themes = themes)
        val photo = model.media.first { !it.video && it.width > it.height }
        window.click("media-${photo.id}")
        window.advance(0)
        window.click("viewer-edit")
        window.advance(0)
        window.advance(0)
        return Triple(window, model, source)
    }

    /** The picture fills its stage but for the room its crop handles need, bars or not. */
    @Test
    fun theEditorsPictureLeavesItsHandlesRoom() {
        for (bars in listOf(Edges.Zero, Edges(48f, 0f, 34f, 0f))) {
            SystemAppearance.safeArea = bars
            try {
                val (window, _, _) = openEditor()
                for (turned in listOf(false, true)) {
                    if (turned) {
                        window.click("edit-turn")
                        window.advance(0)
                        window.renderFrame()
                    }
                    // Between the bar of 64 and the panel of 214.
                    val stage = Rect(0f, bars.top + 64f, 390f, 800f - bars.vertical - 64f - 214f)
                    val first = window.boundsOf("crop-TopLeft")
                    val last = window.boundsOf("crop-BottomRight")
                    assertTrue(first.left >= stage.left && first.top >= stage.top, "$first in $stage")
                    assertTrue(last.right <= stage.right && last.bottom <= stage.bottom, "$last in $stage")
                    val across = stage.width - (last.right - first.left)
                    val along = stage.height - (last.bottom - first.top)
                    assertEquals(8f, minOf(across, along), 0.6f, "as large as fits in $stage")
                }
            } finally {
                SystemAppearance.safeArea = Edges.Zero
            }
        }
    }

    @Test
    fun theEditorTurnsCropsAndUndoes() {
        val (window, model, _) = openEditor()
        val editor = assertNotNull(model.editor)
        assertEquals(64, editor.previewWidth)
        assertEquals(48, editor.previewHeight)
        assertTrue(window.shows("Save copy"))
        window.click("edit-turn")
        window.advance(0)
        assertEquals(1, editor.edit.quarterTurns)
        assertEquals(48, editor.previewWidth, "the preview turned")
        window.click("aspect-Square")
        window.advance(0)
        assertEquals(Aspect.Square, editor.edit.aspect)
        // 48 × 64 turned: a square of 48 in the middle.
        assertEquals(CropBox(0f, 0.125f, 1f, 0.875f), editor.edit.crop)
        // Dragging a corner keeps the square.
        editor.dragCorner(Corner.BottomRight, editor.edit.crop, -0.5f, 0f, last = true)
        val c = editor.edit.crop
        assertEquals(c.width * 48, c.height * 64, 0.01f)
        window.click("edit-undo")
        window.advance(0)
        assertEquals(CropBox(0f, 0.125f, 1f, 0.875f), editor.edit.crop, "the drag is one step")
        editor.undo()
        editor.undo()
        assertEquals(PhotoEdit(), editor.edit)
        editor.redo()
        assertEquals(1, editor.edit.quarterTurns)
        window.click("edit-reset")
        window.advance(0)
        assertEquals(PhotoEdit(), editor.edit)
        editor.undo()
        assertEquals(1, editor.edit.quarterTurns, "reset can be undone")
    }

    @Test
    fun aFingerDragsTheCropBoxAndItsCorners() {
        val (window, model, _) = openEditor()
        val editor = assertNotNull(model.editor)
        fun drag(id: String, dx: Float, dy: Float) {
            val at = window.boundsOf(id).center
            window.window.touchDown(0, at.x, at.y, 0)
            window.window.touchMove(0, at.x + dx / 2, at.y + dy / 2, 100)
            window.advance(16)
            window.window.touchMove(0, at.x + dx, at.y + dy, 200)
            window.advance(16)
            window.window.touchUp(0, at.x + dx, at.y + dy, 800)
            window.advance(16)
        }
        val whole = window.boundsOf("crop-box")
        drag("crop-TopLeft", whole.width / 2, whole.height / 4)
        assertEquals(0.5f, editor.edit.crop.left, 0.01f)
        assertEquals(0.25f, editor.edit.crop.top, 0.01f)
        drag("crop-box", -whole.width / 4, 0f)
        assertEquals(0.25f, editor.edit.crop.left, 0.01f)
        assertEquals(0.75f, editor.edit.crop.right, 0.01f)
        editor.undo()
        assertEquals(0.5f, editor.edit.crop.left, 0.01f, "each drag is one step to undo")
        editor.undo()
        assertEquals(PhotoEdit(), editor.edit)
    }

    @Test
    fun aSquareOfALongScreenshotIsDraggedAtThePicturesEdge() {
        val source = editable()
        // A scrolled screenshot, far taller than wide: a square of it is a thin band.
        val long = MediaItem(id = 9000, taken = dates.now(), width = 1080, height = 20_000, bucket = "Screenshots", mime = "image/png", name = "long.png")
        source.add(long)
        val (window, model) = open(source)
        model.open(model.media.first { it.id == long.id })
        model.edit()
        window.advance(0)
        window.advance(0)
        val editor = assertNotNull(model.editor)
        editor.aspect(Aspect.Square)
        val band = editor.edit.crop
        assertTrue(band.height < 0.08f, "thinner than the smallest box a drag leaves")
        // Up to the top edge, then a pull on each of its corners: the band keeps to the picture.
        editor.moveCrop(band, 0f, -1f, last = true)
        assertEquals(0f, editor.edit.crop.top)
        for (corner in Corner.entries) {
            val from = editor.edit.crop
            editor.dragCorner(corner, from, 0.3f, 0.01f, last = true)
            editor.dragCorner(corner, editor.edit.crop, -0.3f, -0.01f, last = true)
            val c = editor.edit.crop
            assertTrue(c.left >= 0f && c.top >= 0f && c.right <= 1f && c.bottom <= 1f && c.width > 0f && c.height > 0f, "$corner: $c")
            assertEquals(c.width * editor.turnedWidth, c.height * editor.turnedHeight, 0.01f, "$corner keeps the square")
        }
        // And at the bottom edge.
        editor.moveCrop(editor.edit.crop, 0f, 1f, last = true)
        assertEquals(1f, editor.edit.crop.bottom)
        for (corner in Corner.entries) editor.dragCorner(corner, editor.edit.crop, -0.2f, 0.05f, last = true)
        window.advance(0)
        assertTrue(editor.previewHeight > 0)
    }

    @Test
    fun aFilesSizeIsWrittenInTheUnitThatFitsIt() {
        val (_, model) = open()
        assertEquals("Unknown", model.sizeOf(0))
        assertEquals("830 KB", model.sizeOf(830_400))
        assertEquals("999 KB", model.sizeOf(999_499))
        assertEquals("999 KB", model.sizeOf(999_700), "as the files app says it, and not 1000 KB")
        assertEquals("3 MB", model.sizeOf(3_000_000))
        assertEquals("2.4 MB", model.sizeOf(2_449_000))
        assertEquals("999 MB", model.sizeOf(999_999_999))
        assertEquals("5.3 GB", model.sizeOf(5_321_000_000), "a long video, not 5321.0 MB")
    }

    @Test
    fun aSliderDragIsOneStepAndTheAdjustPanelShowsTheCrop() {
        val (window, model, _) = openEditor()
        val editor = assertNotNull(model.editor)
        window.click("edit-tab-adjust")
        window.advance(0)
        assertEquals(EditTool.Adjust, editor.tool)
        assertTrue(window.shows("Brightness  0"))
        editor.adjust(Adjustment.Brightness, 0.1f)
        editor.adjust(Adjustment.Brightness, 0.2f)
        editor.adjust(Adjustment.Brightness, 0.3f)
        window.advance(0)
        assertTrue(window.shows("Brightness  +30"))
        window.click("adjust-Contrast")
        editor.adjust(Adjustment.Contrast, -0.4f)
        editor.undo()
        assertEquals(0f, editor.edit.value(Adjustment.Contrast))
        assertEquals(0.3f, editor.edit.value(Adjustment.Brightness))
        editor.undo()
        assertEquals(PhotoEdit(), editor.edit)
        editor.show(EditTool.Crop)
        editor.aspect(Aspect.Square)
        editor.show(EditTool.Adjust)
        window.advance(0)
        assertEquals(48, editor.previewWidth, "cropped outside the crop panel")
        assertEquals(48, editor.previewHeight)
    }

    @Test
    fun savingMakesACopyBesideTheOriginalAndShowsIt() {
        val (window, model, source) = openEditor()
        val original = assertNotNull(model.viewing)
        val editor = assertNotNull(model.editor)
        val before = model.media.size
        editor.turn()
        editor.adjust(Adjustment.Saturation, -1f)
        window.advance(0)
        window.click("edit-save")
        window.advance(0)
        window.advance(0)
        assertNull(model.editor)
        assertEquals(before + 1, model.media.size)
        val copy = assertNotNull(model.viewing)
        assertTrue(copy.id != original.id)
        assertEquals(original.taken, copy.taken, "next to the original")
        assertEquals(original.bucket, copy.bucket)
        val saved = assertNotNull(source.saved[copy.id])
        assertEquals(48, saved.width)
        assertEquals(64, saved.height)
        val p = saved[saved.width - 1, 0]
        assertEquals(p shr 16 and 0xFF, p and 0xFF, "grey after the saturation")
        assertTrue(model.media.any { it.id == original.id }, "the original stays")
        assertFalse(source.saved.containsKey(original.id))
    }

    @Test
    fun aPhotoIsSavedOverAndItsOriginalBroughtBack() {
        val source = editable().apply { replaces = true }
        val (window, model) = open(source)
        val photo = model.media.first { !it.video && it.width > it.height }
        fun edit() {
            window.click("viewer-edit")
            repeat(3) { window.advance(300) }
        }
        fun saveOver() {
            window.click("edit-save")
            window.advance(300)
            window.clickText("Save to this photo")
            repeat(3) { window.advance(300) }
        }
        window.click("media-${photo.id}")
        window.advance(300)
        edit()
        assertFalse(model.editor!!.hasOriginal, "never saved over")
        val count = model.media.size
        val key = source.picture(photo).key

        // Whoever says no to the phone's question is back in the editor, with everything there.
        model.editor!!.turn()
        window.advance(0)
        source.confirms = false
        saveOver()
        assertEquals(1, assertNotNull(model.editor).edit.quarterTurns)
        assertFalse(window.shows("could not be saved"))
        source.confirms = true

        saveOver()
        assertNull(model.editor)
        assertEquals(count, model.media.size, "no copy")
        val edited = assertNotNull(model.viewing)
        assertEquals(photo.id, edited.id)
        assertEquals(photo.taken, edited.taken)
        assertEquals(48 to 64, edited.width to edited.height)
        assertTrue(source.picture(edited).key != key, "the picture it was is not shown for the one it is")
        assertTrue(window.shows("can bring the original back"))

        // Saved over a second time, the original is still the first one.
        edit()
        assertTrue(model.editor!!.hasOriginal)
        model.editor!!.flip()
        window.advance(0)
        assertTrue(window.shows("Reset"))
        saveOver()
        edit()
        window.click("edit-original")
        window.advance(300)
        window.clickText("Bring back")
        repeat(3) { window.advance(300) }
        assertNull(model.editor)
        assertEquals(photo.width to photo.height, model.viewing!!.width to model.viewing!!.height)
        assertTrue(source.saved.isEmpty(), "the made-up pixels again")
        edit()
        assertFalse(model.editor!!.hasOriginal)
    }

    @Test
    fun leavingAnEditedPhotoAsksFirst() {
        val (window, model, source) = openEditor()
        val editor = assertNotNull(model.editor)
        editor.turn()
        window.advance(0)
        assertTrue(window.window.back())
        window.advance(0)
        assertTrue(window.shows("Discard your changes?"))
        window.clickText("Keep editing")
        window.advance(300)
        assertEquals(editor, model.editor)
        assertFalse(editor.edit.isNone)
        window.click("edit-close")
        window.advance(0)
        window.click("confirm-action")
        window.advance(0)
        assertNull(model.editor)
        assertNotNull(model.viewing, "back on the photo")
        assertTrue(source.saved.isEmpty())
        // Without a change the cross closes at once.
        window.advance(300)
        window.click("viewer-edit")
        window.advance(0)
        window.advance(0)
        window.click("edit-close")
        window.advance(0)
        assertNull(model.editor)
    }

    @Test
    fun aCopyThatCannotBeSavedSaysSoAndKeepsTheChanges() {
        val sample = editable()
        var full = true
        val (window, model) = open(object : MediaSource by sample {
            override suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? {
                if (full) throw java.io.IOException("write failed: ENOSPC (No space left on device)")
                return sample.saveCopy(item, pixels)
            }

            override suspend fun lacksRoom(item: MediaItem) = full
        })
        window.click("media-${model.media.first { !it.video }.id}")
        window.advance(0)
        window.click("viewer-edit")
        window.advance(0)
        window.advance(0)
        val editor = assertNotNull(model.editor)
        editor.turn()
        window.advance(0)
        window.click("edit-save")
        window.advance(0)
        window.advance(0)
        assertTrue(window.shows("The copy could not be saved."))
        assertTrue(window.shows("too little"))
        assertEquals(editor, model.editor, "the changes stay open")
        full = false
        window.click("edit-save")
        window.advance(0)
        window.advance(0)
        assertNull(model.editor)
        assertEquals(1, sample.saved.size)
    }

    @Test
    fun aCopyThatFailsForAnotherReasonDoesNotBlameTheStorage() {
        val sample = editable()
        val (window, model) = open(object : MediaSource by sample {
            override suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? = error("the codec gave up")
        })
        window.click("media-${model.media.first { !it.video }.id}")
        window.advance(0)
        window.click("viewer-edit")
        window.advance(0)
        window.advance(0)
        assertNotNull(model.editor).turn()
        window.advance(0)
        window.click("edit-save")
        window.advance(0)
        window.advance(0)
        assertTrue(window.shows("The copy could not be saved."))
        assertFalse(window.shows("too little"))
    }

    @Test
    fun anUneditedPhotoIsNotSavedAndBackLeavesTheEditor() {
        val (window, model, source) = openEditor()
        window.click("edit-save")
        window.advance(0)
        assertTrue(source.saved.isEmpty())
        assertTrue(model.back())
        assertNull(model.editor)
        assertNotNull(model.viewing)
    }

    /** What a browser gives a page: a folder's pictures, in Firefox to be read only. */
    @Test
    fun aFolderToBeReadOffersNoTrashAndOtherPlaces() {
        val sample = SampleMedia(picture = { _, w, h -> square(w, h) })
        var opened = 0
        val (window, model) = open(object : MediaSource by sample {
            override val folderName get() = "Trip"
            override val others = listOf(OpenPlace("Another folder", "") { opened++ }, OpenPlace("Locked", "") { throw SaidException("It is locked") })
            override val canTrash get() = false
            override val canSetAsWallpaper get() = false
        })
        assertTrue(window.shows("Trip"))
        window.click("photos-more")
        window.advance(0)
        window.clickText("Another folder")
        window.advance(0)
        assertEquals(1, opened)
        window.click("photos-more")
        window.advance(0)
        window.clickText("Locked")
        window.advance(0)
        assertTrue(window.shows("It is locked."))

        model.show(GalleryTab.Albums)
        window.renderFrame()
        assertTrue(window.find { it.key == "open-trash" }.isEmpty())
        model.show(GalleryTab.Photos)
        model.select(model.media.first())
        window.renderFrame()
        assertTrue(window.find { it.key == "selection-share" }.isNotEmpty())
        assertTrue(window.find { it.key == "selection-trash" }.isEmpty())
        model.clearSelection()

        val video = model.media.first { it.video }
        model.open(video)
        window.advance(0)
        window.renderFrame()
        assertTrue(window.find { it.key == "viewer-share" }.isNotEmpty())
        assertTrue(window.find { it.key == "viewer-trash" }.isEmpty())
        assertTrue(model.video!!.playing)
        window.window.keyDown(Keys.Space)
        assertFalse(model.video!!.playing, "a key works without a click into the viewer")
        window.click("viewer-more")
        window.advance(0)
        assertTrue(window.shows("Open with"))
        assertFalse(window.shows("Set as wallpaper"))
        window.window.keyDown(Keys.Escape)
        window.advance(0)
        assertFalse(window.shows("Open with"))
        assertEquals(video, model.viewing, "only the menu closes")
        window.window.keyDown(Keys.Escape)
        assertNull(model.viewing)
    }

    /** The library of a folder says nothing of a video's size: the player does, and the box closes around the picture. */
    @Test
    fun aVideoOfUnknownSizeIsFittedOnceItsPlayerKnows() {
        val sample = SampleMedia(picture = { _, w, h -> square(w, h) })
        val (window, model) = open(object : MediaSource by sample {
            override suspend fun media(previous: MediaSnapshot?) =
                sample.media(null).let { all -> MediaSnapshot(all.items.map { if (it.video) it.copy(width = 0, height = 0) else it }) }
        })
        val video = model.media.first { it.video }
        model.open(video)
        window.settle()
        fun box() = window.find { it.key == "video-${video.id}" }.single().bounds
        val stage = box()
        assertTrue(stage.height > stage.width, "$stage")
        model.video!!.sized(400, 200)
        window.renderFrame()
        val box = box()
        assertEquals(stage.width, box.width)
        assertEquals(stage.width / 2, box.height, 1f)
        assertEquals(stage.top + stage.height / 2, box.top + box.height / 2, 1f)
    }

    @Test
    fun aLongReadSaysHowFarItIs() {
        val sample = SampleMedia(picture = { _, w, h -> square(w, h) })
        val ready = CompletableDeferred<Unit>()
        val (window) = open(object : MediaSource by sample {
            override val progress get() = 1152 to 6000
            override suspend fun media(previous: MediaSnapshot?) = sample.media(previous).also { ready.await() }
        })
        assertTrue(window.shows("1152 of 6000 photos read."))
        ready.complete(Unit)
        window.advance(0)
        assertFalse(window.shows("1152 of 6000 photos read."))
        assertTrue(window.shows("Yesterday"))
    }

    @Test
    fun aCopysTimeZoneIsWrittenInAsciiDigitsWhateverThePhonesLanguage() {
        val before = java.util.Locale.getDefault()
        try {
            // Egypt's Arabic writes numbers as ٠١٢, also through `"%02d".format(...)`.
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals("+02:00", exifOffset(120))
            assertEquals("-03:30", exifOffset(-210))
            assertEquals("+00:00", exifOffset(0))
            assertEquals("+14:00", exifOffset(840))
            assertEquals("+05:45", exifOffset(345))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }
}
