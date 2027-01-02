package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.name
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.systemZone
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Calendars in a folder of this device's (APPS-ROADMAP.md, W12): a folder for each calendar and
 * in it a file for each event, in iCalendar's format ([FolderStore]). [CalendarSync] keeps them
 * in step with kpui-backend.
 *
 * An event keeps everything another program wrote into it, also what this app does not know.
 * The calls and the changes are the UI thread's.
 */
class StoredCalendars(
    folder: Folder,
    private val zone: () -> Zone = ::systemZone,
    private val now: () -> Long = systemClock::now,
    private val io: CoroutineDispatcher = waitingDispatcher,
    /** The calendar that is there from the start, for a device that has no other place for events. */
    starting: CalendarInfo? = null,
    /** What the app calls the place where these calendars are kept. */
    private val account: () -> String = { "This device" },
) : CalendarSource {
    /** The files: the shelves are the calendars, and an item is an event or a task. */
    internal val store = FolderStore(
        folder, ".ics", io, starting?.let { FolderStore.Shelf(FolderStore.FIRST, it.name, it.color) },
    ) { IcalItem(it, zone()) }

    // What the events were read by.
    private var readZone = zone().name

    private suspend fun ready(): Boolean {
        if (!store.ready()) return false
        val zone = zone().name
        // On a journey: the same events by another clock.
        if (zone != readZone) store.readAgain()
        readZone = zone
        return true
    }

    // -----------------------------------------------------------------------------------------
    // The calendars
    // -----------------------------------------------------------------------------------------

    override val makesCalendars: Boolean get() = true

    override suspend fun calendars(): List<CalendarInfo> {
        if (!ready()) return emptyList()
        return store.sorted.map { CalendarInfo(it.key, it.name, it.color ?: colorFor(it.key), account(), own = true, tasks = true) }
    }

    override suspend fun saveCalendar(id: String?, name: String, color: Int): String? {
        if (!ready()) return null
        val key = id ?: FolderStore.newKey(now())
        val old = store.shelf(key)
        if (id != null && old == null) return null
        return store.writing { store.write(FolderStore.Shelf(key, name, color, old?.order)); key }?.also { store.changedHere() }
    }

    override suspend fun deleteCalendar(id: String): Boolean {
        if (!ready() || store.shelf(id) == null) return false
        return store.writing {
            for (kept in store.items.filter { it.shelf == id }) store.remove(kept.key)
            store.removeShelf(id)
            true
        }.also { store.changedHere() } == true
    }

    // -----------------------------------------------------------------------------------------
    // The events
    // -----------------------------------------------------------------------------------------

    override suspend fun events(from: Long, to: Long): List<CalendarEvent> {
        if (!ready()) return emptyList()
        val all = store.items
        val places = places()
        // A series may go back years, and there may be thousands of events.
        return withContext(io) {
            all.flatMap { kept ->
                val calendar = places[kept.shelf] ?: places[""] ?: kept.shelf
                val task = kept.item.task ?: return@flatMap kept.item.events(kept.key, calendar, from, to)
                listOf(task.event(kept.key, calendar)).filter { task.state.dated && it.firstDay <= to && it.lastDay >= from }
            }.sortedWith(compareBy({ it.start }, { it.id }))
        }
    }

    // Where events show: in their calendar, or in the first one when theirs is gone.
    private fun places(): Map<String, String> = store.shelves.associate { it.key to it.key } + ("" to (store.sorted.firstOrNull()?.key ?: ""))

    override suspend fun next(id: String, from: Long, count: Int): List<CalendarEvent> {
        if (!ready()) return emptyList()
        val kept = store.item(id.substringBefore('/')) ?: return emptyList()
        val calendar = places()[kept.shelf] ?: kept.shelf
        kept.item.task?.let { task -> return listOf(task.event(id, calendar)).filter { !it.isDone && task.state.dated && it.firstDay >= from }.take(count) }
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
        val kept = store.item(id.substringBefore('/')) ?: return null
        kept.item.task?.let { return it.draft(kept.key, places()[kept.shelf] ?: places().getValue("")) }
        return kept.item.draft(kept.key, places()[kept.shelf] ?: places().getValue(""), id.substringAfter('/', "").ifEmpty { null }, start)
    }

    override suspend fun file(id: String, start: Long, scope: EditScope): String? {
        if (!ready()) return null
        return store.item(id.substringBefore('/'))?.item?.forOthers(id.substringAfter('/', "").ifEmpty { null }, start, scope, now())
    }

    override suspend fun save(draft: EventDraft, scope: EditScope): String? {
        if (!ready()) return null
        val id = draft.id
        if (id == null) {
            if (store.shelf(draft.calendar) == null) return null
            val key = FolderStore.newKey(now())
            return store.writing { store.write(key, draft.calendar, if (draft.task != null) IcalTask.create(draft, key, zone(), now()) else IcalItem.create(draft, key, zone(), now())); key }?.also { store.changedHere() }
        }
        val kept = store.item(id.substringBefore('/')) ?: return null
        kept.item.task?.let { task ->
            val text = task.save(draft, now()) ?: return null
            return store.writing { store.write(kept.key, kept.shelf, text); kept.key }.also { store.changedHere() }
        }
        val added = FolderStore.newKey(now())
        val change = kept.item.save(draft, id.substringAfter('/', "").ifEmpty { null }, scope, now(), added) ?: return null
        return store.writing {
            // The new series first: should the second write fail, some times show twice and none is lost.
            change.added?.let { store.write(added, kept.shelf, it) }
            store.write(kept.key, kept.shelf, change.text!!)
            if (change.added != null) added else if (change.stamp != null) "${kept.key}/${change.stamp}" else kept.key
        }.also { store.changedHere() }
    }

    /** Keeps the event as the file has it; one that is here already, under any calendar, is replaced by it: a timetable that changed. */
    override suspend fun add(event: FileEvent, calendar: String): String? {
        if (!ready() || store.shelf(calendar) == null) return null
        val key = store.items.firstOrNull { it.item.uid == event.uid }?.key ?: FolderStore.newKey(now())
        return store.writing { store.write(key, calendar, event.text); key }?.also { store.changedHere() }
    }

    override suspend fun delete(id: String, start: Long, scope: EditScope): Boolean {
        if (!ready()) return false
        val kept = store.item(id.substringBefore('/')) ?: return false
        if (kept.item.task != null) return store.writing { store.remove(kept.key); true }.also { store.changedHere() } == true
        val change = kept.item.delete(start, id.substringAfter('/', "").ifEmpty { null }, scope, now()) ?: return false
        return store.writing {
            if (change.text == null) store.remove(kept.key) else store.write(kept.key, kept.shelf, change.text)
            true
        }.also { store.changedHere() } == true
    }

    // -----------------------------------------------------------------------------------------
    // The tasks
    // -----------------------------------------------------------------------------------------

    override val keepsTasks: Boolean get() = true

    override suspend fun tasks(): List<CalendarEvent> {
        if (!ready()) return emptyList()
        val all = store.items
        val places = places()
        return withContext(io) { all.mapNotNull { kept -> kept.item.task?.event(kept.key, places[kept.shelf] ?: places[""] ?: kept.shelf) } }
    }

    override suspend fun tick(id: String, done: Boolean): Ticked? {
        if (!ready()) return null
        val kept = store.item(id) ?: return null
        val ticked = kept.item.task?.tick(done, now(), WallTime.day(WallTime.of(now(), zone()))) ?: return null
        store.writing { store.write(id, kept.shelf, ticked.text) } ?: return null
        store.changedHere()
        return Ticked(ticked.next) {
            // Changed meanwhile, on another device perhaps, the tick alone is taken back.
            if (store.item(id)?.text == ticked.text) {
                store.writing { store.write(id, kept.shelf, kept.text) }
                store.changedHere()
            } else if (ticked.next == null) {
                tick(id, false)
            }
        }
    }

    override fun observe(onChange: () -> Unit): Subscription = store.observe(onChange)

    companion object {
        /** The calendar a device or an account starts with. */
        val first = CalendarInfo("", "Personal", 0x2E8B57)

        private val COLORS = intArrayOf(0x3367D6, 0xD9822B, 0x8E44AD, 0xB3475E, 0x2E8B57, 0x00838F)

        // One that names no colour always gets the same.
        internal fun colorFor(key: String): Int = COLORS[key.hashCode().mod(COLORS.size)]
    }
}
