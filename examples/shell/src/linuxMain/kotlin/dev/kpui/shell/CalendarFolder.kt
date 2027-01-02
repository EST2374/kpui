package dev.kpui.shell

import dev.kpui.examples.apps.calendar.CalendarFile
import dev.kpui.examples.apps.calendar.IcalItem
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.systemZone

/**
 * What the kpui Calendar app of this user keeps in [folder], read and never written: a folder for
 * each calendar with a file for each event, and in `.subscriptions` the calendars fetched from the
 * web (the app's `StoredCalendars` and `SubscribedCalendars` say more). [switches] is the settings
 * file in which the app remembers the calendars switched off there; they do not show here either.
 *
 * A file is parsed again only once it was written again. Not for the UI thread.
 */
internal class CalendarFolder(
    private val folder: String,
    private val switches: String,
    private val zone: () -> Zone = ::systemZone,
) {
    private data class Calendar(val id: String, val key: String, val name: String, val color: Int, val order: Int)

    /**
     * What a file says. The text of an event is a hundred times what the page shows of it, and
     * there may be thousands from years ago: of what takes place once only that is kept, and the
     * whole of the [series] alone, whose times are looked for in the days asked about.
     */
    private class Kept(val stamp: Pair<Long, Long>, val once: List<CalendarEntry>, val series: List<IcalItem>)

    /** A file of [calendar]; [id] is what the app knows the event in it by, null for one from the web. */
    private data class File(val calendar: Calendar, val id: String?, val kept: Kept)

    private var kept = HashMap<String, Kept>()
    private var keptZone: Zone? = null

    /** What the last answer was made of beside the files, and that answer: while a month shows it is asked for again and again, and mostly nothing changed. */
    private var asked: Any? = null
    private var answer = emptyList<CalendarEntry>()

    /** What takes place on the [days] (since 1970) in every calendar that shows, or null when nobody uses the app here. */
    fun entries(days: LongRange): List<CalendarEntry>? {
        if (!exists(folder)) return null
        val zone = zone()
        // On a journey: the same events by another clock.
        if (zone != keptZone) kept.clear()
        keptZone = zone
        val hidden = hidden(readText(switches).orEmpty())
        val seen = HashMap<String, Kept>()
        val files = ArrayList<File>()

        val folders = listFiles(folder).filter { !it.startsWith(".") }.sorted()
        val own = folders.mapNotNull { calendar(folder, it, "") }.sortedWith(compareBy({ it.order }, { it.key != FIRST }, { it.name.lowercase() }, { it.key }))
        for (key in folders) {
            // What is in no calendar yet shows in the first one, as in the app.
            val calendar = own.find { it.key == key } ?: own.firstOrNull() ?: continue
            if (calendar.id in hidden) continue
            for (file in listFiles("$folder/$key").sorted()) {
                if (!file.endsWith(".ics") || file.startsWith(".")) continue
                val id = file.removeSuffix(".ics")
                files += File(calendar, id, read("$folder/$key/$file", id, seen) { listOf(IcalItem(it, zone)) } ?: continue)
            }
        }
        val web = "$folder/$SUBSCRIPTIONS"
        for (key in listFiles(web).filter { !it.startsWith(".") }.sorted()) {
            val calendar = calendar(web, key, "web:") ?: continue
            if (calendar.id in hidden) continue
            files += File(calendar, null, read("$web/$key/calendar.ics", null, seen) { CalendarFile.items(it, zone).orEmpty() } ?: continue)
        }
        // What was deleted goes, and so does what is in a calendar switched off meanwhile.
        kept = seen
        val question = Triple(days, zone, files)
        if (question != asked) answer = files.flatMap { it.entries(days) }
        asked = question
        return answer
    }

    private fun calendar(parent: String, key: String, mark: String): Calendar? {
        fun line(name: String) = readText("$parent/$key/$name")?.trim()?.ifEmpty { null }
        val name = line("displayname")
        // A folder with an id and no name holds events whose calendar has not come yet.
        if (name == null && ID.matches(key)) return null
        return Calendar(mark + key, key, name ?: key, FolderStore.color(line("color")) ?: COLORS[key.hashCode().mod(COLORS.size)], line("order")?.toIntOrNull() ?: Int.MAX_VALUE)
    }

    private fun read(path: String, id: String?, seen: HashMap<String, Kept>, parse: (String) -> List<IcalItem>): Kept? {
        val stamp = stampOf(path) ?: return null
        kept[path]?.takeIf { it.stamp == stamp }?.let { seen[path] = it; return it }
        val items = readText(path)?.let { text -> orNothing { parse(text) } }.orEmpty()
        val (series, once) = items.partition { it.task == null && SERIES.any { word -> it.text.contains(word, ignoreCase = true) } }
        return Kept(stamp, once.flatMap { entries(it, id, EVER) }, series).also { seen[path] = it }
    }

    private fun entries(item: IcalItem, id: String?, days: LongRange): List<CalendarEntry> = orNothing {
        val task = item.task
        val events = if (task == null) item.events(id.orEmpty(), "", days.first, days.last) else if (task.state.dated) listOf(task.event(id.orEmpty(), "")) else emptyList()
        events.map { CalendarEntry(it.title, it.start, it.end, it.allDay, it.location, 0, it.task != null, it.isDone, if (id == null) null else "${it.id}@${it.start}") }
    }

    private fun File.entries(days: LongRange): List<CalendarEntry> =
        (kept.once.filter { it.firstDay <= days.last && it.lastDay >= days.first } + kept.series.flatMap { entries(it, id, days) }).map { it.copy(color = calendar.color) }

    // Anybody can write into a calendar on the web. A file nobody thought of must not end the shell, and the bar with it.
    private fun <T> orNothing(read: () -> List<T>): List<T> = try {
        read()
    } catch (e: Exception) {
        emptyList()
    }

    internal companion object {
        private const val FIRST = "personal"
        private const val SUBSCRIPTIONS = ".subscriptions"
        private val EVER = -1_000_000L..1_000_000L

        /** What makes more than one time of an event, wherever it stands: one taken for a series by mistake only takes more room. */
        private val SERIES = listOf("RRULE", "RDATE", "RECURRENCE-ID")
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

        // Those of the app's StoredCalendars, for a calendar that names none.
        private val COLORS = intArrayOf(0x3367D6, 0xD9822B, 0x8E44AD, 0xB3475E, 0x2E8B57, 0x00838F)

        /** The ids of the calendars switched off, from the app's [settings] as Java writes its properties. */
        fun hidden(settings: String): Set<String> {
            val line = settings.lineSequence().firstOrNull { it.startsWith("calendars=") } ?: return emptySet()
            // Java's escapes first, then the ones the app keeps its lines apart with.
            val text = unescape(line.substringAfter('='), java = true)
            return text.split('\n').filter { it.startsWith("-") }.mapTo(HashSet()) { unescape(it.drop(1), java = false) }
        }

        private fun unescape(text: String, java: Boolean): String = buildString {
            var at = 0
            while (at < text.length) {
                val char = text[at++]
                if (char != '\\' || at == text.length) { append(char); continue }
                val escaped = text[at++]
                val code = if (java && escaped == 'u' && at + 4 <= text.length) text.substring(at, at + 4).toIntOrNull(16) else null
                if (code != null) { append(code.toChar()); at += 4 } else append(if (escaped == 'n') '\n' else escaped)
            }
        }
    }
}
