package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.PlatformRequest
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarPlatform
import dev.kpui.examples.apps.calendar.CalendarStart
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.FolderCalendars
import dev.kpui.examples.apps.calendar.FolderReminders
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.ReminderProgram
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.examples.platform.PosixHeldFile
import dev.kpui.examples.platform.PosixPrograms
import dev.kpui.examples.platform.Programs
import dev.kpui.examples.platform.waitingDispatcher
import dev.kpui.native.application
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The calendar: a month, a week, a day and what comes. Without arguments it shows made-up
 * calendars around today and keeps nothing; `--folder=` names a folder of calendars, a folder for
 * each with a file for each event, which the JVM's desktop app can have open under the same
 * argument and khal and vdirsyncer read too. The birthdays are those of the folder `contacts`
 * beside it, where there is one, and the public holidays are worked out here. With a folder the
 * calendars others publish on the web are here as well: they are kept in it where the JVM's app
 * keeps them, and fetched with the system's libcurl, only from protected addresses.
 *
 * With a folder it also reminds of the events, as the JVM's app does and in turns with it
 * ([FolderReminders]): once `installCalendar` has put it on the computer, also while it is closed. For
 * that it knows `--remind`, `--event=`, `--done=` and `--later=`. One window shows a folder; started
 * again, the program tells the one that runs. A calendar file or a `webcal:` link named beside the
 * folder opens over it. What is not here yet is the sync with kpui-backend.
 */
fun calendar(args: Array<String>) {
    prepare()
    val folder = argument(args, "folder")?.let(::wholePath)
    if (folder == null) return madeUpCalendar()
    val calendars = LinuxCalendars(folder)
    if (CalendarStart.REMIND in args) return remindOfEvents(calendars)
    val asked = CalendarStart.asked(args.asList(), ::fileNamed)
    val instance = OneProgram.claim(calendars.socket, asked) ?: return
    try {
        // The calendar that is open would have done it itself.
        if (CalendarStart.isQuiet(asked)) answerReminder(calendars, asked) else openCalendar(calendars, asked, instance)
    } finally {
        instance.close()
    }
}

private fun madeUpCalendar() {
    val settings = Kpui.settings("calendar")
    val holidays = HolidayCalendar(settings)
    val own = MemoryCalendars.sample(WallTime.day(WallTime.of(LinuxTime.now(), LinuxTime.zone)))
    showCalendar(CalendarModel(JoinedCalendars.withHolidays(own, holidays), NothingToAsk, LinuxTime, settings, QuietCalendar(null), holidays = holidays))
}

private fun openCalendar(calendars: LinuxCalendars, asked: String, instance: OneProgram) {
    val kept = calendars.kept
    val model = CalendarModel(
        kept.all, NothingToAsk, LinuxTime, calendars.settings, QuietCalendar(calendars.reminders),
        hasOwn = { true }, subscriptions = kept.web, birthdays = kept.birthdays, holidays = kept.holidays,
    )
    val reminders = calendars.reminders.takeIf { it.reminds }
    fun open(asked: String) = CalendarStart.open(asked, model, reminders, hasOwn = true, ::calendarFile)
    showCalendar(model) {
        val ui = CoroutineScope(Kpui.uiDispatcher)
        val reminding = reminders?.start()
        open(asked)
        instance.onStartedAgain = { again ->
            ui.launch {
                // A tick needs no window, and neither does a reminder that is put off.
                if (!CalendarStart.isQuiet(again)) raiseWindow()
                open(again)
            }
        }
        {
            instance.onStartedAgain = {}
            ui.cancel()
            reminding?.cancel()
        }
    }
}

// The calendar of [model] in a window; [shown] is called with it and gives what to do once it is closed.
private fun showCalendar(model: CalendarModel, shown: () -> (() -> Unit) = { {} }) = application {
    var closed = {}
    window(title = "Calendar", width = 1000, height = 760) { CalendarView(model) }.onClosed = {
        closed()
        model.pause()
        model.release()
    }
    model.resume()
    closed = shown()
}

/** The user's calendars in the folder at [path], and what reminds of their events. */
internal class LinuxCalendars(
    private val path: String,
    time: ClockTime = LinuxTime,
    programs: Programs = PosixPrograms,
    program: ReminderProgram? = installed("kpui-native-calendar"),
) {
    // The JVM app's own settings, so that the calendars switched off there are so here.
    val settings = Kpui.settings(FolderCalendars.SETTINGS)

    val kept = FolderCalendars(
        StoredCalendars(PosixFolder(path), { time.zone }, time::now, starting = StoredCalendars.first, account = { "This computer" }),
        SubscribedCalendars(PosixFolder("$path/${SubscribedCalendars.FOLDER}"), zone = { time.zone }, now = time::now),
        PosixFolder(path.substringBeforeLast('/') + "/${FolderCalendars.CONTACTS}"),
        settings,
    )

    private val mark = FolderReminders.markOf(PosixFolder(path).real("") ?: path)

    /** Where the calendar on this folder listens for being started again, which is where the JVM's listens too. */
    val socket = OneProgram.socketPath("kpui-calendar-$mark")

    val reminders = FolderReminders(kept, path, settings, time, programs, ::PosixFolder, ::PosixHeldFile, program, mark)

    val isThere: Boolean get() = PosixFolder(path).entry("")?.isFolder == true
}

/** This program as something a timer can start later, called [name] there; `null` for one that runs from the build, where it may be gone tomorrow. */
private fun installed(name: String): ReminderProgram? {
    val path = PosixFolder("/proc/self").real("exe") ?: return null
    // So Kotlin calls what it builds; what is installed has the name alone.
    if (path.endsWith(".kexe")) return null
    return ReminderProgram(path, name, icon = (path.substringBeforeLast('/') + "/kpui-calendar.svg").takeIf { PosixFolder(it).exists("") })
}

/**
 * What the timer starts: shows the notifications that are due, without a window, and then fetches what
 * is new of the calendars from the web, unless the calendar is open and does so itself.
 */
internal fun remindOfEvents(calendars: LinuxCalendars) = withoutWindow {
    calendars.reminders.round()
    if (calendars.isThere && calendars.kept.web.any && !OneProgram.runs(calendars.socket)) {
        withTimeoutOrNull(FETCH_TIMEOUT) { calendars.kept.web.refresh(FETCH_AGE) }
        calendars.reminders.round()
    }
}

/** What a notification's button [asked] of the closed calendar, done without a window: to tick the task off, or to show the event again later. */
internal fun answerReminder(calendars: LinuxCalendars, asked: String) = withoutWindow {
    if (!calendars.isThere) return@withoutWindow
    CalendarStart.later(asked)?.let { (link, minutes) -> calendars.reminders.later(link, minutes) }
    CalendarStart.done(asked)?.let { link -> CalendarNotes.done(calendars.kept.all, link) }
    // A task that repeats reminds again.
    calendars.reminders.round()
}

// This thread is the only one, in the place of a window's.
private fun withoutWindow(work: suspend CoroutineScope.() -> Unit) = runBlocking {
    Kpui.uiDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
    work()
}

// Less than the hour between two runs; the runs for a reminder come between them.
private const val FETCH_AGE = 30 * 60_000L
private const val FETCH_TIMEOUT = 2 * 60_000L

private suspend fun calendarFile(path: String): ByteArray = withContext(waitingDispatcher) {
    val files = PosixFolder(path)
    if ((files.entry("")?.size ?: 0) > CalendarFile.MOST_BYTES) throw IOException("too large for a calendar")
    files.read("")
}

// The path of a file named to the program, which a file manager names by its `file:` address.
private fun fileNamed(named: String): String =
    wholePath(if (named.startsWith("file://")) decoded(named.removePrefix("file://").dropWhile { it != '/' }) else named)

// A desktop asks no permission for a folder of the user's own, and nothing here picks or shares a file yet.
private object NothingToAsk : PlatformAsker {
    override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
    override suspend fun openSettings() {}
}

// It reminds with [reminders], if at all; the clock's program and this one do not know of each other, so no event rings like an alarm.
private class QuietCalendar(private val reminders: FolderReminders?) : CalendarPlatform {
    override val canRing: Boolean get() = false
    override fun ring(alarms: List<LinkedAlarm>) {}
    override val reminds: Boolean get() = reminders?.reminds == true
    override val remindsClosed: Boolean get() = reminds && reminders?.closed == true
}
