package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoreEvent
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** W12: an event handed to somebody else as a calendar file. */
class CalendarShareTest {
    private val folder: File = Files.createTempDirectory("kpui-share").toFile()
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")
    private val newYork = TimeZone.getTimeZone("America/New_York")
    private val tuesday = CalendarDate(2026, 12, 1).epochDay
    private val now = WallTime.millis(tuesday * WallTime.DAY, vienna)

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun calendars(name: String, zone: TimeZone = vienna) = StoredCalendars(JavaFolder(File(folder, name)), { zone }, { now }, io = Dispatchers.Unconfined)
        .also { runBlocking { it.saveCalendar(null, "Mine", 0x2E8B57) } }

    private suspend fun StoredCalendars.mine() = calendars().first().id

    // What somebody has in their calendar after they added the file: titles, days from Tuesday and hours.
    private fun received(text: String, zone: TimeZone = vienna, name: String = "friend", days: Long = 40): List<String> = runBlocking {
        val friend = calendars(name + System.nanoTime(), zone)
        for (event in assertNotNull(CalendarFile.read(text, zone))) assertNotNull(friend.add(event, friend.mine()))
        friend.events(tuesday - 2, tuesday + days).map(::line)
    }

    private fun line(event: CalendarEvent) = "${event.title} ${event.firstDay - tuesday} " +
        if (event.allDay) "all day ${event.lastDay - event.firstDay + 1}" else "${WallTime.ofDay(event.start) / 60}-${WallTime.ofDay(event.end) / 60}"

    private fun at(day: Long, hour: Int) = (tuesday + day) * WallTime.DAY + hour * 60

    @Test
    fun aSeriesGoesWithWhatWasChangedOrAsOneTime() = runBlocking {
        val mine = calendars("me")
        val id = mine.save(EventDraft(null, mine.mine(), "Guitar", at(0, 17), at(0, 18), location = "Music school", notes = "Bring the book", repeat = Repeat(RepeatUnit.Week, count = 5), notify = listOf(15)))!!
        // The second is an hour later, the third falls out.
        mine.save(mine.draft(id, at(7, 17))!!.copy(start = at(7, 18), end = at(7, 19), repeat = null), EditScope.One)
        mine.delete(id, at(14, 17), EditScope.One)

        val series = assertNotNull(mine.file(id, at(0, 17), EditScope.All))
        assertEquals(listOf("Guitar 0 17-18", "Guitar 7 18-19", "Guitar 21 17-18", "Guitar 28 17-18"), received(series))
        // The same moments on another clock.
        assertEquals("Guitar 0 11-12", received(series, newYork).first())
        // When its owner is reminded is nobody else's; the words are.
        assertFalse("VALARM" in series, series)
        assertTrue("Music school" in series && "Bring the book" in series && "BEGIN:VTIMEZONE" in series)

        val one = assertNotNull(mine.file(id, at(21, 17), EditScope.One))
        assertEquals(listOf("Guitar 21 17-18"), received(one))
        assertFalse("FREQ=WEEKLY" in one, one)
        // Two times of it do not replace each other for whoever gets both.
        val other = assertNotNull(mine.file(id, at(28, 17), EditScope.One))
        val friend = calendars("both")
        for (text in listOf(one, other)) for (event in CalendarFile.read(text, vienna)!!) friend.add(event, friend.mine())
        assertEquals(2, friend.events(tuesday, tuesday + 40).size)

        // The time that was changed is an event of its own.
        val changed = mine.events(tuesday + 7, tuesday + 7).single()
        assertEquals(listOf("Guitar 7 18-19"), received(assertNotNull(mine.file(changed.id, changed.start, EditScope.All))))
        assertNull(mine.file("gone", 0L, EditScope.All))
    }

    @Test
    fun whatIsTheOwnersStaysOut() = runBlocking {
        val mine = calendars("me")
        val text = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:party@example.org
            DTSTAMP:20261101T120000Z
            SUMMARY:Party
            DTSTART;VALUE=DATE:20261205
            DTEND;VALUE=DATE:20261207
            ORGANIZER;CN=Anna:mailto:anna@example.org
            ATTENDEE;PARTSTAT=DECLINED:mailto:ben@example.org
            X-SECRET:42
            CATEGORIES:Private
            URL:https://example.org/party
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val id = mine.add(CalendarFile.read(text, vienna)!!.single(), mine.mine())!!
        val file = assertNotNull(mine.file(id, at(4, 0), EditScope.All))
        assertEquals(listOf("Party 4 all day 2"), received(file))
        for (word in listOf("anna", "ben@", "X-SECRET", "CATEGORIES")) assertFalse(word in file, file)
        assertTrue("https://example.org/party" in file)
        assertTrue("UID:party@example.org" in file)
    }

    @Test
    fun anEventOfThePhonesStore() {
        fun moment(day: Long, hour: Int, zone: TimeZone = vienna) = WallTime.millis(at(day, hour), zone)
        fun event(title: String, start: Long, hours: Int, zone: String = "Europe/Vienna", rule: String? = null, dates: String? = null, without: String? = null, instead: Long? = null, off: Boolean = false) =
            StoreEvent(title, "", "", start, hours * 3_600_000L, false, zone, rule, dates, without, instead, off)
        val series = event("Lesson", moment(0, 8), 1, rule = "FREQ=WEEKLY;COUNT=6", without = "Europe/Vienna;20261229T080000", dates = "Europe/Vienna;20261203T100000")
        val changes = listOf(
            event("Lesson", moment(7, 9), 2, instead = moment(7, 8)),
            event("", moment(14, 8), 0, instead = moment(14, 8), off = true),
        )
        val all = assertNotNull(series.file(null, changes, at(0, 8), EditScope.All, vienna, now))
        assertEquals(listOf("Lesson 0 8-9", "Lesson 2 10-11", "Lesson 7 9-11", "Lesson 21 8-9", "Lesson 35 8-9"), received(all))
        assertEquals(listOf("Lesson 21 8-9"), received(series.file(null, changes, at(21, 8), EditScope.One, vienna, now)!!))
        // Shared twice it is the same event.
        assertEquals(all, series.file(null, changes, at(0, 8), EditScope.All, vienna, now))
        assertTrue("UID:abc" in series.file("abc", changes, at(0, 8), EditScope.All, vienna, now)!!)

        // One that was made in New York and is seen here, over the change to summer time, which is two weeks earlier there.
        val march = CalendarDate(2026, 3, 1).epochDay
        val abroad = event("Call", WallTime.millis(march * WallTime.DAY + 9 * 60, newYork), 1, "America/New_York", "FREQ=WEEKLY;COUNT=3")
        val call = CalendarFile.read(abroad.file(null, emptyList(), march * WallTime.DAY + 15 * 60, EditScope.All, vienna, now)!!, vienna)!!
        assertEquals("America/New_York", call.single().event.zone)
        assertEquals(march * WallTime.DAY + 15 * 60, call.single().event.start)

        // Whole days, whose moments are UTC's.
        val trip = StoreEvent("Trip", "Rome", "", (tuesday + 3) * 86_400_000L, 2 * 86_400_000L, true, "UTC", "FREQ=YEARLY", without = "20271204T000000Z")
        val file = trip.file(null, emptyList(), at(3, 0), EditScope.All, newYork, now)!!
        assertEquals(listOf("Trip 3 all day 2"), received(file, newYork, days = 700))
        assertEquals(listOf("Trip 3 all day 2"), received(trip.alone().file(null, emptyList(), at(3, 0), EditScope.All, vienna, now)!!, days = 700))
    }

    @Test
    fun sharingInTheApp() {
        val shared = ArrayList<ShareFilesRequest>()
        val asker = object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A = when (request) {
                is PermissionRequest -> PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) as A
                is ShareFilesRequest -> { shared += request; Unit as A }
                else -> error("not asked for in the calendar")
            }
            override suspend fun openSettings() {}
        }
        val source = MemoryCalendars(
            events = listOf(
                EventDraft(null, "personal", "Dinner: 7/8?", at(0, 19), at(0, 21), location = "Linz", notify = listOf(60)),
                EventDraft(null, "personal", "Guitar", at(0, 17), at(0, 18), repeat = Repeat(RepeatUnit.Week)),
            ),
        )
        val model = CalendarModel(source, asker, SetClockTime(now, vienna))
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CalendarView(model, calendarThemes(ThemeMode.Light)) }
        fun tap(id: String) { window.click(id); window.advance(400) }
        fun read(index: Int) = runBlocking { shared[index].files.single().let { it.name to it.read().decodeToString() } }
        try {
            window.advance(0)
            model.resume()
            window.advance(0)
            model.open("e1", at(0, 19))
            window.advance(600)
            window.screenshot(File("build/calendar-share.png").apply { parentFile.mkdirs() })
            tap("event-share")
            val (name, text) = read(0)
            assertEquals("Dinner 7 8.ics", name)
            assertEquals("Dinner: 7/8?", shared[0].subject)
            assertEquals(listOf("Dinner: 7/8? 0 19-21"), received(text, TimeZone.getDefault()))

            model.back()
            model.open("e2", at(7, 17))
            window.advance(600)
            tap("event-share")
            window.screenshot(File("build/calendar-share-which.png"))
            tap("scope-one")
            assertEquals(listOf("Guitar 7 17-18"), received(read(1).second, TimeZone.getDefault()))
            tap("event-share"); tap("scope-all")
            assertTrue("RRULE:FREQ=WEEKLY" in read(2).second)
        } finally {
            window.dispose()
            model.release()
        }
        assertEquals("Event.ics", CalendarFile.fileName(" ../ "))
    }

    private fun CalendarModel.back() = nav.pop()
}
