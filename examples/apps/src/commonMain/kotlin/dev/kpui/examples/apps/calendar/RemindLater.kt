package dev.kpui.examples.apps.calendar

import dev.kpui.SettingsStore

/**
 * The reminders the user put off: the button "Remind in 10 min" on an event's notification shows
 * it once more then. Kept are the minute and the event's link ([CalendarRings.link]), a line each,
 * where [read] and [write] have them: in the app's settings on a phone, in a file beside the
 * calendars on a computer, where the program that the button starts and the open calendar are two.
 */
class RemindLater(private val read: () -> List<String>, private val write: (List<String>) -> Unit) {
    /** Kept in [settings]. */
    constructor(settings: SettingsStore) : this({ settings.lines(KEY) }, { settings.setLines(KEY, it) })

    private fun kept(): List<Pair<Long, String>> = read().mapNotNull { line ->
        (line.substringBefore('\t').toLongOrNull() ?: return@mapNotNull null) to line.substringAfter('\t', "")
    }

    private fun keep(all: List<Pair<Long, String>>) = write(all.map { "${it.first}\t${it.second}" })

    /** Whether any reminder waits. */
    val any: Boolean get() = kept().isNotEmpty()

    /** The minute at which the next one is due, or `null`. */
    val next: Long? get() = kept().minOfOrNull { it.first }

    /** Reminds of the event that [link] names once more at the minute [at]; put off again, it has the new time alone. */
    fun add(link: String, at: Long) {
        if (CalendarRings.event(link) == null) return
        // Nobody puts off this many; a button pressed without end does not fill the settings.
        keep((kept().filter { it.second != link } + (at to link)).takeLast(MOST))
    }

    /**
     * Takes out what is due at the minute [now] and answers its events as [source] has them now, in
     * order. One that was moved, deleted, ticked off or hidden meanwhile is not worth a word, and
     * neither is what was due more than half a day ago, on a device that was off for long.
     */
    suspend fun due(source: CalendarSource, now: Long, hidden: Set<String> = emptySet()): List<CalendarEvent> {
        val (due, rest) = kept().partition { it.first <= now }
        if (due.isEmpty()) return emptyList()
        keep(rest)
        return due.filter { it.first > now - WallTime.DAY / 2 }.sortedBy { it.first }.mapNotNull { (_, link) ->
            val (id, start) = CalendarRings.event(link) ?: return@mapNotNull null
            val day = WallTime.day(start)
            val found = source.events(day, day).firstOrNull { it.id == id && it.start == start }
                // A task without a day is on none.
                ?: source.tasks().firstOrNull { it.id == id && it.start == start }
            found?.takeIf { !it.isDone && it.calendar !in hidden }
        }
    }

    companion object {
        private const val KEY = "later"
        private const val MOST = 50

        /** In how many minutes the button on [event]'s notification reminds again: soon of what has an hour, of a day's matter in an hour. */
        fun minutes(event: CalendarEvent): Int = if (event.allDay || event.task != null) 60 else 10

        /** The name of the button that reminds again in [minutes], for [asked]. */
        fun action(minutes: Int): String = ACTION + minutes

        /** In how many minutes the button named [action] reminds again; `null` for another button. */
        fun asked(action: String?): Int? =
            action?.takeIf { it.startsWith(ACTION) }?.removePrefix(ACTION)?.toIntOrNull()?.takeIf { it in 1..WallTime.DAY }

        /** What all buttons that remind again begin with. */
        const val ACTION = "later"
    }
}
