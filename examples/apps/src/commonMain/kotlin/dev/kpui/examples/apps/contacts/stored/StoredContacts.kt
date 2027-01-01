package dev.kpui.examples.apps.contacts.stored

import dev.kpui.Image
import dev.kpui.Subscription
import dev.kpui.decodeImage
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.sync.FolderStore
import dev.kpui.examples.platform.Folder
import dev.kpui.examples.platform.sha1
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.waitingDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Contacts in a folder of this device's (APPS-ROADMAP.md, T7): a folder for each address book and
 * in it a vCard for each person, as khard and vdirsyncer keep them. A computer has no contacts
 * of its own as a phone does; these are its contacts, and [ContactsSync] keeps them in step with
 * kpui-backend. A person keeps everything another program wrote into the card.
 */
class StoredContacts(
    folder: Folder,
    private val now: () -> Long = systemClock::now,
    private val io: CoroutineDispatcher = waitingDispatcher,
    /** Whether there is an address book from the start. */
    starting: Boolean = true,
    /** What the app calls the place where these contacts are kept. */
    private val place: () -> String = { "This device" },
) : ContactSource {
    internal val store = FolderStore(folder, ".vcf", io, if (starting) first else null, ::VCard)

    // Pictures by the card they are in: a change of one person decodes one picture.
    private val photos = HashMap<VCard, Image?>()

    override val writes: Boolean get() = true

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
        return Contact(idOf(kept.key), called, card.numbers, card.starred, photo, card.emails, card.person.birthday)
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
            card.person.birthday,
        )
    }

    override suspend fun save(draft: ContactDraft): Long? {
        if (!store.ready()) return null
        val clean = draft.copy(name = draft.name.trim(), numbers = draft.numbers.filter { it.number.isNotBlank() }, emails = draft.emails.filter { it.address.isNotBlank() })
        val old = draft.id?.let { kept(it) ?: return null }
        val key = old?.key ?: FolderStore.newKey(now())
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
        /** The address book a device or an account starts with. */
        val first = FolderStore.Shelf(FolderStore.FIRST, "Contacts")

        /** The number an app knows the person of the file [key] by: the same after a restart. */
        fun idOf(key: String): Long =
            sha1(key.encodeToByteArray()).take(8).fold(0L) { number, byte -> (number shl 8) or (byte.toLong() and 0xFF) } and Long.MAX_VALUE
    }
}
