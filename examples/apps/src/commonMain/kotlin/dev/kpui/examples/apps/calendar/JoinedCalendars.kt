package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription

/**
 * The phone's calendars and the ones the app keeps itself, as one [CalendarSource]: Android has
 * a store that every calendar app shares, and kpui's own ([StoredCalendars]) are on the user's
 * server too, without another app that brings them there. The app's own come first and have a mark
 * before their ids, so that the ids of the phone's stay what they are.
 *
 * The ones the user subscribed to come in the same way, with another [mark] and at the end
 * ([withSubscriptions]), and so do the birthdays of the contacts ([withBirthdays]) and the public
 * holidays ([withHolidays]).
 *
 * [showsOwn] is whether the app's own calendars show; without an account and without any event
 * in them they would only be a second place that means the same.
 */
class JoinedCalendars(
    private val phone: CalendarSource,
    private val own: CalendarSource,
    private val mark: String = OWN,
    private val showsOwn: suspend () -> Boolean = { true },
) : CalendarSource {
    override val makesCalendars: Boolean get() = own.makesCalendars || phone.makesCalendars

    override suspend fun calendars(): List<CalendarInfo> {
        val mine = if (showsOwn()) own.calendars().map { it.copy(id = mark + it.id) } else emptyList()
        return if (mark == OWN) mine + phone.calendars() else phone.calendars() + mine
    }

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> =
        (own.events(from, to).map(::marked) + phone.events(from, to)).sortedBy { it.start }

    override suspend fun next(id: String, from: Long, count: Int): List<CalendarEvent> =
        if (isMine(id)) own.next(id.drop(mark.length), from, count).map(::marked) else phone.next(id, from, count)

    override suspend fun draft(id: String, start: Long): EventDraft? =
        if (isMine(id)) own.draft(id.drop(mark.length), start)?.let { it.copy(id = mark + it.id, calendar = mark + it.calendar) } else phone.draft(id, start)

    override suspend fun file(id: String, start: Long, scope: EditScope): String? =
        if (isMine(id)) own.file(id.drop(mark.length), start, scope) else phone.file(id, start, scope)

    override suspend fun save(draft: EventDraft, scope: EditScope): String? {
        if (!isMine(draft.calendar)) return phone.save(draft, scope)
        return own.save(draft.copy(id = draft.id?.drop(mark.length), calendar = draft.calendar.drop(mark.length)), scope)?.let { mark + it }
    }

    override suspend fun add(event: FileEvent, calendar: String): String? =
        if (isMine(calendar)) own.add(event, calendar.drop(mark.length))?.let { mark + it } else phone.add(event, calendar)

    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean =
        if (isMine(id)) own.delete(id.drop(mark.length), start, scope) else phone.delete(id, start, scope)

    override val keepsTasks: Boolean get() = own.keepsTasks || phone.keepsTasks

    override suspend fun tasks(): List<CalendarEvent> = own.tasks().map(::marked) + phone.tasks()

    override suspend fun tick(id: String, done: Boolean): Ticked? = if (isMine(id)) own.tick(id.drop(mark.length), done) else phone.tick(id, done)

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? {
        val mine = if (id == null) own.makesCalendars else isMine(id)
        return if (mine) own.saveCalendar(id?.drop(mark.length), name, color)?.let { mark + it } else phone.saveCalendar(id, name, color)
    }

    override suspend fun deleteCalendar(id: String): Boolean =
        if (isMine(id)) own.deleteCalendar(id.drop(mark.length)) else phone.deleteCalendar(id)

    override fun observe(onChange: () -> Unit): Subscription {
        val both = listOf(phone.observe(onChange), own.observe(onChange))
        return Subscription { both.forEach(Subscription::cancel) }
    }

    private fun isMine(id: String) = id.startsWith(mark)

    private fun marked(event: CalendarEvent) = event.copy(id = mark + event.id, calendar = mark + event.calendar)

    companion object {
        private const val OWN = "own:"
        private const val WEB = "web:"
        private const val BIRTHDAYS = "birthdays:"
        private const val HOLIDAYS = "holidays:"

        /** Whether [id] is one of the app's own calendars or events. */
        fun isOwn(id: String): Boolean = id.startsWith(OWN)

        /** [source] with the calendars of [subscriptions] after its own. */
        fun withSubscriptions(source: CalendarSource, subscriptions: CalendarSubscriptions): CalendarSource =
            JoinedCalendars(source, subscriptions, WEB) { subscriptions.any }

        /** [source] with the [birthdays] after its own, once the user wants them. */
        fun withBirthdays(source: CalendarSource, birthdays: BirthdayCalendar): CalendarSource =
            JoinedCalendars(source, birthdays, BIRTHDAYS) { birthdays.on }

        /** [source] with the public [holidays] after its own, a calendar for each place the user chose. */
        fun withHolidays(source: CalendarSource, holidays: HolidayCalendar): CalendarSource = JoinedCalendars(source, holidays, HOLIDAYS)

        /** The id the calendar [id] has among the public holidays, or `null` when it is none of them. */
        internal fun holidays(id: String): String? = if (id.startsWith(HOLIDAYS)) id.drop(HOLIDAYS.length) else null

        /** Whether the calendar [id] is the one of the birthdays. */
        internal fun isBirthdays(id: String): Boolean = id.startsWith(BIRTHDAYS)

        /** The person whose birthday the event [id] is, as the contacts know them, or `null` for any other event. */
        fun person(id: String): String? = if (isBirthdays(id)) id.drop(BIRTHDAYS.length) else null

        /** The id a calendar of the subscriptions has among the others. */
        internal fun subscribed(id: String): String = WEB + id

        /** The id the calendar [id] has among the subscriptions, or `null` when it is none of them. */
        internal fun subscription(id: String): String? = if (id.startsWith(WEB)) id.drop(WEB.length) else null
    }
}
