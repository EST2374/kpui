package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Album
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryScreen
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.PlaceIndex
import dev.kpui.examples.apps.gallery.PlacesState
import dev.kpui.examples.apps.gallery.Position
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.samplePositionOf
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** G8 of APPS-ROADMAP.md: searching the gallery by album, date, file name and place. */
class GallerySearchTest {
    private val staleReads = ArrayList<StaleRead>()
    private val windows = ArrayList<HeadlessWindow>()
    private val dates = SampleDates()
    private val folder: File = Files.createTempDirectory("kpui-places").toFile()

    @BeforeTest
    fun fresh() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        windows.forEach { it.dispose() }
        Kpui.staleReadCheck = null
        folder.deleteRecursively()
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    // [towns]: whether the user turned the towns' names on before; off is how the app comes.
    private fun open(
        source: SampleMedia = SampleMedia(),
        placesFile: File? = null,
        towns: Boolean = false,
        settings: SettingsStore = SettingsStore.inMemory(if (towns) mapOf("places.towns" to "true") else emptyMap()),
    ): Pair<HeadlessWindow, GalleryModel> {
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, dates, EmptyCoroutineContext, settings, placesFile)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        windows += window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.search(text: String) {
        window.textInput(text)
        advance(0)
        renderFrame()
    }

    @Test
    fun theSearchFindsAnAlbumByTheStartOfAWordOfItsName() {
        val (window, model) = open()
        window.click("open-search")
        window.advance(600)
        assertEquals(GalleryScreen.Search, model.nav.top)
        window.search("whats")
        val whatsApp = model.media.filter { it.bucket == "WhatsApp Images" }
        assertTrue(whatsApp.isNotEmpty())
        assertEquals(whatsApp, model.found)
        assertEquals(listOf("WhatsApp Images"), model.foundAlbums.map { it.name })
        assertTrue(window.shows("WhatsApp Images"), "the album as a chip")
        // Inside a word does not count: "apps" is not the start of one.
        window.search("x")
        assertTrue(model.found.isEmpty())
        assertTrue(window.shows("Nothing found for \"whatsx\"."))
    }

    @Test
    fun aYearOrAMonthFindsWhatWasTakenThen() {
        val (window, model) = open()
        window.click("open-search")
        window.advance(600)
        // The made-up media go back about eight months from December 2026.
        window.search("2026")
        assertEquals(model.media, model.found)
        window.search(" nov")
        val november = model.media.filter { dates.month(dates.day(it.taken)) == "November 2026" }
        assertTrue(november.isNotEmpty())
        assertEquals(november, model.found)
        // The results by day, under their headers, as the photos are.
        assertTrue(window.shows(model.dayLabel(dates.day(model.found.first().taken))))
        window.search("ember 2025")
        assertTrue(model.found.isEmpty(), "no photo of 2025")
    }

    @Test
    fun aFileNameIsFoundByAnyPartOfIt() {
        val (window, model) = open()
        window.click("open-search")
        window.advance(600)
        window.search("img_1007")
        assertEquals(listOf("IMG_1007.jpg"), model.found.map { it.name })
        window.search(" video")
        assertTrue(model.found.isEmpty(), "IMG_1007 is a photo")
    }

    @Test
    fun opensAPhotoAmongTheResultsAndBackLeavesTheSearch() {
        val (window, model) = open()
        window.click("open-search")
        window.advance(600)
        window.search("download")
        val found = model.found
        assertTrue(found.size > 2)
        model.open(found[0])
        model.next()
        assertEquals(found[1], model.viewing, "the viewer steps through the results only")
        assertTrue(model.back())
        assertTrue(model.back(), "back from the search")
        assertEquals(GalleryScreen.Library, model.nav.top)
        assertFalse(model.back())
    }

    @Test
    fun theEmptyFieldSaysWhatCanBeSearchedBy() {
        val (window, _) = open()
        window.click("open-search")
        window.advance(600)
        window.renderFrame()
        assertTrue(window.shows("Album, month, year or file name"))
        assertFalse(window.shows("Search by album, month, year or file name."), "not a second time under the field")

        val (named, _) = open(towns = true)
        named.click("open-search")
        named.advance(600)
        named.renderFrame()
        assertTrue(named.shows("Album, month, year, place or file name"))
    }

    @Test
    fun theSearchListsThePlacesTheMostPhotosWereTakenAtFirst() {
        val source = SampleMedia()
        val (window, model) = open(source, towns = true)
        assertEquals(PlacesState.Idle, model.placesState, "nothing is read before the search opens")
        assertEquals(0, source.positionReads)
        window.click("open-search")
        window.advance(600)
        window.renderFrame()
        assertEquals(PlacesState.Done, model.placesState)
        val expected = model.media.filter { samplePositionOf(it) != null }
        assertEquals(expected.size, model.places.sumOf { it.items.size })
        assertEquals(listOf("Vienna", "Graz", "Lisbon", "Salzburg").sorted(), model.places.map { it.name }.sorted())
        assertEquals("Vienna", model.places.first().name)
        val counts = model.places.map { it.items.size }
        assertEquals(counts.sortedDescending(), counts)
        assertTrue(window.shows("Places"))
        assertTrue(window.shows("Vienna"))
        // A town is asked for once per cell of about 2 km, not once per photo.
        assertTrue(source.townReads < 30, "${source.townReads} towns asked")

        window.click("album-${Album.place("Graz")}")
        window.advance(0)
        val graz = model.album!!
        assertEquals("Graz", graz.name)
        assertTrue(graz.items.all { samplePositionOf(it)!!.latitude < 47.2 })
        model.open(graz.items.first())
        assertEquals(graz.items, model.shown)
    }

    @Test
    fun theNameOfAPlaceFindsThePhotosTakenThere() {
        val (window, model) = open(towns = true)
        window.click("open-search")
        window.advance(600)
        window.search("lisb")
        val lisbon = model.places.first { it.name == "Lisbon" }
        assertEquals(lisbon.items, model.found)
        assertEquals(listOf(Album.place("Lisbon")), model.foundAlbums.map { it.key })
        assertEquals("Lisbon", model.townOf(lisbon.items.first()))
    }

    @Test
    fun withoutAGeocoderPlacesAreNamedByTheirCoordinates() {
        val source = SampleMedia().apply { geocodes = false }
        val (window, model) = open(source, towns = true)
        window.click("open-search")
        window.advance(600)
        assertNull(model.townOf(model.places.first().items.first()), "coordinates are no town's name")
        assertTrue(model.places.isNotEmpty())
        assertTrue(model.places.all { it.name.contains("° N") && (it.name.endsWith("° E") || it.name.endsWith("° W")) }, model.places.map { it.name }.toString())
        assertEquals("48.2° N, 16.4° E", PlaceIndex.coarse(Position(48.2082, 16.3738)))
        assertEquals("38.7° N, 9.1° W", PlaceIndex.coarse(Position(38.7223, -9.1393)))
        assertEquals("48.2082° N, 16.3738° E", PlaceIndex.exact(48.2082, 16.3738))
        // Greenwich, a few steps west of the meridian, and a boat on the equator: no "5.0E-4".
        assertEquals("51.4779° N, 0.0005° W", PlaceIndex.exact(51.4779, -0.0005))
        assertEquals("0.0001° S, 6.5° E", PlaceIndex.exact(-0.0001, 6.5))
        assertEquals("0.0° N, 0.0° E", PlaceIndex.coarse(Position(0.0004, 0.0004)))
    }

    @Test
    fun noTownIsAskedForUntilTheUserTurnsTheNamesOn() {
        val source = SampleMedia()
        val settings = SettingsStore.inMemory()
        val (window, model) = open(source, settings = settings)
        assertFalse(model.townNames, "off is how the app comes")
        window.click("open-search")
        window.advance(600)
        window.renderFrame()
        assertEquals(PlacesState.Done, model.placesState)
        assertTrue(source.positionReads > 0, "the places are found on the phone itself")
        assertEquals(0, source.townReads, "the geocoder learns nothing")
        assertTrue(model.places.all { it.name.contains("°") }, model.places.map { it.name }.toString())
        assertNull(model.townOf(model.places.first().items.first()))

        window.click("town-names")
        window.advance(600)
        assertTrue(model.townNames)
        assertEquals("true", settings["places.towns"], "kept for the next start")
        assertTrue(source.townReads > 0)
        assertEquals("Vienna", model.places.first().name)
        assertTrue(window.shows("Vienna"))
    }

    @Test
    fun turnedOffTheCoordinatesAreBackAndNothingIsAskedForAnyMore() {
        val source = SampleMedia()
        val file = File(folder, "places.txt")
        val (window, model) = open(source, file, towns = true)
        window.click("open-search")
        window.advance(600)
        window.renderFrame()
        val asked = source.townReads
        assertTrue(asked > 0)

        window.click("town-names")
        window.advance(600)
        assertFalse(model.townNames)
        assertTrue(model.places.all { it.name.contains("°") }, "also where the town is known")
        // A new photo in a place nobody asked about.
        source.add(MediaItem(id = 9_999, taken = model.media.first().taken + 60_000, bucket = "Camera", name = "IMG_9999.jpg"))
        window.advance(600)
        assertEquals(asked, source.townReads)

        // On again: the towns found before are known without asking.
        window.renderFrame()
        window.click("town-names")
        window.advance(600)
        assertEquals("Vienna", model.places.first().name)
        assertTrue(source.townReads <= asked + 1, "${source.townReads} towns asked, $asked before")
    }

    @Test
    fun anOpenPlaceStaysOpenWhenItGetsItsTownsName() {
        val (window, model) = open()
        window.click("open-search")
        window.advance(600)
        val place = model.places.first()
        model.openAlbum(place)
        window.advance(600)
        model.showTownNames(true)
        window.advance(600)
        val open = model.album
        assertEquals("Vienna", open?.name)
        assertTrue(open!!.items.containsAll(place.items.take(1)))
    }

    @Test
    fun withoutAGeocoderTheNamesAreNotOffered() {
        val (window, model) = open(SampleMedia().apply { geocodes = false })
        window.click("open-search")
        window.advance(600)
        window.renderFrame()
        assertTrue(model.places.isNotEmpty())
        assertFalse(window.shows("Show town names"))
    }

    @Test
    fun withoutLeaveToReadPositionsTheSearchSaysSo() {
        val source = SampleMedia().apply { locates = false }
        val (window, model) = open(source)
        window.click("open-search")
        window.advance(600)
        window.renderFrame()
        assertEquals(PlacesState.NotAllowed, model.placesState)
        assertEquals(0, source.positionReads)
        // Shown on more than one line: the first of them.
        assertTrue(window.shows("The app may not read where"))
        // The search by album and date works without.
        window.search("camera")
        assertTrue(model.found.isNotEmpty())
    }

    @Test
    fun positionsAndTownsAreReadOnceAndKeptForTheNextStart() {
        val file = File(folder, "places.txt")
        val first = SampleMedia()
        val (window, model) = open(first, file, towns = true)
        window.click("open-search")
        window.advance(600)
        val places = model.places.map { it.name to it.items.size }
        assertTrue(first.positionReads > 0)
        assertTrue(file.isFile)

        // The next start reads nothing again and shows the same places at once.
        val second = SampleMedia()
        val (window2, model2) = open(second, file, towns = true)
        window2.click("open-search")
        window2.advance(600)
        assertEquals(places, model2.places.map { it.name to it.items.size })
        assertEquals(0, second.positionReads)
        assertEquals(0, second.townReads)

        // A new photo is read on its own, and so is one whose file was replaced (another size).
        val newest = model2.media.first()
        second.add(MediaItem(id = 9_999, taken = newest.taken + 60_000, bucket = "Camera", name = "IMG_9999.jpg"))
        window2.advance(0)
        assertEquals(1, second.positionReads)
    }

    @Test
    fun aCompactedFileKeepsOnlyWhatTheMediaStillHave() {
        val file = File(folder, "places.txt")
        val index = PlaceIndex(file)
        val a = MediaItem(1, 0, bytes = 10)
        val b = MediaItem(2, 0, bytes = 20)
        index.record(a, Position(48.2, 16.4))
        index.record(b, null)
        index.recordTown(PlaceIndex.cellOf(Position(48.2, 16.4)), "Wien")
        index.flush()
        index.record(a, Position(48.21, 16.41))
        index.flush()
        index.compact(listOf(a))

        val again = PlaceIndex(file)
        again.load()
        assertEquals(Position(48.21, 16.41), again.positionOf(a))
        assertFalse(again.known(b), "b is gone from the media")
        assertEquals("Wien", again.nameOf(Position(48.2, 16.4)))
        assertEquals(2, file.readLines().size)
    }
}
