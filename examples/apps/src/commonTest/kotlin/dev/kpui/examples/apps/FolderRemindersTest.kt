package dev.kpui.examples.apps

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.calendar.CalendarFetch
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarStart
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.calendar.FolderCalendars
import dev.kpui.examples.apps.calendar.FolderReminders
import dev.kpui.examples.apps.calendar.ReminderProgram
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.SetClockTime
import dev.kpui.examples.platform.HeldFile
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.Programs
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.zoneNamed
import dev.kpui.kpuiTest
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers

/**
 * What reminds of events on a Linux desktop, with a JVM and without one: what it asks of systemd and of the
 * desktop, on a computer that is made up. That a real one understands it is not for a test to say.
 */
class FolderRemindersTest {
    private val vienna = zoneNamed("Europe/Vienna")
    private val tuesday = CalendarDate(2027, 3, 2).epochDay
    private val time = SetClockTime(at(tuesday, 9, 0), vienna)
    private val calendars = MemoryFolder()
    private val units = MemoryFolder()
    private val settings = SettingsStore.inMemory()
    private val computer = Computer()

    private fun at(day: Long, hour: Int, minute: Int) = WallTime.millis(day * WallTime.DAY + hour * 60 + minute, vienna)

    /** A computer with the programs in [tools], which keeps what was started. */
    private class Computer(var tools: Set<String> = setOf("notify-send", "systemd-run", "systemctl", "gdbus")) : Programs {
        val started = ArrayList<List<String>>()
        var shows = true

        /** The commands that showed a notification, as the desktop's shell gets them. */
        val shown get() = started.filter { command -> command.any { "notify-send --action=default=Open" in it } }

        fun take(): List<List<String>> = started.toList().also { started.clear() }

        override fun variable(name: String): String? = mapOf("HOME" to "/home/ada", "LANG" to "de_AT.UTF-8", "WAYLAND_DISPLAY" to "wayland-1")[name]

        override fun run(command: List<String>): String? {
            if (command.take(2) == listOf("sh", "-c") && "command -v" in command[2]) return if (command.last() in tools) "/usr/bin/${command.last()}" else null
            if (command.first() == "gdbus") return if (shows) "(true,)" else null
            if (command.first() != "sh" && command.first() !in tools) return null
            if ("show-environment" !in command) started += command
            return ""
        }
    }

    private var held = false

    // The file both programs take turns with, which a browser's test has no other way to hold.
    private inner class Held(private val name: String) : HeldFile {
        init {
            check(!held) { "Two have it at once" }
            held = true
        }

        override fun read() = if (calendars.exists(name)) calendars.readText(name) else ""
        override fun write(text: String) = calendars.write(name, text.encodeToByteArray())
        override fun close() {
            held = false
        }
    }

    private val native = ReminderProgram("/home/ada/kpui/kpui-calendar", "kpui-native-calendar", icon = "/home/ada/kpui/kpui-calendar.svg")
    private val java = ReminderProgram("/opt/kpui 100%/bin/desktop", "kpui-calendar", variables = mapOf("JAVA_HOME" to "/opt/jdk"), quiet = mapOf("JAVA_OPTS" to "-Xmx256m"))

    private val kept = open()

    private fun open() = FolderCalendars(
        StoredCalendars(calendars, { vienna }, time::now, Dispatchers.Unconfined, StoredCalendars.first),
        SubscribedCalendars(MemoryFolder(), CalendarFetch { _, _ -> throw IOException("no way to the server") }, { vienna }, time::now, Dispatchers.Unconfined),
        null, settings,
    )

    private fun reminders(program: ReminderProgram? = native, of: FolderCalendars = kept) = FolderReminders(
        of, FOLDER, settings, time, computer, { if (it == FOLDER) calendars else units.also { _ -> assertEquals("/home/ada/.config/systemd/user", it) } },
        { Held(it.removePrefix("$FOLDER/")) }, program, mark = "1a2b", io = Dispatchers.Unconfined,
    )

    // Everything here answers at once, so nothing is waited for: a browser's tests could not wait for it either.
    private fun <T> atOnce(block: suspend () -> T): T {
        var result: Result<T>? = null
        block.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
        return (result ?: error("It waits for something")).getOrThrow()
    }

    private fun event(title: String, hour: Int, before: Int, day: Long = tuesday): String = atOnce {
        val start = day * WallTime.DAY + hour * 60
        kept.all.save(EventDraft(calendar = kept.all.calendars().first().id, title = title, start = start, end = start + 60, notify = listOf(before)))!!
    }

    @Test
    fun theTimerIsSetForTheNextReminderAndStartsTheProgramWithoutAWindow() {
        event("Dentist", hour = 14, before = 30)
        assertEquals(tuesday * WallTime.DAY + 13 * 60 + 30, atOnce { reminders().round() })
        assertEquals(setOf("kpui-native-calendar-1a2b.service", "kpui-native-calendar-1a2b.timer"), units.paths)
        val timer = units.readText("kpui-native-calendar-1a2b.timer")
        assertContains(timer, "OnCalendar=2027-03-02 13:30:00\n")
        // And once a day, for what is further off.
        assertTrue(Regex("OnCalendar=\\*-\\*-\\* 12:\\d\\d:00\\n").containsMatchIn(timer), timer)
        assertContains(timer, "Persistent=true\n")
        val service = units.readText("kpui-native-calendar-1a2b.service")
        assertContains(service, "ExecStart=\"/home/ada/kpui/kpui-calendar\" \"--app=calendar\" \"--folder=$FOLDER\" \"--remind\"\n")
        assertContains(service, "Environment=\"LANG=de_AT.UTF-8\"\n")
        assertEquals(
            listOf("daemon-reload", "enable", "restart"),
            computer.take().map { command -> command.first { it in setOf("daemon-reload", "enable", "restart") } },
        )
        // With nothing new, systemd is left alone.
        atOnce { reminders().round() }
        assertEquals(emptyList(), computer.take())
    }

    @Test
    fun whatIsDueIsShownOnceWhicheverProgramLooksFirst() {
        event("Dentist & co", hour = 10, before = 30)
        atOnce { reminders().round() }
        computer.take()
        time.millis = at(tuesday, 9, 30)
        atOnce { reminders().round() }
        val note = computer.shown.single()
        assertEquals("systemd-run", note.first())
        assertContains(note, "--setenv=WAYLAND_DISPLAY=wayland-1")
        assertContains(note, "--icon=/home/ada/kpui/kpui-calendar.svg")
        assertContains(note, "Dentist & co")
        assertTrue(note.any { it.startsWith("--action=later") }, "$note")
        // The one with a JVM has the same folder, and its own timer.
        computer.take()
        atOnce { reminders(java, open()).round() }
        assertEquals(emptyList(), computer.shown)
        assertEquals(4, units.paths.size)
    }

    @Test
    fun aProgramsPathAndVariablesComeThroughSystemdsFiles() {
        event("Dentist", hour = 14, before = 0)
        atOnce { reminders(java).round() }
        val service = units.readText("kpui-calendar-1a2b.service")
        assertContains(service, "ConditionPathExists=/opt/kpui 100%%/bin/desktop\n")
        assertContains(service, "ExecStart=\"/opt/kpui 100%%/bin/desktop\" ")
        assertContains(service, "Environment=\"JAVA_HOME=/opt/jdk\" \"JAVA_OPTS=-Xmx256m\" \"LANG=de_AT.UTF-8\"\n")
    }

    @Test
    fun aTitleIsNoCommandAndNoVariable() {
        val title = "\$HOME \"; rm -rf ~ `id` --action=x"
        event(title, hour = 10, before = 30)
        atOnce { reminders().round() }
        time.millis = at(tuesday, 9, 30)
        atOnce { reminders().round() }
        val note = computer.shown.single()
        // A word of its own behind the one that ends the options; "$$" is systemd-run's way to say "$".
        assertEquals(listOf("--", title.replace("$", "$$")), note.dropLast(1).takeLast(2))
    }

    @Test
    fun withoutSystemdItIsTheOpenCalendarThatReminds() {
        computer.tools = setOf("notify-send")
        event("Dentist", hour = 10, before = 30)
        val reminders = reminders()
        assertTrue(reminders.reminds)
        assertFalse(reminders.closed)
        assertEquals(tuesday * WallTime.DAY + 9 * 60 + 30, atOnce { reminders.round() })
        time.millis = at(tuesday, 9, 30)
        atOnce { reminders.round() }
        assertEquals(listOf("sh", "-c", "\"\$@\" </dev/null >/dev/null 2>&1 &", "sh", "env", "sh", "-c"), computer.shown.single().take(7))
        assertEquals(emptySet(), units.paths)
    }

    @Test
    fun theOpenCalendarRemindsByTheClockAndAfterAChange() = kpuiTest { clock ->
        computer.tools = setOf("notify-send")
        event("Dentist", hour = 10, before = 30)
        // The wall's clock goes with the test's.
        fun pass(minutes: Int) = repeat(minutes * 3) {
            time.millis += 20_000
            clock.advance(20_000)
        }
        val reminding = reminders().start()
        pass(29)
        assertEquals(0, computer.shown.size)
        pass(2)
        assertEquals(1, computer.shown.size)
        event("Bus", hour = 10, before = 20)
        pass(10)
        assertEquals(listOf("Dentist", "Bus"), computer.shown.map { it[it.indexOf("--") + 1] })
        reminding.cancel()
        event("Cinema", hour = 11, before = 30)
        pass(120)
        assertEquals(2, computer.shown.size)
    }

    @Test
    fun aProgramThatIsNotInstalledSetsNoTimerAndOffersNoButtons() {
        event("Dentist", hour = 10, before = 30)
        val reminders = reminders(program = null)
        assertFalse(reminders.closed)
        atOnce { reminders.round() }
        time.millis = at(tuesday, 9, 30)
        atOnce { reminders.round() }
        assertEquals(emptyList(), computer.shown.single().filter { it.startsWith("--action=") })
        assertEquals(emptySet(), units.paths)
    }

    @Test
    fun aDesktopWithoutNotificationsDoesNotRemind() {
        computer.tools = setOf("systemd-run", "systemctl")
        assertFalse(reminders().reminds)
    }

    @Test
    fun whatIsPutOffComesAgainAtItsTimeAndOnlyOnce() {
        event("Dentist", hour = 10, before = 30)
        atOnce { reminders().round() }
        time.millis = at(tuesday, 9, 30)
        atOnce { reminders().round() }
        // What the notification's shell calls the program with when its button is pressed.
        val note = computer.shown.single()
        val link = note[note.indexOf("--folder=$FOLDER") + 1]
        val asked = CalendarStart.asked(listOf("--app=calendar", "--folder=$FOLDER", "--later=10:$link")) { it }
        assertTrue(CalendarStart.isQuiet(asked))
        val (again, minutes) = CalendarStart.later(asked)!!
        assertEquals(link, again)
        computer.take()
        atOnce { reminders().apply { later(again, minutes) }.round() }
        assertContains(units.readText("kpui-native-calendar-1a2b.timer"), "OnCalendar=2027-03-02 09:40:00\n")
        assertEquals(emptyList(), computer.shown)
        time.millis = at(tuesday, 9, 40)
        atOnce { reminders().round() }
        assertEquals(1, computer.shown.size)
        atOnce { reminders().round() }
        assertEquals(1, computer.shown.size)
    }

    @Test
    fun switchedOffItTakesItsTimerAway() {
        event("Dentist", hour = 14, before = 30)
        atOnce { reminders().round() }
        assertEquals(2, units.paths.size)
        settings[CalendarModel.NOTIFIES] = false
        assertNull(atOnce { reminders().round() })
        assertEquals(emptySet(), units.paths)
        assertFalse(calendars.exists(".reminded"))
        assertTrue(computer.take().any { "disable" in it })
    }

    @Test
    fun whatAStartAsksFor() {
        fun asked(vararg arguments: String) = CalendarStart.asked(arguments.asList()) { "/files/$it" }
        assertEquals(CalendarStart.SHOW, asked("--app=calendar", "--folder=/a"))
        assertEquals("--event=a/1", asked("--folder=/a", "--event=a/1"))
        assertEquals("WebCal://example.org/a.ics", asked("--folder=/a", "WebCal://example.org/a.ics"))
        assertEquals("/files/a.ics", asked("--folder=/a", "a.ics"))
        assertTrue(CalendarStart.isQuiet("--done=a/1"))
        assertFalse(CalendarStart.isQuiet("--event=a/1"))
        assertEquals("a/1", CalendarStart.done("--done=a/1"))
        assertNull(CalendarStart.done("--later=10:a/1"))
        assertEquals("a:b/1" to 10, CalendarStart.later("--later=10:a:b/1"))
        for (wrong in listOf("--later=10", "--later=:a", "--later=0:a", "--later=x:a", "--later=999999:a", "--done=a")) assertNull(CalendarStart.later(wrong), wrong)
    }

    private companion object {
        const val FOLDER = "/home/ada/.local/share/kpui/calendar"
    }
}
