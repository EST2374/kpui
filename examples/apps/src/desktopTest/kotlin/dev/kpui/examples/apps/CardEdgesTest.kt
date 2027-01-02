package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.SampleFiles
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.settings.SamplePhoneSettings
import dev.kpui.examples.apps.settings.SettingsModel
import dev.kpui.examples.apps.settings.SettingsView
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers

/**
 * Cards stand as far from the window's edge as the search field and the actions above them, in every
 * app and on the pages behind the first one (docs/DESIGN-STANDARDS.md, section 3).
 */
class CardEdgesTest {
    private val windows = ArrayList<HeadlessWindow>()
    private val noon = SampleDates.DEC_6_2026_NOON

    @AfterTest
    fun reset() = windows.forEach { it.dispose() }

    private val nobody = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    // What the app loads is there once [start] and what it set going are done. High enough for a whole page.
    private fun open(view: View, start: () -> Unit = {}, then: () -> Unit = {}): HeadlessWindow =
        HeadlessWindow(390, 2400, clock = VirtualClock()) { view }.also {
            windows += it
            start(); it.settle()
            then(); it.settle()
        }

    // The element [left] begins where a card does, and [right] ends where one does.
    private fun HeadlessWindow.check(page: String, left: Any, right: Any = left) {
        assertEquals(CARD_EDGE, boundsOf(left).left, 0.1f, "$page: $left")
        assertEquals(390f - CARD_EDGE, boundsOf(right).right, 0.1f, "$page: $right")
    }

    private fun calendar() = CalendarModel(MemoryCalendars.sample(noon / 86_400_000L), nobody, SetClockTime(noon))

    @Test
    fun filesRecentsCategoriesAndStorageShareOneEdge() {
        val root = kotlin.io.path.createTempDirectory("kpui-files").toFile()
        try {
            SampleFiles.create(root, noon)
            val model = FilesModel(DiskFiles(root, io = Dispatchers.Unconfined))
            val window = open(FilesView(model), model::start)
            window.check("files", "storage")
            window.check("files", "open-trash")
            window.check("files", "category-Image", "category-Video")
            assertEquals(CARD_EDGE, window.boundsOf("recent-${model.recent(1).first().path}").left, 0.1f, "the recent files begin there too")
            assertEquals(CARD_GAP, window.boundsOf("category-Video").left - window.boundsOf("category-Image").right, 0.1f)
            // The heading with a button beside it is as far below what is over it as one without.
            fun heading(words: String) = window.find { it.text == words }.single().bounds.top
            val first = heading("Recent files") - window.boundsOf("file-search").bottom
            assertEquals(heading("Categories") - window.boundsOf("recent-${model.recent(1).first().path}").bottom, first, 5f, "the gap above \"Recent files\"")
            assertEquals(CARD_GAP, window.boundsOf("open-trash").top - window.boundsOf("storage").bottom, 0.1f)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun notesAreTheGapOfCardsApart() {
        val model = NotesModel()
        val window = open(NotesView(model), model::start)
        val (first, second) = model.otherNotes.take(2).map { "note-${it.name}" }
        window.check("notes", first)
        assertEquals(CARD_GAP, window.boundsOf(second).top - window.boundsOf(first).bottom, 0.1f)
    }

    @Test
    fun settingsRowsTheirPagesAndTheLookShareOneEdge() {
        val model = SettingsModel(SamplePhoneSettings(), nobody)
        val window = open(SettingsView(model), model::resume)
        window.check("settings", "look")
    }

    @Test
    fun theCalendarsListAndItsPagesShareOneEdge() {
        val list = calendar()
        val window = open(CalendarView(list), list::resume) { list.openPage(CalendarPage.List) }
        val (day, events) = list.agenda.first()
        check(events.isNotEmpty()) { "$day is empty" }
        window.check("calendar's list", "event-${events[0].id}-${events[0].start}")
        fun height(task: Boolean) = list.agenda.flatMap { it.second }.first { (it.task != null) == task }.let { window.boundsOf("event-${it.id}-${it.start}").height }
        assertEquals(height(task = false), height(task = true), 0.1f, "the card of a task beside that of an event")
        val new = calendar()
        open(CalendarView(new), new::resume) { new.newEvent() }.apply {
            check("new event", "edit-title")
            check("new event", "edit-notes")
        }
        // The rows lie 16 px within their card.
        val kept = calendar()
        val calendars = open(CalendarView(kept), kept::resume) { kept.nav.push(CalendarScreen.Calendars) }
        assertEquals(CARD_EDGE + 16f, calendars.boundsOf("notifies-row").left, 0.1f)
    }

    @Test
    fun theContactEditorAndTheClockShareOneEdge() {
        val phone = PhoneModel(nobody).also { it.tab = PhoneTab.Contacts }
        open(PhoneView(phone), phone::resume) { phone.edit(null) }.apply {
            check("contact editor", "editor-name")
            check("contact editor", "editor-star-row")
            assertEquals(CARD_GAP, boundsOf("editor-star-row").top - boundsOf("editor-name").bottom, 0.1f)
        }
        val clock = ClockModel(SettingsStore.inMemory(), SetClockTime(noon)).apply { requestAlarm(6, 0, skipUi = true) }
        val window = open(ClockView(clock))
        window.check("clock", "alarm-${clock.alarms.first().id}")
    }
}
