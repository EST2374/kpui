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

    private fun open(view: View): HeadlessWindow =
        HeadlessWindow(390, 800, clock = VirtualClock()) { view }.also { windows += it; it.arrive() }

    private fun HeadlessWindow.arrive() {
        advance(0)
        renderPng()
        advance(600)
        renderPng()
    }

    private fun calendar() = CalendarModel(MemoryCalendars.sample(today), nobody, SetClockTime(noon)).also { it.resume() }
    private fun photos() = GalleryModel(nobody, SampleMedia(), SampleDates(), EmptyCoroutineContext).also { it.resume() }
    private fun phone() = PhoneModel(nobody).also { it.tab = PhoneTab.Contacts; it.resume() }

    @Test
    fun theTabsOfEveryAppStandAtOneHeight() {
        val apps = listOf(
            Triple("phone", "Recents", PhoneView(phone())), Triple("calendar", "Week", CalendarView(calendar())),
            Triple("clock", "World", ClockView(ClockModel(SettingsStore.inMemory(), SetClockTime(noon)))),
            Triple("photos", "Albums", GalleryView(photos())), Triple("chat", "People", ChatView(ChatModel())),
        )
        val tabs = mapOf("phone" to "tab-contacts", "calendar" to "tab-month", "clock" to "tab-alarms", "photos" to "tab-photos")
        val label = open(apps[0].third).find { it.text == apps[0].second }.maxBy { it.bounds.y }.bounds
        for ((app, name, view) in apps) {
            val window = open(view)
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

    // [title] beside the way [back] is as a [topBar] would have it, in a pill of 44 in a bar of 60.
    private fun check(view: View, title: String, back: String) {
        val window = open(view)
        val shown = window.find { it.text == title && it.isVisible }.minBy { it.bounds.y }.bounds
        val wanted = open(Titled(title)).find { it.text == title }.single().bounds
        assertEquals(wanted.height, shown.height, 0.1f, "\"$title\" in its size")
        assertEquals(wanted.width, shown.width, 0.5f, "\"$title\" in its weight")
        val button = window.boundsOf(back)
        assertEquals(8f to 44f, button.y to button.height, "the way back beside \"$title\"")
    }

    @Test
    fun theTitlesOfThePagesBehindTheFirstOneAreAlike() {
        check(PhoneView(phone().apply { edit(null) }), "New contact", "editor-close")
        check(CalendarView(calendar().apply { nav.push(CalendarScreen.Calendars) }), "Calendars", "back")
        check(CalendarView(calendar().apply { newEvent() }), "New event", "edit-cancel")
        check(ClockView(ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { newAlarm() }), "New alarm", "edit-cancel")
        check(NotesView(NotesModel().apply { start(); openTrash() }), "Trash", "trash-back")
        val radar = RadarModel(SampleRadar { noon }, { noon }, worker = Dispatchers.Unconfined)
        val weather = { WeatherModel(SampleWeather { noon }, clock = { noon }, radar = radar).apply { add(SampleWeather.PLACES[1]) } }
        check(WeatherView(weather().apply { openPlaces() }, animate = false), "Places and settings", "places-back")
        check(WeatherView(weather().apply { openRadar() }, animate = false), RADAR_TITLE, "radar-back")
        check(GalleryView(photos().apply { openTrash() }), "Trash", "trash-back")
        check(GalleryView(photos().apply { select(media.first()) }), "1 selected", "selection-close")
        val album = photos()
        check(GalleryView(album.apply { openAlbum(shownAlbums.first()) }), album.shownAlbums.first().name, "album-back")
        val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
        try {
            SampleFiles.create(root, noon)
            val files = { FilesModel(DiskFiles(root, io = Dispatchers.Unconfined)).also { it.start() } }
            check(FilesView(files().apply { openTrash() }), "Trash", "trash-back")
            check(FilesView(files().apply { openRecent() }), "Recent files", "list-back")
        } finally {
            root.deleteRecursively()
        }
    }

    /** The photos do not jump by a few pixels when the first of them is chosen. */
    @Test
    fun choosingPhotosLeavesThemWhereTheyAre() {
        val model = photos()
        val window = open(GalleryView(model))
        model.openAlbum(model.shownAlbums.first { it.items.size > 2 })
        window.arrive()
        val photo = model.album!!.items.first()
        val before = window.boundsOf("media-${photo.id}")
        model.select(photo)
        window.arrive()
        assertEquals(before, window.boundsOf("media-${photo.id}"))
    }
}
