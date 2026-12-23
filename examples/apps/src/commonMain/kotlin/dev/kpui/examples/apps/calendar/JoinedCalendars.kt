package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription

/**
 * The phone's calendars and the ones the app keeps itself, as one [CalendarSource]: Android has
 * a store that every calendar app shares, and kpui's own ([StoredCalendars]) are on the user's
 * server too, without another app that brings them there. The app's own come first and have a mark
 * before their ids, so that the ids of the phone's stay what they are.
 *
 * [showsOwn] is whether the app's own calendars show; without an account and without any event
 * in them they would only be a second place that means the same.
 */
class JoinedCalendars(
    private val phone: CalendarSource,
    private val own: CalendarSource,
    private val showsOwn: suspend () -> Boolean = { true },
) : CalendarSource {
    override val makesCalendars: Boolean get() = own.makesCalendars

    override suspend fun calendars(): List<CalendarInfo> =
        (if (showsOwn()) own.calendars().map { it.copy(id = OWN + it.id) } else emptyList()) + phone.calendars()

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> =
        (own.events(from, to).map(::marked) + phone.events(from, to)).sortedBy { it.start }

    override suspend fun next(id: String, from: Long, count: Int): List<CalendarEvent> =
        if (isOwn(id)) own.next(id.drop(OWN.length), from, count).map(::marked) else phone.next(id, from, count)

    override suspend fun draft(id: String, start: Long): EventDraft? =
        if (isOwn(id)) own.draft(id.drop(OWN.length), start)?.let { it.copy(id = OWN + it.id, calendar = OWN + it.calendar) } else phone.draft(id, start)

    override suspend fun save(draft: EventDraft, scope: EditScope): String? {
        if (!isOwn(draft.calendar)) return phone.save(draft, scope)
        return own.save(draft.copy(id = draft.id?.drop(OWN.length), calendar = draft.calendar.drop(OWN.length)), scope)?.let { OWN + it }
    }

    override suspend fun add(event: FileEvent, calendar: String): String? =
        if (isOwn(calendar)) own.add(event, calendar.drop(OWN.length))?.let { OWN + it } else phone.add(event, calendar)

    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean =
        if (isOwn(id)) own.delete(id.drop(OWN.length), start, scope) else phone.delete(id, start, scope)

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? =
        if (id == null || isOwn(id)) own.saveCalendar(id?.drop(OWN.length), name, color)?.let { OWN + it } else null

    override suspend fun deleteCalendar(id: String): Boolean = isOwn(id) && own.deleteCalendar(id.drop(OWN.length))

    override fun observe(onChange: () -> Unit): Subscription {
        val both = listOf(phone.observe(onChange), own.observe(onChange))
        return Subscription { both.forEach(Subscription::cancel) }
    }

    private fun marked(event: CalendarEvent) = event.copy(id = OWN + event.id, calendar = OWN + event.calendar)

    companion object {
        private const val OWN = "own:"

        /** Whether [id] is one of the app's own calendars or events. */
        fun isOwn(id: String): Boolean = id.startsWith(OWN)
    }
}
