package dev.kpui.examples.apps.calendar

import dev.kpui.Subscription
import dev.kpui.View
import dev.kpui.backend.AccountView
import dev.kpui.backend.Backend
import dev.kpui.backend.FieldClocks
import dev.kpui.backend.Merged
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStatus
import dev.kpui.backend.SyncStore
import dev.kpui.backend.SyncedCollection
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.TimeZone
import java.util.UUID

/**
 * The calendars of [source] on kpui-backend (its roadmap B14): with an account signed in, they
 * and their events are the same on all its devices, and in every program that reads the server's
 * CalDAV. Without one the calendars stay on this device, as before.
 *
 * An event travels as the iCalendar text it is kept as, so nothing another program wrote is
 * lost. Which events ring like an alarm stays on each device ([CalendarRings]).
 */
class CalendarSync(
    private val source: StoredCalendars,
    /** The account, shared with the app's other users of the backend. */
    val backend: Backend,
    store: SyncStore,
    now: () -> Long = System::currentTimeMillis,
    listen: Boolean = true,
) {
    private val calendars = CalendarsCollection(source, backend)
    private val items = CalendarItemsCollection(source, calendars) { sync.spaceOf(calendars.name, it) }

    /** The sync itself; its status shows on the account screen. */
    val sync: Sync = Sync(backend, listOf(calendars, items), store, now, listen = listen)

    private var made = 0
    private val watching: Subscription

    init {
        source.onLocalChange = { sync.requestSync() }
        // An account without any calendar gets one. Where the first one was deleted on purpose its id is
        // gone for good, and the next is one that every device of the account finds in the same way.
        watching = sync.observe {
            if (sync.status is SyncStatus.Synced && source.isEmpty) {
                source.addFirst(first.name, first.color, made++)
            }
        }
    }

    /** Whether the calendars are on a server too. */
    val signedIn: Boolean get() = backend.signedIn

    /** Keeps the calendars in step from now on, while the app is on screen. */
    fun start() = sync.start()

    /** Stops listening while the app is not on screen; what was changed still goes. */
    fun pause() = sync.pause()

    /** The account screen, with the back arrow of the calendar's screens. */
    fun view(onBack: () -> Unit): View = AccountView(backend, sync, title = "Sync", onBack = onBack)

    /** Stops syncing; the account stays signed in. */
    fun release() {
        watching.cancel()
        source.onLocalChange = {}
        sync.release()
    }

    companion object {
        /** The calendar a device or an account starts with. */
        val first = CalendarInfo("", "Personal", 0x2E8B57)

        /** Where the calendars are kept, as the app's list of them says it: on this device, or on the account's server too. */
        fun place(backend: Backend, device: String): String {
            val account = backend.account ?: return device
            return "${account.username} on " + backend.server.substringAfter("://")
        }
    }
}

/**
 * The collection `calendars`. A calendar is known by the same id on every device, which is the
 * name of its folder; the one a device starts with has the id the contract gives the first
 * calendar of an account, so that two devices that made it meet in one.
 */
internal class CalendarsCollection(private val source: StoredCalendars, private val backend: Backend) : SyncedCollection {
    override val name = "calendars"

    override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?): Map<String, Map<String, Any?>> {
        source.load()
        return source.shelves().associate { shelf ->
            val was = base(shelf.key)
            val fields = linkedMapOf<String, Any?>("name" to shelf.name.take(200))
            if (shelf.color != null) {
                // The same colour stays as the server wrote it.
                fields["color"] = (was?.get("color") as? String)?.takeIf { StoredCalendars.color(it) == shelf.color } ?: StoredCalendars.hex(shelf.color)
            }
            if (was == null) TimeZone.getDefault().id.takeIf { '/' in it }?.let { fields["time_zone"] = it }
            shelf.key to fields
        }
    }

    override fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String {
        val to = key ?: keyOf(id)
        source.putFromSync(
            StoredCalendars.Shelf(
                to, (payload["name"] as? String)?.ifBlank { null } ?: "Calendar", StoredCalendars.color(payload["color"] as? String),
                (payload["order"] as? Number)?.toInt(),
            ),
        )
        return to
    }

    override fun delete(key: String) = source.deleteCalendarFromSync(key)

    override fun newId(key: String): String = idOf(key)

    // On a device's first sync the calendar both have is as the server has it: a new device
    // does not give it its own name back.
    override fun merge(base: Map<String, Any?>?, local: Map<String, Any?>, remote: Map<String, Any?>): Merged =
        if (base == null) Merged(remote) else super.merge(base, local, remote)

    override fun changed() = source.changedBySync()

    /** The server's id of the calendar [key]. */
    fun idOf(key: String): String = when {
        StoredCalendars.isId(key) -> key
        key == StoredCalendars.DEFAULT -> named(name)
        // A folder made by hand, or by another program.
        else -> named(key)
    }

    /** The calendar here with the server's id [id]; one that is not here yet will get the id as its name. */
    fun keyOf(id: String): String {
        val own = id.lowercase()
        if (own == idOf(StoredCalendars.DEFAULT)) return StoredCalendars.DEFAULT
        return source.shelves().firstOrNull { !StoredCalendars.isId(it.key) && idOf(it.key) == own }?.key
            // Keys are names of folders: whatever a server says, only an id becomes one.
            ?: own.takeIf(StoredCalendars::isId) ?: StoredCalendars.DEFAULT
    }

    // The UUIDv5 (RFC 9562) of [text] in the namespace of the account's space.
    private fun named(text: String): String {
        val space = UUID.fromString(checkNotNull(backend.account) { "No account to sync with" }.personalSpaceId)
        val bytes = ByteBuffer.allocate(16).putLong(space.mostSignificantBits).putLong(space.leastSignificantBits).array()
        val hash = MessageDigest.getInstance("SHA-1").run { update(bytes); digest(text.toByteArray()) }
        hash[6] = ((hash[6].toInt() and 0x0F) or 0x50).toByte()
        hash[8] = ((hash[8].toInt() and 0x3F) or 0x80).toByte()
        return ByteBuffer.wrap(hash).let { UUID(it.long, it.long) }.toString()
    }
}

/** The collection `calendar_items`: events, and the tasks of other programs, which this app only keeps. */
internal class CalendarItemsCollection(
    private val source: StoredCalendars,
    private val calendars: CalendarsCollection,
    private val spaceOfCalendar: (key: String) -> String?,
) : SyncedCollection {
    override val name = "calendar_items"

    override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?): Map<String, Map<String, Any?>> {
        source.load()
        return source.items().associate { kept -> kept.key to mapOf("calendar_id" to calendars.idOf(kept.calendar), "icalendar" to kept.item.text) }
    }

    override fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String {
        val text = payload["icalendar"] as? String ?: ""
        val calendar = calendars.keyOf(payload["calendar_id"] as? String ?: "")
        // A file put here by hand may be an event the server has under another name.
        val uid = if (key == null && unsynced.isNotEmpty()) IcalItem(text, TimeZone.getDefault()).uid else null
        val same = uid?.let { source.items().firstOrNull { kept -> kept.key in unsynced && kept.item.uid == it } }
        val to = key ?: same?.key ?: id.lowercase().takeIf(StoredCalendars::isId) ?: Sync.uuid7()
        source.putFromSync(to, calendar, if (same != null) newer(same.item.text, text) else text)
        return to
    }

    override fun delete(key: String) = source.deleteFromSync(key)

    override fun newId(key: String): String? = key.takeIf(StoredCalendars::isId)

    override fun spaceOf(key: String): String? = source.items().firstOrNull { it.key == key }?.let { spaceOfCalendar(it.calendar) }

    /**
     * The contract's rule: the two objects put together property by property ([IcalMerge]); where
     * both changed the same one, the one changed last is taken whole, as every other field.
     */
    override fun merge(base: Map<String, Any?>?, local: Map<String, Any?>, remote: Map<String, Any?>): Merged {
        val merged = FieldClocks.merge(local, remote)
        val here = local["icalendar"] as? String ?: return Merged(merged)
        val there = remote["icalendar"] as? String ?: return Merged(merged)
        val from = base?.get("icalendar") as? String
        // Signed in again, nobody knows what both came from: the object itself says when it was changed.
        if (from == null) merged["icalendar"] = newer(here, there) else IcalMerge.merge(from, here, there)?.let { merged["icalendar"] = it }
        return Merged(merged)
    }

    private fun newer(local: String, remote: String): String = if (local != remote && changedAt(local) > changedAt(remote)) local else remote

    // The last time any part was changed, as a string that orders as times do.
    private fun changedAt(text: String): String = ICalendar.parse(text)?.children.orEmpty()
        .maxOfOrNull { (it.line("LAST-MODIFIED") ?: it.line("DTSTAMP"))?.value?.trim().orEmpty() }.orEmpty()

    override fun changed() = source.changedBySync()
}
