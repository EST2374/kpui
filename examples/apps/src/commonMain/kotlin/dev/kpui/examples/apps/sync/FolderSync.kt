package dev.kpui.examples.apps.sync

import dev.kpui.Div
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
import java.util.UUID

/** What a kind of text means to the sync: iCalendar's events, vCard's people. */
internal interface SyncedText {
    /** The name the text has everywhere, its `UID`, or `null`. */
    fun uid(text: String): String?

    /** When it was last changed, as a string that orders as times do; empty when it does not say. */
    fun changedAt(text: String): String

    /** [local] and [remote], both made from [base], in one; `null` where both changed the same thing, or one of them cannot be read. */
    fun merge(base: String, local: String, remote: String): String?
}

/**
 * A [FolderStore] on kpui-backend: with an account signed in, its shelves and what is in them are
 * the same on all the account's devices, and in every program that reads the server's CalDAV and
 * CardDAV. The app that has the store shows [view] for the account and calls [start] and [pause].
 */
internal class FolderSync(
    private val store: FolderStore<*>,
    val backend: Backend,
    private val shelves: ShelvesCollection,
    items: String,
    shelfField: String,
    textField: String,
    text: SyncedText,
    state: SyncStore,
    now: () -> Long,
    listen: Boolean,
    /** What an account without any shelf gets. */
    private val first: FolderStore.Shelf,
) {
    val sync: Sync = Sync(
        backend, listOf(shelves, ItemsCollection(items, shelfField, textField, text, store, shelves) { spaceOf(it) }), state, now, listen = listen,
    )

    private var made = 0
    private val watching: Subscription

    init {
        store.onLocalChange = { sync.requestSync() }
        // Where the first shelf was deleted on purpose its id is gone for good, and the next is one that
        // every device of the account finds in the same way.
        watching = sync.observe {
            if (sync.status is SyncStatus.Synced && store.isEmpty) store.addFirst(first.name, first.color, made++)
        }
    }

    private fun spaceOf(shelf: String): String? = sync.spaceOf(shelves.name, shelf)

    /** Stops syncing; the account stays signed in. */
    fun release() {
        watching.cancel()
        store.onLocalChange = {}
        sync.release()
    }

    companion object {
        /** Where things are kept, as an app says it: on this [device], or on the account's server too. */
        fun place(backend: Backend, device: String): String {
            val account = backend.account ?: return device
            return "${account.username} on " + backend.server.substringAfter("://")
        }
    }
}

/**
 * The collection of the shelves (`calendars`, `address_books`). One is known by the same id on
 * every device, which is the name of its folder; the one a device starts with has the id the
 * contract gives the first one of an account, so that two devices that made it meet in one.
 */
internal class ShelvesCollection(
    override val name: String,
    private val store: FolderStore<*>,
    private val backend: Backend,
    /** The name of one that came without. */
    private val unnamed: String,
    /** The other fields a new one is sent with. */
    private val more: () -> Map<String, Any?> = { emptyMap() },
) : SyncedCollection {
    override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?): Map<String, Map<String, Any?>> {
        store.load()
        return store.shelves.associate { shelf ->
            val was = base(shelf.key)
            val fields = linkedMapOf<String, Any?>("name" to shelf.name.take(200))
            if (shelf.color != null) {
                // The same colour stays as the server wrote it.
                fields["color"] = (was?.get("color") as? String)?.takeIf { FolderStore.color(it) == shelf.color } ?: FolderStore.hex(shelf.color)
            }
            if (was == null) fields += more()
            shelf.key to fields
        }
    }

    override fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String {
        val to = key ?: keyOf(id)
        store.write(
            FolderStore.Shelf(to, (payload["name"] as? String)?.ifBlank { null } ?: unnamed, FolderStore.color(payload["color"] as? String), (payload["order"] as? Number)?.toInt()),
        )
        return to
    }

    override fun delete(key: String) = store.removeShelf(key)

    override fun newId(key: String): String = idOf(key)

    // On a device's first sync the shelf both have is as the server has it: a new device does not
    // give it its own name back.
    override fun merge(base: Map<String, Any?>?, local: Map<String, Any?>, remote: Map<String, Any?>): Merged =
        if (base == null) Merged(remote) else super.merge(base, local, remote)

    override fun changed() = store.changed()

    /** The server's id of the shelf [key]. */
    fun idOf(key: String): String = when {
        FolderStore.isId(key) -> key
        key == FolderStore.FIRST -> named(name)
        // A folder made by hand, or by another program.
        else -> named(key)
    }

    /** The shelf here with the server's id [id]; one that is not here yet will get the id as its name. */
    fun keyOf(id: String): String {
        val own = id.lowercase()
        if (own == idOf(FolderStore.FIRST)) return FolderStore.FIRST
        return store.shelves.firstOrNull { !FolderStore.isId(it.key) && idOf(it.key) == own }?.key
            // Keys are names of folders: whatever a server says, only an id becomes one.
            ?: own.takeIf { FolderStore.isId(it) } ?: FolderStore.FIRST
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

/** The collection of what is on the shelves (`calendar_items`, `contacts`): each a text that stays as it was written, whatever this app knows of it. */
internal class ItemsCollection(
    override val name: String,
    /** The payload's field with the shelf's id, and the one with the text. */
    private val shelfField: String,
    private val textField: String,
    private val text: SyncedText,
    private val store: FolderStore<*>,
    private val shelves: ShelvesCollection,
    private val spaceOfShelf: (key: String) -> String?,
) : SyncedCollection {
    override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?): Map<String, Map<String, Any?>> {
        store.load()
        return store.items.associate { kept -> kept.key to mapOf(shelfField to shelves.idOf(kept.shelf), textField to kept.text) }
    }

    override fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String {
        val there = payload[textField] as? String ?: ""
        val shelf = shelves.keyOf(payload[shelfField] as? String ?: "")
        // A file put here by hand may be one the server has under another name.
        val uid = if (key == null && unsynced.isNotEmpty()) text.uid(there) else null
        val same = uid?.let { store.items.firstOrNull { kept -> kept.key in unsynced && text.uid(kept.text) == it } }
        val to = key ?: same?.key ?: id.lowercase().takeIf { FolderStore.isId(it) } ?: Sync.uuid7()
        store.write(to, shelf, if (same != null) newer(same.text, there) else there)
        return to
    }

    override fun delete(key: String) = store.remove(key)

    override fun newId(key: String): String? = key.takeIf { FolderStore.isId(it) }

    override fun spaceOf(key: String): String? = store.item(key)?.let { spaceOfShelf(it.shelf) }

    /**
     * The contract's rule: the two texts put together property by property ([SyncedText.merge]);
     * where both changed the same one, the one changed last is taken whole, as every other field.
     */
    override fun merge(base: Map<String, Any?>?, local: Map<String, Any?>, remote: Map<String, Any?>): Merged {
        val merged = FieldClocks.merge(local, remote)
        val here = local[textField] as? String ?: return Merged(merged)
        val there = remote[textField] as? String ?: return Merged(merged)
        val from = base?.get(textField) as? String
        // Signed in again, nobody knows what both came from: the text itself says when it was changed.
        if (from == null) merged[textField] = newer(here, there) else text.merge(from, here, there)?.let { merged[textField] = it }
        return Merged(merged)
    }

    private fun newer(local: String, remote: String): String = if (local != remote && text.changedAt(local) > text.changedAt(remote)) local else remote

    override fun changed() = store.changed()
}

/** The account screen of [sync], with the back arrow of the app's screens, and [more] below who is signed in. */
internal fun accountView(sync: Sync, backend: Backend, onBack: () -> Unit, more: ((Div) -> Unit)? = null): View =
    AccountView(backend, sync, title = "Sync", onBack = onBack, more = more)
