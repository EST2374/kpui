package dev.kpui.examples.desktop

import dev.kpui.Kpui
import dev.kpui.backend.Backend
import dev.kpui.backend.FileSyncStore
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarPlatform
import dev.kpui.examples.apps.calendar.CalendarStart
import dev.kpui.examples.apps.calendar.CalendarSync
import dev.kpui.examples.apps.calendar.FolderCalendars
import dev.kpui.examples.apps.calendar.FolderReminders
import dev.kpui.examples.apps.calendar.ReminderProgram
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.UrlCalendarFetch
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.platform.JavaFolder
import dev.kpui.examples.platform.JavaHeldFile
import dev.kpui.examples.platform.JavaPrograms
import dev.kpui.examples.platform.run
import java.io.File
import java.nio.file.Path
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The user's calendars in [folder], which can sync with kpui-backend; the contacts whose birthdays
 * they show are in the folder `contacts` beside it, where `installToolbox` puts them.
 */
internal class DesktopCalendars(val folder: File, val backend: Backend) {
    private val settings = Kpui.settings(FolderCalendars.SETTINGS)

    private val kept = FolderCalendars(
        StoredCalendars(JavaFolder(folder), starting = CalendarSync.first, account = { CalendarSync.place(backend, "This computer") }),
        SubscribedCalendars(JavaFolder(File(folder, SubscribedCalendars.FOLDER)), UrlCalendarFetch()),
        JavaFolder(File(folder.absoluteFile.parentFile, FolderCalendars.CONTACTS)),
        settings,
    )

    val web get() = kept.web
    val birthdays get() = kept.birthdays
    val holidays get() = kept.holidays
    val all get() = kept.all

    /** What reminds of their events; [start] begins it for the calendar that is open. */
    val reminders = FolderReminders(
        kept, folder.path, settings, SystemClockTime, JavaPrograms, { JavaFolder(File(it)) }, { JavaHeldFile(File(it)) },
        InstalledProgram.here?.let {
            ReminderProgram(
                it.start.path, "kpui-calendar", "${it.home.path}/kpui-calendar.svg",
                mapOf("JAVA_HOME" to System.getProperty("java.home")),
                // It looks at a few files and is gone in a second.
                mapOf("JAVA_OPTS" to "-Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Djava.awt.headless=true"),
            )
        },
        mark(folder),
        fetches = { fetches },
    )

    private val syncFile = File(folder, ".kpui-sync.json")

    /** The sync of the user's own. It reads where it was before the folder is read, so another program that syncs meanwhile does no harm. */
    fun sync(listen: Boolean = true) = CalendarSync(kept.stored, backend, FileSyncStore(syncFile), listen = listen)

    /** When the last round of the sync was, in milliseconds. */
    val syncedAt: Long get() = syncFile.lastModified()

    /** Whether something comes from elsewhere, to be fetched while the calendar is closed. */
    val fetches: Boolean get() = backend.signedIn || web.any

    companion object {
        /** Where the calendar on [folder] listens for being started again ([ToolboxInstance]): one window for a folder, also of the calendar without a JVM. */
        fun socket(folder: File): Path = ToolboxInstance.socketPath("kpui-calendar-${mark(folder)}")

        private fun mark(folder: File): String = FolderReminders.markOf(folder.canonicalPath)
    }
}

/** The calendar's [CalendarPlatform] on the user's own folder: it reminds, and there is no clock app beside it that would ring. */
internal class DesktopCalendarPlatform(private val reminders: FolderReminders) : CalendarPlatform {
    override val canRing: Boolean get() = false
    override fun ring(alarms: List<LinkedAlarm>) {}
    override val reminds: Boolean get() = reminders.reminds
    override val remindsClosed: Boolean get() = reminders.reminds && reminders.closed
}

/**
 * What the timer starts (`--app=calendar --folder=... --remind`): shows the notifications that are
 * due, without a window, and then fetches what is new unless the calendar is open and does so itself.
 */
internal fun remindOfEvents(folder: File, backend: Backend) = runBlocking {
    // This thread is the only one, in the place of a window's.
    Kpui.uiDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
    val calendars = DesktopCalendars(folder, backend)
    val sync = calendars.sync(listen = false)
    calendars.reminders.round()
    if (folder.isDirectory && calendars.fetches && !ToolboxInstance.runs(DesktopCalendars.socket(folder))) {
        val before = System.currentTimeMillis() - FETCH_AGE
        withTimeoutOrNull(FETCH_TIMEOUT) {
            if (backend.signedIn && calendars.syncedAt < before && withContext(Dispatchers.IO) { keyringOpen() }) launch { sync.sync.syncNow() }
            launch { calendars.web.refresh(FETCH_AGE) }
        }
        calendars.reminders.round()
    }
}

/**
 * What a notification's button starts while the calendar is closed ([CalendarStart.isQuiet]), without a
 * window: ticks the task off and tells the user's other devices, or keeps that the event is to be shown
 * again and sets the timer for it.
 */
internal fun answerReminder(folder: File, backend: Backend, asked: String) = runBlocking {
    Kpui.uiDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
    if (!folder.isDirectory) return@runBlocking
    val calendars = DesktopCalendars(folder, backend)
    CalendarStart.later(asked)?.let { (link, minutes) ->
        calendars.reminders.later(link, minutes)
        calendars.reminders.round()
    }
    CalendarStart.done(asked)?.let { link ->
        val sync = calendars.sync(listen = false)
        if (!CalendarNotes.done(calendars.all, link)) return@let
        // One that repeats reminds again.
        calendars.reminders.round()
        if (backend.signedIn && withContext(Dispatchers.IO) { keyringOpen() }) withTimeoutOrNull(FETCH_TIMEOUT) { sync.sync.syncNow() }
    }
}

// Less than the hour between two runs; the runs for a reminder come between them.
private const val FETCH_AGE = 30 * 60_000L
private const val FETCH_TIMEOUT = 2 * 60_000L

// Reading the account's tokens from a locked keyring would ask the user for its password, out of nowhere.
private fun keyringOpen(): Boolean = JavaPrograms.run(
    "gdbus", "call", "--session", "--dest", "org.freedesktop.secrets", "--object-path", "/org/freedesktop/secrets/aliases/default",
    "--method", "org.freedesktop.DBus.Properties.Get", "org.freedesktop.Secret.Collection", "Locked",
)?.contains("false") == true

/** This program as `installToolbox` or a release put it on the computer: something that can be started again later. */
internal class InstalledProgram private constructor(val home: File) {
    val start = File(home, "bin/desktop")

    companion object {
        /** The one that runs, or `null` for one that runs from the build. */
        val here: InstalledProgram? by lazy {
            val jar = runCatching { File(InstalledProgram::class.java.protectionDomain.codeSource.location.toURI()) }.getOrNull()
            jar?.takeIf { it.isFile }?.parentFile?.parentFile?.let(::InstalledProgram)?.takeIf { it.start.canExecute() }
        }
    }
}
