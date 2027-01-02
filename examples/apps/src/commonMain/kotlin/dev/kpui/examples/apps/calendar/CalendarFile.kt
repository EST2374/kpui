package dev.kpui.examples.apps.calendar

import dev.kpui.Entity
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.Zone

/**
 * One event, or one series, of a calendar file ([CalendarFile]): as an iCalendar object of its
 * own ([text]) for a calendar that keeps those, and in the parts any other calendar can write one
 * after the other.
 *
 * @property event the event at its first time, as the editor would show it; it is in no calendar yet.
 * @property changed the times of the series that were changed by themselves, each with the time it
 *   stands for in [EventDraft.occurrence].
 * @property without the starts of the times that were taken out of the series.
 * @property also the starts of times that no rule names, which come in addition.
 */
class FileEvent internal constructor(
    internal val uid: String,
    internal val text: String,
    val event: EventDraft,
    val changed: List<EventDraft> = emptyList(),
    val without: List<Long> = emptyList(),
    val also: List<Long> = emptyList(),
)

/** Calendar files (`.ics`), as a timetable, a ticket or an invitation comes: read into events that can be added to a calendar. */
object CalendarFile {
    /** What such a file is called among the types of files. */
    const val TYPE = "text/calendar"

    /** The largest file that is read, in bytes: a school's year has some hundred kilobytes. */
    const val MOST_BYTES = 10_000_000

    private const val BEGIN = "BEGIN:VCALENDAR"
    // The mark some programs put before a text (a BOM) is no part of the line.
    private val START = Regex("^\uFEFF?$BEGIN", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

    /** What the file of an event with this [title] is called, without what a file's name may not have. */
    fun fileName(title: String): String {
        val name = title.map { if (it in "\\/:*?\"<>|" || it < ' ') ' ' else it }.joinToString("").trim(' ', '.').replace(Regex(" +"), " ").take(80).trim()
        return name.ifEmpty { "Event" } + ".ics"
    }

    /** The text of a file's [bytes]: UTF-8, or Latin-1 where an old program wrote that. */
    fun text(bytes: ByteArray): String = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }
        .getOrElse { CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString() }

    /**
     * The events in the file's [text], by the clock of [device] and in the order they take place,
     * or `null` when it is no calendar file. Tasks are left out, and events that were called off.
     */
    fun read(text: String, device: Zone): List<FileEvent>? {
        return items(text, device)?.mapNotNull { it.inFile() }?.sortedBy { it.event.start }
    }

    /** The events in the file's [text], each with what was changed in it, or `null` when it is no calendar file. */
    internal fun items(text: String, device: Zone): List<IcalItem>? =
        roots(text)?.flatMap(::split)?.map { IcalItem(ICalendar.write(it), device) }?.distinctBy { it.uid }

    // Some programs write a calendar for each event, one after the other.
    private fun roots(text: String): List<IcalComponent>? {
        val starts = START.findAll(text).map { it.range.last + 1 - BEGIN.length }.toList()
        return starts.mapIndexed { i, start -> ICalendar.parse(text.substring(start, starts.getOrElse(i + 1) { text.length }), lenient = true) ?: return null }.ifEmpty { null }
    }

    /** What the calendar calls itself, where the program that wrote it says so. */
    fun name(text: String): String? = head(text, "NAME", "X-WR-CALNAME")

    /** The colour the calendar gives itself, `0xRRGGBB`, or `null`. */
    fun color(text: String): Int? = FolderStore.color(head(text, "X-APPLE-CALENDAR-COLOR"))

    private fun head(text: String, vararg names: String): String? =
        roots(text)?.first()?.let { root -> names.firstNotNullOfOrNull { root.text(it).trim().ifEmpty { null } } }

    // An object for each event, with the times of it that were changed and the zones it names.
    private fun split(root: IcalComponent): List<IcalComponent> {
        val zones = root.children.filter { it.name == "VTIMEZONE" }.associateBy { it.line("TZID")?.value?.trim() }
        val events = LinkedHashMap<String, MutableList<IcalComponent>>()
        for ((index, event) in root.children.filter { it.name == "VEVENT" }.withIndex()) {
            val uid = event.line("UID")?.value?.trim()?.ifEmpty { null }
            // One without a name gets one that is the same whenever the file is read.
            if (uid == null) {
                val made = "kpui-" + listOf("SUMMARY", "DTSTART", "LOCATION").joinToString("|") { event.line(it)?.value.orEmpty() }.hashCode().toUInt().toString(16) + "-$index"
                events[made] = mutableListOf(event.with("UID", IcalLine("UID", made)))
            } else {
                events.getOrPut(uid) { ArrayList() } += event
            }
        }
        // What the file as a whole was for (METHOD: an invitation, an answer) is nothing an event in a calendar keeps.
        val head = root.lines.filter { it.name == "VERSION" || it.name == "PRODID" || it.name == "CALSCALE" }
        return events.values.flatMap { group ->
            // Changed times whose series is not in the file, as an invitation to one of them comes, are events of their own.
            val loose = group.none { it.line("RECURRENCE-ID") == null }
            val items = if (!loose) listOf(group) else group.map { listOf(it.with("UID", IcalLine("UID", it.line("UID")!!.value.trim() + "-" + it.line("RECURRENCE-ID")!!.value.trim())).without("RECURRENCE-ID")) }
            items.map { item ->
                val named = item.flatMap { event -> event.lines.mapNotNull { it.parameter("TZID") } }.distinct()
                IcalComponent("VCALENDAR", head, named.mapNotNull(zones::get) + item)
            }
        }
    }
}

/**
 * What the screen shows that asks which calendar the [events] of the file [name] go to: the
 * [calendar] chosen, and which of them are in it already.
 */
class CalendarImport internal constructor(val name: String, val events: List<FileEvent>, calendar: String) : Entity() {
    var calendar: String by state(calendar)
        internal set

    /** The events that are in the calendar chosen already, or `null` while that is looked up. */
    var there: Set<FileEvent>? by state(null)
        internal set

    /** Whether they are being written. */
    var adding: Boolean by state(false)
        internal set

    /** The events that adding would write. */
    val new: List<FileEvent> get() = there?.let { there -> events.filter { it !in there } }.orEmpty()
}
