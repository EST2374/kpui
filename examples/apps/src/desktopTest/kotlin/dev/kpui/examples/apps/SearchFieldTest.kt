package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockScreen
import dev.kpui.examples.apps.clock.ClockTab
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.launcher.LauncherClock
import dev.kpui.examples.apps.launcher.LauncherModel
import dev.kpui.examples.apps.launcher.LauncherView
import dev.kpui.examples.apps.launcher.MemoryStore
import dev.kpui.examples.apps.launcher.SampleCatalog
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.pdf.PdfModel
import dev.kpui.examples.apps.pdf.PdfOpening
import dev.kpui.examples.apps.pdf.PdfSource
import dev.kpui.examples.apps.pdf.PdfView
import dev.kpui.examples.apps.pdf.SamplePdf
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.settings.PhoneSetting
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsScreen
import dev.kpui.examples.apps.settings.SettingsView
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Searching is the same in every app ([searchPill]): one field, 44 px high, with a button that
 * clears it; back empties it before it leaves the app; and what finds nothing says so in the same
 * words ([noMatch]). Each app's search without a hit is drawn into `build/search/`.
 */
class SearchFieldTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val folders = ArrayList<File>()
    private val noon = SampleDates.DEC_6_2026_NOON
    private val pictures = File("build/search").apply { mkdirs() }

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
        folders.forEach { it.deleteRecursively() }
    }

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A else request.fallback
        override suspend fun openSettings() {}
    }

    /** An app opened where it is searched ([then], once it has read what it shows): its [window], the [field]'s id and what is typed there now. */
    private inner class Searched(val name: String, val field: String, val query: () -> String, val nothing: String?, start: () -> Unit, then: () -> Unit = {}, view: () -> View) {
        // Opened when it is its turn: a window's clock is every model's until the next window opens. What
        // a model reads when it starts comes with that clock too, so it starts after the window is there.
        val window: HeadlessWindow by lazy { HeadlessWindow(390, 800, clock = VirtualClock()) { view() }.also { windows += it; start(); it.settle(); then(); it.settle() } }

        fun type(words: String) {
            window.click(field)
            window.window.textInput(words)
            // Some wait until the typing pauses.
            window.advance(1_000)
            window.settle()
        }

        /** The button inside the field; the log viewer has another "clear" beside it, which empties the log. */
        fun clearButton() = window.boundsOf(field).let { field -> window.find { it.key == "clear" && field.contains(it.bounds.center) } }
    }

    private fun files(): Pair<FilesModel, Searched> {
        val root = kotlin.io.path.createTempDirectory("kpui-search").toFile().also { folders += it }
        SampleFiles.create(root, noon)
        val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined))
        return model to Searched("files", "file-search", { model.query }, "No file matches.", model::start) { FilesView(model) }
    }

    /** The apps that are searched on their first page. */
    private fun firstPages(): List<Searched> {
        val notes = NotesModel()
        val people = PhoneModel(asker).apply { tab = PhoneTab.Contacts }
        val messages = MessagesModel(asker, SampleMessages(), SampleDates())
        val settings = SettingsModel(SamplePhoneSettings(), asker, SettingsModel.memoryStores())
        return listOf(
            files().second,
            Searched("notes", "note-search", { notes.query }, "No note matches.", notes::start) { NotesView(notes) },
            Searched("contacts", "contact-search", { people.contacts.query }, "No contact matches.", people::resume) { PhoneView(people) },
            Searched("messages", "message-search", { messages.query }, "No message matches.", messages::resume) { MessagesView(messages) },
            Searched("settings", "settings-search", { settings.query }, "No setting matches.", settings::resume) { SettingsView(settings) },
        )
    }

    /** The others: a search behind a first page, a tab or a tool. */
    private fun otherPages(): List<Searched> {
        val phone = PhoneModel(asker).apply { tab = PhoneTab.Recents }
        val weather = WeatherModel(SampleWeather { noon }, clock = { noon }).also { it.add(SampleWeather.PLACES[0]); it.openPlaces() }
        val photos = GalleryModel(asker, SampleMedia(), SampleDates(), kotlin.coroutines.EmptyCoroutineContext).also { it.openSearch() }
        val calendar = CalendarModel(MemoryCalendars.sample(noon / SampleDates.DAY), asker, SetClockTime(noon)).also { it.openSearch() }
        val clock = ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { tab = ClockTab.World; nav.push(ClockScreen.AddCity) }
        val settings = SettingsModel(SamplePhoneSettings(), asker, SettingsModel.memoryStores()).also { it.nav.push(SettingsScreen.Page(PhoneSetting.AllApps)) }
        val launcher = LauncherModel(SampleCatalog(), LauncherClock { "09:41" to "Wednesday, 2 December" }, store = MemoryStore(null)).apply { openDrawer() }
        val logs = LogModel("service.log").apply { append(SampleLogs.text(200)) }
        val pdf = PdfModel(PdfSource { PdfOpening.Opened(SamplePdf()) }, SettingsStore.inMemory(), null, null)
        return listOf(
            Searched("calls", "call-search", { phone.calls.query }, "No call matches.", phone::resume) { PhoneView(phone) },
            Searched("weather", "place-search", { weather.query }, "No place matches.", {}) { WeatherView(weather, animate = false) },
            Searched("photos", "search-field", { photos.query }, "No photo matches.", photos::resume) { GalleryView(photos) },
            Searched("calendar", "search-field", { calendar.query }, "No event matches.", calendar::resume) { CalendarView(calendar) },
            Searched("cities", "city-search", { clock.cityQuery }, "No city matches.", {}) { ClockView(clock) },
            Searched("all apps", "apps-search", { settings.appQuery }, "No app matches.", settings::resume) { SettingsView(settings) },
            Searched("launcher", "drawer-search", { launcher.query }, "No app matches.", {}) { LauncherView(launcher) },
            Searched("logs", "filter-field", { logs.query }, "No line matches.", {}) { LogsView(logs) },
            Searched("pdf", "document-search", { pdf.query }, null, pdf::start, then = pdf::openSearch) { PdfView(pdf) },
        )
    }

    @Test
    fun everyFieldIsAsHighAsTheOthersSaysWhenNothingMatchesAndIsClearedByItsButton() {
        for (app in firstPages() + otherPages()) {
            val window = app.window
            assertEquals(SEARCH_HEIGHT, window.boundsOf(app.field).height, "${app.name}: the field's height")
            assertTrue(app.clearButton().isEmpty(), "${app.name}: nothing to clear yet")
            app.type("qqzz")
            assertEquals("qqzz", app.query(), app.name)
            if (app.nothing != null) assertTrue(window.shows(app.nothing), "${app.name}: ${app.nothing}")
            window.screenshot(File(pictures, "${app.name.replace(' ', '-')}.png"))
            window.click(app.clearButton().single())
            window.settle()
            assertEquals("", app.query(), "${app.name}: cleared")
            assertTrue(window.find { it.key == app.field }.isNotEmpty(), "${app.name}: the field stays")
        }
    }

    @Test
    fun backEmptiesTheSearchOfAFirstPageBeforeItLeavesTheApp() {
        for (app in firstPages()) {
            assertFalse(app.window.window.handlesBack, "${app.name}: at rest back leaves the app")
            app.type("a")
            assertTrue(app.window.window.back(), "${app.name}: the search is closed")
            app.window.settle()
            assertEquals("", app.query(), app.name)
            assertFalse(app.window.window.back(), "${app.name}: and only then the app")
        }
    }

    @Test
    fun aPageOpenedToSearchGoesWithOneBack() {
        val model = CalendarModel(MemoryCalendars.sample(noon / SampleDates.DAY), asker, SetClockTime(noon))
        val app = Searched("calendar", "search-field", { model.query }, null, model::resume) { CalendarView(model) }
        model.openSearch()
        app.window.advance(600)
        app.type("a")
        assertTrue(app.window.window.back())
        assertFalse(model.nav.canPop, "the page is closed, words or not")
    }

    @Test
    fun filesThatArePickedAreLetGoOfBeforeTheSearchThatFoundThem() {
        val (model, app) = files()
        app.type("a")
        model.toggle(model.itemsOf(model.nav.top)!!.first().path)
        app.window.settle()
        assertTrue(app.window.window.back())
        app.window.settle()
        assertTrue(model.selected.isEmpty())
        assertEquals("a", model.query, "the search is still there")
        assertTrue(app.window.window.back())
        assertEquals("", model.query)
    }
}
