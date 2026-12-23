package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactEditorModel
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.SampleContacts

/** The platform names of what the phone app asks for. */
object PhonePermissions {
    const val ReadContacts = "android.permission.READ_CONTACTS"
    const val ReadCallLog = "android.permission.READ_CALL_LOG"
    const val CallPhone = "android.permission.CALL_PHONE"
}

/** The key of the page shown last, in the phone app's [SettingsStore]. */
private const val TAB = "tab"

/** The pages of the phone app, chosen in the bar at the bottom. */
enum class PhoneTab { Keypad, Recents, Contacts }

/**
 * The phone app of APPS-ROADMAP.md (track T). It asks for the contacts and the call log (U1),
 * lists the contacts (U3), dials (T1) and shows the calls (T2). Dialing needs neither, so the
 * keypad works before the app may read anything.
 */
class PhoneModel(
    private val asker: PlatformAsker,
    private val source: ContactSource = SampleContacts(),
    private val line: PhoneLine = SampleLine(),
    callLog: CallSource = SampleCalls(),
    dates: Dates = SampleDates(),
    /** What outlives the app (U2): the page it showed last. */
    private val settings: SettingsStore = SettingsStore.inMemory(),
    /**
     * Whether this is a computer's contacts app: only the page of the contacts, which are the
     * app's own and need no permission, without calls and messages.
     */
    val contactsOnly: Boolean = false,
) : Entity() {
    /** Contacts and calls, which the dial pad's suggestions and the call log read. */
    val access = AccessModel(Need(listOf(PhonePermissions.ReadContacts, PhonePermissions.ReadCallLog)), asker)

    /** The phone's contacts, loaded once [access] allows it. */
    val contacts = ContactsModel(source)

    /** The call log, loaded once [access] allows it. */
    val calls = CallsModel(callLog, dates)

    /** The dial pad, which suggests from [contacts]. */
    val dial = DialModel(line, contacts, asker)

    /** The page shown; the app opens on the one shown last, as the phone's own app does. */
    var tab: PhoneTab by saved(TAB, PhoneTab.Keypad, settings, encode = { it.name }, decode = { name -> PhoneTab.entries.find { it.name == name } })

    /** Whether the contacts may be shown. */
    val showsContacts: Boolean get() = contactsOnly || access.allowed

    /** The id of the contact whose page is open over the contacts (T7), or `null`. */
    var contactId: Long? by state(null)
        private set

    /** The contact whose page is open, while it still exists. */
    val openContact: Contact? get() {
        val id = contactId ?: return null
        return contacts.contacts.firstOrNull { it.id == id }
    }

    /** Opens [contact]'s page, from the contacts or from a call. */
    fun open(contact: Contact) {
        contactId = contact.id
        tab = PhoneTab.Contacts
    }

    /** Back from a contact's page to the list. */
    fun closeContact() {
        contactId = null
    }

    /** The calls with any of [contact]'s numbers, newest first. */
    fun callsWith(contact: Contact): List<CallEntry> =
        calls.calls.filter { call -> call.number.isNotEmpty() && contact.numbers.any { PhoneNumbers.sameAnywhere(it.number, call.number) } }

    /** The contact a call was with, when it is one of the contacts. */
    fun contactFor(call: CallEntry): Contact? {
        if (call.number.isEmpty()) return null
        return contacts.contacts.firstOrNull { c -> c.numbers.any { PhoneNumbers.sameAnywhere(it.number, call.number) } }
    }

    /** Starts a text message to [number]. */
    fun message(number: String) = line.message(number)

    /** kpui's own editor while it is open over the pages (T7), or `null`. */
    var editor: ContactEditorModel? by state(null)
        private set

    /**
     * Opens the editor for [contact], or for a new contact holding [number]: kpui's own where
     * the contacts can be written, the platform's where not.
     */
    fun edit(contact: Contact?, number: String = "") {
        if (!source.writes) {
            source.edit(contact?.id, number)
            return
        }
        editor?.release()
        val deleted = {
            // Back on the list, read again without the contact.
            closeEditor()
            contactId = null
            contacts.start()
        }
        editor = ContactEditorModel(source, asker, contact?.id, number, deleted) { saved ->
            closeEditor()
            if (saved != null) {
                // The saved contact's page, on the list it is read into again.
                contactId = saved
                tab = PhoneTab.Contacts
                contacts.start()
            }
        }
    }

    /** Leaves kpui's editor without saving. */
    fun closeEditor() {
        editor?.release()
        editor = null
    }

    /**
     * Goes on in the platform's editor, which knows what kpui's does not: the photo, an
     * address, a birthday. What was typed here and not saved is dropped.
     */
    fun editElsewhere() {
        val open = editor ?: return
        val number = open.numbers.firstOrNull { it.number.isNotBlank() }?.number ?: ""
        closeEditor()
        source.edit(open.id, if (open.id == null) number else "")
    }

    init {
        if (contactsOnly) tab = PhoneTab.Contacts
        observe(access) {
            if (it.allowed) {
                contacts.start()
                calls.start()
            }
        }
    }

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() = if (contactsOnly) contacts.start() else access.check()

    override fun release() {
        editor?.release()
        access.release()
        contacts.release()
        dial.release()
        calls.release()
        super.release()
    }
}
