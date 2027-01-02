package dev.kpui.examples.apps.calendar

import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.systemCountry
import dev.kpui.examples.platform.systemZone

/**
 * The public holidays of the places the user chose, a calendar for each (APPS-ROADMAP.md, W12):
 * "Holidays in Austria", "Holidays in Bavaria". They are computed from the laws' rules
 * ([HolidayPlaces]), so there is no address to find, nothing is fetched, and nobody learns where
 * the user lives. They only show, and remind when the user asks for it: the evening before, the
 * shops are still open.
 *
 * Which places there are, their names, colours and reminders are in the app's [settings], on each
 * device. [home] is the country the device is set to, which is offered first.
 */
class HolidayCalendar(private val settings: SettingsStore, private val home: String = systemCountry) : CalendarSource {
    private class Look(val place: HolidayPlace, val name: String, val color: Int, val lead: Int?)

    private var listeners = emptyList<() -> Unit>()

    // "DE-BY #B3475E 360 Holidays in Bavaria", with a dash for no reminder.
    private val looks: List<Look> get() = settings.lines(KEY).mapNotNull { line ->
        val (id, color, lead, name) = line.split(' ', limit = 4).takeIf { it.size == 4 } ?: return@mapNotNull null
        HolidayPlaces.find(id)?.let { Look(it, name, FolderStore.color(color) ?: COLOR, lead.toIntOrNull()) }
    }

    private fun keep(looks: List<Look>) {
        settings.setLines(KEY, looks.map { "${it.place.id} ${FolderStore.hex(it.color)} ${it.lead ?: "-"} ${it.name}" })
        for (listener in listeners) listener()
    }

    /** The places whose holidays show ([HolidayPlace.id]). */
    val chosen: Set<String> get() = looks.mapTo(LinkedHashSet()) { it.place.id }

    /** Whether any show. */
    val on: Boolean get() = looks.isNotEmpty()

    /** Whether it reminds of any. */
    val reminds: Boolean get() = looks.any { it.lead != null }

    /** Every country there is, the one the device is set to first. */
    val countries: List<HolidayPlace> get() = HolidayPlaces.countries.sortedByDescending { it.id == home }

    /** Whether [place] is the country the device is set to. */
    fun isHome(place: HolidayPlace): Boolean = place.id == home

    /** Shows the holidays of [place] from now on. */
    fun add(place: HolidayPlace) {
        if (place.id !in chosen) keep(looks + Look(place, "Holidays in ${place.name}", COLOR, null))
    }

    /** Takes the holidays of [place] out again. */
    fun remove(place: HolidayPlace) {
        if (place.id in chosen) keep(looks.filter { it.place.id != place.id })
    }

    /** Reminds of the holidays of the calendar [id], [lead] minutes before the midnight each begins with, or not at all. */
    fun remind(id: String, lead: Int?) {
        val old = looks
        if (old.any { it.place.id == id && it.lead != lead }) keep(old.map { if (it.place.id == id) Look(it.place, it.name, it.color, lead) else it })
    }

    override suspend fun calendars(): List<CalendarInfo> = looks.map { look ->
        val from = CalendarOrigin("Computed on this device", null, leads = CalendarLeads(wholeDays = look.lead), timed = false)
        CalendarInfo(look.place.id, look.name, look.color, ACCOUNT, writable = false, own = true, from = from)
    }

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> = looks.flatMap { look ->
        (CalendarText.year(from)..CalendarText.year(to)).flatMap { look.place.holidays(it) }.filter { it.day in from..to }.map { holiday ->
            CalendarEvent(id(look.place, holiday), look.place.id, title(holiday), holiday.day * WallTime.DAY, (holiday.day + 1) * WallTime.DAY, allDay = true)
        }
    }.sortedBy { it.start }

    private fun id(place: HolidayPlace, holiday: Holiday) = "${place.id}:${holiday.rule}"

    private fun title(holiday: Holiday) = if (holiday.instead) "${holiday.name} (day off)" else holiday.name

    override suspend fun draft(id: String, start: Long): EventDraft? {
        val look = looks.firstOrNull { it.place.id == id.substringBefore(':') } ?: return null
        val day = WallTime.day(start)
        val holiday = look.place.holidays(CalendarText.year(day)).firstOrNull { it.day == day && id(look.place, it) == id } ?: return null
        val notes = if (holiday.instead) "The day off in ${look.place.name} for a holiday on the weekend." else "A public holiday in ${look.place.name}."
        // No repeat: many move with Easter, and which day it is next year is not for the user to change.
        return EventDraft(
            id, look.place.id, title(holiday), day * WallTime.DAY, (day + 1) * WallTime.DAY, allDay = true, notes = notes,
            notify = listOfNotNull(look.lead), occurrence = start,
        )
    }

    override suspend fun file(id: String, start: Long, scope: EditScope): String? =
        draft(id, start)?.toFile(id, systemZone, systemClock.now())

    override suspend fun save(draft: EventDraft, scope: EditScope): String? = null
    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean = false

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? {
        val old = looks
        if (id == null || old.none { it.place.id == id }) return null
        // A line for each.
        val named = name.replace('\n', ' ')
        keep(old.map { if (it.place.id == id) Look(it.place, named, color, it.lead) else it })
        return id
    }

    override suspend fun deleteCalendar(id: String): Boolean {
        val place = looks.firstOrNull { it.place.id == id }?.place ?: return false
        remove(place)
        return true
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    companion object {
        /** Where the app's list of calendars says that these come from. */
        const val ACCOUNT = "Public holidays"

        private const val KEY = "holidays"
        private const val COLOR = 0xB3475E
    }
}
