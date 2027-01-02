package dev.kpui.examples.apps.calendar

import dev.kpui.CalendarDate
import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.examples.apps.contacts.stored.VCard
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.readText
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.systemZone
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * When [name] was born, somebody among the contacts that their store knows as [person]. Many
 * people tell the day and not the [year], which is `null` then.
 */
data class Birthday(val person: String, val name: String, val month: Int, val day: Int, val year: Int? = null) {
    /** The epoch day it is celebrated on in [year]: born on 29 February, on the 28th in most years. */
    fun on(year: Int): Long = CalendarDate(year, month, minOf(day, CalendarDate.lengthOfMonth(year, month))).epochDay

    companion object {
        /**
         * Reads the [text] of a birthday as contacts keep it: `1990-05-01`, also without the dashes
         * or with a time behind it, and `--05-01` without a year. `null` where it is no day.
         */
        fun of(person: String, name: String, text: String): Birthday? {
            val (year, month, day) = DAY.find(text.trim())?.destructured ?: return null
            // Some programs write a year that nobody alive was born in for "not known", 1604 above all.
            val known = year.toIntOrNull()?.takeIf { it >= 1800 }
            val m = month.toInt()
            val d = day.toInt()
            // A leap year, since the 29th of February is a day to be born on.
            if (name.isBlank() || m !in 1..12 || d !in 1..CalendarDate.lengthOfMonth(known ?: 2000, m)) return null
            return Birthday(person, name.trim(), m, d, known)
        }

        private val DAY = Regex("""^(\d{4}|-)-?(\d{2})-?(\d{2})(?!\d)""")
    }
}

/** Where the birthdays of the contacts come from: the phone's store, or a folder of vCards ([StoredBirthdays]). */
interface BirthdaySource {
    /** What the platform asks the user before the contacts may be read; nothing on a computer. */
    val permissions: List<String> get() = emptyList()

    /** Every birthday among the contacts, or `null` when they cannot be read. It is asked at every change of the calendar, so it keeps what it read. */
    suspend fun all(): List<Birthday>?

    /** Calls [onChange] when a birthday changed. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}
}

/** The birthdays in a [folder] of vCards, a folder in it for each address book, as kpui's contacts on a computer, khard and vdirsyncer keep them. */
class StoredBirthdays(private val folder: Folder, private val io: CoroutineDispatcher = waitingDispatcher) : BirthdaySource {
    private data class Seen(val path: String, val changed: Long, val size: Long)

    // The contacts app and a sync write the files without telling the calendar.
    private var seen: List<Seen>? = null
    private var kept: List<Birthday>? = null

    override suspend fun all(): List<Birthday>? {
        val (now, found) = withContext(io) {
            val now = folder.list().orEmpty().filter { it.isFolder && !it.name.startsWith(".") }
                .flatMap { book -> folder.list(book.name).orEmpty().filter { it.name.endsWith(".vcf") && !it.name.startsWith(".") }.map { Seen("${book.name}/${it.name}", it.modified, it.size) } }
                .sortedBy { it.path }
            now to if (now == seen) kept else now.mapNotNull { read(it.path) }
        }
        seen = now
        kept = found
        return found
    }

    private fun read(path: String): Birthday? = try {
        val text = folder.readText(path)
        if ("BDAY" !in text.uppercase()) null else VCard(text).let { Birthday.of(path.substringAfterLast('/').removeSuffix(".vcf"), it.name, it.person.birthday) }
    } catch (e: IOException) {
        // Gone since the folder was listed.
        null
    }
}

/**
 * The birthdays of the contacts as a calendar that only shows (APPS-ROADMAP.md, W12): "Anna turns
 * 30", every year on the day. Nothing is copied, so a birthday that is entered, corrected or
 * deleted in the contacts is so here. Its events have the ids of the people.
 *
 * It is there once the user [add]ed it, since a phone may show the same birthdays in a calendar of
 * its maker's. Its name, its colour and when it reminds are in the app's [settings], on each device.
 */
class BirthdayCalendar(private val contacts: BirthdaySource, private val settings: SettingsStore) : CalendarSource {
    private class Look(val name: String, val color: Int, val lead: Int?)

    private var listeners = emptyList<() -> Unit>()

    private val look: Look? get() = settings.lines(KEY).ifEmpty { null }?.let { lines ->
        Look(lines[0], FolderStore.color(lines.getOrNull(1)) ?: COLOR, lines.getOrNull(2)?.toIntOrNull())
    }

    private fun keep(look: Look?) {
        if (look == null) settings.remove(KEY) else settings.setLines(KEY, listOf(look.name, FolderStore.hex(look.color), look.lead?.toString().orEmpty()))
        for (listener in listeners) listener()
    }

    /** What must be allowed before it can show anything. */
    val permissions: List<String> get() = contacts.permissions

    /** Whether the user wants the birthdays in the calendar. */
    val on: Boolean get() = look != null

    /** Whether it reminds of them. */
    val reminds: Boolean get() = look?.lead != null

    /** Shows the birthdays from now on, and reminds in the morning of each. */
    fun add() {
        if (!on) keep(Look("Birthdays", COLOR, MORNING))
    }

    /** Reminds [lead] minutes before the midnight a birthday begins with ([EventDraft.notify]), or not at all. */
    fun remind(lead: Int?) {
        val old = look ?: return
        if (lead != old.lead) keep(Look(old.name, old.color, lead))
    }

    /** How many there are, or `null` while the contacts cannot be read. */
    suspend fun count(): Int? = contacts.all()?.size

    override suspend fun calendars(): List<CalendarInfo> {
        val look = look ?: return emptyList()
        val count = count()
        val words = if (count == null) "The app may not read the contacts" else if (count == 1) "1 birthday" else "$count birthdays"
        val from = CalendarOrigin(words, null, failed = count == null, leads = CalendarLeads(wholeDays = look.lead), timed = false)
        return listOf(CalendarInfo(ID, look.name, look.color, ACCOUNT, writable = false, own = true, from = from))
    }

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> {
        if (!on) return emptyList()
        return contacts.all().orEmpty().flatMap { birthday ->
            (CalendarText.year(from)..CalendarText.year(to)).mapNotNull { year ->
                val day = birthday.on(year)
                if (day !in from..to || birthday.year != null && year <= birthday.year) return@mapNotNull null
                CalendarEvent(birthday.person, ID, title(birthday, year), day * WallTime.DAY, (day + 1) * WallTime.DAY, allDay = true, repeats = true)
            }
        }.sortedWith(compareBy({ it.start }, { it.title }))
    }

    private fun title(birthday: Birthday, year: Int): String =
        if (birthday.year == null) "${birthday.name}'s birthday" else "${birthday.name} turns ${year - birthday.year}"

    override suspend fun draft(id: String, start: Long): EventDraft? {
        val look = look ?: return null
        val birthday = contacts.all()?.firstOrNull { it.person == id } ?: return null
        val year = CalendarText.year(WallTime.day(start))
        // Corrected in the contacts since it was opened: it is on another day now.
        val day = birthday.on(year) * WallTime.DAY
        if (day != start || birthday.year != null && year <= birthday.year) return null
        val born = birthday.year?.let { "Born on ${CalendarText.long(birthday.on(it), null)}" }
        return EventDraft(
            id, ID, title(birthday, year), day, day + WallTime.DAY, allDay = true, notes = born.orEmpty(),
            repeat = Repeat(RepeatUnit.Year), notify = listOfNotNull(look.lead), occurrence = start,
        )
    }

    // For somebody else all of them are "Anna's birthday": her age is another every year.
    override suspend fun file(id: String, start: Long, scope: EditScope): String? {
        val draft = draft(id, start) ?: return null
        val birthday = contacts.all()?.firstOrNull { it.person == id } ?: return null
        val shared = if (scope == EditScope.One) draft.copy(repeat = null) else draft.copy(title = title(birthday.copy(year = null), 0))
        return shared.toFile(id, systemZone, systemClock.now())
    }

    override suspend fun save(draft: EventDraft, scope: EditScope): String? = null
    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean = false

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? {
        val old = look
        if (id != ID || old == null) return null
        keep(Look(name, color, old.lead))
        return id
    }

    /** Takes the birthdays out of the calendar; the contacts keep them. */
    override suspend fun deleteCalendar(id: String): Boolean {
        if (id != ID || !on) return false
        keep(null)
        return true
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        val watched = contacts.observe { if (on) onChange() }
        return Subscription {
            listeners = listeners - onChange
            watched.cancel()
        }
    }

    companion object {
        /** Where the app's list of calendars says that these come from. */
        const val ACCOUNT = "From the contacts"

        /** What the platform calls reading the contacts. */
        const val PERMISSION = "android.permission.READ_CONTACTS"

        private const val ID = "all"
        private const val KEY = "birthdays"
        private const val COLOR = 0x00838F
        // 9:00 on the day.
        private const val MORNING = -540
    }
}
