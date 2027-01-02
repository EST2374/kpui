package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.HeldFile
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.Programs
import dev.kpui.examples.platform.has
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.run
import dev.kpui.examples.platform.start
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The calendar as it was put on a Linux computer, something that can be started again later: [path] is
 * the program, which knows `--app=calendar`, `--folder=` and the words of [CalendarStart].
 */
class ReminderProgram(
    val path: String,
    /** What its timers are called by, which no other program's may be. */
    val name: String,
    /** The picture on its notifications, by its path. */
    val icon: String? = null,
    /** The variables it needs to start at all. */
    val variables: Map<String, String> = emptyMap(),
    /** Further ones for a start that only reminds and has no window. */
    val quiet: Map<String, String> = emptyMap(),
)

/**
 * Reminds of the events in [calendars] on a Linux desktop, with a notification at the time each
 * asks for. Nothing of the program runs in between: a timer of the user's systemd starts it for
 * a moment when something is due, and once in an hour or a day to fetch what is new. Without
 * systemd, or with a [program] that is not installed, the open calendar reminds itself.
 *
 * When it last did is in a file in the calendars' folder, which the open calendar and the one the
 * timer started take turns with, so that nothing comes twice, also where the calendar with a JVM and the
 * one without have the same folder. What the user put off ([later]) is in a file beside it.
 */
class FolderReminders(
    private val calendars: FolderCalendars,
    /** The calendars' folder by its whole path. */
    private val folder: String,
    private val settings: SettingsStore,
    private val time: ClockTime,
    private val programs: Programs,
    /** The folder at a path. */
    private val files: (path: String) -> Folder,
    /** The file at a path, held. */
    private val hold: (path: String) -> HeldFile,
    private val program: ReminderProgram?,
    /** Which folder this is, for names that must be its own ([markOf]). */
    private val mark: String = markOf(folder),
    /** Whether something comes from elsewhere, to be fetched while the calendar is closed. */
    private val fetches: () -> Boolean = { calendars.web.any },
    private val io: CoroutineDispatcher = waitingDispatcher,
) {
    private val own = files(folder)
    private val notes = DesktopNotes(programs, program, folder)
    private val timer by lazy { if (program != null && notes.systemd) ReminderTimer(programs, program, folder, mark, files) else null }
    private val turn = Mutex()
    private val putOff = ArrayList<Pair<String, Int>>()
    private var planAgain: ((wait: Long) -> Unit)? = null

    /** Whether it can remind at all, and whether it does while the calendar is closed. Both ask the system once, which takes a moment. */
    val reminds: Boolean by lazy { notes.available }

    /** Whether it reminds while the calendar is closed. */
    val closed: Boolean get() = timer != null

    /**
     * The button of a notification asked for the event [link] once more in [minutes] ([RemindLater]).
     * It is kept with the next [round], which the open calendar runs at once.
     */
    fun later(link: String, minutes: Int) {
        putOff += link to minutes
        planAgain?.invoke(0L)
    }

    /** Something else changed that decides when to look, such as the account; for one that was [start]ed. */
    fun changed() {
        planAgain?.invoke(SETTLES)
    }

    /** Reminds from now on, and plans anew after every change, until the subscription is cancelled. */
    fun start(): Subscription {
        val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)
        var planning: Job? = null
        fun plan(wait: Long) {
            planning?.cancel()
            planning = scope.launch {
                delay(wait)
                while (true) {
                    val next = round()
                    if (withContext(io) { timer } != null) break
                    // By the clock on the wall, which goes on while the computer sleeps.
                    val until = WallTime.millis(next ?: (now() + WallTime.DAY), time.zone)
                    while (time.now() < until) delay((until - time.now()).coerceIn(1L, 20_000L))
                }
            }
        }
        val watched = listOf(
            // A sync writes many events, one after the other.
            calendars.all.observe { plan(SETTLES) },
            settings.observe(CalendarModel.NOTIFIES) { plan(0L) },
            settings.observe(CalendarModel.SWITCHED) { plan(0L) },
        )
        planAgain = ::plan
        plan(0L)
        return Subscription {
            planAgain = null
            watched.forEach(Subscription::cancel)
            scope.cancel()
        }
    }

    /** Shows what is due and sets the timer for what comes; answers when the next is due, if anything near is. */
    suspend fun round(): Long? = turn.withLock {
        val there = withContext(io) { own.entry("")?.isFolder == true }
        if (settings.boolean(CalendarModel.NOTIFIES) == false || !there) {
            withContext(io) {
                // Switched on again, it starts anew.
                own.delete(REMINDED)
                own.delete(LATER)
                timer?.remove()
            }
            putOff.clear()
            return@withLock null
        }
        try {
            val file = withContext(io) { hold("$folder/$REMINDED") }
            try {
                round(file)
            } finally {
                // Whoever waits for it gets it, also when this is given up halfway.
                file.close()
            }
        } catch (e: IOException) {
            println("kpui: could not remind of events: ${e.message}")
            null
        }
    }

    private suspend fun round(file: HeldFile): Long? {
        val last = withContext(io) { file.read() }.trim().toLongOrNull()
        val now = now()
        // Under the same lock: the program a button started and the open calendar both write it.
        val later = RemindLater(
            { if (own.exists(LATER)) own.readText(LATER).lines().filter { it.isNotEmpty() } else emptyList() },
            { if (it.isEmpty()) own.delete(LATER) else own.write(LATER, it.joinToString("\n", postfix = "\n").encodeToByteArray()) },
        )
        for ((link, minutes) in putOff) later.add(link, now + minutes)
        putOff.clear()
        // Taken out of the file, one is shown or lost: so only when something is there to show it.
        val shows = later.next?.let { it <= now } != true || withContext(io) { notes.ready() }
        val round = CalendarReminders.round(calendars.all, last, now, CalendarReminders.hidden(settings), later.takeIf { shows })
        // What is further off than a round looks is met by a look once a day.
        val far = round.next == null &&
            (calendars.birthdays?.on == true || calendars.holidays.on || calendars.all.events(WallTime.day(now), WallTime.day(now) + 400).isNotEmpty())
        val fetches = fetches()
        withContext(io) {
            // Just after signing in, what shows notifications may not be there yet: then they wait for the next round.
            if (round.now.isEmpty() || notes.ready()) {
                file.write("$now\n")
                for (event in round.now) notes.show(event, WallTime.day(now), time.is24Hour)
            }
            if (round.next == null && !far && !fetches) timer?.remove() else timer?.set(round.next, hourly = fetches)
        }
        return round.next
    }

    private fun now() = WallTime.of(time.now(), time.zone)

    companion object {
        private const val REMINDED = ".reminded"
        private const val LATER = ".later"

        // How long a change may be one of several, in milliseconds.
        private const val SETTLES = 1_000L

        /** A few letters that stand for the folder at [path], which is where it really is, with no link on the way. */
        fun markOf(path: String): String = path.hashCode().toUInt().toString(16)
    }
}

/** The notifications of a Linux desktop, through `notify-send` (libnotify's), which outlive the program that shows them. */
internal class DesktopNotes(private val programs: Programs, private val program: ReminderProgram?, private val folder: String) {
    /** Whether this desktop can show any. */
    val available: Boolean by lazy { programs.has("notify-send") }

    /** Whether the user's systemd answers. */
    val systemd: Boolean by lazy { programs.has("systemd-run") && programs.run("systemctl", "--user", "show-environment") != null }

    private val asksBus by lazy { programs.has("gdbus") }

    /** Whether something is there to show them now: a bar or a daemon of the desktop, or one that the bus starts. It waits for it a little. */
    suspend fun ready(): Boolean {
        if (!asksBus) return true
        repeat(15) { tries ->
            if (tries > 0) delay(2_000L)
            if (bus("NameHasOwner", "org.freedesktop.Notifications")?.contains("true") == true) return true
            if (bus("StartServiceByName", "org.freedesktop.Notifications", "0") != null) return true
        }
        return false
    }

    private fun bus(method: String, vararg arguments: String): String? = programs.run(
        "gdbus", "call", "--session", "--dest", "org.freedesktop.DBus", "--object-path", "/org/freedesktop/DBus",
        "--method", "org.freedesktop.DBus.$method", *arguments,
    )

    /**
     * Shows the one for [event] on the day [today]; a click on it opens the calendar there, a
     * task's button ticks it off, and the other one shows it again later.
     */
    fun show(event: CalendarEvent, today: Long, is24Hour: Boolean) {
        val note = CalendarNotes.of(event, today, is24Hour)
        // The text may hold marks of a simple HTML, so its own signs are written as such; the title may not.
        val text = note.text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val command = listOf("sh", "-c", SCRIPT, "sh", program?.path.orEmpty(), "--folder=$folder", note.target.orEmpty().removePrefix(CalendarNotes.TARGET)) +
            note.actions.filter { program != null }.map { "--action=${it.id}=${it.label}" } +
            // It stays until somebody has seen it, as on a phone.
            listOfNotNull("--app-name=kpui Calendar", "--expire-time=0", program?.icon?.let { "--icon=$it" }, "--", note.title, text)
        val variables = program?.variables.orEmpty()
        if (!systemd) return programs.start(command, variables)
        // A unit of its own, since what the timer started ends before anybody clicks, and takes along what it
        // started itself; so systemd-run must have answered by then. "$" begins a variable there, "$$" is the sign.
        val session = (listOf("DISPLAY", "WAYLAND_DISPLAY", "XAUTHORITY") + KEPT).mapNotNull { name -> programs.variable(name)?.let { name to it } }
        programs.run(
            listOf("systemd-run", "--user", "--collect", "--quiet", "--description=kpui Calendar: a reminder") +
                (session + variables.toList()).map { (name, value) -> "--setenv=$name=$value" } + "--" + command.map { it.replace("$", "$$") },
        )
    }

    companion object {
        /** What a program started by systemd is told of the user's session: where the settings are, and the language, for times and for letters beyond ASCII. */
        val KEPT = listOf("XDG_CONFIG_HOME", "LANG", "LC_ALL", "LC_CTYPE", "LC_TIME")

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
}

/**
 * The timer of the user's systemd that starts [program] for the calendars in [folder]: two small
 * files, `<name>-<mark>.service` and `.timer`, under `~/.config/systemd/user`. What was due
 * while the computer was off comes at the next login ("Persistent").
 */
internal class ReminderTimer(
    private val programs: Programs,
    private val program: ReminderProgram,
    private val folder: String,
    mark: String,
    files: (path: String) -> Folder,
) {
    private val service = "${program.name}-$mark.service"
    private val timer = "${program.name}-$mark.timer"
    private val units = files((programs.variable("XDG_CONFIG_HOME") ?: (programs.variable("HOME").orEmpty() + "/.config")) + "/systemd/user")

    /** Starts the program at the minute [next] of the wall clock, and every hour or only every day beside it. */
    fun set(next: Long?, hourly: Boolean) {
        // Not everybody at the full hour.
        val minute = two(folder.hashCode().mod(60))
        val regular = if (hourly) "*-*-* *:$minute:00" else "*-*-* 12:$minute:00"
        val at = next?.let { "OnCalendar=" + written(it) + "\n" }.orEmpty()
        val variables = (program.variables + program.quiet).map { "${it.key}=${it.value}" } +
            DesktopNotes.KEPT.mapNotNull { name -> programs.variable(name)?.let { "$name=$it" } }
        val environment = if (variables.isEmpty()) "" else "Environment=${variables.joinToString(" ", transform = ::quoted)}\n"
        val start = listOf(program.path, "--app=calendar", "--folder=$folder", CalendarStart.REMIND)
        val changed = write(
            service,
            "[Unit]\nDescription=kpui Calendar: reminds of events\nConditionPathExists=${program.path.replace("%", "%%")}\n\n" +
                "[Service]\nType=oneshot\n$environment" +
                "ExecStart=${start.joinToString(" ") { quoted(it).replace("$", "$$") }}\nTimeoutStartSec=5min\n",
        ) or write(
            timer,
            "[Unit]\nDescription=kpui Calendar: when the next event reminds\n\n" +
                "[Timer]\n${at}OnCalendar=$regular\nPersistent=true\nAccuracySec=1s\n\n[Install]\nWantedBy=timers.target\n",
        )
        if (!changed) return
        programs.run("systemctl", "--user", "daemon-reload")
        programs.run("systemctl", "--user", "--quiet", "enable", timer)
        programs.run("systemctl", "--user", "restart", timer)
    }

    /** Takes the timer away again. */
    fun remove() {
        if (!units.exists(service) && !units.exists(timer)) return
        programs.run("systemctl", "--user", "--quiet", "disable", "--now", timer)
        units.delete(timer)
        units.delete(service)
        programs.run("systemctl", "--user", "daemon-reload")
    }

    private fun written(at: Long): String {
        val date = CalendarDate.ofEpochDay(WallTime.day(at))
        val minute = WallTime.ofDay(at)
        return "${date.year}-${two(date.month)}-${two(date.day)} ${two(minute / 60)}:${two(minute % 60)}:00"
    }

    private fun two(number: Int) = number.toString().padStart(2, '0')

    private fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("%", "%%") + "\""

    private fun write(name: String, text: String): Boolean {
        if (units.exists(name) && units.readText(name) == text) return false
        units.write(name, text.encodeToByteArray())
        return true
    }
}

/**
 * What a start of the calendar on a computer asks of it. The calendar that is open already is told
 * the same words by the one that was started, which then ends.
 */
object CalendarStart {
    /** What the timer asks: to remind without a window. */
    const val REMIND = "--remind"

    /** Nothing but the calendar itself. */
    const val SHOW = "show"

    private const val EVENT = "--event="
    private const val DONE = "--done="
    private const val LATER = "--later="

    /**
     * What [arguments] ask for: an event, as its reminder names it; a task to tick off; a reminder to
     * show again; a `webcal:` link, to subscribe to; a calendar file, by the path that [fileAt] makes of
     * what was named; or [SHOW].
     */
    fun asked(arguments: List<String>, fileAt: (named: String) -> String): String {
        arguments.firstOrNull { it.startsWith(EVENT) || it.startsWith(DONE) || it.startsWith(LATER) }?.let { return it }
        val named = arguments.firstOrNull { !it.startsWith("--") } ?: return SHOW
        return if (isLink(named)) named else fileAt(named)
    }

    /** The link of the task to tick off that [asked] names, or `null`. */
    fun done(asked: String): String? = after(asked, DONE)

    /** The event's link and the minutes until it is to be shown again that [asked] names, or `null`. */
    fun later(asked: String): Pair<String, Int>? {
        val said = after(asked, LATER) ?: return null
        val minutes = RemindLater.asked(RemindLater.ACTION + said.substringBefore(':')) ?: return null
        return said.substringAfter(':', "").takeIf { it.isNotEmpty() }?.let { it to minutes }
    }

    /** Whether [asked] can be done without a window: what the buttons of a notification ask. */
    fun isQuiet(asked: String): Boolean = asked.startsWith(DONE) || asked.startsWith(LATER)

    /** Does what is [asked] in the open calendar of [model]; [read] reads the calendar file at a path. */
    fun open(asked: String, model: CalendarModel, reminders: FolderReminders?, hasOwn: Boolean, read: suspend (path: String) -> ByteArray) {
        when {
            asked == SHOW -> {}
            asked.startsWith(EVENT) -> model.openLink(asked.removePrefix(EVENT))
            asked.startsWith(DONE) -> model.doneLink(asked.removePrefix(DONE))
            asked.startsWith(LATER) -> later(asked)?.let { (link, minutes) -> reminders?.later(link, minutes) }
            isLink(asked) -> if (hasOwn) model.askSubscribe(asked)
            else -> model.importFile(asked.substringAfterLast('/').substringAfterLast('\\')) { read(asked) }
        }
    }

    private fun isLink(named: String) = named.startsWith("webcal", ignoreCase = true) && "://" in named

    private fun after(asked: String, word: String) = if (asked.startsWith(word)) asked.substring(word.length) else null
}
