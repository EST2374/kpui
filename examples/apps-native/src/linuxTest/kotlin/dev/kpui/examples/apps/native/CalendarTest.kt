package dev.kpui.examples.apps.native

import dev.kpui.CalendarDate
import dev.kpui.PlatformRequest
import dev.kpui.SettingsStore
import dev.kpui.ThemeMode
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarRings
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.FetchedCalendar
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.ReminderProgram
import dev.kpui.examples.apps.calendar.Repeat
import dev.kpui.examples.apps.calendar.RepeatUnit
import dev.kpui.examples.apps.calendar.StoredBirthdays
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.TaskState
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.calendar.calendarThemes
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.Programs
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.zoneNamed
import dev.kpui.kpuiTest
import dev.kpui.native.HeadlessWindow
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import platform.posix.mkdir

/**
 * The calendar as a program for Linux has it: its views drawn without Skia, its calendars, those
 * from the web and the contacts' cards in files without Java, by the time zones the system has.
 */
class CalendarTest {
    private val place = "/tmp/kpui-calendar-${Random.nextLong().toULong()}"
    private val calendars = PosixFolder("$place/calendar")
    private val contacts = PosixFolder("$place/contacts")
    private val vienna = zoneNamed("Europe/Vienna")

    // Wednesday, 24 March 2027, ten in the morning in Vienna: its summer time begins on Sunday.
    private val today = CalendarDate(2027, 3, 24).epochDay
    private val time = SetClockTime(WallTime.millis(today * WallTime.DAY + 10 * 60, vienna), vienna)

    private val asker = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
        override suspend fun openSettings() {}
    }

    @AfterTest
    fun clean() {
        fun empty(folder: Folder, path: String) {
            for (entry in folder.list(path).orEmpty()) {
                val inside = if (path.isEmpty()) entry.name else "$path/${entry.name}"
                if (entry.isFolder) empty(folder, inside)
                folder.delete(inside)
            }
        }
        for (folder in listOf(calendars, contacts)) {
            empty(folder, "")
            folder.delete("")
        }
        PosixFolder(place).delete("")
    }

    private fun stored() = StoredCalendars(calendars, { vienna }, time::now, Dispatchers.Unconfined, StoredCalendars.first)

    private fun at(day: Long, hour: Int) = day * WallTime.DAY + hour * 60

    @Test
    fun theProgramRemindsWithoutAWindow() {
        val commands = ArrayList<List<String>>()
        val programs = object : Programs {
            override fun variable(name: String): String? = if (name == "XDG_CONFIG_HOME") "$place/contacts" else null
            override fun run(command: List<String>): String? = "".also { commands += command }
        }
        fun calendar() = LinuxCalendars("$place/calendar", time, programs, ReminderProgram("$place/kpui-calendar", "kpui-native-calendar"))
        val task = runBlocking {
            stored().save(EventDraft(calendar = stored().calendars().first().id, title = "Water the flowers", start = at(today, 11), end = at(today, 11), notify = listOf(30), task = TaskState()))!!
        }
        remindOfEvents(calendar())
        val timer = contacts.list("systemd/user")!!.single { it.name.endsWith(".timer") }.name
        assertTrue("OnCalendar=2027-03-24 10:30:00\n" in contacts.readText("systemd/user/$timer"))
        fun shown() = commands.count { command -> command.any { "notify-send --action" in it } }
        assertEquals(0, shown())
        time.millis += 30 * 60_000
        remindOfEvents(calendar())
        remindOfEvents(calendar())
        assertEquals(1, shown())
        // The button on it, pressed while the calendar is closed.
        answerReminder(calendar(), "--done=" + CalendarRings.link(task, at(today, 11)))
        assertTrue(runBlocking { stored().tasks() }.single().isDone)
    }

    @Test
    fun theSamplesAreDrawn() = kpuiTest {
        for ((name, mode) in listOf("calendar" to ThemeMode.Light, "calendar-dark" to ThemeMode.Dark)) {
            val model = CalendarModel(MemoryCalendars.sample(today), asker, time, SettingsStore.inMemory())
            val host = HeadlessWindow(1000, 760, scale = 2f) { CalendarView(model, calendarThemes(mode)) }
            model.resume()
            host.settle()
            assertTrue(host.shows("Mathematics"))
            picture(host, name)
            model.pause()
            model.release()
            host.dispose()
        }
    }

    @Test
    fun eventsAreFilesThatComeBackByTheClockOfTheirPlace() = kpuiTest {
        val monday = today - 2
        val first = stored()
        val key = runBlocking {
            val calendar = first.calendars().single().id
            first.save(EventDraft(calendar = calendar, title = "Training", start = at(monday, 18), end = at(monday, 19), location = "Hall 2", repeat = Repeat(RepeatUnit.Week)), EditScope.All)
        }
        assertNotNull(key)
        // One folder for the calendar with its name beside the events, as khal and vdirsyncer keep them.
        assertEquals("Personal", calendars.readText("personal/displayname"))
        val text = calendars.readText("personal/$key.ics")
        assertTrue("DTSTART;TZID=Europe/Vienna:20270322T180000" in text && "RRULE:FREQ=WEEKLY" in text, text)

        // Read anew, as the program does at its next start: six in the evening before and after the clocks change.
        val again = stored()
        val times = runBlocking { again.events(monday, monday + 13) }
        assertEquals(listOf(at(monday, 18), at(monday + 7, 18)), times.map { it.start })
        assertEquals(listOf(17 * 3_600_000L, 16 * 3_600_000L), times.map { WallTime.millis(it.start, vienna) - WallTime.day(it.start) * 86_400_000L }, "an hour earlier for the rest of the world")

        val model = CalendarModel(again, asker, time, SettingsStore.inMemory(), hasOwn = { true })
        val host = HeadlessWindow(1000, 760, scale = 2f) { CalendarView(model, calendarThemes(ThemeMode.Light)) }
        model.resume()
        host.settle()
        assertTrue(host.shows("Training"))
        picture(host, "calendar-own")
        model.pause()
        model.release()
        host.dispose()
    }

    @Test
    fun aContactIsACardAndItsBirthdayADayInTheCalendar() = kpuiTest {
        val people = StoredContacts(contacts, time::now, Dispatchers.Unconfined)
        val id = runBlocking { people.save(ContactDraft(name = "Anna Berg", numbers = listOf(DraftNumber("+43 660 1234567", "Mobile")), birthday = "1997-03-26")) }
        assertNotNull(id)
        val card = contacts.list("personal").orEmpty().single { it.name.endsWith(".vcf") }
        assertTrue("FN:Anna Berg" in contacts.readText("personal/${card.name}"))

        // Read anew: the same person under the same number, which apps remember her by.
        val again = StoredContacts(contacts, time::now, Dispatchers.Unconfined)
        val read = runBlocking { again.contacts() }.single()
        assertEquals(listOf(id, "Anna Berg", "+43 660 1234567"), listOf(read.id, read.name, read.numbers.single().number))

        val birthdays = BirthdayCalendar(StoredBirthdays(contacts, Dispatchers.Unconfined), SettingsStore.inMemory())
        birthdays.add()
        val day = CalendarDate(2027, 3, 26).epochDay
        val shown = runBlocking { birthdays.events(day, day) }.single()
        assertTrue("Anna Berg" in shown.title && shown.allDay, shown.toString())
    }

    @Test
    fun aCalendarFromTheWebIsKeptBesideTheUsersOwnAndShown() = kpuiTest {
        val address = "https://school.example.org/4b.ics"
        val timetable = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nX-WR-CALNAME:Class 4b\r\nBEGIN:VEVENT\r\nUID:maths\r\nSUMMARY:Mathematics\r\n" +
            "DTSTART;TZID=Europe/Vienna:20270322T080000\r\nDURATION:PT50M\r\nRRULE:FREQ=WEEKLY;BYDAY=MO,WE\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        val asked = ArrayList<String>()
        // The server is the test's; what really asks one is libcurl, which examples/platform tests.
        fun web() = SubscribedCalendars(
            PosixFolder("$place/calendar/${SubscribedCalendars.FOLDER}"),
            { asks, _ -> asked += asks; FetchedCalendar(timetable.encodeToByteArray(), "\"1\"") }, { vienna }, time::now, Dispatchers.Unconfined,
        )
        val web = web()
        val model = CalendarModel(JoinedCalendars.withSubscriptions(stored(), web), asker, time, SettingsStore.inMemory(), hasOwn = { true }, subscriptions = web)
        val host = HeadlessWindow(1000, 760, scale = 2f) { CalendarView(model, calendarThemes(ThemeMode.Light)) }
        model.resume()
        host.settle()
        // A link to a timetable, pasted into the page that asks for one.
        model.askSubscribe("webcal://school.example.org/4b.ics")
        host.settle()
        picture(host, "calendar-web-asking")
        model.subscribe()
        host.settle()
        assertEquals(listOf(address), asked)
        assertTrue(host.shows("Mathematics"))
        picture(host, "calendar-web")

        // In the folder the JVM's app keeps them in and under the key it gives, apart from the user's own.
        val kept = "${SubscribedCalendars.FOLDER}/6c6c93427607b19f6436ea97"
        assertEquals(address, calendars.readText("$kept/address"))
        assertEquals(timetable, calendars.readText("$kept/calendar.ics"))
        assertEquals(time.now() / 1000, calendars.entry("$kept/calendar.ics")!!.modified / 1000, "the file's time is when it was fetched")
        assertEquals(listOf("Personal"), runBlocking { stored().calendars() }.map { it.name })

        // Read anew, as at the next start: the lesson at eight, without a word to the server.
        val again = web()
        assertEquals(listOf("Class 4b"), runBlocking { again.calendars() }.map { it.name })
        assertEquals(listOf(at(today, 8)), runBlocking { again.events(today, today) }.map { it.start })
        assertEquals(1, asked.size)
        assertTrue(runBlocking { again.deleteCalendar("6c6c93427607b19f6436ea97") })
        assertEquals(emptyList(), calendars.list(SubscribedCalendars.FOLDER).orEmpty().map { it.name })

        model.pause()
        model.release()
        host.dispose()
    }

    private fun picture(host: HeadlessWindow, name: String) {
        mkdir("build", 0x1FFu)
        mkdir("build/apps", 0x1FFu)
        assertTrue(host.screenshot("build/apps/$name.png"))
    }
}
