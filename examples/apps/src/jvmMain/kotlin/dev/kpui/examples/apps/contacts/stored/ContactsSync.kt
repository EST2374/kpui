package dev.kpui.examples.apps.contacts.stored

import dev.kpui.ParentElement
import dev.kpui.View
import dev.kpui.backend.Backend
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStore
import dev.kpui.backend.outdatedNote
import dev.kpui.examples.apps.CARD_EDGE
import dev.kpui.examples.apps.CARD_GAP
import dev.kpui.examples.apps.calendar.ICalendar
import dev.kpui.examples.apps.contacts.ContactsAccount
import dev.kpui.examples.apps.sync.FolderSync
import dev.kpui.examples.apps.sync.ShelvesCollection
import dev.kpui.examples.apps.sync.SyncedText
import dev.kpui.examples.apps.sync.accountView
import dev.kpui.mb
import dev.kpui.mx
import dev.kpui.px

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
        "contacts", "address_book_id", "vcard", VCardText, store, now, listen, StoredContacts.first,
    )

    /** The sync itself; its status shows on the account screen. */
    val sync: Sync get() = folder.sync

    /** Whether the contacts are on a server too. */
    val signedIn: Boolean get() = backend.signedIn

    /** The account as the contacts page shows it; on a phone with what [phone] offers. */
    fun account(phone: PhoneContacts? = null): ContactsAccount = object : ContactsAccount {
        override val signedIn: Boolean get() = this@ContactsSync.signedIn
        override fun view(onBack: () -> Unit): View = accountView(sync, backend, onBack, phone?.let { it::show })
        override fun note(place: ParentElement) = place.outdatedNote(sync) { mx(CARD_EDGE.px); mb(CARD_GAP.px) }
        override fun refresh() {
            phone?.refresh()
        }
    }

    /** Stops syncing; the account stays signed in. */
    fun release() = folder.release()

    companion object {
        /** Where the contacts are kept, as the app says it: on this [device], or on the account's server too. */
        fun place(backend: Backend, device: String): String = FolderSync.place(backend, device)
    }
}

/** The contract's rules for `contacts`. */
internal object VCardText : SyncedText {
    override fun uid(text: String): String? = VCard(text).uid

    // `REV` with and without the dashes and colons.
    override fun changedAt(text: String): String =
        ICalendar.read(text)?.line("REV")?.value?.filter { it.isLetterOrDigit() }?.uppercase().orEmpty()

    override fun merge(base: String, local: String, remote: String): String? = VCard.merge(base, local, remote)
}
