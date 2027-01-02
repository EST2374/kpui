package dev.kpui.examples.desktop

import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.backend.Backend
import dev.kpui.backend.FileSyncStore
import dev.kpui.examples.apps.calendar.BirthdayCalendar
import dev.kpui.examples.apps.calendar.HolidayCalendar
import dev.kpui.examples.apps.calendar.CalendarEvent
import dev.kpui.examples.apps.calendar.CalendarModel
import dev.kpui.examples.apps.calendar.CalendarNotes
import dev.kpui.examples.apps.calendar.CalendarPlatform
import dev.kpui.examples.apps.calendar.CalendarReminders
import dev.kpui.examples.apps.calendar.CalendarSource
import dev.kpui.examples.apps.calendar.CalendarSync
import dev.kpui.examples.apps.calendar.JoinedCalendars
import dev.kpui.examples.apps.calendar.RemindLater
import dev.kpui.examples.apps.calendar.StoredBirthdays
import dev.kpui.examples.apps.calendar.StoredCalendars
import dev.kpui.examples.apps.calendar.SubscribedCalendars
import dev.kpui.examples.apps.calendar.UrlCalendarFetch
import dev.kpui.examples.apps.calendar.WallTime
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The user's calendars in [folder]: their own, which can sync with kpui-backend, those from the web,
 * the birthdays of the contacts in the folder `contacts` beside it, where `installToolbox` puts them,
 * and public holidays.
 */
internal class DesktopCalendars(val folder: File, val backend: Backend) {
    val stored = StoredCalendars(JavaFolder(folder), starting = CalendarSync.first, account = { CalendarSync.place(backend, "This computer") })

    val web = SubscribedCalendars(JavaFolder(File(folder, SubscribedCalendars.FOLDER)), UrlCalendarFetch())

    /** The birthdays; `null` for a user without contacts on this computer. */
    val birthdays = File(folder.absoluteFile.parentFile, "contacts").takeIf(File::isDirectory)
        ?.let { BirthdayCalendar(StoredBirthdays(JavaFolder(it)), Kpui.settings(OWN_CALENDAR_SETTINGS)) }

    /** The public holidays of the places the user chose. */
    val holidays = HolidayCalendar(Kpui.settings(OWN_CALENDAR_SETTINGS))

    val all: CalendarSource = JoinedCalendars.withSubscriptions(stored, web)
        .let { if (birthdays == null) it else JoinedCalendars.withBirthdays(it, birthdays) }
        .let { JoinedCalendars.withHolidays(it, holidays) }

    private val syncFile = File(folder, ".kpui-sync.json")

    /** The sync of [stored]. It reads where it was before the folder is read, so another program that syncs meanwhile does no harm. */
    fun sync(listen: Boolean = true) = CalendarSync(stored, backend, FileSyncStore(syncFile), listen = listen)

    /** When the last round of the sync was, in milliseconds. */
    val syncedAt: Long get() = syncFile.lastModified()

    /** Whether something comes from elsewhere, to be fetched while the calendar is closed. */
    val fetches: Boolean get() = backend.signedIn || web.any

    companion object {
        /** Where the calendar on [folder] listens for being started again ([ToolboxInstance]): one window for a folder. */
        fun socket(folder: File): Path = ToolboxInstance.socketPath("kpui-calendar-${mark(folder)}")

        /** A few letters that stand for [folder], for names that must be its own. */
        fun mark(folder: File): String = Integer.toHexString(folder.canonicalPath.hashCode())
    }
}

/**
 * Reminds of the events in [calendars] on a Linux desktop, with a notification at the time each
 * asks for. Nothing of this program runs in between: a timer of the user's systemd starts it for
 * a moment when something is due, and once in an hour or a day to fetch what is new
 * ([remindOfEvents]). Without systemd, or run from the build, the open calendar reminds itself.
 *
 * When it last did is in a file in the calendars' folder, which the open calendar and the one the
 * timer started take turns with, so that nothing comes twice. What the user put off ([later]) is in
 * a file beside it.
 */
internal class DesktopReminders(private val calendars: DesktopCalendars, private val settings: SettingsStore) {
    private val timer = SystemdTimer.of(calendars.folder)
    private val turn = Mutex()
    private val laterFile = File(calendars.folder, LATER)
    private val putOff = ArrayList<Pair<String, Int>>()
    private var planAgain: (() -> Unit)? = null

    /** Whether it reminds while the calendar is closed. */
    val closed: Boolean get() = timer != null

    /**
     * The button of a notification asked for the event [link] once more in [minutes] ([RemindLater]).
     * It is kept with the next [round], which the open calendar runs at once.
     */
    fun later(link: String, minutes: Int) {
        putOff += link to minutes
        planAgain?.invoke()
    }

    /** Reminds from now on, and plans anew after every change, until the subscription is cancelled. */
    fun start(): Subscription {
        val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)
        var planning: Job? = null
        fun plan(wait: Long) {
            planning?.cancel()
            planning = scope.launch {
                // A sync writes many events, one after the other.
                delay(wait)
                while (true) {
                    val next = round()
                    if (timer != null) break
                    // By the clock on the wall, which goes on while the computer sleeps.
                    val until = WallTime.millis(next ?: (now() + WallTime.DAY), SystemClockTime.zone)
                    while (System.currentTimeMillis() < until) delay(minOf(until - System.currentTimeMillis(), 20_000L).coerceAtLeast(1L))
                }
            }
        }
        val watched = listOf(
            calendars.all.observe { plan(1_000L) },
            calendars.backend.onAccountChange { plan(1_000L) },
            settings.observe(CalendarModel.NOTIFIES) { plan(0L) },
            settings.observe(CalendarModel.SWITCHED) { plan(0L) },
        )
        planAgain = { plan(0L) }
        plan(0L)
        return Subscription {
            planAgain = null
            watched.forEach(Subscription::cancel)
            scope.cancel()
        }
    }

    /** Shows what is due and sets the timer for what comes; answers when the next is due, if anything near is. */
    suspend fun round(): Long? = turn.withLock {
        if (settings.boolean(CalendarModel.NOTIFIES) == false || !calendars.folder.isDirectory) {
            withContext(Dispatchers.IO) {
                // Switched on again, it starts anew.
                File(calendars.folder, REMINDED).delete()
                laterFile.delete()
                putOff.clear()
                timer?.remove()
            }
            return@withLock null
        }
        try {
            withContext(Dispatchers.IO) { RandomAccessFile(File(calendars.folder, REMINDED), "rw") }.use { file ->
                withContext(Dispatchers.IO) { file.channel.lock() }
                val last = file.readLine()?.trim()?.toLongOrNull()
                val now = now()
                // Under the same lock: the program a button started and the open calendar both write it.
                val later = RemindLater(
                    { if (laterFile.isFile) laterFile.readLines() else emptyList() },
                    { if (it.isEmpty()) laterFile.delete() else laterFile.writeText(it.joinToString("\n", postfix = "\n")) },
                )
                for ((link, minutes) in putOff) later.add(link, now + minutes)
                putOff.clear()
                // Taken out of the file, one is shown or lost: so only when something is there to show it.
                val shows = later.next?.let { it <= now } != true || withContext(Dispatchers.IO) { DesktopNotifications.ready() }
                val round = CalendarReminders.round(calendars.all, last, now, CalendarReminders.hidden(settings), later.takeIf { shows })
                // What is further off than a round looks is met by a look once a day.
                val far = round.next == null && (calendars.birthdays?.on == true || calendars.holidays.on || calendars.all.events(WallTime.day(now), WallTime.day(now) + 400).isNotEmpty())
                withContext(Dispatchers.IO) {
                    // Just after signing in, what shows notifications may not be there yet: then they wait for the next round.
                    if (round.now.isEmpty() || DesktopNotifications.ready()) {
                        file.setLength(0L)
                        file.write("$now\n".toByteArray())
                        for (event in round.now) DesktopNotifications.show(event, WallTime.day(now), calendars.folder)
                    }
                    when {
                        timer == null -> {}
                        round.next == null && !far && !calendars.fetches -> timer.remove()
                        else -> timer.set(round.next, hourly = calendars.fetches)
                    }
                }
                round.next
            }
        } catch (e: IOException) {
            System.err.println("kpui: could not remind of events: ${e.message}")
            null
        }
    }

    private fun now() = WallTime.of(System.currentTimeMillis(), SystemClockTime.zone)

    private companion object {
        const val REMINDED = ".reminded"
        const val LATER = ".later"
    }
}

/** The calendar's [CalendarPlatform] on the user's own folder: it reminds, and there is no clock app beside it that would ring. */
internal class DesktopCalendarPlatform(private val reminders: DesktopReminders?) : CalendarPlatform {
    override val canRing: Boolean get() = false
    override fun ring(alarms: List<LinkedAlarm>) {}
    override val reminds: Boolean get() = reminders != null
    override val remindsClosed: Boolean get() = reminders?.closed == true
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
    val reminders = DesktopReminders(calendars, Kpui.settings(OWN_CALENDAR_SETTINGS))
    reminders.round()
    if (folder.isDirectory && calendars.fetches && !ToolboxInstance.runs(DesktopCalendars.socket(folder))) {
        val before = System.currentTimeMillis() - FETCH_AGE
        withTimeoutOrNull(FETCH_TIMEOUT) {
            if (backend.signedIn && calendars.syncedAt < before && withContext(Dispatchers.IO) { keyringOpen() }) launch { sync.sync.syncNow() }
            launch { calendars.web.refresh(FETCH_AGE) }
        }
        reminders.round()
    }
}

/**
 * What the button of a task's notification starts (`--app=calendar --folder=... --done=...`) while
 * the calendar is closed: ticks the task off that [link] names, without a window, and tells the
 * user's other devices.
 */
internal fun tickOff(folder: File, backend: Backend, link: String) = runBlocking {
    Kpui.uiDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
    val calendars = DesktopCalendars(folder, backend)
    val sync = calendars.sync(listen = false)
    if (!folder.isDirectory || !CalendarNotes.done(calendars.all, link)) return@runBlocking
    // One that repeats reminds again.
    DesktopReminders(calendars, Kpui.settings(OWN_CALENDAR_SETTINGS)).round()
    if (backend.signedIn && withContext(Dispatchers.IO) { keyringOpen() }) withTimeoutOrNull(FETCH_TIMEOUT) { sync.sync.syncNow() }
}

/**
 * What the other button of a notification starts (`--app=calendar --folder=... --later=<minutes>:<link>`)
 * while the calendar is closed: keeps that the event is to be shown again, and sets the timer for it.
 */
internal fun remindLater(folder: File, backend: Backend, asked: String) = runBlocking {
    Kpui.uiDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
    val (link, minutes) = laterAsked(asked) ?: return@runBlocking
    if (!folder.isDirectory) return@runBlocking
    DesktopReminders(DesktopCalendars(folder, backend), Kpui.settings(OWN_CALENDAR_SETTINGS)).apply { later(link, minutes) }.round()
}

/** The event's link and the minutes in what `--later=` says, or `null`. */
internal fun laterAsked(asked: String): Pair<String, Int>? {
    val minutes = RemindLater.asked(RemindLater.ACTION + asked.substringBefore(':')) ?: return null
    return asked.substringAfter(':', "").takeIf { it.isNotEmpty() }?.let { it to minutes }
}

/** The settings of the calendar on a folder of the user's; the made-up one has its own. */
internal const val OWN_CALENDAR_SETTINGS = "calendar-own"

// Less than the hour between two runs; the runs for a reminder come between them.
private const val FETCH_AGE = 30 * 60_000L
private const val FETCH_TIMEOUT = 2 * 60_000L

// Reading the account's tokens from a locked keyring would ask the user for its password, out of nowhere.
private fun keyringOpen(): Boolean = run(
    "gdbus", "call", "--session", "--dest", "org.freedesktop.secrets", "--object-path", "/org/freedesktop/secrets/aliases/default",
    "--method", "org.freedesktop.DBus.Properties.Get", "org.freedesktop.Secret.Collection", "Locked",
)?.contains("false") == true

/** The notifications of a Linux desktop, through `notify-send` (libnotify's). */
internal object DesktopNotifications {
    /** Whether this desktop can show any. */
    val available: Boolean by lazy { onPath("notify-send") && onPath("sh") }

    /** Whether something is there to show them now: a bar or a daemon of the desktop, or one that the bus starts. It waits for it a little. */
    fun ready(): Boolean {
        if (!onPath("gdbus")) return true
        repeat(15) { tries ->
            if (tries > 0) Thread.sleep(2_000L)
            if (bus("NameHasOwner", "org.freedesktop.Notifications")?.contains("true") == true) return true
            if (bus("StartServiceByName", "org.freedesktop.Notifications", "0") != null) return true
        }
        return false
    }

    private fun bus(method: String, vararg arguments: String): String? = run(
        "gdbus", "call", "--session", "--dest", "org.freedesktop.DBus", "--object-path", "/org/freedesktop/DBus",
        "--method", "org.freedesktop.DBus.$method", *arguments,
    )

    /**
     * Shows the one for [event] on the day [today]; a click on it opens the calendar of [folder] there, a
     * task's button ticks it off, and the other one shows it again later.
     */
    fun show(event: CalendarEvent, today: Long, folder: File) {
        val note = CalendarNotes.of(event, today, SystemClockTime.is24Hour)
        val program = InstalledProgram.here
        // The text may hold marks of a simple HTML, so its own signs are written as such; the title may not.
        val text = note.text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val command = listOf("sh", "-c", SCRIPT, "sh", program?.start?.path.orEmpty(), "--folder=${folder.path}", note.target.orEmpty().removePrefix(CalendarNotes.TARGET)) +
            // It stays until somebody has seen it, as on a phone.
            note.actions.filter { program != null }.map { "--action=${it.id}=${it.label}" } + listOfNotNull("--app-name=kpui Calendar", "--expire-time=0", program?.let { "--icon=${it.home.path}/kpui-calendar.svg" }, "--", note.title, text)
        if (SystemdTimer.available) {
            // A unit of its own, since what the timer started ends before anybody clicks, and takes along what it
            // started itself; so systemd-run must have answered by then. "$" begins a variable there, "$$" is the sign.
            val environment = (listOf("DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY") + SystemdTimer.KEPT).mapNotNull { name -> System.getenv(name)?.let { "--setenv=$name=$it" } }
            run(
                "systemd-run", "--user", "--collect", "--quiet", "--description=kpui Calendar: a reminder", *environment.toTypedArray(),
                "--setenv=JAVA_HOME=${System.getProperty("java.home")}", "--", *command.map { it.replace("$", "$$") }.toTypedArray(),
            )
            return
        }
        try {
            ProcessBuilder(command).apply { environment()["JAVA_HOME"] = System.getProperty("java.home") }
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) {
            System.err.println("kpui: could not show a reminder: ${e.message}")
        }
    }

    // It waits for a click, for some hours at most: some desktops keep a notification for good. A
    // notify-send or a desktop that knows no actions shows it without.
    private const val SCRIPT =
        "open=\$1; folder=\$2; event=\$3; shift 3\n" +
            "answer=\$(timeout 12h notify-send --action=default=Open \"\$@\") || { [ \$? = 124 ] || notify-send \"\$@\"; exit; }\n" +
            "[ -n \"\$open\" ] || exit\n" +
            "case \"\$answer\" in\n" +
            "default) exec \"\$open\" --app=calendar \"\$folder\" \"--event=\$event\" ;;\n" +
            "${CalendarNotes.DONE}) exec \"\$open\" --app=calendar \"\$folder\" \"--done=\$event\" ;;\n" +
            "${RemindLater.ACTION}*) exec \"\$open\" --app=calendar \"\$folder\" \"--later=\${answer#${RemindLater.ACTION}}:\$event\" ;;\n" +
            "esac"
}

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

/**
 * The timer of the user's systemd that starts [program] for the calendars in [folder]: two small
 * files, `kpui-calendar-<mark>.service` and `.timer`, under `~/.config/systemd/user`. What was due
 * while the computer was off comes at the next login ("Persistent").
 */
internal class SystemdTimer private constructor(private val program: InstalledProgram, private val folder: File) {
    private val name = "kpui-calendar-${DesktopCalendars.mark(folder)}"

    // Where systemd looks: it goes by the variable, which Java's own "user.home" does not.
    private val units = File(
        System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotEmpty() } ?: ((System.getenv("HOME") ?: System.getProperty("user.home")) + "/.config"), "systemd/user",
    )
    private val service = File(units, "$name.service")
    private val timer = File(units, "$name.timer")

    /** Starts the program at the minute [next] of the wall clock, and every hour or only every day beside it. */
    fun set(next: Long?, hourly: Boolean) {
        // Not everybody at the full hour.
        val minute = Math.floorMod(folder.path.hashCode(), 60).toString().padStart(2, '0')
        val regular = if (hourly) "*-*-* *:$minute:00" else "*-*-* 12:$minute:00"
        val at = next?.let { "OnCalendar=" + time(it) + "\n" }.orEmpty()
        val environment = listOf(
            "JAVA_HOME=" + System.getProperty("java.home"),
            // It looks at a few files and is gone in a second.
            "JAVA_OPTS=-Xmx256m -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Djava.awt.headless=true",
        ) + KEPT.mapNotNull { name -> System.getenv(name)?.let { "$name=$it" } }
        val start = listOf(program.start.path, "--app=calendar", "--folder=${folder.path}", "--remind")
        val changed = write(
            service,
            "[Unit]\nDescription=kpui Calendar: reminds of events\nConditionPathExists=${program.start.path.replace("%", "%%")}\n\n" +
                "[Service]\nType=oneshot\nEnvironment=${environment.joinToString(" ", transform = ::quoted)}\n" +
                "ExecStart=${start.joinToString(" ") { quoted(it).replace("$", "$$") }}\nTimeoutStartSec=5min\n",
        ) or write(
            timer,
            "[Unit]\nDescription=kpui Calendar: when the next event reminds\n\n" +
                "[Timer]\n${at}OnCalendar=$regular\nPersistent=true\nAccuracySec=1s\n\n[Install]\nWantedBy=timers.target\n",
        )
        if (!changed) return
        run("systemctl", "--user", "daemon-reload")
        run("systemctl", "--user", "--quiet", "enable", timer.name)
        run("systemctl", "--user", "restart", timer.name)
    }

    /** Takes the timer away again. */
    fun remove() {
        if (!service.exists() && !timer.exists()) return
        run("systemctl", "--user", "--quiet", "disable", "--now", timer.name)
        timer.delete()
        service.delete()
        run("systemctl", "--user", "daemon-reload")
    }

    private fun time(minute: Long): String {
        val date = java.time.LocalDateTime.ofEpochSecond(minute * 60L, 0, java.time.ZoneOffset.UTC)
        return date.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    }

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("%", "%%") + "\""

    private fun write(file: File, text: String): Boolean {
        if (file.isFile && file.readText() == text) return false
        file.parentFile.mkdirs()
        file.writeText(text)
        return true
    }

    companion object {
        /** What a program started by systemd is told of the user's session: where the settings are, and the language, for times and for letters beyond ASCII. */
        val KEPT = listOf("XDG_CONFIG_HOME", "LANG", "LC_ALL", "LC_CTYPE", "LC_TIME")

        /** Whether the user's systemd answers. */
        val available: Boolean by lazy { onPath("systemd-run") && run("systemctl", "--user", "show-environment") != null }

        /** The one for the calendars in [folder]; `null` without systemd, and for a program that runs from the build. */
        fun of(folder: File): SystemdTimer? = InstalledProgram.here?.takeIf { available }?.let { SystemdTimer(it, folder.absoluteFile) }
    }
}

private fun onPath(tool: String): Boolean =
    System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).any { it.isNotEmpty() && File(it, tool).canExecute() }

/** What [command] printed; `null` if it failed, did not end in time or is not there. */
private fun run(vararg command: String): String? = try {
    val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    process.outputStream.close()
    // These answer in a few lines, which fit into the pipe.
    if (!process.waitFor(10, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        null
    } else {
        process.inputStream.readBytes().decodeToString().takeIf { process.exitValue() == 0 }
    }
} catch (e: IOException) {
    null
}
