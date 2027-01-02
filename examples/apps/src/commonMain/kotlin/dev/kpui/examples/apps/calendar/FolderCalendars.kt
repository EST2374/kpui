package dev.kpui.examples.apps.calendar

import dev.kpui.SettingsStore
import dev.kpui.examples.platform.Folder

/**
 * All the calendars of a computer whose user keeps them in a folder: their own ([stored]), those from
 * the [web], the birthdays of the [contacts] kept in a folder of theirs, if there is one, and the
 * public holidays. What is switched on of the last two is in [settings].
 */
class FolderCalendars(val stored: StoredCalendars, val web: SubscribedCalendars, contacts: Folder?, settings: SettingsStore) {
    /** The birthdays; `null` for a user without contacts on this computer. */
    val birthdays: BirthdayCalendar? = contacts?.takeIf { it.list() != null }?.let { BirthdayCalendar(StoredBirthdays(it), settings) }

    /** The public holidays of the places the user chose. */
    val holidays = HolidayCalendar(settings)

    /** All of them as one. */
    val all: CalendarSource = JoinedCalendars.withSubscriptions(stored, web)
        .let { if (birthdays == null) it else JoinedCalendars.withBirthdays(it, birthdays) }
        .let { JoinedCalendars.withHolidays(it, holidays) }

    companion object {
        /** The folder of the contacts beside that of the calendars. */
        const val CONTACTS = "contacts"

        /** The name of the settings of a calendar on the user's own folder; the made-up one has its own. */
        const val SETTINGS = "calendar-own"
    }
}
