package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.GridRow
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.SamplePermissions
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jetbrains.skia.Surface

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

    private fun open(
        source: SampleMedia = SampleMedia(picture = { _, w, h -> square(w, h) }),
        grant: (String) -> PermissionState = { PermissionState.Granted },
        width: Int = 390,
    ): Pair<HeadlessWindow, GalleryModel> {
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, dates)
        window = HeadlessWindow(width, 800, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith(grant)) else r.fallback
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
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
    fun aPhoneHasFourColumnsAndAWideWindowMore() {
        val (phone, model) = open()
        assertTrue(phone.shows("Today"))
        // (390 − 3 gaps of 2) / 4, the first thumbnail top left.
        assertEquals(96f, phone.pictures().first().bounds.width)
        phone.dispose()
        host = null
        val (wide, _) = open(width = 1100)
        // 1100 / 110 = 10 columns.
        // Whole pixels: (1100 − 9 gaps of 2) / 10 = 108.2.
        assertEquals(108.2f, wide.pictures().first().bounds.width, 0.5f)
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
}
