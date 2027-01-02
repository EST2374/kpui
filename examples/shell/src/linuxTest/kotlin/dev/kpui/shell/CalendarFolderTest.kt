package dev.kpui.shell

import dev.kpui.CalendarDate
import dev.kpui.examples.platform.name
import dev.kpui.examples.platform.zoneNamed
import dev.kpui.examples.platform.zoneNames
import platform.posix.getpid
import platform.posix.remove
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarFolderTest {
    private val folder = "/tmp/kpui-shell-calendars-${getpid()}"
    private val switches = "$folder/calendar-own.properties"
    private val written = LinkedHashSet<String>()
    private var zone = zoneNamed("Europe/Vienna")
    private val calendars = CalendarFolder("$folder/calendar", switches) { zone }

    private fun file(path: String, text: String) {
        makeDirectories("$folder/${path.substringBeforeLast('/', "")}".trimEnd('/'))
        assertTrue(writeText("$folder/$path", text))
        var at = "$folder/$path"
        while (at.length >= folder.length) { written.add(at); at = at.substringBeforeLast('/') }
    }

    // The longest paths first, so that a folder is empty when its turn comes.
    @AfterTest
    fun cleanUp() { written.sortedByDescending { it.length }.forEach { remove(it) } }

    private fun object_(vararg lines: String) = (listOf("BEGIN:VCALENDAR", "VERSION:2.0") + lines + "END:VCALENDAR").joinToString("\r\n", postfix = "\r\n")
    private fun event(uid: String, title: String, vararg lines: String) =
        (listOf("BEGIN:VEVENT", "UID:$uid", "SUMMARY:$title") + lines + "END:VEVENT").joinToString("\r\n")

    private fun day(year: Int, month: Int, day: Int) = CalendarDate(year, month, day).epochDay
    private val december = day(2026, 12, 1)..day(2026, 12, 31)

    private fun shown(days: LongRange = december) = calendars.entries(days)!!.sortedBy { it.start }
        .map { "${CalendarDate.ofEpochDay(it.firstDay)} ${it.hours(it.firstDay)} ${it.title}" }

    @Test
    fun withoutTheAppThereIsNoCalendar() = assertNull(calendars.entries(december))

    @Test
    fun readsEventsSeriesAndTasks() {
        file("calendar/personal/displayname", "Personal\n")
        file("calendar/personal/color", "#8E44AD\n")
        file("calendar/personal/dentist.ics", object_(event("a", "Dentist", "DTSTART:20261223T130000Z", "DTEND:20261223T134500Z", "LOCATION:Main street 1\\, 2nd floor")))
        // Every Tuesday at the same hour by the clock, but not on the 15th, and an hour later on the 22nd.
        file(
            "calendar/personal/choir.ics",
            object_(
                event("b", "Choir", "DTSTART;TZID=Europe/Vienna:20260901T190000", "DTEND;TZID=Europe/Vienna:20260901T203000", "RRULE:FREQ=WEEKLY", "EXDATE;TZID=Europe/Vienna:20261215T190000"),
                event("b", "Choir, late", "RECURRENCE-ID;TZID=Europe/Vienna:20261222T190000", "DTSTART;TZID=Europe/Vienna:20261222T200000", "DTEND;TZID=Europe/Vienna:20261222T213000"),
            ),
        )
        file("calendar/personal/holidays.ics", object_(event("c", "Holidays", "DTSTART;VALUE=DATE:20261224", "DTEND;VALUE=DATE:20270107")))
        file("calendar/personal/bins.ics", object_("BEGIN:VTODO", "UID:d", "SUMMARY:Bins", "DUE;VALUE=DATE:20261230", "STATUS:COMPLETED", "COMPLETED:20261229T080000Z", "END:VTODO"))
        file("calendar/personal/lamp.ics", object_("BEGIN:VTODO", "UID:e", "SUMMARY:A new lamp", "END:VTODO"))
        file("calendar/personal/.half.ics.tmp", "BEGIN:VCAL")
        file("calendar/personal/junk.ics", "\u0000\u0001 not a calendar")
        assertEquals(
            listOf(
                "2026-12-01 19:00 – 20:30 Choir", "2026-12-08 19:00 – 20:30 Choir", "2026-12-22 20:00 – 21:30 Choir, late", "2026-12-23 14:00 – 14:45 Dentist",
                "2026-12-24 All day Holidays", "2026-12-29 19:00 – 20:30 Choir", "2026-12-30 All day Bins",
            ),
            shown(),
        )
        val all = calendars.entries(december)!!
        val dentist = all.single { it.title == "Dentist" }
        assertEquals("Main street 1, 2nd floor", dentist.place)
        assertEquals(0x8E44AD, dentist.color)
        assertEquals("dentist@${dentist.start}", dentist.link)
        assertEquals(day(2027, 1, 6), all.single { it.title == "Holidays" }.lastDay)
        assertTrue(all.single { it.title == "Bins" }.let { it.task && it.done })
        // The other days, another clock.
        assertEquals(listOf("2027-01-05 19:00 – 20:30 Choir"), shown(day(2027, 1, 5)..day(2027, 1, 5)).filter { "Choir" in it })
        zone = zoneNamed("America/New_York")
        assertTrue("2026-12-23 08:00 – 08:45 Dentist" in shown())
    }

    @Test
    fun seesWhatChanged() {
        file("calendar/personal/displayname", "Personal")
        file("calendar/personal/a.ics", object_(event("a", "Lunch", "DTSTART:20261223T110000Z", "DTEND:20261223T120000Z")))
        assertEquals(listOf("2026-12-23 12:00 – 13:00 Lunch"), shown())
        file("calendar/personal/a.ics", object_(event("a", "Late lunch", "DTSTART:20261223T120000Z", "DTEND:20261223T130000Z")))
        file("calendar/personal/b.ics", object_(event("b", "Tea", "DTSTART:20261224T150000Z")))
        assertEquals(listOf("2026-12-23 13:00 – 14:00 Late lunch", "2026-12-24 16:00 Tea"), shown())
        remove("$folder/calendar/personal/a.ics")
        assertEquals(listOf("2026-12-24 16:00 Tea"), shown())
    }

    @Test
    fun calendarsSwitchedOffInTheAppDoNotShow() {
        val club = "0198f0a0-1111-7222-8333-444455556666"
        val gone = "0198f0a0-9999-7222-8333-444455556666"
        file("calendar/personal/displayname", "Personal")
        file("calendar/personal/a.ics", object_(event("a", "Mine", "DTSTART;VALUE=DATE:20261201")))
        file("calendar/$club/displayname", "Club")
        file("calendar/$club/b.ics", object_(event("b", "Club night", "DTSTART;VALUE=DATE:20261202")))
        // Its calendar has not come yet: in the first one.
        file("calendar/$gone/c.ics", object_(event("c", "Early", "DTSTART;VALUE=DATE:20261203")))
        file("calendar/.subscriptions/x1/displayname", "Holidays")
        file("calendar/.subscriptions/x1/color", "#D9822B")
        file("calendar/.subscriptions/x1/calendar.ics", object_(event("h1", "Christmas", "DTSTART;VALUE=DATE:20261225"), event("h2", "St Stephen's", "DTSTART;VALUE=DATE:20261226")))
        assertEquals(listOf("Mine", "Club night", "Early", "Christmas", "St Stephen's"), calendars.entries(december)!!.sortedBy { it.start }.map { it.title })
        val christmas = calendars.entries(december)!!.single { it.title == "Christmas" }
        assertEquals(0xD9822B, christmas.color)
        assertNull(christmas.link)
        // As java.util.Properties writes it.
        file("calendar-own.properties", "#Thu Dec 24 12:00:00 CET 2026\nview=Month\ncalendars=-$club\\n+personal\\n-web\\:x1\n")
        assertEquals(listOf("Mine", "Early"), calendars.entries(december)!!.sortedBy { it.start }.map { it.title })
    }

    @Test
    fun readsTheAppsSettings() {
        assertEquals(setOf("web:a", "b\\c", "ü"), CalendarFolder.hidden("x=1\ncalendars=-web\\:a\\n+d\\n-b\\\\\\\\c\\n-\\u00FC"))
        assertEquals(emptySet(), CalendarFolder.hidden("other=-a"))
    }

    @Test
    fun zonesFollowTheirRules() {
        fun hours(zone: String, year: Int, month: Int, day: Int, hour: Int) =
            zoneNamed(zone).getOffset((CalendarDate(year, month, day).epochDay * 24 + hour) * 3_600_000L) / 3_600_000f
        // The changes in the file, and the rule for the years after them.
        for (year in listOf(2026, 2060)) {
            val last = (31 downTo 25).first { CalendarDate(year, 3, it).dayOfWeek == 7 }
            assertEquals(1f, hours("Europe/Vienna", year, 3, last, 0))
            assertEquals(2f, hours("Europe/Vienna", year, 3, last, 1))
            assertEquals(2f, hours("Europe/Vienna", year, 7, 1, 0))
            assertEquals(1f, hours("Europe/Vienna", year, 12, 1, 0))
            assertEquals(11f, hours("Australia/Sydney", year, 1, 1, 0))
            assertEquals(10f, hours("Australia/Sydney", year, 7, 1, 0))
            // Winter time is the exception there.
            assertEquals(0f, hours("Europe/Dublin", year, 1, 1, 0))
            assertEquals(1f, hours("Europe/Dublin", year, 7, 1, 0))
            assertEquals(5.75f, hours("Asia/Kathmandu", year, 7, 1, 0))
            assertEquals(-3f, hours("America/Sao_Paulo", year, 1, 1, 0))
        }
        assertEquals("UTC", zoneNamed("Nowhere/Nothing").name)
        assertEquals("UTC", zoneNamed("../../../etc/passwd").name)
        assertTrue("Europe/Vienna" in zoneNames && "America/Argentina/Buenos_Aires" in zoneNames)
    }
}
