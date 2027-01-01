package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarWords
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.platform.JavaFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** W12 of APPS-ROADMAP.md: calendar files, as other programs write them, added to a calendar. */
class CalendarFileTest {
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")

    private fun day(month: Int, day: Int) = CalendarDate(2026, month, day).epochDay
    private fun ical(vararg lines: String) = (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//School//EN", "METHOD:PUBLISH") + lines + "END:VCALENDAR").joinToString("\r\n", postfix = "\r\n")
    private fun event(uid: String?, title: String, vararg lines: String) =
        (listOfNotNull("BEGIN:VEVENT", uid?.let { "UID:$it" }, "SUMMARY:$title") + lines + "END:VEVENT").toTypedArray()

    // What the days from [from] to [to] hold, in words.
    private fun CalendarSource.shown(from: Long, to: Long) = runBlocking { events(from, to) }.sortedBy { it.start }.map { event ->
        CalendarText.medium(event.firstDay, 2026) + " " + (if (event.allDay) "all day" else CalendarWords.time(WallTime.ofDay(event.start), true)) + " " + event.title
    }

    private fun withStored(test: (StoredCalendars) -> Unit) {
        val folder = Files.createTempDirectory("kpui-calendar-file").toFile()
        try {
            test(StoredCalendars(JavaFolder(folder), { vienna }, { 1_796_000_000_000L }, Dispatchers.Unconfined, CalendarInfo("", "Personal", 0x2E8B57)))
        } finally {
            folder.deleteRecursively()
        }
    }

    private val timetable = ical(
        *event(
            "maths", "Maths", "DTSTART;TZID=Europe/Vienna:20261201T080000", "DTEND;TZID=Europe/Vienna:20261201T084500", "LOCATION:Room 210",
            "RRULE:FREQ=WEEKLY;UNTIL=20261222T230000Z", "EXDATE;TZID=Europe/Vienna:20261208T080000", "RDATE;TZID=Europe/Vienna:20261203T100000",
        ),
        // The third Tuesday, moved to the afternoon, and the fourth, called off.
        *event("maths", "Maths test", "RECURRENCE-ID;TZID=Europe/Vienna:20261215T080000", "DTSTART;TZID=Europe/Vienna:20261215T140000", "DTEND;TZID=Europe/Vienna:20261215T150000"),
        *event("maths", "Maths", "RECURRENCE-ID;TZID=Europe/Vienna:20261222T080000", "DTSTART;TZID=Europe/Vienna:20261222T080000", "DTEND;TZID=Europe/Vienna:20261222T084500", "STATUS:CANCELLED"),
        *event("trip", "Trip", "DTSTART;VALUE=DATE:20261204", "DTEND;VALUE=DATE:20261205"),
        *event("off", "Not any more", "DTSTART:20261204T080000Z", "DTEND:20261204T090000Z", "STATUS:CANCELLED"),
        "BEGIN:VTODO", "UID:task", "SUMMARY:Homework", "END:VTODO",
    )

    private val asItIs = listOf("Tue, 1 Dec 8:00 Maths", "Thu, 3 Dec 10:00 Maths", "Fri, 4 Dec all day Trip", "Tue, 15 Dec 14:00 Maths test")

    @Test
    fun aTimetableComesWithItsExceptions() {
        val events = assertNotNull(CalendarFile.read(timetable, vienna))
        assertEquals(listOf("Maths", "Trip"), events.map { it.event.title })
        // Into a calendar that keeps iCalendar objects, and into one that takes an event after the other.
        withStored { stored ->
            runBlocking { for (event in events) assertNotNull(stored.add(event, "personal")) }
            assertEquals(asItIs, stored.shown(day(12, 1), day(12, 31)))
        }
        val memory = MemoryCalendars()
        runBlocking { for (event in events) assertNotNull(memory.add(event, "personal")) }
        assertEquals(asItIs, memory.shown(day(12, 1), day(12, 31)))
    }

    @Test
    fun aNewerFileReplacesWhatTheOlderOneAdded() = withStored { stored ->
        fun add(text: String) = runBlocking { for (event in CalendarFile.read(text, vienna)!!) stored.add(event, "personal") }
        add(timetable)
        add(ical(*event("trip", "Trip to the lake", "DTSTART;VALUE=DATE:20261211", "DTEND;VALUE=DATE:20261212")))
        assertEquals(listOf("Fri, 11 Dec all day Trip to the lake"), stored.shown(day(12, 4), day(12, 14)))
    }

    @Test
    fun aSeriesKeepsTheHoursOfItsZone() {
        // 9:00 in New York is 15:00 in Vienna, and 14:00 in the two weeks of March in which only one has summer time.
        val text = ical(*event("call", "Call", "DTSTART;TZID=America/New_York:20260303T090000", "DTEND;TZID=America/New_York:20260303T093000", "RRULE:FREQ=WEEKLY;COUNT=5"))
        val call = CalendarFile.read(text, vienna)!!.single()
        assertEquals("America/New_York", call.event.zone)
        withStored { stored ->
            runBlocking { stored.add(call, "personal") }
            assertEquals(
                listOf("Tue, 3 Mar 15:00 Call", "Tue, 10 Mar 14:00 Call", "Tue, 17 Mar 14:00 Call", "Tue, 24 Mar 14:00 Call", "Tue, 31 Mar 15:00 Call"),
                stored.shown(day(3, 1), day(4, 30)),
            )
        }
    }

    @Test
    fun filesOfOtherProgramsAreRead() {
        // A calendar for each event, an event without a name of its own, and a changed time without its series.
        val text = ical(*event(null, "Ticket", "DTSTART:20261224T170000Z", "DTEND:20261224T190000Z")) +
            ical(*event("meeting", "Meeting", "RECURRENCE-ID:20261201T080000Z", "DTSTART:20261201T100000Z", "DTEND:20261201T110000Z"))
        val events = CalendarFile.read("\uFEFF$text", vienna)!!
        assertEquals(listOf("Meeting" to false, "Ticket" to false), events.map { it.event.title to it.event.repeats })
        assertEquals(events.map { it.uid }, CalendarFile.read(text, vienna)!!.map { it.uid }, "the same names again")
        withStored { stored ->
            runBlocking { for (event in events) stored.add(event, "personal") }
            assertEquals(listOf("Tue, 1 Dec 11:00 Meeting", "Thu, 24 Dec 18:00 Ticket"), stored.shown(day(12, 1), day(12, 31)))
        }
        assertEquals("Frühstück", CalendarFile.text("Frühstück".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun whatIsNoCalendarIsSaid() {
        assertNull(CalendarFile.read("<html>Please sign in</html>", vienna))
        assertNull(CalendarFile.read(timetable.dropLast(20), vienna))
        assertEquals(emptyList(), CalendarFile.read(ical(), vienna))
    }
}
