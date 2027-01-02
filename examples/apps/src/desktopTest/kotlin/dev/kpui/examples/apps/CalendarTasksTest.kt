package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarInfo
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarPage
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarScreen
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarText
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.CalendarWidgetPlan
import dev.kpui.examples.apps.calendar.CalendarWords
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.ICalendar
import dev.kpui.examples.apps.calendar.IcalItem
import dev.kpui.examples.apps.calendar.IcalMerge
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.RecordedCalendarPlatform
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.TaskState
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.nio.file.Files
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The tasks of W12's calendar: as other programs write them, ticked off, and on the screen. */
class CalendarTasksTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private var model: CalendarModel? = null
    private val folder: File = Files.createTempDirectory("kpui-tasks").toFile()
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")

    // Wednesday, 2 December 2026, 9:41 in Vienna.
    private val today = CalendarDate(2026, 12, 2).epochDay
    private val now = WallTime.millis(today * WallTime.DAY + 9 * 60 + 41, vienna)
    private val settings = SettingsStore.inMemory()
    private val platform = RecordedCalendarPlatform()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        model?.release()
        folder.deleteRecursively()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun at(day: Long, hour: Int, minute: Int = 0) = day * WallTime.DAY + hour * 60 + minute
    private fun ical(vararg lines: String) = (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Test//EN") + lines + "END:VCALENDAR").joinToString("\r\n", postfix = "\r\n")
    private fun todo(vararg lines: String) = ical("BEGIN:VTODO", "UID:t", "SUMMARY:x", *lines, "END:VTODO")
    private fun task(text: String, zone: TimeZone = vienna) = assertNotNull(IcalItem(text, zone).task)
    private fun CalendarEvent.words() = (if (task?.dated == false) "no day" else CalendarText.medium(firstDay, 2026) + if (allDay) "" else " " + CalendarWords.time(WallTime.ofDay(start), true)) +
        (if (isDone) " done" else "") + if (repeats) " again" else ""
    private fun words(text: String) = task(text).event("t", "c").words()
    private fun tick(text: String, on: Long = today) = task(text).tick(true, now, on).text

    // -----------------------------------------------------------------------------------------
    // As other programs write them
    // -----------------------------------------------------------------------------------------

    @Test
    fun tasksOfOtherProgramsAreRead() {
        assertEquals("no day", words(todo()))
        assertEquals("Thu, 3 Dec", words(todo("DUE;VALUE=DATE:20261203")))
        assertEquals("Thu, 3 Dec 18:30", words(todo("DUE:20261203T173000Z", "DTSTART;TZID=Europe/Vienna:20261201T080000")))
        // Only when it can be begun, and how long it takes from there.
        assertEquals("Tue, 1 Dec", words(todo("DTSTART;VALUE=DATE:20261201")))
        assertEquals("Tue, 1 Dec 10:00", words(todo("DTSTART:20261201T080000Z", "DURATION:PT1H")))
        assertEquals("no day done", words(todo("STATUS:COMPLETED")))
        assertEquals("no day done", words(todo("PERCENT-COMPLETE:100")))
        assertEquals("no day done", words(todo("STATUS:CANCELLED")))
        assertEquals("no day", words(todo("STATUS:IN-PROCESS", "PERCENT-COMPLETE:40")))
        assertEquals(at(today, 9, 0), task(todo("STATUS:COMPLETED", "COMPLETED:20261202T080000Z")).state.done)
        assertEquals("Fri, 4 Dec again", words(todo("DUE;VALUE=DATE:20261204", "RRULE:FREQ=WEEKLY")))
        assertEquals("t", IcalItem(todo(), vienna).uid)
        assertNull(IcalItem(ical("BEGIN:VEVENT", "UID:a", "DTSTART:20261201T090000", "END:VEVENT"), vienna).task)
    }

    @Test
    fun aTickIsWhatOtherProgramsExpect() {
        // As Nextcloud Tasks writes one, with words of its own.
        val text = todo("DUE;VALUE=DATE:20261203", "STATUS:IN-PROCESS", "PERCENT-COMPLETE:40", "RELATED-TO:parent", "CATEGORIES:home", "X-APPLE-SORT-ORDER:7", "PRIORITY:1")
        val done = tick(text)
        for (line in listOf("STATUS:COMPLETED", "PERCENT-COMPLETE:100", "COMPLETED:20261202T084100Z", "RELATED-TO:parent", "CATEGORIES:home", "X-APPLE-SORT-ORDER:7", "PRIORITY:1", "DUE;VALUE=DATE:20261203")) {
            assertTrue("$line\r\n" in done, "$line in\n$done")
        }
        assertEquals("Thu, 3 Dec done", words(done))
        val back = task(done).tick(false, now, today).text
        assertTrue("STATUS:NEEDS-ACTION\r\n" in back && "COMPLETED:" !in back && "PERCENT" !in back, back)
        assertEquals("Thu, 3 Dec", words(back))
    }

    @Test
    fun aTaskThatRepeatsIsDueAgain() {
        // Tasks.org writes no start; the time stays, over the change to summer time too.
        val weekly = todo("DUE;TZID=Europe/Vienna:20261130T180000", "RRULE:FREQ=WEEKLY;BYDAY=MO,TH")
        assertEquals("Thu, 3 Dec 18:00 again", words(tick(weekly)))
        assertEquals("Mon, 7 Dec 18:00 again", words(tick(tick(weekly))))
        assertEquals("Mon, 29 Mar 2027 18:00 again", words(tick(weekly, CalendarDate(2027, 3, 28).epochDay)))
        // What was missed for weeks is done with one tick, and one that is early skips none.
        assertEquals("Fri, 4 Dec again", words(tick(todo("DUE;VALUE=DATE:20261106", "RRULE:FREQ=WEEKLY"))))
        assertEquals("Fri, 18 Dec again", words(tick(todo("DUE;VALUE=DATE:20261211", "RRULE:FREQ=WEEKLY"))))
        // The day it can be begun on keeps its distance, and the rule counts from there.
        val begun = tick(todo("DTSTART;VALUE=DATE:20261130", "DUE;VALUE=DATE:20261202", "RRULE:FREQ=WEEKLY;BYDAY=MO"))
        assertTrue("DTSTART;VALUE=DATE:20261207\r\n" in begun && "DUE;VALUE=DATE:20261209\r\n" in begun, begun)
        // One that ends is done with its last time.
        val twice = todo("DUE;VALUE=DATE:20261202", "RRULE:FREQ=DAILY;COUNT=2", "EXDATE;VALUE=DATE:20270101")
        assertTrue("RRULE:FREQ=DAILY;COUNT=1\r\n" in tick(twice), tick(twice))
        assertEquals("Thu, 3 Dec done", words(tick(tick(twice))))
        assertEquals("Wed, 2 Dec done", words(tick(todo("DUE;VALUE=DATE:20261202", "RRULE:FREQ=WEEKLY;UNTIL=20261205"))))
    }

    @Test
    fun timesThatWereTickedOffOneByOneAreOver() {
        // Thunderbird keeps the series and adds a part for each time that is done.
        val text = ical(
            "BEGIN:VTODO", "UID:t", "SUMMARY:x", "DTSTART;VALUE=DATE:20261201", "DUE;VALUE=DATE:20261201", "RRULE:FREQ=DAILY", "END:VTODO",
            "BEGIN:VTODO", "UID:t", "SUMMARY:x", "RECURRENCE-ID;VALUE=DATE:20261201", "STATUS:COMPLETED", "END:VTODO",
            "BEGIN:VTODO", "UID:t", "SUMMARY:x", "RECURRENCE-ID;VALUE=DATE:20261202", "STATUS:COMPLETED", "END:VTODO",
        )
        assertEquals("Thu, 3 Dec again", words(text))
        val next = tick(text)
        assertEquals("Fri, 4 Dec again", words(next))
        assertEquals(3, ICalendar.parse(next)!!.children.size)
        val later = task(text).draft("t", "c")!!.let { task(text).save(it.copy(title = "y", start = it.start + WallTime.DAY, end = it.end + WallTime.DAY), now)!! }
        assertEquals("Fri, 4 Dec again", words(later))
    }

    // -----------------------------------------------------------------------------------------
    // The editor
    // -----------------------------------------------------------------------------------------

    @Test
    fun aChangeKeepsWhatThisAppDoesNotKnow() {
        val text = todo(
            "DTSTART;TZID=America/New_York:20261201T040000", "DUE;TZID=America/New_York:20261203T040000", "PRIORITY:1", "RELATED-TO:parent",
            "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER;RELATED=END:-PT15M", "X-WR-ALARMUID:1", "END:VALARM", "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:PT0S", "END:VALARM",
            "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER;VALUE=DATE-TIME:20261202T100000Z", "END:VALARM",
        )
        val draft = task(text).draft("t", "c")!!
        assertEquals(listOf(15, 2880), draft.notify, "one before it is due, one when it can be begun")
        assertEquals(at(today + 1, 10), draft.start)
        assertEquals(TaskState(), draft.task)
        val same = task(text).save(draft.copy(title = "y"), now)!!
        for (line in listOf("SUMMARY:y", "DTSTART;TZID=America/New_York:20261201T040000", "DUE;TZID=America/New_York:20261203T040000", "TRIGGER;RELATED=END:-PT15M", "X-WR-ALARMUID:1", "TRIGGER:PT0S", "TRIGGER;VALUE=DATE-TIME:20261202T100000Z", "PRIORITY:1", "RELATED-TO:parent")) {
            assertTrue("$line\r\n" in same, "$line in\n$same")
        }
        val moved = task(text).save(draft.copy(start = draft.start + 90, end = draft.end + 90, notify = listOf(15, 60)), now)!!
        assertTrue("DTSTART;TZID=America/New_York:20261201T053000\r\n" in moved && "DUE;TZID=America/New_York:20261203T053000\r\n" in moved, moved)
        assertTrue("TRIGGER;RELATED=END:-PT1H\r\n" in moved && "TRIGGER:PT0S\r\n" !in moved, moved)
        val red = task(text).save(draft.copy(color = 0xDC143C), now)!!
        assertTrue("COLOR:crimson\r\n" in red && task(red).draft("t", "c")!!.color == 0xDC143C && task(red).event("t", "c").color == 0xDC143C, red)
        val never = task(text).save(draft.copy(task = TaskState(dated = false)), now)!!
        assertEquals("no day", words(never))
        assertTrue("DUE" !in never && "DTSTART;TZID" !in never && "RELATED=END" !in never && "TRIGGER;VALUE=DATE-TIME" in never, never)
    }

    private fun stored(starting: CalendarInfo? = CalendarInfo("", "Personal", 0x2E8B57)) = StoredCalendars(JavaFolder(folder), { vienna }, { now }, Dispatchers.Unconfined, starting)
    private fun file(id: String) = folder.walk().first { it.name == "$id.ics" }.readText()

    @Test
    fun aNewTaskIsAFileThatIsReadAgain() = runBlocking {
        val calendars = stored()
        val own = calendars.calendars().single()
        assertTrue(own.tasks && calendars.keepsTasks)
        val some = calendars.save(EventDraft(null, own.id, "Lamp", 0L, WallTime.DAY, allDay = true, notes = "E27", task = TaskState(dated = false)))!!
        assertTrue("BEGIN:VTODO\r\n" in file(some) && "STATUS:NEEDS-ACTION\r\n" in file(some) && "DTSTART" !in file(some) && "DUE" !in file(some), file(some))
        val daily = EventDraft(null, own.id, "Dishes", at(today, 19), at(today, 19), repeat = Repeat(RepeatUnit.Day), notify = listOf(0), task = TaskState())
        val dishes = calendars.save(daily)!!
        assertTrue("DUE;TZID=Europe/Vienna:20261202T190000\r\n" in file(dishes) && "DTSTART;TZID=Europe/Vienna:20261202T190000\r\n" in file(dishes) && "TZID:Europe/Vienna\r\n" in file(dishes), file(dishes))
        val again = stored()
        assertEquals(setOf(some to "no day", dishes to "Wed, 2 Dec 19:00 again"), again.tasks().map { it.id to it.words() }.toSet())
        assertEquals("E27", again.draft(some, 0L)!!.notes)
        assertEquals(daily.copy(id = dishes, occurrence = daily.start), again.draft(dishes, 0L))
        assertEquals(listOf(dishes), again.events(today - 400, today + 400).map { it.id }, "a task without a day is on none, and one that repeats there once")
        // A day given to the one, taken from the other.
        again.save(again.draft(some, 0L)!!.copy(start = at(today, 0), end = at(today + 1, 0), task = TaskState()))
        again.save(again.draft(dishes, 0L)!!.copy(task = TaskState(dated = false)))
        assertEquals(setOf(some to "Wed, 2 Dec", dishes to "no day"), stored().tasks().map { it.id to it.words() }.toSet())
        assertTrue("FREQ=DAILY" !in file(dishes) && "VALARM" !in file(dishes), file(dishes))
        assertTrue(again.delete(some, 0L))
        assertEquals(1, stored().tasks().size)
    }

    @Test
    fun aTickIsTakenBack() = runBlocking {
        val calendars = stored()
        val own = calendars.calendars().single().id
        val id = calendars.save(EventDraft(null, own, "Dishes", at(today, 19), at(today, 19), repeat = Repeat(RepeatUnit.Day), task = TaskState()))!!
        val before = file(id)
        val ticked = calendars.tick(id, true)!!
        assertEquals(at(today + 1, 19), ticked.next)
        ticked.undo()
        assertEquals(before, file(id))
        val lamp = calendars.save(EventDraft(null, own, "Lamp", 0L, WallTime.DAY, allDay = true, task = TaskState(dated = false)))!!
        val done = calendars.tick(lamp, true)!!
        assertNull(done.next)
        // Another device wrote it meanwhile: only the tick goes.
        calendars.save(calendars.draft(lamp, 0L)!!.copy(title = "Lamps"))
        done.undo()
        assertEquals("Lamps" to false, calendars.tasks().single { it.id == lamp }.let { it.title to it.isDone })
        assertNull(calendars.tick("nobody", true))
    }

    @Test
    fun twoDevicesDoneAreDone() {
        val base = todo("DUE;VALUE=DATE:20261203", "STATUS:NEEDS-ACTION", "SUMMARY:x")
        val here = tick(base)
        val there = task(base).tick(true, now + 60_000L, today).text
        assertTrue(task(IcalMerge.merge(base, here, there)!!).state.done != null)
        // One ticks it off while the other gives it another name.
        val named = task(base).save(task(base).draft("t", "c")!!.copy(title = "y"), now)!!
        val merged = task(IcalMerge.merge(base, here, named)!!)
        assertEquals("y" to true, merged.event("t", "c").let { it.title to it.isDone })
    }

    @Test
    fun onlyWhatIsOpenReminds() = runBlocking {
        val calendars = stored()
        val own = calendars.calendars().single().id
        val id = calendars.save(EventDraft(null, own, "Dishes", at(today, 19), at(today, 19), notify = listOf(30), task = TaskState()))!!
        suspend fun due() = CalendarReminders.between(calendars, at(today, 10), at(today + 2, 0)).map { it.at to it.event.title }
        assertEquals(listOf(at(today, 18, 30) to "Dishes"), due())
        val rings = CalendarRings(settings).apply { set(id, 0) }
        assertEquals(1, rings.plan(calendars, at(today, 10)).size)
        assertFalse(widget(calendars.events(today, today)).isEmpty())
        // The button on its notification; pressed again on an old one it does nothing.
        val note = CalendarNotes.of(calendars.tasks().single(), today, true)
        assertEquals(listOf("Done", "Remind in an hour"), note.actions.map { it.label })
        assertEquals(CalendarNotes.DONE, note.actions.first().id)
        val link = note.target!!.removePrefix(CalendarNotes.TARGET)
        assertFalse(CalendarNotes.done(calendars, CalendarRings.link(id, at(today - 1, 19))))
        assertTrue(CalendarNotes.done(calendars, link))
        assertFalse(CalendarNotes.done(calendars, link))
        assertEquals(emptyList(), due())
        assertEquals(emptyList(), rings.plan(calendars, at(today, 10)))
        assertEquals(emptyList(), widget(calendars.events(today, today)))
    }

    private fun widget(events: List<CalendarEvent>) = CalendarWidgetPlan.of(events, at(today, 20), 300f, 200f, true) { 0 }.lines.filterIsInstance<dev.kpui.examples.apps.calendar.CalendarWidgetLine.Event>()

    // -----------------------------------------------------------------------------------------
    // On the screen
    // -----------------------------------------------------------------------------------------

    private val asker = object : PlatformAsker {
        @Suppress("UNCHECKED_CAST")
        override suspend fun <A> ask(request: PlatformRequest<A>): A =
            PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
        override suspend fun openSettings() {}
    }

    private fun window(source: CalendarSource, page: CalendarPage = CalendarPage.Tasks): HeadlessWindow {
        val model = CalendarModel(source, asker, SetClockTime(now, vienna), settings, platform).also { this.model = it }
        return HeadlessWindow(390, 1100, clock = VirtualClock()) { CalendarView(model) }.also {
            host = it
            it.advance(0)
            model.resume()
            it.advance(0)
            if (model.page != page) model.openPage(page)
            it.advance(300)
        }
    }

    private fun HeadlessWindow.slide() = advance(Nav.SLIDE_MILLIS.toLong() + 200)
    private fun HeadlessWindow.tap(id: String) { click(id); advance(300) }
    private fun HeadlessWindow.type(text: String) { window.textInput(text); advance(300) }
    private fun HeadlessWindow.top(text: String) = find { it.text == text }.first().bounds.y

    @Test
    fun aTaskAmongTheHoursHasASignBesideItsNameThatIsDrawn() {
        val window = window(MemoryCalendars.sample(today), CalendarPage.Day)
        val name = window.find { it.text == "Read chapter 3" }.first().bounds
        val block = window.find { it.key.toString().startsWith("block-") && it.bounds.contains(name.center) }.minBy { it.bounds.height }.bounds
        assertTrue(name.x - block.x > 12f, "room for the tick before the name: $name in $block")
        assertTrue(window.find { found -> found.text?.any { it in "✓○" } == true }.isEmpty(), "no characters that a font may lack")
    }

    @Test
    fun tasksAreTickedOff() {
        val window = window(MemoryCalendars.sample(today))
        val model = model!!
        val order = listOf("Overdue", "Return the library books", "Today", "Print the German essay", "Tomorrow", "In the next days", "Later", "No date", "Done · 2")
        assertEquals(order, order.sortedBy { window.top(it) })
        assertFalse(window.shows("Read chapter 3"))
        window.tap("show-done")
        assertTrue(window.shows("Read chapter 3"))
        window.tap("show-done")

        val essay = model.openTasks.single { it.title == "Print the German essay" }
        window.tap("tick-${essay.id}")
        assertTrue(window.shows("Done.") && window.shows("Done · 3"))
        assertFalse(window.shows("Print the German essay"))
        window.clickText("Undo")
        window.advance(300)
        assertTrue(window.shows("Print the German essay") && window.shows("Done · 2"))
        // One that repeats comes again.
        val kitchen = model.openTasks.single { it.title == "Clean the kitchen" }
        window.tap("tick-${kitchen.id}")
        assertTrue(window.shows("Done. Due again on Sat, 12 Dec."), window.find { it.text != null }.joinToString { it.text!! })
        assertEquals(today + 10, model.openTasks.single { it.title == "Clean the kitchen" }.firstDay)
        window.advance(6_000)
        assertFalse(window.shows("Undo"))
    }

    @Test
    fun aTaskIsWrittenGivenADayAndDeleted() {
        val window = window(MemoryCalendars(now = { at(today, 9, 41) }))
        val model = model!!
        assertTrue(window.shows("No tasks yet."))
        window.click("new-event")
        window.slide()
        assertTrue(window.shows("New task"))
        assertFalse(window.shows("Repeats") || window.shows("Notification"))
        window.type("Buy a lamp")
        window.tap("edit-save")
        window.slide()
        assertTrue(window.shows("No date") && window.shows("Buy a lamp"))
        assertEquals(emptyList(), model.on(today))

        val lamp = model.openTasks.single()
        window.tap("event-${lamp.id}-${lamp.start}")
        window.slide()
        assertTrue(window.shows("No date"))
        window.tap("event-edit")
        window.slide()
        window.tap("edit-dated")
        assertTrue(window.shows("Repeats") && window.shows("On the day at 9:00"))
        window.tap("edit-save")
        window.slide()
        assertTrue(window.shows("Wednesday, 2 December"))
        assertEquals(today, model.openTasks.single().firstDay)
        window.tap("task-tick")
        assertTrue(window.shows("Done on Wednesday, 2 December") && window.shows("Not done yet"))
        window.tap("event-delete")
        assertTrue(window.shows("Delete this task?"))
        window.tap("confirm-action")
        window.slide()
        assertEquals(CalendarScreen.Pages, model.nav.top)
        assertEquals(0, model.openTasks.size + model.doneTasks.size)
    }

    @Test
    fun theDayShowsItsTasksAndWhatIsLate() {
        val window = window(MemoryCalendars.sample(today), CalendarPage.Month)
        val model = model!!
        assertTrue(window.shows("Return the library books") && window.shows("Due Mon, 30 Nov"))
        assertTrue(window.shows("Print the German essay") || model.on(today).any { it.title == "Print the German essay" })
        window.tap("day-${today + 1}")
        assertFalse(window.shows("Return the library books"), "only today")
        val maths = model.on(today + 1).single { it.task != null }
        window.tap("tick-${maths.id}")
        assertTrue(model.on(today + 1).single { it.task != null }.isDone)
        assertTrue(window.shows("Maths, page 84, 1 to 6"), "it stays on its day")
        window.tap("tick-${maths.id}")
        assertFalse(model.on(today + 1).single { it.task != null }.isDone)
        window.tap("tab-list")
        assertTrue(window.shows("Return the library books"))
        assertFalse(window.shows("Read chapter 3"))
        window.tap("search")
        window.slide()
        window.type("lib")
        assertTrue(window.shows("Due Mon, 30 Nov"))
    }

    @Test
    fun aKindIsKeptWhereItCanBe() {
        val school = CalendarInfo("school", "School", 0x3367D6)
        val window = window(MemoryCalendars(listOf(school, CalendarInfo("todo", "To do", 0x2E8B57, tasks = true), CalendarInfo("home", "Home", 0x2E8B57, tasks = true))), CalendarPage.Month)
        val model = model!!
        window.tap("new-event")
        window.slide()
        val editor = model.editor!!
        assertEquals("school", editor.draft.calendar)
        window.clickText("Task")
        window.advance(300)
        assertEquals("todo", editor.draft.calendar)
        assertEquals(editor.draft.start, editor.draft.end)
        window.clickText("Event")
        window.advance(300)
        assertEquals("school" to null, editor.draft.calendar to editor.draft.task)
        assertEquals(60, editor.draft.end - editor.draft.start)
    }

    @Test
    fun aPhoneWithoutAnAccountKeepsTasksToo() {
        val phone = MemoryCalendars(listOf(CalendarInfo("phone", "Phone", 0x3367D6)))
        val own = stored(starting = null)
        val window = window(JoinedCalendars(phone, own) { folder.list()?.any { !it.startsWith(".") } == true })
        val model = model!!
        fun wait(until: () -> Boolean) = repeat(400) { if (!until()) { Thread.sleep(5); window.advance(5) } }
        assertEquals(listOf("Phone"), model.calendars.map { it.name })
        window.click("new-event")
        window.slide()
        window.type("Buy a lamp")
        window.tap("edit-save")
        wait { model.openTasks.isNotEmpty() }
        assertEquals(listOf("Tasks", "Phone"), model.calendars.map { it.name })
        assertEquals("Buy a lamp", model.openTasks.single().title)
        // Events go where they went.
        model.newEvent()
        assertEquals("phone", model.editor!!.draft.calendar)
    }
}
