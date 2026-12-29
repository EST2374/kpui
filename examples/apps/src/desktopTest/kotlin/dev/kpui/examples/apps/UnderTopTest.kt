package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.files.filesThemes
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.galleryThemes
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.notes.MemoryNoteStore
import dev.kpui.examples.apps.notes.NoteColor
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.SampleNotes
import dev.kpui.examples.apps.notes.notesThemes
import dev.kpui.examples.apps.notes.tinted
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.examples.apps.messages.MemoryBlockedNumbers
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.phone.SampleCalls
import dev.kpui.examples.apps.phone.SampleLine
import dev.kpui.examples.apps.weather.RADAR_TITLE
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import dev.kpui.examples.apps.weather.weatherThemes
import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The apps' tops (docs/LOOK.md, "The top is the page's"): no bar of its own colour; what a page
 * shows runs on under its title and the phone's status bar, behind a shade of the page's colour.
 * Each app is opened on a phone with a status bar, scrolled, and drawn into
 * `build/under-top/`, light and dark.
 */
class UnderTopTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val directory = File("build/under-top").apply { mkdirs() }

    @BeforeTest
    fun statusBar() {
        SystemAppearance.safeArea = Edges(STATUS_BAR, 0f, 0f, 0f)
    }

    @AfterTest
    fun reset() {
        windows.forEach { it.dispose() }
        SystemAppearance.safeArea = Edges.Zero
    }

    private fun open(view: () -> View): HeadlessWindow =
        HeadlessWindow(390, 800, scale = 2f, clock = VirtualClock()) { view() }.also { windows += it; it.advance(0); it.renderPng() }

    /**
     * Checks [window]'s top: [title] on the bar below the status bar, and [first], what the page
     * shows first, below the bar, [bar] high, at rest. Then scrolls the page by [by], so that
     * what it shows runs under the bar, draws it as [name], and checks that the status bar's strip
     * is still nearly the [page]'s colour, so that the clock and the signs can be read on it.
     */
    private fun checkTop(window: HeadlessWindow, name: String, title: String, page: Color, bar: Float, first: Any? = null, by: Float = 240f) {
        val heading = window.find { it.text == title && it.isVisible }.minByOrNull { it.bounds.y }
        assertTrue(heading != null && heading.bounds.y >= STATUS_BAR && heading.bounds.bottom <= STATUS_BAR + bar, "$name: \"$title\" is on the bar: ${heading?.bounds}")
        if (first != null) {
            val at = window.boundsOf(first)
            assertTrue(at.y >= STATUS_BAR + bar - 0.5f, "$name: $first lies below the bar at rest: ${at.y}")
        }
        window.window.scroll(195f, 600f, 0f, by)
        window.advance(400)
        checkStrip(window, name, page)
        if (first != null) {
            val at = window.find { it.key == first }.firstOrNull()?.bounds
            assertTrue(at == null || at.y < STATUS_BAR + bar, "$name: $first went up under the bar: $at")
        }
    }

    /** Draws [window] as [name] and checks that the status bar's strip is nearly the [page]'s colour. */
    private fun checkStrip(window: HeadlessWindow, name: String, page: Color) {
        val png = window.renderPng()
        File(directory, "$name.png").writeBytes(png)
        val image = ImageIO.read(ByteArrayInputStream(png))
        val scale = image.width / 390f
        for (x in listOf(30f, 195f, 360f)) {
            val argb = image.getRGB((x * scale).toInt(), (STATUS_BAR / 2 * scale).toInt())
            for (shift in listOf(16, 8, 0)) {
                val got = (argb shr shift) and 0xFF
                val want = (page.argb shr shift) and 0xFF
                assertTrue(abs(got - want) <= 24, "$name: the status bar's strip at x $x is the page's colour, ${argb.toUInt().toString(16)} for ${page.argb.toUInt().toString(16)}")
            }
        }
    }

    @Test
    fun theNotesRunUnderTheTitleAndTheSearch() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val model = NotesModel(MemoryNoteStore(SampleNotes.notes, SampleNotes.trash), SettingsStore.inMemory(mapOf("pinned" to SampleNotes.pinned)), SampleDates(), object : dev.kpui.examples.apps.notes.NotesPlatform {}, Dispatchers.Unconfined)
            val window = open { NotesView(model, notesThemes(mode)) }
            model.start()
            window.advance(0)
            window.renderPng()
            val list = window.find { (it.key as? String)?.startsWith("note-") == true && it.key != "note-search" }.minBy { it.bounds.y }
            checkTop(window, "notes-${mode.name.lowercase()}", "Notes", notesThemes(mode).current.palette.window, 112f, first = list.key)
            // What is scrolled under the bar does not take its taps.
            window.click("open-trash")
            window.advance(400)
            assertTrue(window.shows("The trash is empty.") || window.shows("Empty"), "the bar's button still opens the trash")
        }
    }

    @Test
    fun theFilesRunUnderTheTitleAndTheSearch() {
        val now = SampleDates.DEC_6_2026_NOON
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
            try {
                SampleFiles.create(root, now)
                val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined)).also { it.start() }
                val window = open { FilesView(model, filesThemes(mode)) }
                window.settle()
                window.renderPng()
                checkTop(window, "files-${mode.name.lowercase()}", "Files", filesThemes(mode).current.palette.window, 112f, first = "recent-all")
            } finally {
                root.deleteRecursively()
            }
        }
    }

    // The pages behind an app's first screen have a bar of their own, over what they show.

    private val nobody = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    @Test
    fun aNewEventsFieldsRunUnderItsBar() {
        val today = CalendarDate(2026, 12, 2).epochDay
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val model = CalendarModel(MemoryCalendars.sample(today), nobody, SetClockTime((today * 1440 + 581) * 60_000L))
            val window = open { CalendarView(model, calendarThemes(mode)) }
            model.resume()
            window.advance(0)
            model.newEvent()
            window.arrive()
            checkTop(window, "event-editor-${mode.name.lowercase()}", "New event", calendarThemes(mode).current.palette.window, 60f, first = "edit-kind")
        }
    }

    @Test
    fun aContactsFieldsRunUnderTheEditorsBar() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val model = PhoneModel(nobody).apply { tab = PhoneTab.Contacts }
            val window = open { PhoneView(model, phoneThemes(mode)) }
            model.resume()
            window.advance(0)
            model.edit(model.contacts.contacts.first { it.id == 2L })
            window.arrive()
            checkTop(window, "contact-editor-${mode.name.lowercase()}", "Edit contact", phoneThemes(mode).current.palette.window, 60f, first = "editor-name")
        }
    }

    @Test
    fun anOpenNoteRunsUnderItsBarInItsOwnColour() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) for (reading in listOf(false, true)) {
            val model = NotesModel()
            val color = NoteColor.entries.first { it != NoteColor.None }
            model.setColor("trip.md", color)
            val window = open { NotesView(model, notesThemes(mode)) }
            model.start()
            window.advance(0)
            model.open(model.notes.first { it.name == "trip.md" })
            model.draft!!.editTitle("Salzburg")
            model.draft!!.insert(List(60) { "Line $it" }.joinToString("\n\n"))
            if (reading) model.readMode(true)
            window.arrive()
            // Writing starts at the caret, which is at the end: back to the note's top.
            window.window.scroll(195f, 500f, 0f, -20_000f)
            window.advance(400)
            window.renderPng()
            val title = window.boundsOf("note-page")
            assertEquals(0f, title.y, "the page begins at the screen's top edge")
            val name = "note-${mode.name.lowercase()}" + if (reading) "-read" else ""
            window.window.scroll(195f, 500f, 0f, 240f)
            window.advance(400)
            checkStrip(window, name, tinted(notesThemes(mode).current, color))
        }
    }

    @Test
    fun theLaunchersSettingsRunUnderTheirTitle() {
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(null))
        val window = open { LauncherView(model) }
        model.openSettings()
        window.arrive()
        val rows = window.boundsOf("settings-rows")
        assertEquals(0f, rows.y, "the rows' page begins at the screen's top edge")
        assertEquals(800f, rows.bottom, "and ends at its bottom")
        val before = window.find { it.text == "Settings" && it.isVisible }.minBy { it.bounds.y }.bounds
        assertTrue(before.y >= STATUS_BAR && before.bottom <= STATUS_BAR + 60f, "the title is on the bar: $before")
        window.window.scroll(195f, 600f, 0f, 240f)
        window.advance(400)
        window.renderPng()
        assertEquals(before, window.find { it.text == "Settings" && it.isVisible }.minBy { it.bounds.y }.bounds, "the title stays")
    }

    @Test
    fun aSettingsPageWithAFieldOpensWithoutTheKeyboard() {
        val model = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(null))
        val window = open { LauncherView(model) }
        model.openAppLook(model.apps.first { it.id == "sample.maps" })
        window.arrive()
        assertEquals("back", window.window.focused?.key, "the focus is on the way back, not in the name's field")
    }

    @Test
    fun aContactsLightReachesTheTopAndTheShadeComesWithScrolling() {
        val model = PhoneModel(nobody).apply { tab = PhoneTab.Contacts }
        val window = open { PhoneView(model, phoneThemes(ThemeMode.Light)) }
        val page = phoneThemes(ThemeMode.Light).current.palette.window
        model.resume()
        window.advance(0)
        model.open(model.contacts.contacts.first { it.id == 2L })
        window.arrive()
        // The light behind the picture has no edge at the bar's foot.
        fun colors() = ImageIO.read(ByteArrayInputStream(window.renderPng())).let { image ->
            (STATUS_BAR.toInt() + 40..STATUS_BAR.toInt() + 66).map { y -> image.getRGB(195 * image.width / 390, y * image.width / 390) and 0xFF }
        }
        val rest = colors()
        assertTrue(rest.first() < (page.argb and 0xFF) - 3, "the light shows over the bar: ${rest.first()} on ${page.argb and 0xFF}")
        assertTrue(rest.zipWithNext().all { (a, b) -> abs(a - b) <= 2 }, "and goes on without an edge: $rest")
        window.window.scroll(195f, 600f, 0f, 120f)
        window.advance(400)
        checkStrip(window, "contact-light", page)
    }

    @Test
    fun thePhotosASearchFoundRunUnderTheField() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val dates = SampleDates()
            val model = GalleryModel(nobody, SampleMedia(), dates, kotlin.coroutines.EmptyCoroutineContext)
            val window = open { GalleryView(model, galleryThemes(mode)) }
            model.resume()
            window.advance(0)
            model.openSearch()
            model.query = "2026"
            window.arrive()
            val name = "photo-search-${mode.name.lowercase()}"
            assertEquals(0f, window.boundsOf("search-grid").y, "$name: the grid begins at the screen's top edge")
            val day = window.find { it.text == model.dayLabel(dates.day(model.found.first().taken)) && it.isVisible }.first()
            assertTrue(day.bounds.y >= STATUS_BAR + 64f, "$name: the first day lies below the field at rest: ${day.bounds}")
            window.window.scroll(195f, 600f, 0f, 240f)
            window.advance(400)
            checkStrip(window, name, galleryThemes(mode).current.palette.window)
            window.click("search-back")
            window.advance(400)
            window.renderPng()
            assertTrue(window.find { it.key == "search-grid" }.isEmpty(), "$name: the field's row takes its taps, not the photos under it")
        }
    }

    @Test
    fun theWeathersPlacesRunUnderTheirTitleAndTheSearch() {
        for (mode in ThemeMode.entries.filter { it != ThemeMode.System }) {
            val noon = SampleDates.DEC_6_2026_NOON
            val model = WeatherModel(SampleWeather { noon }, clock = { noon })
            for (place in SampleWeather.PLACES) model.add(place)
            val window = open { WeatherView(model, weatherThemes(mode), animate = false) }
            model.openPlaces()
            window.arrive()
            val first = window.find { it.key == "place-${model.shown.first().id}" }.single().key
            checkTop(window, "weather-places-${mode.name.lowercase()}", "Places and settings", weatherThemes(mode).current.palette.window, 108f, first = first)
            window.click("places-back")
            window.arrive()
            assertTrue(window.find { it.key == "places-page" }.isEmpty(), "the bar's button takes its taps, not the places under it")
        }
    }

    @Test
    fun theRadarsMapRunsUnderItsTitleWithThePlaceInTheMiddleOfWhatIsFree() {
        for ((name, wide, high) in listOf(Triple("weather-radar", 390, 800), Triple("weather-radar-low", 800, 390))) {
            val noon = SampleDates.DEC_6_2026_NOON
            val radar = RadarModel(SampleRadar { noon }, { noon }, worker = Dispatchers.Unconfined)
            val model = WeatherModel(SampleWeather { noon }, clock = { noon }, radar = radar)
            val window = HeadlessWindow(wide, high, scale = 2f, clock = VirtualClock()) { WeatherView(model, weatherThemes(ThemeMode.Light), animate = false) }.also { windows += it; it.advance(0) }
            model.resume()
            window.advance(0)
            model.add(SampleWeather.PLACES[1])
            window.advance(400)
            model.openRadar()
            window.arrive()
            assertTrue(window.shows("Light"), "$name: the rain is there")
            File(directory, "$name.png").writeBytes(window.renderPng())
            val map = window.boundsOf("radar-map")
            assertEquals(0f, map.y, "$name: the map begins at the screen's top edge")
            assertTrue(window.find { it.text == RADAR_TITLE && it.isVisible }.any { it.bounds.y >= STATUS_BAR }, "$name: the title is below the status bar")
            val room = STATUS_BAR + 56f
            // The dot takes no input, so it is looked for in the picture.
            val accent = weatherThemes(ThemeMode.Light).current.palette.accent.argb
            fun dot(): Point {
                val image = ImageIO.read(ByteArrayInputStream(window.renderPng()))
                val found = ArrayList<Point>()
                for (y in (room * 2).toInt() until (map.bottom * 2).toInt()) for (x in 0 until (map.right * 2).toInt()) if (image.getRGB(x, y) == accent) found += Point(x / 2f, y / 2f)
                assertTrue(found.isNotEmpty(), "$name: the place's dot is on the map")
                return Point((found.minOf { it.x } + found.maxOf { it.x }) / 2, (found.minOf { it.y } + found.maxOf { it.y }) / 2)
            }
            assertEquals((room + map.bottom) / 2, dot().y, 1f, "$name: the place is in the middle of the map below the bar")
            assertEquals(map.center.x, dot().x, 1f)
            // The wheel over the place zooms around it: it stays where it is.
            val before = dot()
            window.window.scroll(before.x, before.y, 0f, -200f)
            window.advance(400)
            assertEquals(before.x, dot().x, 1f)
            assertEquals(before.y, dot().y, 1f, "$name: the place stays under the pointer")
            window.drag(before.x, before.y, before.x - 80f, before.y)
            window.advance(400)
            window.renderPng()
            val center = window.boundsOf("radar-center")
            assertTrue(center.y >= room, "$name: the button back to the place is below the bar: ${center.y}")
        }
    }

    @Test
    fun theBlockedNumbersRunUnderTheirTitle() {
        val blocker = MemoryBlockedNumbers((10..30).map { "0221 44556$it" })
        val model = PhoneModel(nobody, SampleContacts(), SampleLine(), SampleCalls(), blocker = blocker, isDefault = { true })
        val window = open { PhoneView(model) }
        model.resume()
        model.showsBlocked = true
        window.arrive()
        checkTop(window, "phone-blocked", "Blocked numbers", phoneThemes(ThemeMode.Light).current.palette.window, 60f, first = "block-number")
    }

    /** Lets a page that slides in arrive. */
    private fun HeadlessWindow.arrive() {
        renderPng()
        advance(600)
        renderPng()
    }

    private companion object {
        // The Galaxy S24's status bar, in logical pixels.
        const val STATUS_BAR = 36f
    }
}
