package dev.kpui.examples.apps.contacts.stored

import dev.kpui.Image
import dev.kpui.ParentElement
import dev.kpui.Subscription
import dev.kpui.View
import dev.kpui.backend.Backend
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStore
import dev.kpui.backend.outdatedNote
import dev.kpui.decodeImage
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.ContactsAccount
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.apps.sync.FolderSync
import dev.kpui.examples.apps.sync.ShelvesCollection
import dev.kpui.examples.apps.sync.accountView
import dev.kpui.mb
import dev.kpui.mx
import dev.kpui.px
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Contacts in a folder of this device's (APPS-ROADMAP.md, T7): a folder for each address book and
 * in it a vCard for each person, as khard and vdirsyncer keep them. A computer has no contacts
 * of its own as a phone does; these are its contacts, and [ContactsSync] keeps them in step with
 * kpui-backend. A person keeps everything another program wrote into the card.
 */
class StoredContacts(
    folder: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Whether there is an address book from the start. */
    starting: Boolean = true,
    /** What the app calls the place where these contacts are kept. */
    private val place: () -> String = { "This device" },
) : ContactSource {
    internal val store = FolderStore(folder, ".vcf", io, if (starting) ContactsSync.first else null, ::VCard)

    // Pictures by the card they are in: a change of one person decodes one picture.
    private val photos = HashMap<VCard, Image?>()

    override val writes: Boolean get() = true

    /** Nothing here needs to be called: a person may have an e-mail address only. */
    override val needsNumber: Boolean get() = false

    override suspend fun newContactHome(): String? = place()

    override suspend fun contacts(): List<Contact> {
        if (!store.ready()) return emptyList()
        val kept = store.items
        photos.keys.retainAll(kept.mapTo(HashSet()) { it.item })
        val known = HashMap(photos)
        val read = withContext(io) {
            kept.map { it to if (it.item in known) known[it.item] else picture(it.item) }
                .map { (kept, photo) -> Triple(kept.item, photo, contact(kept, photo)) }
                .sortedBy { it.third.name.lowercase() }
        }
        for ((card, photo, _) in read) photos[card] = photo
        return read.map { it.third }
    }

    private fun picture(card: VCard): Image? = card.photo?.let {
        try {
            decodeImage(it)
        } catch (e: Exception) {
            // No picture this platform knows: the initials show.
            null
        }
    }

    private fun contact(kept: FolderStore.Kept<VCard>, photo: Image?): Contact {
        val card = kept.item
        val called = card.name.ifEmpty { card.numbers.firstOrNull()?.number ?: card.emails.firstOrNull()?.number ?: "No name" }
        return Contact(idOf(kept.key), called, card.numbers, card.starred, photo, card.emails)
    }

    override suspend fun lookup(number: String): Contact? {
        if (!store.ready()) return null
        return store.items.firstOrNull { kept -> kept.item.numbers.any { PhoneNumbers.sameAnywhere(it.number, number) } }?.let { contact(it, photos[it.item]) }
    }

    private fun kept(id: Long) = store.items.firstOrNull { idOf(it.key) == id }

    override suspend fun draft(id: Long): ContactDraft? {
        if (!store.ready()) return null
        val card = kept(id)?.item ?: return null
        return ContactDraft(
            id, card.name, card.numbers.mapIndexed { index, it -> DraftNumber(it.number, it.label, index.toLong()) }, card.starred,
            card.emails.mapIndexed { index, it -> DraftEmail(it.number, it.label, index.toLong()) },
        )
    }

    override suspend fun save(draft: ContactDraft): Long? {
        if (!store.ready()) return null
        val clean = draft.copy(name = draft.name.trim(), numbers = draft.numbers.filter { it.number.isNotBlank() }, emails = draft.emails.filter { it.address.isNotBlank() })
        val old = draft.id?.let { kept(it) ?: return null }
        val key = old?.key ?: Sync.uuid7(now())
        val book = old?.shelf ?: store.sorted.firstOrNull()?.key ?: return null
        return store.writing {
            store.write(key, book, old?.item?.with(clean, now()) ?: VCard.create(clean, key, now()))
            idOf(key)
        }?.also { store.changedHere() }
    }

    override suspend fun delete(id: Long): Boolean {
        if (!store.ready()) return false
        val kept = kept(id) ?: return false
        return store.writing { store.remove(kept.key); true }?.also { store.changedHere() } == true
    }

    override fun observe(onChange: () -> Unit): Subscription = store.observe(onChange)

    internal companion object {
        /** The number an app knows the person of the file [key] by: the same after a restart. */
        fun idOf(key: String): Long =
            ByteBuffer.wrap(MessageDigest.getInstance("SHA-1").digest(key.toByteArray())).long and Long.MAX_VALUE
    }
}

/**
 * The contacts of [source] on kpui-backend (its roadmap B13): with an account signed in, they are the
 * same on all its devices and in every program that reads the server's CardDAV.
 */
class ContactsSync(
    source: StoredContacts,
    /** The account, shared with the app's other users of the backend. */
    val backend: Backend,
    store: SyncStore,
    now: () -> Long = System::currentTimeMillis,
    listen: Boolean = true,
) {
    private val folder = FolderSync(
        source.store, backend, ShelvesCollection("address_books", source.store, backend, "Contacts"),
        "contacts", "address_book_id", "vcard", VCardText, store, now, listen, first,
    )

    /** The sync itself; its status shows on the account screen. */
    val sync: Sync get() = folder.sync

    /** Whether the contacts are on a server too. */
    val signedIn: Boolean get() = backend.signedIn

    /** The account as the contacts page shows it; on a phone with what [phone] offers. */
    fun account(phone: PhoneContacts? = null): ContactsAccount = object : ContactsAccount {
        override val signedIn: Boolean get() = this@ContactsSync.signedIn
        override fun view(onBack: () -> Unit): View = accountView(sync, backend, onBack, phone?.let { it::show })
        override fun note(place: ParentElement) = place.outdatedNote(sync) { mx(16.px); mb(8.px) }
        override fun refresh() {
            phone?.refresh()
        }
    }

    /** Stops syncing; the account stays signed in. */
    fun release() = folder.release()

    companion object {
        /** The address book a device or an account starts with. */
        internal val first = FolderStore.Shelf(FolderStore.FIRST, "Contacts")

        /** Where the contacts are kept, as the app says it: on this [device], or on the account's server too. */
        fun place(backend: Backend, device: String): String = FolderSync.place(backend, device)
    }
}
