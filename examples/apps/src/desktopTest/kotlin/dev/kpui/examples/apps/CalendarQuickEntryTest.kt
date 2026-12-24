package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.EventKind
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.QuickEntry
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Dentist Friday 15:30" as the title of an event. */
class CalendarQuickEntryTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    // Wednesday, 2 December 2026, 9:41 UTC.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val time = SetClockTime((today * WallTime.DAY + 9 * 60 + 41) * 60_000L, TimeZone.getTimeZone("UTC"))
    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
        override suspend fun openSettings() {}
    }
    private val model = CalendarModel(MemoryCalendars.sample(today), asker, time, SettingsStore.inMemory(), RecordedCalendarPlatform())

    @BeforeTest
    fun watchReads() { Kpui.staleReadCheck = { staleReads.add(it) } }

    @AfterTest
    fun close() {
        host?.dispose()
        model.release()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun window(): HeadlessWindow = HeadlessWindow(390, 800, clock = VirtualClock()) { CalendarView(model) }.also {
        host = it
        it.advance(0)
        model.resume()
        it.advance(0)
    }

    // A frame first, from which what comes in and goes out sets off.
    private fun HeadlessWindow.pass() { renderFrame(); advance(600) }
    private fun HeadlessWindow.tap(id: String) { click(id); pass() }
    private fun HeadlessWindow.type(text: String) { window.textInput(text); pass() }
    private val editor get() = model.editor!!
    private fun at(day: Int, hour: Int, minute: Int = 0) = (today + day) * WallTime.DAY + hour * 60 + minute

    private fun read(text: String): String? = QuickEntry.read(text, today)?.let { entry ->
        fun time(minute: Int) = "${minute / 60}:${(minute % 60).toString().padStart(2, '0')}"
        listOfNotNull(
            entry.title, entry.day?.let { CalendarText.medium(it, 2026) }, entry.lastDay?.let { "to " + CalendarText.medium(it, 2026) },
            entry.from?.let(::time), entry.to?.let { "-" + time(it) }, entry.length?.let { "$it min" },
            entry.repeat?.text(entry.day ?: today), entry.place?.let { "at $it" },
        ).joinToString(" | ")
    }

    @Test
    fun aDayAndATimeAreReadInBothLanguages() {
        assertEquals("Zahnarzt | Fri, 4 Dec | 15:30", read("Zahnarzt Freitag 15:30"))
        assertEquals("Dentist | Fri, 4 Dec | 15:30", read("Dentist on Friday at 15:30"))
        assertEquals("Zahnarzt | Fri, 4 Dec | 15:30", read("Zahnarzt am Freitag um 15:30 Uhr"))
        assertEquals("Zahnarzt | Fri, 4 Dec | 15:30", read("Zahnarzt Freitag 15.30"))
        assertEquals("Zahnarzt Dr. Huber | Fri, 18 Dec | 8:00", read("Zahnarzt Dr. Huber 18.12. 8 Uhr"))
        assertEquals("Lunch with Ben | Thu, 3 Dec | 12:30 | -13:15", read("Lunch with Ben tomorrow 12:30-13:15"))
        assertEquals("Mathe lernen | Thu, 3 Dec | 16:00 | -18:00", read("morgen 16-18 Uhr Mathe lernen"))
        assertEquals("Party | Sat, 5 Dec | 22:00 | -26:00", read("Party Samstag 22-2 Uhr"))
        assertEquals("Call Anna | Thu, 3 Dec | 15:00", read("Call Anna tomorrow at 3 pm"))
        assertEquals("Kino | Wed, 2 Dec | 20:00", read("Heute 20 Uhr Kino"))
    }

    @Test
    fun aDayAloneAndATimeAloneAreEnough() {
        assertEquals("Müll rausbringen | Mon, 7 Dec", read("Müll rausbringen Montag"))
        assertEquals("Abgabe | Sun, 6 Dec", read("Abgabe 6.12."))
        assertEquals("Geburtstag Oma | Sat, 1 May 2027", read("Geburtstag Oma 1.5."))
        assertEquals("Essen | Thu, 3 Dec | 19:00", read("Essen morgen Abend"))
        assertEquals("Dentist | Fri, 4 Dec | 15:00", read("Dentist Friday afternoon"))
        assertEquals("Anrufen | 15:30", read("Anrufen 15:30"))
        assertEquals("Anrufen | 15:00", read("Anrufen um 3"))
        assertEquals("Laufen | 7:00", read("Laufen um 7"))
        assertEquals("Urlaub | Thu, 24 Dec | to Wed, 6 Jan 2027", read("Urlaub 24.12. - 6.1."))
        assertEquals("Trip | Fri, 4 Dec | to Sun, 6 Dec", read("Trip Friday to Sunday"))
        assertEquals("Anna besuchen | Sat, 5 Dec", read("Anna besuchen in 3 Tagen"))
        assertEquals("Check-up | Wed, 16 Dec", read("Check-up in two weeks"))
        assertEquals("Zeugnis | Mon, 7 Dec", read("Zeugnis nächste Woche"))
    }

    @Test
    fun itSaysHowLongAndHowOften() {
        assertEquals("Lernen | Fri, 4 Dec | 14:00 | 120 min", read("Lernen Freitag 14:00 2h"))
        assertEquals("Dentist | Fri, 4 Dec | 15:30 | 45 min", read("Dentist Friday 15:30 for 45 min"))
        assertEquals("Workshop | Fri, 4 Dec | 9:00 | 90 min", read("Workshop 1,5 Stunden Freitag 9 Uhr"))
        assertEquals("Training | Mon, 7 Dec | 18:00 | Every week on Mon", read("Training jeden Montag 18 Uhr"))
        assertEquals("Training | Wed, 2 Dec | 18:00 | -19:30 | Every week on Mon, Wed", read("Training every Monday and Wednesday 18:00-19:30"))
        assertEquals("Vitamine nehmen | 8:00 | Every day", read("Vitamine nehmen täglich um 8 Uhr"))
        assertEquals("Miete | Fri, 1 Jan 2027 | Every month on day 1", read("Miete 1.1. monatlich"))
        assertEquals("Putzen | Sat, 5 Dec | Every 2 weeks on Sat", read("Putzen alle zwei Wochen Samstag"))
        assertEquals("Zahnarzt | Fri, 4 Dec | 15:30 | at Hauptstraße 12", read("Zahnarzt Freitag 15:30 Hauptstraße 12"))
    }

    @Test
    fun whatSaysNothingOfATimeStaysATitle() {
        for (title in listOf("", "Zahnarzt", "Mathe 5B", "Buch 1984 zurückgeben", "Fr. Huber anrufen", "3 Bücher abholen", "Raum 210", "Kapitel 4 lesen", "Good morning run", "2h", "um 8 Euro Karten kaufen")) {
            assertNull(read(title), title)
        }
    }

    @Test
    fun aSeriesEndsWhereItSays() {
        assertEquals("Training | Mon, 7 Dec | 18:00 | Every week on Mon until 30 Jun 2027", read("Training jeden Montag bis 30.6. 18 Uhr"))
        // From the first Monday that is not before the date.
        assertEquals("Chor | Mon, 4 Jan 2027 | 19:00 | Every week on Mon", read("Chor jeden Montag ab 1.1. 19 Uhr"))
        assertEquals("Abgabe | Fri, 4 Dec", read("Abgabe bis Freitag"))
    }

    @Test
    fun aTapTakesTheTimeOutOfTheTitle() {
        val window = window()
        window.tap("new-event")
        window.type("Zahnarzt")
        assertTrue(window.find { it.key == "edit-suggestion" }.isEmpty())
        window.type(" Freitag 15:30 Uhr 45 min")
        assertTrue(window.shows("Fri, 4 Dec, 15:30 – 16:15"))
        window.tap("edit-suggestion")
        assertEquals("Zahnarzt", editor.draft.title)
        assertEquals(at(2, 15, 30) to at(2, 16, 15), editor.draft.start to editor.draft.end)
        // What was taken over is said no more, and takes no room.
        assertTrue(window.find { it.key == "edit-suggestion" }.isEmpty())
        window.tap("edit-save")
        assertEquals(listOf(at(2, 15, 30)), model.on(today + 2).filter { it.title == "Zahnarzt" }.map { it.start })
    }

    @Test
    fun enterTakesItToo() {
        val window = window()
        window.tap("new-event")
        window.type("Trip Friday to Sunday")
        window.window.keyDown(Keys.Enter)
        window.pass()
        assertEquals("Trip", editor.draft.title)
        assertTrue(editor.draft.allDay)
        assertEquals(today + 2 to today + 4, editor.firstDay to editor.lastDay)
    }

    @Test
    fun whatTheTitleDoesNotSayStays() {
        val window = window()
        window.tap("new-event")
        val before = editor.draft
        editor.setTitle("Müll rausbringen Montag")
        editor.take()
        assertEquals(at(5, 0) + WallTime.ofDay(before.start), editor.draft.start)
        assertEquals(before.end - before.start, editor.draft.end - editor.draft.start)
        // The place that is set is not written over, and the title keeps the other.
        editor.setLocation("Home")
        editor.setTitle("Meet tomorrow 10:00 Hauptstraße 12")
        editor.take()
        assertEquals("Meet Hauptstraße 12" to "Home", editor.draft.title to editor.draft.location)
        // A reminder has no end.
        editor.make(EventKind.Reminder)
        editor.setTitle("Lernen Freitag 16-18 Uhr")
        assertEquals("Fri, 4 Dec, 16:00", editor.suggestion?.whenText(true, today, moment = editor.reminder))
        editor.take()
        assertEquals(at(2, 16) to at(2, 16), editor.draft.start to editor.draft.end)
        // A task without a date gets one.
        editor.make(EventKind.Task)
        editor.setDated(false)
        editor.setTitle("Abgabe Freitag")
        editor.take()
        assertTrue(editor.dated)
        assertEquals(today + 2, editor.firstDay)
    }

    @Test
    fun aTitleThatWasThereIsLeftAlone() {
        window()
        model.create(EventDraft(title = "Flight 10:30", start = at(1, 10, 30), end = at(1, 12)))
        assertNull(editor.suggestion)
        editor.setTitle("Flight 10:3")
        editor.setTitle("Flight 10:30")
        assertNull(editor.suggestion)
    }

    @Test
    fun anEventIsCopied() {
        val window = window()
        val dentist = model.on(today).first { it.title == "Dentist" }
        model.open(dentist)
        window.advance(600)
        window.tap("event-copy")
        assertTrue(editor.isNew)
        assertEquals("Dentist", editor.draft.title)
        editor.startOn(today + 7)
        window.tap("edit-save")
        // The page below shows the copy now, and both are there.
        assertEquals(today + 7, model.opened?.let { WallTime.day(it.start) })
        val copy = model.on(today + 7).single { it.title == "Dentist" }
        assertEquals(dentist.copy(id = copy.id, start = dentist.start + 7 * WallTime.DAY, end = dentist.end + 7 * WallTime.DAY), copy)
        assertEquals(listOf(dentist), model.on(today).filter { it.title == "Dentist" })
    }
}
