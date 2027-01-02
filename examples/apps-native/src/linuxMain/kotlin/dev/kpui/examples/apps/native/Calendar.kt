package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.PlatformRequest
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarPlatform
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarView
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.MemoryCalendars
import dev.kpui.examples.apps.calendar.StoredBirthdays
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.native.application

/**
 * The calendar: a month, a week, a day and what comes. Without arguments it shows made-up
 * calendars around today and keeps nothing; `--folder=` names a folder of calendars, a folder for
 * each with a file for each event, which the JVM's desktop app can have open under the same
 * argument and khal and vdirsyncer read too. The birthdays are those of the folder `contacts`
 * beside it, where there is one, and the public holidays are worked out here. With a folder the
 * calendars others publish on the web are here as well: they are kept in it where the JVM's app
 * keeps them, and fetched with the system's libcurl, only from protected addresses.
 *
 * What the JVM's app does beyond that is not here yet: the sync with kpui-backend, reminders, and
 * opening a calendar file or a `webcal:` link.
 */
fun calendar(args: Array<String>) {
    prepare()
    val folder = argument(args, "folder")?.let { if (it.length > 1) it.trimEnd('/') else it }
    // The JVM app's own settings, so that the calendars switched off there are so here.
    val settings = Kpui.settings(if (folder == null) "calendar" else "calendar-own")
    val holidays = HolidayCalendar(settings)
    val time = LinuxTime
    val birthdays = folder?.let { PosixFolder(it.substringBeforeLast('/', ".") + "/contacts") }?.takeIf { it.list() != null }
        ?.let { BirthdayCalendar(StoredBirthdays(it), settings) }
    // Kept with the user's own, so not for the made-up ones, of which nothing is kept.
    val web = folder?.let { SubscribedCalendars(PosixFolder("$it/${SubscribedCalendars.FOLDER}")) }
    val own: CalendarSource = folder?.let { StoredCalendars(PosixFolder(it), starting = StoredCalendars.first, account = { "This computer" }) }
        ?.let { if (web == null) it else JoinedCalendars.withSubscriptions(it, web) }
        ?.let { if (birthdays == null) it else JoinedCalendars.withBirthdays(it, birthdays) }
        ?: MemoryCalendars.sample(WallTime.day(WallTime.of(time.now(), time.zone)))
    val model = CalendarModel(
        JoinedCalendars.withHolidays(own, holidays), NothingToAsk, time, settings, NoClock,
        hasOwn = { folder != null }, subscriptions = web, birthdays = birthdays, holidays = holidays,
    )
    application {
        window(title = "Calendar", width = 1000, height = 760) { CalendarView(model) }.onClosed = {
            model.pause()
            model.release()
        }
        model.resume()
    }
}

// A desktop asks no permission for a folder of the user's own, and nothing here picks or shares a file yet.
private object NothingToAsk : PlatformAsker {
    override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
    override suspend fun openSettings() {}
}

// The clock's program and this one do not know of each other, so no event rings like an alarm.
private object NoClock : CalendarPlatform {
    override val canRing: Boolean get() = false
    override fun ring(alarms: List<LinkedAlarm>) {}
}
