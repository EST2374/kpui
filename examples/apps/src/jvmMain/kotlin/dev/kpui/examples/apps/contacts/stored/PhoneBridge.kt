package dev.kpui.examples.apps.contacts.stored

import dev.kpui.backend.Sync
import dev.kpui.examples.apps.sync.FolderStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The phone's own store of contacts, as far as [PhoneBridge] needs it: the entries of this
 * app's account in it, which every app of the phone sees, and the other contacts of the phone.
 * Android's is `ContactsContract`; the tests have one made up in memory.
 */
interface PhoneBook {
    /** One entry of the app's account. */
    class Entry(
        val id: Long,
        /** The name of the contact in [StoredContacts], or `null` for one another app has just made. */
        val key: String?,
        /** What [write] or [taken] left there. */
        val stamp: String?,
        /** Counts the changes to the entry. */
        val version: Long,
        /** Whether another app, or the phone app itself, changed it since [write] or [taken]. */
        val changed: Boolean,
        /** Whether it was deleted there; it stays in the list until [remove]. */
        val deleted: Boolean,
    )

    /** What is in an entry or a contact of the phone, and whether it has another picture than was written. */
    class Reading(val person: Person, val picture: PictureChange?)

    /** Whether the app has its account in the phone's store. The user may take it away in the system's settings. */
    val on: Boolean

    /** Makes the account, or takes it away with everything in it. */
    suspend fun turn(on: Boolean): Boolean

    suspend fun entries(): List<Entry>

    /** `null` for an entry that is gone. */
    suspend fun read(id: Long): Reading?

    /** Makes the entry [id] what [person] is, or a new one where that is `null`; [stamp] stays with it. */
    suspend fun write(id: Long?, key: String, stamp: String, person: Person, picture: ByteArray?)

    /** Says that [entry] is known as it was read; one that was changed again since stays changed. */
    suspend fun taken(entry: Entry, key: String, stamp: String)

    /** Takes an entry away for good. */
    suspend fun remove(id: Long)

    /** The contacts of the phone's other accounts that the app's account has not. */
    suspend fun others(): List<Long>

    /** The contact [id] of [others] with what all its accounts know of it. */
    suspend fun readOther(id: Long): Reading?

    /** Makes the entry [key] and the contact [id] of [others] one person on the phone. */
    suspend fun join(key: String, id: Long)
}

/**
 * Keeps the contacts of [source], which are on kpui-backend, in the phone's own store too
 * ([book]), so that calls and messages show their names and every contacts app can change them.
 * The files of [source] stay the truth: [exchange] takes what was changed on the phone into them
 * and then writes what is new in them to the phone.
 *
 * [folder] remembers that the two know each other. Without that, after the app's data were
 * deleted, everything on the phone would look as if it had been deleted on the server.
 */
class PhoneBridge(
    private val source: StoredContacts,
    private val book: PhoneBook,
    folder: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val store = source.store
    private val met = File(folder, ".kpui-phone")
    private val one = Mutex()

    /** Whether the contacts are in the phone's store. */
    val on: Boolean get() = book.on

    /** Brings both sides in step, once. Nothing happens while the account is not on the phone. */
    suspend fun exchange() = one.withLock {
        if (!book.on || !store.ready()) return@withLock
        collect()
        apply()
        // The store makes its folder with the first contact it writes, and there may be none yet.
        if (!met.isFile) store.writing { met.parentFile?.mkdirs(); met.writeText("") }
    }

    private suspend fun collect() {
        val strangers = !met.isFile
        var changed = false
        for (entry in book.entries()) {
            val key = entry.key
            val known = key?.let(store::item)
            if (entry.deleted) {
                if (known != null) changed = store.writing { store.remove(known.key) } != null || changed
                if (key == null || store.item(key) == null) book.remove(entry.id)
                continue
            }
            if (known == null) {
                // One made on the phone; or one the server has deleted, which apply() takes away.
                if (key != null && !strangers) continue
                val shelf = store.sorted.firstOrNull()?.key ?: FolderStore.FIRST
                val read = book.read(entry.id) ?: continue
                val name = key ?: Sync.uuid7(now())
                // One found again has less in it than the server's: without a time it gives way to that.
                val text = VCard.create(read.person, read.picture, name, if (key == null) now() else null)
                store.writing { store.write(name, shelf, text) } ?: continue
                book.taken(entry, name, stamp(text))
                changed = true
            } else if (entry.changed) {
                val read = book.read(entry.id) ?: continue
                val text = known.item.with(read.person, read.picture, now())
                val current = entry.stamp == stamp(known.text)
                if (text != known.text) {
                    store.writing { store.write(known.key, known.shelf, text) } ?: continue
                    changed = true
                }
                // Where the phone had not seen the file's last version yet, it still has to.
                book.taken(entry, known.key, if (current) stamp(text) else "")
            }
        }
        if (changed) store.changedHere()
    }

    private suspend fun apply() {
        val there = book.entries().filter { !it.deleted && it.key != null }.associateBy { it.key!! }
        val items = store.items
        val stale = withContext(Dispatchers.Default) {
            items.filter { val entry = there[it.key]; entry == null || (!entry.changed && entry.stamp != stamp(it.text)) }
        }
        for (kept in stale) {
            val picture = withContext(Dispatchers.Default) { kept.item.person; kept.item.photo }
            book.write(there[kept.key]?.id, kept.key, stamp(kept.text), kept.item.person, picture)
        }
        for ((key, entry) in there) if (store.item(key) == null) book.remove(entry.id)
    }

    /** How many contacts the phone has that are not among these. */
    suspend fun others(): Int = book.others().size

    /**
     * Copies the phone's other contacts to these, and says how many. The originals stay where they
     * are; the phone shows a contact and its copy as one, and the phone app changes both.
     */
    suspend fun copyOthers(): Int {
        val copied = LinkedHashMap<String, Long>()
        one.withLock {
            if (!book.on || !store.ready()) return 0
            val shelf = store.sorted.firstOrNull()?.key ?: FolderStore.FIRST
            for (id in book.others()) {
                val read = book.readOther(id) ?: continue
                val key = Sync.uuid7(now())
                val text = withContext(Dispatchers.Default) { VCard.create(read.person, read.picture, key, now()) }
                store.writing { store.write(key, shelf, text) } ?: break
                copied[key] = id
            }
        }
        if (copied.isEmpty()) return 0
        store.changedHere()
        exchange()
        for ((key, id) in copied) book.join(key, id)
        return copied.size
    }

    /** Puts the contacts on the phone. */
    suspend fun turnOn(): Boolean {
        if (!book.turn(true)) return false
        exchange()
        return true
    }

    /** Takes the contacts off the phone; they stay in the files. What was changed on the phone is taken along first. */
    suspend fun turnOff(): Boolean {
        exchange()
        return book.turn(false)
    }

    private fun stamp(text: String) = text.length.toString(16) + "-" + text.hashCode().toUInt().toString(16)
}
