package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarWords
import dev.kpui.examples.apps.calendar.DescribedZone
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventColors
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.ICalendar
import dev.kpui.examples.apps.calendar.IcalItem
import dev.kpui.examples.apps.calendar.IcalMerge
import dev.kpui.examples.apps.calendar.IcalTime
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.PlatformZone
import dev.kpui.examples.apps.calendar.RecurrenceRule
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.describeZone
import dev.kpui.examples.platform.JavaFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** W12 of APPS-ROADMAP.md: calendars in files, as iCalendar text that other programs read and write too. */
class StoredCalendarsTest {
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")
    private val folder: File = Files.createTempDirectory("kpui-calendars").toFile()
    private val now = 1_796_000_000_000L

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private fun day(year: Int, month: Int, day: Int) = CalendarDate(year, month, day).epochDay
    private fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute
    private val tuesday = day(2026, 12, 1)

    private fun stored(zone: TimeZone = vienna) =
        StoredCalendars(JavaFolder(folder), { zone }, { now }, Dispatchers.Unconfined, CalendarInfo("", "Personal", 0x2E8B57))

    private fun ical(vararg lines: String) = (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Test//EN") + lines + "END:VCALENDAR").joinToString("\r\n", postfix = "\r\n")
    private fun item(text: String, zone: TimeZone = vienna) = IcalItem(text, zone)
    private fun IcalItem.times(from: Long, to: Long) = events("e", "c", from, to).sortedBy { it.start }.map { event ->
        CalendarText.medium(event.firstDay, 2026) + " " + (if (event.allDay) "all day" else CalendarWords.time(WallTime.ofDay(event.start), true)) + " " + event.title
    }

    private fun file(name: String) = folder.walk().first { it.name == name }.readText()
    private fun files() = folder.walk().filter { it.name.endsWith(".ics") }.toList()

    // -----------------------------------------------------------------------------------------
    // The format
    // -----------------------------------------------------------------------------------------

    @Test
    fun textComesBackAsItWasWritten() {
        val title = "Müllers Fest; Kuchen, Kaffee \\ Tee\nund ein sehr langer Satz, der in keine Zeile passt: 🎂🎂🎂🎂🎂🎂🎂🎂🎂🎂"
        val text = IcalItem.create(EventDraft(title = title, start = at(tuesday, 9), end = at(tuesday, 10)), "u", vienna, now)
        assertTrue(text.split("\r\n").all { it.toByteArray().size <= 75 }, text)
        assertEquals(title, item(text).draft("e", "c", null, at(tuesday, 9))!!.title)
        val parsed = ICalendar.parse(text)!!
        assertEquals(text, ICalendar.write(parsed))
        assertEquals(parsed, ICalendar.parse(text.replace("\r\n", "\n")))
        assertNull(ICalendar.parse("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nEND:VCALENDAR"))
        assertNull(ICalendar.parse("no calendar"))
        assertNull(ICalendar.parse(""))
    }

    @Test
    fun rulesOfOtherProgramsAreFollowed() {
        fun days(rule: String, start: Long, count: Int) =
            RecurrenceRule.parse(rule)!!.from(start * 86_400L, start * 86_400L, true).take(count).map { it!! / 86_400L }.map { CalendarDate.ofEpochDay(it).toString() }.toList()
        // The examples of RFC 5545, 3.8.5.3, by their days.
        assertEquals(listOf("1997-09-02", "1997-09-30", "1997-10-31", "1997-11-28"), days("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", day(1997, 9, 2), 4))
        assertEquals(listOf("1997-09-05", "1997-10-03", "1997-11-07"), days("FREQ=MONTHLY;COUNT=10;BYDAY=1FR", day(1997, 9, 5), 3))
        assertEquals(listOf("1997-05-12", "1998-05-11", "1999-05-17"), days("FREQ=YEARLY;BYWEEKNO=20;BYDAY=MO", day(1997, 5, 12), 3))
        assertEquals(listOf("1997-01-01", "1997-04-10", "1997-07-19", "2000-01-01"), days("FREQ=YEARLY;INTERVAL=3;COUNT=10;BYYEARDAY=1,100,200", day(1997, 1, 1), 4))
        assertEquals(listOf("1997-09-02", "1998-02-13", "1998-03-13", "1998-11-13"), days("FREQ=MONTHLY;BYDAY=FR;BYMONTHDAY=13", day(1997, 9, 2), 4))
        assertEquals(listOf("1996-11-05", "2000-11-07", "2004-11-02"), days("FREQ=YEARLY;INTERVAL=4;BYMONTH=11;BYDAY=TU;BYMONTHDAY=2,3,4,5,6,7,8", day(1996, 11, 5), 3))
        assertEquals(listOf("1997-08-05", "1997-08-10", "1997-08-19", "1997-08-24"), days("FREQ=WEEKLY;INTERVAL=2;COUNT=4;BYDAY=TU,SU;WKST=MO", day(1997, 8, 5), 9))
        assertEquals(listOf("1997-08-05", "1997-08-17", "1997-08-19", "1997-08-31"), days("FREQ=WEEKLY;INTERVAL=2;COUNT=4;BYDAY=TU,SU;WKST=SU", day(1997, 8, 5), 9))
        assertNull(RecurrenceRule.parse("FREQ=SOMETIMES"))
        assertNull(RecurrenceRule.parse("FREQ=DAILY;INTERVAL=0"))
        assertNull(RecurrenceRule.parse("FREQ=MONTHLY;BYDAY=XX"))
        assertEquals(emptyList(), RecurrenceRule.parse("FREQ=YEARLY;BYMONTH=2;BYMONTHDAY=30")!!.from(0L, 0L, true).drop(1).toList(), "never, and the search ends")
        assertNull(RecurrenceRule.parse("FREQ=SECONDLY;BYMONTH=2;BYMONTHDAY=30")!!.from(0L, 0L, false).last(), "given up")
    }

    @Test
    fun aRepeatAndItsRuleMeanTheSameDays() {
        val random = Random(7)
        repeat(300) {
            val start = day(2026, 1, 1) + random.nextInt(700)
            val date = CalendarDate.ofEpochDay(start)
            val unit = RepeatUnit.entries.random(random)
            val made = Repeat(
                unit, 1 + random.nextInt(4), if (unit == RepeatUnit.Week) random.nextInt(128) or (1 shl (date.dayOfWeek - 1)) else 0,
                if (unit == RepeatUnit.Month && random.nextBoolean()) Repeat.nthOf(date) else 0, count = if (random.nextBoolean()) 1 + random.nextInt(12) else null,
            )
            val rule = made.rule(start, null)
            val near = if (made.count == null) start + 200 else start
            val expected = made.occurrences(start).dropWhile { it < near }.take(8).toList()
            assertEquals(expected, RecurrenceRule.parse(rule)!!.from(start * 86_400L, near * 86_400L, true).filterNotNull().map { it / 86_400L }.dropWhile { it < near }.take(8).toList(), "$rule from $date")
        }
    }

    @Test
    fun aZoneIsDescribedAsThePlatformKnowsIt() {
        for (id in listOf("Europe/Vienna", "America/New_York", "Australia/Sydney", "Asia/Kolkata", "America/St_Johns", "Africa/Casablanca", "Pacific/Chatham")) {
            val zone = TimeZone.getTimeZone(id)
            val platform = PlatformZone(zone)
            val described = DescribedZone.of(describeZone(zone, 2026))!!
            for (hours in 0 until 2 * 365 * 24 step 5) {
                val utc = day(2026, 1, 2) * 86_400L + hours * 3600L
                assertEquals(platform.local(utc), described.local(utc), "$id at ${IcalTime.moment(utc)}")
            }
        }
        val vienna = ICalendar.write(describeZone(vienna, 2026))
        assertTrue("RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU" in vienna && "RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU" in vienna, vienna)
    }

    // -----------------------------------------------------------------------------------------
    // Events of other programs
    // -----------------------------------------------------------------------------------------

    @Test
    fun aSeriesOfAnotherProgramShowsWithItsExceptions() {
        val text = ical(
            "BEGIN:VEVENT", "UID:a", "SUMMARY:Standup", "DTSTART;TZID=America/New_York:20261201T040000", "DURATION:PT30M",
            "RRULE:FREQ=WEEKLY;BYDAY=TU,TH;UNTIL=20261217T090000Z", "EXDATE;TZID=America/New_York:20261203T040000", "END:VEVENT",
            "BEGIN:VEVENT", "UID:a", "RECURRENCE-ID:20261208T090000Z", "SUMMARY:Standup\\, late", "DTSTART;TZID=America/New_York:20261209T050000", "DTEND;TZID=America/New_York:20261209T053000", "END:VEVENT",
        )
        assertEquals(
            listOf("Tue, 1 Dec 10:00 Standup", "Wed, 9 Dec 11:00 Standup, late", "Thu, 10 Dec 10:00 Standup", "Tue, 15 Dec 10:00 Standup", "Thu, 17 Dec 10:00 Standup"),
            item(text).times(tuesday, tuesday + 30),
        )
        val late = item(text).events("e", "c", tuesday, tuesday + 30).single { "late" in it.title }
        assertEquals("e/20261208T090000Z" to false, late.id to late.repeats)
        assertEquals(30L, late.end - late.start)
    }

    @Test
    fun zonesWithNamesOfTheirOwnAndTimesWithoutOne() {
        val zone = arrayOf(
            "BEGIN:VTIMEZONE", "TZID:W. Europe Standard Time", "BEGIN:STANDARD", "DTSTART:16010101T030000", "TZOFFSETFROM:+0200", "TZOFFSETTO:+0100",
            "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=10", "END:STANDARD", "BEGIN:DAYLIGHT", "DTSTART:16010101T020000", "TZOFFSETFROM:+0100", "TZOFFSETTO:+0200",
            "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=3", "END:DAYLIGHT", "END:VTIMEZONE",
        )
        fun event(time: String) = ical(*zone, "BEGIN:VEVENT", "UID:a", "SUMMARY:x", "DTSTART;TZID=W. Europe Standard Time:$time", "END:VEVENT")
        val london = TimeZone.getTimeZone("Europe/London")
        assertEquals(listOf("Tue, 1 Dec 8:00 x"), item(event("20261201T090000"), london).times(tuesday, tuesday))
        assertEquals(listOf("Wed, 1 Jul 8:00 x"), item(event("20260701T090000"), london).times(day(2026, 7, 1), day(2026, 7, 1)))
        val floating = ical("BEGIN:VEVENT", "UID:a", "SUMMARY:x", "DTSTART:20261201T090000", "END:VEVENT")
        assertEquals(listOf("Tue, 1 Dec 9:00 x"), item(floating, london).times(tuesday, tuesday))
        val birthday = ical("BEGIN:VEVENT", "UID:a", "SUMMARY:x", "DTSTART;VALUE=DATE:20001201", "RRULE:FREQ=YEARLY", "END:VEVENT")
        for (id in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago")) assertEquals(listOf("Tue, 1 Dec all day x"), item(birthday, TimeZone.getTimeZone(id)).times(tuesday - 5, tuesday + 5))
        assertEquals(emptyList(), item(ical("BEGIN:VEVENT", "UID:a", "STATUS:CANCELLED", "DTSTART:20261201T090000", "END:VEVENT")).times(tuesday, tuesday))
        assertEquals(emptyList(), item(ical("BEGIN:VTODO", "UID:a", "DTSTART:20261201T090000", "END:VTODO")).times(tuesday, tuesday))
        assertEquals(emptyList(), item("what is this").times(tuesday, tuesday))
    }

    @Test
    fun aChangeKeepsWhatThisAppDoesNotKnow() {
        val text = ical(
            "BEGIN:VEVENT", "UID:a", "SEQUENCE:4", "SUMMARY;LANGUAGE=de:Zahnarzt", "DTSTART;TZID=America/New_York:20261201T040000", "DTEND;TZID=America/New_York:20261201T050000",
            "ATTENDEE;CN=\"Doe: Jane\":mailto:jane@example.org", "X-ODD;A=1:kept", "RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=1",
            "BEGIN:VALARM", "ACTION:EMAIL", "TRIGGER:-P1D", "END:VALARM", "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-PT15M", "END:VALARM", "END:VEVENT",
        )
        val draft = item(text).draft("e", "c", null, at(tuesday, 10))!!
        assertEquals(listOf(15), draft.notify)
        assertNull(draft.repeat)
        assertEquals("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=1", draft.otherRule)
        val changed = item(text).save(draft.copy(title = "Dentist", start = at(tuesday, 11), end = at(tuesday, 12), notify = listOf(60)), null, EditScope.All, now, "n")!!.text!!
        for (kept in listOf("UID:a", "SEQUENCE:5", "SUMMARY:Dentist", "ATTENDEE;CN=\"Doe: Jane\":mailto:jane@example.org", "X-ODD;A=1:kept", "RRULE:FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=1", "DTSTART;TZID=America/New_York:20261201T050000", "ACTION:EMAIL", "TRIGGER:-PT1H")) {
            assertTrue("$kept\r\n" in changed, "$kept in\n$changed")
        }
        assertTrue("TRIGGER:-PT15M" !in changed)
        assertEquals(listOf("Tue, 1 Dec 11:00 Dentist", "Fri, 1 Jan 2027 11:00 Dentist"), item(changed).times(tuesday, tuesday + 40))
    }

    // -----------------------------------------------------------------------------------------
    // Changing events
    // -----------------------------------------------------------------------------------------

    @Test
    fun aNewEventIsAFileThatIsReadAgain() = runBlocking {
        val calendars = stored()
        val own = calendars.calendars().single()
        assertEquals(listOf("Personal", 0x2E8B57, "This device"), listOf(own.name, own.color, own.account))
        val draft = EventDraft(null, own.id, "Dentist", at(tuesday, 14, 30), at(tuesday, 15, 15), location = "Linz", notes = "Card", notify = listOf(60, 0))
        val id = calendars.save(draft)!!
        val reminder = calendars.save(EventDraft(null, own.id, "Bins", at(tuesday, 19), at(tuesday, 19)))!!
        val trip = calendars.save(EventDraft(null, own.id, "Trip", at(tuesday, 0), at(tuesday + 2, 0), allDay = true, notify = listOf(-540)))!!
        val again = stored()
        assertEquals(draft.copy(id = id, occurrence = draft.start), again.draft(id, draft.start))
        assertTrue(again.events(tuesday, tuesday).single { it.id == reminder }.isReminder)
        assertEquals(tuesday + 1, again.events(tuesday + 1, tuesday + 1).single().also { assertEquals(trip, it.id) }.lastDay)
        assertEquals(listOf(-540), again.draft(trip, at(tuesday, 0))!!.notify)
        val text = file("$id.ics")
        assertTrue("DTSTART;TZID=Europe/Vienna:20261201T143000\r\n" in text && "BEGIN:VTIMEZONE\r\nTZID:Europe/Vienna\r\n" in text, text)
        // Seen from another zone the moment is the same, the whole days are.
        val away = stored(TimeZone.getTimeZone("Europe/London"))
        assertEquals(at(tuesday, 13, 30), away.events(tuesday, tuesday).single { it.id == id }.start)
        assertEquals(at(tuesday, 0), away.events(tuesday, tuesday).single { it.id == trip }.start)
        assertNull(calendars.save(draft.copy(calendar = "nowhere")))
        assertTrue(calendars.delete(id, draft.start) && calendars.delete(reminder, 0) && calendars.delete(trip, 0))
        assertEquals(0, files().size)
    }

    /** What the editor can do to a series does the same here as in [MemoryCalendars], whatever comes after what. */
    @Test
    fun aSeriesChangesAsInMemory() = runBlocking {
        val random = Random(42)
        repeat(150) { round ->
            folder.deleteRecursively()
            val memory = MemoryCalendars()
            val zone = listOf("Europe/Vienna", "UTC", "America/New_York").map(TimeZone::getTimeZone).random(random)
            val stored = stored(zone)
            val allDay = random.nextInt(4) == 0
            // Over the change to winter time.
            val first = day(2026, 10, 12) + random.nextInt(7)
            val start = if (allDay) at(first, 0) else at(first, 6 + random.nextInt(12))
            val repeat = when (random.nextInt(4)) {
                0 -> Repeat(RepeatUnit.Day, 1 + random.nextInt(3))
                1 -> Repeat(RepeatUnit.Week, 1 + random.nextInt(2), random.nextInt(128) or (1 shl (CalendarDate.ofEpochDay(first).dayOfWeek - 1)))
                2 -> Repeat(RepeatUnit.Week, until = first + 40)
                else -> Repeat(RepeatUnit.Day, 2, count = 14)
            }
            val made = EventDraft(null, "personal", "S", start, start + if (allDay) WallTime.DAY else 60, allDay, repeat = repeat)
            memory.save(made)
            stored.save(made)
            suspend fun seen(source: dev.kpui.examples.apps.calendar.CalendarSource) = source.events(first - 10, first + 60).map { Triple(it.start, it.end, it.title) }.sortedWith(compareBy({ it.first }, { it.third }))
            val log = ArrayList<String>()
            log += "$made"
            for (step in 0 until 4) {
                val before = stored.events(first - 10, first + 60)
                val event = before.filter { e -> before.count { it.start == e.start } == 1 }.randomOrNull(random) ?: break
                val other = memory.events(first - 10, first + 60).single { it.start == event.start }
                // A time that was changed alone belongs to its series here and goes with it, which memory does not know:
                // a round has either such changes or a series that is deleted.
                val delete = random.nextInt(4) == 0
                val scope = EditScope.entries.filter { if (round % 2 == 0) !delete || it == EditScope.One else delete || it != EditScope.One }.random(random)
                // Far enough that the series never catches up with it: then it would move along from there on.
                val days = if (scope == EditScope.One) 9 else random.nextInt(-2, 3)
                val minutes = if (allDay) 0 else random.nextInt(-3, 4) * 30
                val by = (days * WallTime.DAY + minutes).let { if (it == 0L) WallTime.DAY else it }
                log += "$scope ${if (delete) "delete" else "move by $by min"} at ${WallTime.day(event.start)} ${WallTime.ofDay(event.start)}"
                if (delete) {
                    assertEquals(memory.delete(other.id, other.start, scope), stored.delete(event.id, event.start, scope), log.joinToString("\n"))
                } else {
                    fun changed(draft: EventDraft) = draft.copy(title = "S$step", start = draft.start + by, end = draft.end + by)
                    val a = memory.save(changed(memory.draft(other.id, other.start)!!), scope)
                    val b = stored.save(changed(stored.draft(event.id, event.start)!!), scope)
                    assertEquals(a != null, b != null, log.joinToString("\n"))
                }
                val expected = seen(memory).map { it.first to it.second }
                assertEquals(expected, seen(stored).map { it.first to it.second }, "round $round\n" + log.joinToString("\n") + "\n" + files().joinToString("\n") { it.readText() })
            }
            assertEquals(seen(stored), seen(stored(zone)), "what was written is what is read")
        }
    }

    @Test
    fun theWordsOfAWholeSeriesReachWhatWasOnlyMoved() = runBlocking {
        val calendars = stored()
        val id = calendars.save(EventDraft(null, "personal", "Training", at(tuesday, 17), at(tuesday, 18), repeat = Repeat(RepeatUnit.Week)))!!
        val moved = calendars.draft(id, at(tuesday + 7, 17))!!
        val one = calendars.save(moved.copy(start = at(tuesday + 8, 17), end = at(tuesday + 8, 18)), EditScope.One)!!
        assertEquals("$id/20261208T160000Z", one)
        calendars.save(calendars.draft(id, at(tuesday, 17))!!.copy(title = "Match"), EditScope.All)
        assertEquals(listOf("Match", "Match", "Match"), calendars.events(tuesday, tuesday + 14).map { it.title })
        assertEquals(1, files().size)
        assertTrue(calendars.delete(one, at(tuesday + 8, 17)))
        assertEquals(listOf(at(tuesday, 17), at(tuesday + 14, 17)), calendars.events(tuesday, tuesday + 14).map { it.start }, "neither it nor the time it stood for")
        assertEquals(3, calendars.next(id, tuesday + 1, 3).size)
    }

    @Test
    fun coloursGoByTheirNamesInOtherPrograms() {
        for (color in EventColors.choices) {
            assertEquals(color.rgb, EventColors.read(EventColors.write(color.rgb)), color.words)
            assertEquals(color.words, EventColors.words(color.rgb))
        }
        assertEquals("royalblue", EventColors.write(0x4169E1))
        assertEquals("royalblue", EventColors.write(0x416AE0), "the closest there is")
        assertEquals("Green", EventColors.words(0x0B8043), "a green of Google's")
        assertEquals(0xFF0000, EventColors.read(" Red"))
        assertEquals(0x12AB34, EventColors.read("#12AB34"))
        assertNull(EventColors.read("no colour"))
        assertNull(EventColors.read(null))
        assertEquals(3, EventColors.closest(0x000004, listOf(0xFFFFFF, 3, 0x800000)))
        assertNull(EventColors.closest(1, emptyList()))
    }

    @Test
    fun anEventsOwnColourIsKeptAndTakenAway() = runBlocking {
        val calendars = stored()
        val id = calendars.save(EventDraft(null, "personal", "Flight", at(tuesday, 9), at(tuesday, 10), color = 0xDC143C))!!
        assertTrue("COLOR:crimson\r\n" in files().single().readText(), files().single().readText())
        val again = stored()
        assertEquals(0xDC143C, again.events(tuesday, tuesday).single().color)
        val draft = again.draft(id, at(tuesday, 9))!!
        assertEquals(0xDC143C, draft.color)
        again.save(draft.copy(title = "Train"))
        assertTrue("COLOR:crimson\r\n" in files().single().readText())
        again.save(again.draft(id, at(tuesday, 9))!!.copy(color = null))
        assertTrue("COLOR" !in files().single().readText())
        assertNull(again.events(tuesday, tuesday).single().color)

        // A shade that has no name stays as another program wrote it, until another colour is chosen.
        val text = ical("BEGIN:VEVENT", "UID:x", "DTSTART:20261201T080000Z", "DTEND:20261201T090000Z", "SUMMARY:x", "COLOR:#123456", "END:VEVENT")
        val foreign = item(text).draft("x", "c", null, at(tuesday, 9))!!
        assertEquals(0x123456, foreign.color)
        assertTrue("COLOR:#123456\r\n" in item(text).save(foreign.copy(title = "y"), null, EditScope.All, now, "n")!!.text!!)
        assertTrue("COLOR:teal\r\n" in item(text).save(foreign.copy(color = 0x008080), null, EditScope.All, now, "n")!!.text!!)
    }

    @Test
    fun aSeriesAndOneOfItsTimesHaveColoursOfTheirOwn() = runBlocking {
        val calendars = stored()
        val id = calendars.save(EventDraft(null, "personal", "Training", at(tuesday, 17), at(tuesday, 18), repeat = Repeat(RepeatUnit.Week)))!!
        suspend fun colors() = calendars.events(tuesday, tuesday + 21).sortedBy { it.start }.map { it.color }
        // One is only moved, one has a colour of its own.
        val moved = calendars.draft(id, at(tuesday + 7, 17))!!
        calendars.save(moved.copy(start = moved.start + 60, end = moved.end + 60), EditScope.One)
        calendars.save(calendars.draft(id, at(tuesday + 14, 17))!!.copy(color = 0x008080), EditScope.One)
        assertEquals(listOf(null, null, 0x008080, null), colors())
        calendars.save(calendars.draft(id, at(tuesday, 17))!!.copy(color = 0xDC143C), EditScope.All)
        assertEquals(listOf<Int?>(0xDC143C, 0xDC143C, 0x008080, 0xDC143C), colors(), "the moved one goes with the series")
        calendars.save(calendars.draft(id, at(tuesday, 17))!!.copy(color = null), EditScope.All)
        assertEquals(listOf(null, null, 0x008080, null), colors())
    }

    @Test
    fun calendarsAreMadeNamedAndDeleted() = runBlocking {
        val calendars = stored()
        val school = calendars.saveCalendar(null, "School", 0x3367D6)!!
        val event = calendars.save(EventDraft(null, school, "Maths", at(tuesday, 8), at(tuesday, 9)))!!
        calendars.saveCalendar(school, "University", 0x112233)
        val again = stored()
        assertEquals(listOf("Personal" to 0x2E8B57, "University" to 0x112233), again.calendars().map { it.name to it.color })
        assertEquals(school, again.events(tuesday, tuesday).single().calendar)
        assertTrue(again.deleteCalendar(school))
        assertNull(again.draft(event, at(tuesday, 8)))
        assertEquals(listOf("personal"), folder.listFiles()!!.map { it.name })
        assertNotNull(again.saveCalendar("personal", "Mine", 1))
        assertNull(again.saveCalendar("gone", "x", 1))
    }

    // -----------------------------------------------------------------------------------------
    // Putting two versions together
    // -----------------------------------------------------------------------------------------

    private fun merged(base: String, here: (EventDraft) -> EventDraft, there: (EventDraft) -> EventDraft, scope: EditScope = EditScope.All, at: Long = at(tuesday, 17), atThere: Long = at): String? {
        fun change(start: Long, edit: (EventDraft) -> EventDraft) = item(base).let { it.save(edit(it.draft("e", "c", null, start)!!), null, scope, now, "n")!!.text!! }
        return IcalMerge.merge(base, change(at, here), change(atThere, there))
    }

    @Test
    fun changesOfDifferentThingsGoTogether() {
        val base = IcalItem.create(EventDraft(title = "Training", start = at(tuesday, 17), end = at(tuesday, 18), repeat = Repeat(RepeatUnit.Week)), "u", vienna, now - 1000)
        val both = item(merged(base, { it.copy(title = "Match") }, { it.copy(start = at(tuesday, 18), end = at(tuesday, 19)) })!!)
        assertEquals(listOf("Tue, 1 Dec 18:00 Match"), both.times(tuesday, tuesday))
        assertNull(merged(base, { it.copy(title = "A") }, { it.copy(title = "B") }), "both named it")
        assertNull(merged(base, { it.copy(start = at(tuesday, 16)) }, { it.copy(end = at(tuesday, 20)) }), "when it is is one thing")
        val two = item(merged(base, { it.copy(title = "A") }, { it.copy(title = "B") }, EditScope.One, at(tuesday + 7, 17), at(tuesday + 14, 17))!!)
        assertEquals(listOf("Tue, 1 Dec 17:00 Training", "Tue, 8 Dec 17:00 A", "Tue, 15 Dec 17:00 B", "Tue, 22 Dec 17:00 Training"), two.times(tuesday, tuesday + 21))
        fun without(start: Long) = item(base).delete(start, null, EditScope.One, now)!!.text!!
        val out = item(IcalMerge.merge(base, without(at(tuesday + 7, 17)), without(at(tuesday + 14, 17)))!!)
        assertEquals(listOf("Tue, 1 Dec 17:00 Training", "Tue, 22 Dec 17:00 Training"), out.times(tuesday, tuesday + 21), "both took one out")
    }
}
