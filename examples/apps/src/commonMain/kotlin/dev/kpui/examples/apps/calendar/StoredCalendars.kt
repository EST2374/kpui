package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription
import dev.kpui.backend.Sync
import java.io.File
import java.io.IOException
import java.util.TimeZone
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Calendars in a folder of this device's (APPS-ROADMAP.md, W12): a folder for each calendar and
 * in it a file for each event, in iCalendar's format. That is the layout other calendar programs
 * use too (vdirsyncer's "vdir", khal), the name and the colour of a calendar being the files
 * `displayname` and `color` in its folder. [CalendarSync] keeps them in step with kpui-backend.
 *
 * An event keeps everything another program wrote into it, also what this app does not know.
 * Everything is read once and then kept in memory; the calls and the changes are the UI thread's.
 */
class StoredCalendars(
    private val folder: File,
    private val zone: () -> TimeZone = TimeZone::getDefault,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The calendar that is there from the start, for a device that has no other place for events. */
    private val starting: CalendarInfo? = null,
    /** What the app calls the place where these calendars are kept. */
    private val account: () -> String = { "This device" },
) : CalendarSource {
    /** A calendar as its folder says it is. */
    internal data class Shelf(val key: String, val name: String, val color: Int?, val order: Int?)

    /** An event or task: its file is `<calendar>/<key>.ics`. */
    internal class Kept(val key: String, val calendar: String, val item: IcalItem)

    private val shelves = LinkedHashMap<String, Shelf>()
    private val items = LinkedHashMap<String, Kept>()
    private val reading = Mutex()
    private var read = false
    private var readZone = ""
    private var listeners = emptyList<() -> Unit>()

    /** Called after a change made here, for [CalendarSync]. */
    internal var onLocalChange: () -> Unit = {}

    /** Whether there is any calendar. */
    val isEmpty: Boolean get() = read && shelves.isEmpty()

    /**
     * Reads the folder, once. An [IOException] says that it cannot be read: then nothing is
     * known, which is not the same as nothing being there.
     */
    internal suspend fun load() = reading.withLock {
        val zone = zone()
        if (read) {
            // On a journey: the same events by another clock.
            if (zone.id != readZone) {
                readZone = zone.id
                for (kept in items.values.toList()) items[kept.key] = Kept(kept.key, kept.calendar, IcalItem(kept.item.text, zone))
            }
            return@withLock
        }
        val foundShelves = ArrayList<Shelf>()
        val foundItems = ArrayList<Kept>()
        withContext(io) {
            if (!folder.isDirectory && !folder.mkdirs()) throw IOException("${folder.name} cannot be made")
            for (dir in (folder.listFiles() ?: throw IOException("${folder.name} cannot be read")).sortedBy { it.name }) {
                if (!dir.isDirectory || dir.name.startsWith(".")) continue
                val name = File(dir, NAME).takeIf(File::isFile)?.readText()?.trim()
                // A folder with an id and no name holds events whose calendar has not come yet.
                if (name != null || !isId(dir.name)) {
                    foundShelves += Shelf(dir.name, name?.ifEmpty { null } ?: dir.name, readColor(File(dir, COLOR)), File(dir, ORDER).takeIf(File::isFile)?.readText()?.trim()?.toIntOrNull())
                }
                for (file in (dir.listFiles() ?: throw IOException("${dir.name} cannot be read")).sortedBy { it.name }) {
                    if (file.name.endsWith(".ics") && !file.name.startsWith(".")) foundItems += Kept(file.name.removeSuffix(".ics"), dir.name, IcalItem(file.readText(), zone))
                }
            }
        }
        for (shelf in foundShelves) shelves[shelf.key] = shelf
        for (kept in foundItems) items[kept.key] = kept
        readZone = zone.id
        read = true
        if (shelves.isEmpty() && starting != null) write(Shelf(DEFAULT, starting.name, starting.color, null))
    }

    private suspend fun ready(): Boolean = try {
        load()
        true
    } catch (e: IOException) {
        false
    }

    // -----------------------------------------------------------------------------------------
    // The calendars
    // -----------------------------------------------------------------------------------------

    override val makesCalendars: Boolean get() = true

    override suspend fun calendars(): List<CalendarInfo> {
        if (!ready()) return emptyList()
        return sorted().map { CalendarInfo(it.key, it.name, it.color ?: colorFor(it.key), account(), own = true) }
    }

    private fun sorted(): List<Shelf> = shelves.values.sortedWith(compareBy({ it.order ?: Int.MAX_VALUE }, { it.key != DEFAULT }, { it.name.lowercase() }, { it.key }))

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? {
        if (!ready()) return null
        val key = id ?: Sync.uuid7(now())
        val old = shelves[key]
        if (id != null && old == null) return null
        return writing { write(Shelf(key, name, color, old?.order)); key }?.also { changedHere() }
    }

    override suspend fun deleteCalendar(id: String): Boolean {
        if (!ready() || id !in shelves) return false
        return writing {
            for (kept in items.values.filter { it.calendar == id }) remove(kept.key)
            removeShelf(id)
            true
        }.also { changedHere() } == true
    }

    /** Makes a calendar where there is none, under a key that every device of an account comes to: the first, or after [before] others that are gone the next. */
    internal fun addFirst(name: String, color: Int, before: Int) {
        writing { write(Shelf(if (before == 0) DEFAULT else "$DEFAULT-${before + 1}", name, color, null)) } ?: return
        changedHere()
    }

    // -----------------------------------------------------------------------------------------
    // The events
    // -----------------------------------------------------------------------------------------

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> {
        if (!ready()) return emptyList()
        val all = items.values.toList()
        val places = places()
        // A series may go back years, and there may be thousands of events.
        return withContext(io) {
            all.flatMap { it.item.events(it.key, places[it.calendar] ?: places[""] ?: it.calendar, from, to) }.sortedWith(compareBy({ it.start }, { it.id }))
        }
    }

    // Where events show: in their calendar, or in the first one when theirs is gone.
    private fun places(): Map<String, String> = shelves.keys.associateWith { it } + ("" to (sorted().firstOrNull()?.key ?: ""))

    override suspend fun next(id: String, from: Long, count: Int): List<CalendarEvent> {
        if (!ready()) return emptyList()
        val kept = items[id.substringBefore('/')] ?: return emptyList()
        val calendar = places()[kept.calendar] ?: kept.calendar
        return withContext(io) {
            // What comes yearly is looked for further ahead than what comes weekly.
            for (days in intArrayOf(60, 800, 3000)) {
                val found = kept.item.events(kept.key, calendar, from, from + days).filter { it.id == id && it.firstDay >= from }.sortedBy { it.start }
                if (found.size >= count || days == 3000) return@withContext found.take(count)
            }
            emptyList()
        }
    }

    override suspend fun draft(id: String, start: Long): EventDraft? {
        if (!ready()) return null
        val kept = items[id.substringBefore('/')] ?: return null
        return kept.item.draft(kept.key, places()[kept.calendar] ?: places().getValue(""), id.substringAfter('/', "").ifEmpty { null }, start)
    }

    override suspend fun file(id: String, start: Long, scope: EditScope): String? {
        if (!ready()) return null
        return items[id.substringBefore('/')]?.item?.forOthers(id.substringAfter('/', "").ifEmpty { null }, start, scope, now())
    }

    override suspend fun save(draft: EventDraft, scope: EditScope): String? {
        if (!ready()) return null
        val id = draft.id
        if (id == null) {
            if (draft.calendar !in shelves) return null
            val key = Sync.uuid7(now())
            return writing { write(key, draft.calendar, IcalItem.create(draft, key, zone(), now())); key }?.also { changedHere() }
        }
        val kept = items[id.substringBefore('/')] ?: return null
        val added = Sync.uuid7(now())
        val change = kept.item.save(draft, id.substringAfter('/', "").ifEmpty { null }, scope, now(), added) ?: return null
        return writing {
            // The new series first: should the second write fail, some times show twice and none is lost.
            change.added?.let { write(added, kept.calendar, it) }
            write(kept.key, kept.calendar, change.text!!)
            if (change.added != null) added else if (change.stamp != null) "${kept.key}/${change.stamp}" else kept.key
        }.also { changedHere() }
    }

    /** Keeps the event as the file has it; one that is here already, under any calendar, is replaced by it: a timetable that changed. */
    override suspend fun add(event: FileEvent, calendar: String): String? {
        if (!ready() || calendar !in shelves) return null
        val key = items.values.firstOrNull { it.item.uid == event.uid }?.key ?: Sync.uuid7(now())
        return writing { write(key, calendar, event.text); key }?.also { changedHere() }
    }

    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean {
        if (!ready()) return false
        val kept = items[id.substringBefore('/')] ?: return false
        val change = kept.item.delete(start, id.substringAfter('/', "").ifEmpty { null }, scope, now()) ?: return false
        return writing {
            if (change.text == null) remove(kept.key) else write(kept.key, kept.calendar, change.text)
            true
        }.also { changedHere() } == true
    }

    private fun changedHere() {
        changed()
        onLocalChange()
    }

    private fun changed() {
        for (listener in listeners) listener()
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    // -----------------------------------------------------------------------------------------
    // The files
    // -----------------------------------------------------------------------------------------

    private inline fun <T> writing(block: () -> T): T? = try {
        block()
    } catch (e: IOException) {
        null
    }

    private fun write(shelf: Shelf) {
        val dir = File(folder, shelf.key)
        write(File(dir, NAME), shelf.name)
        if (shelf.color != null) write(File(dir, COLOR), hex(shelf.color))
        if (shelf.order != null) write(File(dir, ORDER), shelf.order.toString())
        shelves[shelf.key] = shelf
    }

    private fun write(key: String, calendar: String, text: String) {
        val old = items[key]
        if (old == null || old.calendar != calendar || old.item.text != text) write(File(File(folder, calendar), "$key.ics"), text)
        if (old != null && old.calendar != calendar) delete(File(File(folder, old.calendar), "$key.ics"))
        items[key] = Kept(key, calendar, IcalItem(text, zone()))
    }

    // Written beside it and renamed, so that a crash leaves the old one whole.
    private fun write(file: File, text: String) {
        val dir = file.parentFile
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("${dir.name} cannot be made")
        val temp = File(dir, ".${file.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) throw IOException("${file.name} cannot be written")
        }
    }

    private fun remove(key: String) {
        val kept = items[key] ?: return
        delete(File(File(folder, kept.calendar), "$key.ics"))
        items.remove(key)
    }

    private fun removeShelf(key: String) {
        val dir = File(folder, key)
        for (name in listOf(NAME, COLOR, ORDER)) delete(File(dir, name))
        // Goes only when nothing is left in it.
        dir.delete()
        shelves.remove(key)
    }

    private fun delete(file: File) {
        if (!file.delete() && file.exists()) throw IOException("${file.name} cannot be deleted")
    }

    // -----------------------------------------------------------------------------------------
    // What the sync reads and writes
    // -----------------------------------------------------------------------------------------

    internal fun shelves(): List<Shelf> = shelves.values.toList()
    internal fun shelf(key: String): Shelf? = shelves[key]
    internal fun items(): List<Kept> = items.values.toList()

    /** Keeps the calendar [shelf] as the server has it. */
    internal fun putFromSync(shelf: Shelf) = write(shelf)

    /** Keeps the event or task [key] as the server has it. */
    internal fun putFromSync(key: String, calendar: String, text: String) = write(key, calendar, text)

    internal fun deleteFromSync(key: String) = remove(key)
    internal fun deleteCalendarFromSync(key: String) { if (key in shelves) removeShelf(key) }

    /** The sync wrote: the app shows it. */
    internal fun changedBySync() = changed()

    internal companion object {
        /** The folder of the calendar that is there from the start; on a server it has the id the contract gives an account's first one. */
        const val DEFAULT = "personal"

        private const val NAME = "displayname"
        private const val COLOR = "color"
        private const val ORDER = "order"
        private val ID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private val COLORS = intArrayOf(0x3367D6, 0xD9822B, 0x8E44AD, 0xB3475E, 0x2E8B57, 0x00838F)

        /** Whether [key] is an id as the server's are. */
        fun isId(key: String): Boolean = ID.matches(key)

        fun hex(color: Int): String = "#" + (color and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

        /** `#RRGGBB`, or `null`. */
        fun color(text: String?): Int? = text?.trim()?.takeIf { it.length >= 7 && it[0] == '#' }?.substring(1, 7)?.toIntOrNull(16)

        private fun readColor(file: File): Int? = color(file.takeIf(File::isFile)?.readText())

        // One that names no colour always gets the same.
        fun colorFor(key: String): Int = COLORS[key.hashCode().mod(COLORS.size)]
    }
}
