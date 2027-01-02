package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.albumCount
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.weather.RADAR_TITLE
import dev.kpui.examples.apps.weather.RadarModel
import dev.kpui.examples.apps.weather.SampleRadar
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherView
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers

/**
 * The bars of the apps at one height (docs/DESIGN-STANDARDS.md, section 3): whoever goes from one
 * app to the next, or from an album to the photos chosen in it, sees the title, the way back and
 * the tabs stay where they are.
 */
class BarHeightsTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val noon = SampleDates.DEC_6_2026_NOON
    private val today = noon / 86_400_000L

    @AfterTest
    fun reset() = windows.forEach { it.dispose() }

    private val nobody = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    // What the app loads is there once [start] and what it set going are done, and [then] does what a finger would.
    private fun open(view: View, start: () -> Unit = {}, then: () -> Unit = {}): HeadlessWindow =
        HeadlessWindow(390, 800, clock = VirtualClock()) { view }.also {
            windows += it
            start(); it.settle()
            then(); it.settle()
        }

    private fun calendar() = CalendarModel(MemoryCalendars.sample(today), nobody, SetClockTime(noon))
    private fun photos() = GalleryModel(nobody, SampleMedia(), SampleDates(), EmptyCoroutineContext)
    private fun phone() = PhoneModel(nobody).also { it.tab = PhoneTab.Contacts }

    @Test
    fun theTabsOfEveryAppStandAtOneHeight() {
        val (phone, calendar, photos) = Triple(phone(), calendar(), photos())
        val apps = listOf(
            Triple("phone", "Recents", open(PhoneView(phone), phone::resume)),
            Triple("calendar", "Week", open(CalendarView(calendar), calendar::resume)),
            Triple("clock", "World", open(ClockView(ClockModel(SettingsStore.inMemory(), SetClockTime(noon))))),
            Triple("photos", "Albums", open(GalleryView(photos), photos::resume)),
            Triple("chat", "People", open(ChatView(ChatModel()))),
        )
        val tabs = mapOf("phone" to "tab-contacts", "calendar" to "tab-month", "clock" to "tab-alarms", "photos" to "tab-photos")
        val label = apps[0].third.find { it.text == apps[0].second }.maxBy { it.bounds.y }.bounds
        for ((app, name, window) in apps) {
            assertEquals(label.y, window.find { it.text == name }.maxBy { it.bounds.y }.bounds.y, 0.6f, "$app's labels")
            // The chosen tab is a block of 48 in the middle of a bar of 56.
            val chosen = window.boundsOf(tabs[app] ?: continue)
            assertEquals(48f, chosen.height, 0.1f, "$app's chosen tab: $chosen")
            assertEquals(800f - 4f, chosen.bottom, 0.1f, "$app's chosen tab: $chosen")
        }
    }

    /** The title [topBar] would show, for its size and its width in Medium. */
    private class Titled(val title: String) : View() {
        override fun render(): Element = surface { col(); underTop(bar = { topBar(title, onBack = {}) }) { div { } } }
    }

    private fun HeadlessWindow.line(words: String) = find { it.text == words && it.isVisible }.minBy { it.bounds.y }.bounds

    // [title] beside the way [back], and the line [under] it if there is one, are as a [topBar] would
    // have them, in a pill of 44 in a bar of 60.
    private fun check(window: HeadlessWindow, title: String, back: String, under: String? = null) {
        val shown = window.line(title)
        val bar = open(if (under == null) Titled(title) else TwoLines(title, under))
        val wanted = bar.line(title)
        if (under != null) {
            assertEquals(wanted.y, shown.y, 0.1f, "\"$title\" from the top")
            assertEquals(bar.line(under).bottom, window.line(under).bottom, 0.1f, "\"$under\" from the foot")
        }
        assertEquals(wanted.height, shown.height, 0.1f, "\"$title\" in its size")
        assertEquals(wanted.width, shown.width, 0.5f, "\"$title\" in its weight")
        val button = window.boundsOf(back)
        assertEquals(8f to 44f, button.y to button.height, "the way back beside \"$title\"")
    }

    /** A name with a line under it, as [topBar] writes the two. */
    private class TwoLines(val title: String, val under: String) : View() {
        override fun render(): Element = surface { col(); underTop(bar = { topBar(title, onBack = {}, subtitle = under) }) { div { } } }
    }

    @Test
    fun aChatsNameStandsAsClearOfItsPillAsATitleWithASecondLine() {
        for ((id, under) in listOf("1" to "Private", "2" to null)) {
            val model = ChatModel()
            val window = open(ChatView(model)) { model.select(id) }
            val chat = model.chats.first { it.id == id }
            val second = under ?: chat.names
            val bar = open(TwoLines(chat.name, second))
            assertEquals(bar.line(chat.name).y, window.line(chat.name).y, 0.1f, "\"${chat.name}\" from the top")
            assertEquals(bar.line(second).bottom, window.line(second).bottom, 0.1f, "\"$second\" from the foot")
        }
    }

    @Test
    fun theTitlesOfThePagesBehindTheFirstOneAreAlike() {
        val phone = phone()
        check(open(PhoneView(phone), phone::resume) { phone.edit(null) }, "New contact", "editor-close")
        fun calendar(title: String, back: String, show: CalendarModel.() -> Unit) {
            val model = calendar()
            check(open(CalendarView(model), model::resume) { model.show() }, title, back)
        }
        calendar("Calendars", "back") { nav.push(CalendarScreen.Calendars) }
        calendar("New event", "edit-cancel") { newEvent() }
        val clock = ClockModel(SettingsStore.inMemory(), SetClockTime(noon))
        check(open(ClockView(clock)) { clock.newAlarm() }, "New alarm", "edit-cancel")
        val notes = NotesModel()
        check(open(NotesView(notes), notes::start) { notes.openTrash() }, "Trash", "trash-back")
        fun weather(title: String, back: String, under: String? = null, show: WeatherModel.() -> Unit) {
            val radar = RadarModel(SampleRadar { noon }, { noon }, worker = Dispatchers.Unconfined)
            val model = WeatherModel(SampleWeather { noon }, clock = { noon }, radar = radar)
            check(open(WeatherView(model, animate = false), { model.add(SampleWeather.PLACES[1]) }) { model.show() }, title, back, under)
        }
        weather("Places and settings", "places-back") { openPlaces() }
        weather(RADAR_TITLE, "radar-back", under = SampleWeather.PLACES[1].name) { openRadar() }
        fun photos(back: String, show: GalleryModel.() -> Pair<String, String?>) {
            val model = photos()
            var title = ""
            var under: String? = null
            val window = open(GalleryView(model), model::resume) { model.show().let { title = it.first; under = it.second } }
            check(window, title, back, under)
        }
        photos("trash-back") { openTrash(); "Trash" to "Empty" }
        photos("selection-close") { select(media.first()); "1 selected" to null }
        photos("album-back") { openAlbum(shownAlbums.first()); shownAlbums.first().let { it.name to albumCount(it) } }
        photos("pick-close") { pickFor(createAlbum("Trip")!!); "Choose photos" to "For Trip" }
        val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
        try {
            SampleFiles.create(root, noon)
            fun files(title: String, back: String, show: FilesModel.() -> Unit) {
                val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined))
                check(open(FilesView(model), model::start) { model.show() }, title, back)
            }
            files("Trash", "trash-back") { openTrash() }
            files("Recent files", "list-back") { openRecent() }
        } finally {
            root.deleteRecursively()
        }
    }

    /** The photos do not jump by a few pixels when the first of them is chosen. */
    @Test
    fun choosingPhotosLeavesThemWhereTheyAre() {
        val model = photos()
        val window = open(GalleryView(model), model::resume) { model.openAlbum(model.shownAlbums.first { it.items.size > 2 }) }
        val photo = model.album!!.items.first()
        val before = window.boundsOf("media-${photo.id}")
        model.select(photo)
        window.settle()
        assertEquals(before, window.boundsOf("media-${photo.id}"))
    }
}
