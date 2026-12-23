package dev.kpui.examples.apps.calendar

/**
 * When the events of the app's own calendars remind of themselves. Android's store wakes every
 * calendar app for the events it keeps; for the ones in [StoredCalendars] the app asks to be
 * woken itself, for the next time something is due.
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
            if (event.calendar in hidden) continue
            for (minutes in leads.getOrPut(event.id) { source.draft(event.id, event.start)?.notify.orEmpty() }) {
                val at = event.start - minutes
                if (at in after + 1..until) out += Due(at, event)
            }
        }
        return out.sortedWith(compareBy({ it.at }, { it.event.start })).distinctBy { it.at to CalendarNotes.id(it.event) }
    }

    private const val AHEAD_DAYS = 28L
}
