package dev.kpui.examples.apps.calendar

import dev.kpui.SettingsStore

/**
 * When the events of the app's own calendars remind of themselves. Android's store wakes every
 * calendar app for the events it keeps; for the ones in [StoredCalendars] and
 * [SubscribedCalendars] the app asks to be woken itself, for the next time something is due, on
 * the phone and on the computer.
 */
object CalendarReminders {
    /** The [event] to remind of at the minute [at]. */
    data class Due(val at: Long, val event: CalendarEvent)

    /** What is due after the minute [after], up to and with [until], in order. */
    suspend fun between(source: CalendarSource, after: Long, until: Long, hidden: Set<String> = emptySet()): List<Due> {
        val out = ArrayList<Due>()
        // An event reminds up to some weeks before, or on the days after it began.
        val events = source.events(WallTime.day(after) - 2, WallTime.day(until) + AHEAD_DAYS)
        val leads = HashMap<String, List<Int>>()
        for (event in events) {
            if (event.calendar in hidden || event.isDone) continue
            for (minutes in leads.getOrPut(event.id) { source.draft(event.id, event.start)?.notify.orEmpty() }) {
                val at = event.start - minutes
                if (at in after + 1..until) out += Due(at, event)
            }
        }
        return out.sortedWith(compareBy({ it.at }, { it.event.start })).distinctBy { it.at to CalendarNotes.id(it.event) }
    }

    /** What a [round] found: the events to remind of now, and the minute of the next one, if any is near. */
    class Round(val now: List<CalendarEvent>, val next: Long?)

    /**
     * What became due since the round at the minute [last], and when to look again. The first
     * round (`null`) only looks ahead, and after a device was off for long, what was due more than
     * half a day ago is not worth a word. Without a [Round.next] it is enough to look again before
     * [LOOKS_AHEAD] is over. What the user put off until now ([later]) is among them, looked up in
     * [laterIn], which may hold more calendars than [source] where another program reminds of some.
     */
    suspend fun round(
        source: CalendarSource, last: Long?, now: Long, hidden: Set<String> = emptySet(), later: RemindLater? = null, laterIn: CalendarSource = source,
    ): Round {
        val since = maxOf(last?.takeIf { it <= now } ?: now, now - WallTime.DAY / 2)
        val (due, ahead) = between(source, since, now + LOOKS_AHEAD, hidden).partition { it.at <= now }
        val shown = due.mapTo(HashSet()) { CalendarNotes.id(it.event) }
        // An event that reminds by itself at this minute does not come twice.
        val again = later?.due(laterIn, now, hidden).orEmpty().filter { CalendarNotes.id(it) !in shown }
        return Round(due.map { it.event } + again, listOfNotNull(ahead.firstOrNull()?.at, later?.next).minOrNull())
    }

    /** The calendars that the user switched off in the app whose settings these are: they do not remind either. */
    fun hidden(settings: SettingsStore): Set<String> =
        settings.lines(CalendarModel.SWITCHED).filter { it.startsWith("-") }.mapTo(HashSet()) { it.drop(1) }

    /** How far a [round] looks ahead, in minutes. */
    const val LOOKS_AHEAD = 7 * WallTime.DAY

    private const val AHEAD_DAYS = CustomLead.MOST_DAYS + 1L
}
