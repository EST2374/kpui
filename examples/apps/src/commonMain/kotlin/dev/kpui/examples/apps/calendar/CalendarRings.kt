package dev.kpui.examples.apps.calendar

import dev.kpui.Notification
import dev.kpui.NotificationAction
import dev.kpui.NotificationChannel
import dev.kpui.NotificationImportance
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.clock.LinkedAlarm
import dev.kpui.examples.apps.clock.two

/**
 * The link with the clock (APPS-ROADMAP.md, W12): which events ring like an alarm, and how many
 * minutes before they start. A notification is easily missed; an alarm rings until it is
 * dismissed, over the lock screen, and can be snoozed, and all of that the clock app has.
 *
 * What rings is kept here, in the app's [settings] and not in the calendar: no calendar format
 * has a word for "wake me", and a server would drop it. The clock gets the next few times of
 * each ([plan]) whenever the calendar changed or one of them rang.
 */
class CalendarRings(private val settings: SettingsStore) {
    private fun read(): LinkedHashMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (line in settings.lines(RINGS)) {
            out[line.substringBefore('\t')] = line.substringAfter('\t', "").toIntOrNull() ?: continue
        }
        return out
    }

    /** Whether any event rings. */
    val any: Boolean get() = settings.lines(RINGS).isNotEmpty()

    /** How many minutes before its start the event [id] rings, or `null` when it does not. */
    fun of(id: String): Int? = read()[id]

    /** Lets the event [id] ring [minutes] before its start, or not at all. */
    fun set(id: String, minutes: Int?) {
        val all = read()
        if (all[id] == minutes) return
        if (minutes == null) all.remove(id) else all[id] = minutes
        settings.setLines(RINGS, all.map { "${it.key}\t${it.value}" })
    }

    /** The alarms the clock must ring from the minute [now] on: the next [AHEAD] times of every event that rings. */
    suspend fun plan(source: CalendarSource, now: Long): List<LinkedAlarm> = read().flatMap { (id, before) ->
        // An event that comes daily and rings a week before has rung for the next seven already.
        source.next(id, WallTime.day(now), AHEAD + 2 + (before / 1440).coerceAtLeast(0)).mapNotNull { event ->
            val at = event.start - before
            if (at <= now) return@mapNotNull null
            LinkedAlarm(link(id, event.start), WallTime.day(at), WallTime.ofDay(at) / 60, WallTime.ofDay(at) % 60, event.title)
        }.take(AHEAD)
    }

    companion object {
        /** How many times of each event the clock knows ahead, for a phone on which the calendar is not opened. */
        const val AHEAD = 3

        private const val RINGS = "rings"

        /** The name the clock keeps for the event [id] at [start]. */
        fun link(id: String, start: Long): String = "$id@$start"

        /** The event and the start in a [link], or `null`. */
        fun event(link: String): Pair<String, Long>? {
            val start = link.substringAfterLast('@', "").toLongOrNull() ?: return null
            return link.substringBeforeLast('@') to start
        }
    }
}

/** How the calendar writes times and lengths, for its screens and its notifications. */
object CalendarWords {
    /** [minuteOfDay] as the phone writes times: "9:05" or "9:05 AM". */
    fun time(minuteOfDay: Int, is24Hour: Boolean): String {
        val hour = minuteOfDay / 60
        val minute = minuteOfDay % 60
        return if (is24Hour) "$hour:${two(minute)}" else "${(hour + 11) % 12 + 1}:${two(minute)} ${if (hour < 12) "AM" else "PM"}"
    }

    /** "9:00 – 10:30", or the one time of a reminder; "All day" where it has none. */
    fun hours(event: CalendarEvent, is24Hour: Boolean): String = when {
        event.allDay -> "All day"
        event.isReminder -> time(WallTime.ofDay(event.start), is24Hour)
        else -> time(WallTime.ofDay(event.start), is24Hour) + " – " + time(WallTime.ofDay(event.end), is24Hour)
    }

    /** The whole time in one line: "Friday, 4 December · 9:00 – 10:30", "Sat, 5 Dec – Sun, 6 Dec". */
    fun whole(event: CalendarEvent, is24Hour: Boolean, thisYear: Int): String = when {
        event.firstDay == event.lastDay ->
            CalendarText.long(event.firstDay, thisYear) + if (event.allDay) "" else " · " + hours(event, is24Hour)
        event.allDay -> CalendarText.medium(event.firstDay, thisYear) + " – " + CalendarText.medium(event.lastDay, thisYear)
        else -> CalendarText.medium(event.firstDay, thisYear) + ", " + time(WallTime.ofDay(event.start), is24Hour) + " – " +
            CalendarText.medium(WallTime.day(event.end), thisYear) + ", " + time(WallTime.ofDay(event.end), is24Hour)
    }

    /** When a reminder [minutes] before the start comes: "At the time", "1 hour before", "The day before at 18:00". */
    fun lead(minutes: Int?, allDay: Boolean, is24Hour: Boolean): String {
        if (minutes == null) return "Off"
        if (allDay) {
            val at = time((-minutes).mod(1440), is24Hour)
            return when (val days = -(-minutes).floorDiv(1440)) {
                0 -> "On the day at $at"
                1 -> "The day before at $at"
                7 -> "A week before at $at"
                else -> if (days < 0) "${-days} days after at $at" else "$days days before at $at"
            }
        }
        fun of(count: Int, one: String) = "$count $one${if (count == 1) "" else "s"} before"
        return when {
            minutes <= 0 -> "At the time"
            minutes % 10080 == 0 -> of(minutes / 10080, "week")
            minutes % 1440 == 0 -> of(minutes / 1440, "day")
            minutes % 60 == 0 -> of(minutes / 60, "hour")
            else -> of(minutes, "minute")
        }
    }

    /** The leads the editor offers for an event with a time, and for one that takes whole days. */
    val leads: List<Int> = listOf(0, 5, 10, 15, 30, 60, 120, 1440, 10080)
    val dayLeads: List<Int> = listOf(-540, 360, 900, 9540)

    /** What there is to choose from for an event, "not at all" first and [set], what it has now, among them. */
    fun choices(set: Int?, allDay: Boolean): List<Int?> {
        val usual = if (allDay) dayLeads else leads
        return listOf<Int?>(null) + if (set == null || set in usual) usual else (usual + set).sorted()
    }
}

/** The notifications that remind of events. */
object CalendarNotes {
    val channel = NotificationChannel(
        "calendar", "Calendar", NotificationImportance.High,
        description = "Reminders of your events, at the time set in each.",
    )

    fun id(event: CalendarEvent): String = "calendar-${event.id}-${event.start}"

    /**
     * The notification for [event]; a tap on it leads to `event/<link>`. One of a task has a button that
     * ticks it off ([DONE]), and each has one that shows it once more a little later ([RemindLater]).
     */
    fun of(event: CalendarEvent, today: Long, is24Hour: Boolean): Notification {
        val day = when (event.firstDay - today) {
            0L -> if (event.allDay) "Today" else ""
            1L -> "Tomorrow"
            else -> CalendarText.medium(event.firstDay, CalendarText.year(today))
        }
        val time = if (event.allDay) "" else CalendarWords.hours(event, is24Hour)
        return Notification(
            id = id(event), channel = channel, title = event.title.ifBlank { "Untitled" },
            text = listOf(listOf(day, time).filter { it.isNotEmpty() }.joinToString(", "), event.location).filter { it.isNotBlank() }.joinToString(" · "),
            target = TARGET + CalendarRings.link(event.id, event.start),
            actions = listOfNotNull(
                if (event.task != null) NotificationAction(DONE, "Done") else null,
                RemindLater.minutes(event).let { NotificationAction(RemindLater.action(it), if (it == 60) "Remind in an hour" else "Remind in $it min") },
            ),
        )
    }

    /**
     * Ticks off the task that a notification with the [link] reminded of, and answers whether it
     * did: not one that is done meanwhile, or is due at another time, since the notification may be days old.
     */
    suspend fun done(source: CalendarSource, link: String): Boolean {
        val (id, start) = CalendarRings.event(link) ?: return false
        val task = source.tasks().firstOrNull { it.id == id } ?: return false
        return !task.isDone && task.start == start && source.tick(id, true) != null
    }

    /** The button of a task's notification. */
    const val DONE = "done"

    const val TARGET = "event/"
}
