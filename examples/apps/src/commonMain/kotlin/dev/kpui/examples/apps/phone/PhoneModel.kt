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
import dev.kpui.examples.apps.messages.BlockedNumbers
import dev.kpui.examples.apps.messages.MemoryBlockedNumbers
import dev.kpui.examples.apps.messages.sameSender
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** The platform names of what the phone app asks for. */
object PhonePermissions {
    const val ReadContacts = "android.permission.READ_CONTACTS"
    const val ReadCallLog = "android.permission.READ_CALL_LOG"
    const val CallPhone = "android.permission.CALL_PHONE"
}

/** The key of the page shown last, in the phone app's [SettingsStore]. */
private const val TAB = "tab"

/** How long the app says that something did not work. */
private const val SAID_MILLIS = 5000L

/**
 * The keys under which the phone app keeps which callers the phone turns away by itself (T6).
 * Android's call screening reads them while the app is closed.
 */
object CallScreening {
    /** `true` while calls that hide their number are turned away. */
    const val Hidden = "reject-hidden"

    /** `true` while calls from numbers that are no contact's are turned away. */
    const val Strangers = "reject-strangers"

    /**
     * Whether a call from [number] (empty when the caller hid it) is turned away: [inContacts]
     * says whether the number is one of a contact.
     */
    fun rejects(number: String, inContacts: Boolean, hidden: Boolean, strangers: Boolean): Boolean =
        if (number.isBlank()) hidden else strangers && !inContacts
}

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
    /**
     * The phone's list of blocked numbers (T6), which the messages share (S6); `null` where
     * the platform keeps none.
     */
    private val blocker: BlockedNumbers? = MemoryBlockedNumbers(),
    /**
     * Whether this is the phone's default phone app, which alone may read and change that list
     * and turn callers away.
     */
    private val isDefault: () -> Boolean = { true },
) : Entity() {
    /** Contacts and calls, which the dial pad's suggestions and the call log read. */
    val access = AccessModel(Need(listOf(PhonePermissions.ReadContacts, PhonePermissions.ReadCallLog)), asker)

    /** The phone's contacts, loaded once [access] allows it. */
    val contacts = ContactsModel(source)

    /** The call log, loaded once [access] allows it. */
    val calls = CallsModel(callLog, dates)

    /** The dial pad, which suggests from [contacts]. */
    val dial = DialModel(line, contacts, asker, settings)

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

    // The page a contact was opened from when that was not the contacts: the calls, to which back returns.
    private var openedFrom: PhoneTab? = null

    /** Opens [contact]'s page, from the contacts or from a call. */
    fun open(contact: Contact) = openPage(contact.id, from = tab.takeIf { it != PhoneTab.Contacts })

    private fun openPage(id: Long, from: PhoneTab?) {
        openedFrom = from
        contactId = id
        tab = PhoneTab.Contacts
    }

    /** Back from a contact's page to where it was opened: the list, or the calls. */
    fun closeContact() {
        contactId = null
        openedFrom?.let { tab = it }
        openedFrom = null
    }

    /** Shows [page], as its tab does; the one that shows already goes back to its start. */
    fun show(page: PhoneTab) {
        openedFrom = null
        if (tab == page) contactId = null
        tab = page
    }

    /** The calls with any of [contact]'s numbers, newest first. */
    fun callsWith(contact: Contact): List<CallEntry> =
        calls.calls.filter { call -> call.number.isNotEmpty() && contact.numbers.any { PhoneNumbers.sameAnywhere(it.number, call.number) } }

    /** The contact a call was with, when it is one of the contacts. */
    fun contactFor(call: CallEntry): Contact? {
        if (call.number.isEmpty()) return null
        return contacts.contacts.firstOrNull { c -> c.numbers.any { PhoneNumbers.sameAnywhere(it.number, call.number) } }
    }

    // -----------------------------------------------------------------------------------------
    // Blocked numbers and callers turned away (T6)
    // -----------------------------------------------------------------------------------------

    /** Whether the app has a list of blocked numbers to show. */
    val blocks: Boolean get() = blocker != null && !contactsOnly

    /** Whether the list can be changed now: only by the phone's default phone app. */
    var canBlock: Boolean by state(true)
        private set

    /** The blocked numbers, as they were entered. */
    var blocked: List<String> by state(emptyList())
        private set

    /** Whether the page of the blocked numbers lies over the pages. */
    var showsBlocked: Boolean by state(false)

    /** Whether calls that hide their number are turned away. */
    var rejectsHidden: Boolean by saved(CallScreening.Hidden, false, settings)

    /** Whether calls from numbers that are no contact's are turned away. */
    var rejectsStrangers: Boolean by saved(CallScreening.Strangers, false, settings)

    /** What the app has to say after something did not work, for a few seconds. */
    var said: String? by state(null)
        private set
    private var saying: Job? = null

    /** Shows [text] for a few seconds. */
    fun say(text: String) {
        saying?.cancel()
        said = text
        saying = launch {
            delay(SAID_MILLIS)
            said = null
        }
    }

    /** Whether [number] is on the list of blocked numbers, in any of its forms. */
    fun isBlocked(number: String): Boolean = number.isNotBlank() && blocked.any { sameSender(it, number) }

    /** Blocks [number]: the phone then keeps its calls and messages away, from every app. */
    fun block(number: String) {
        val list = blocker ?: return
        val entered = number.trim()
        if (entered.isEmpty() || isBlocked(entered)) return
        if (!mayChangeBlocked()) return
        blocked = blocked + entered
        launch {
            if (!list.block(entered)) say("The phone did not take this number onto its list.")
            loadBlocked()
        }
    }

    /** Takes [number] off the list of blocked numbers. */
    fun unblock(number: String) {
        val list = blocker ?: return
        if (!mayChangeBlocked()) return
        blocked = blocked.filter { !sameSender(it, number) }
        launch {
            list.unblock(number)
            loadBlocked()
        }
    }

    private fun mayChangeBlocked(): Boolean {
        canBlock = isDefault()
        if (!canBlock) say("Only the phone's default phone app can block numbers. Make kpui Phone the default first.")
        return canBlock
    }

    // Reads the list again; only the default app may, so it is empty for any other.
    private fun loadBlocked() {
        val list = blocker ?: return
        canBlock = isDefault()
        if (!canBlock) {
            blocked = emptyList()
            return
        }
        launch { blocked = list.numbers() }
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
            // Back where the contact was opened, on a list read again without it.
            closeEditor()
            closeContact()
            contacts.start()
        }
        editor = ContactEditorModel(source, asker, contact?.id, number, deleted) { saved ->
            closeEditor()
            if (saved != null) {
                // The saved contact's page, on the list it is read into again.
                openPage(saved, from = if (tab == PhoneTab.Contacts) openedFrom else tab)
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
     * address. What was typed here and not saved is dropped.
     */
    fun editElsewhere() {
        val open = editor ?: return
        val number = open.numbers.firstOrNull { it.number.isNotBlank() }?.number ?: ""
        closeEditor()
        source.edit(open.id, if (open.id == null) number else "")
    }

    init {
        if (contactsOnly) tab = PhoneTab.Contacts
        if (!contactsOnly) loadBlocked()
        dial.onSay = ::say
        observe(access) {
            if (it.allowed) {
                contacts.start()
                calls.start()
            }
        }
    }

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() {
        if (contactsOnly) {
            contacts.start()
            return
        }
        access.check()
        dial.refreshSims()
        loadBlocked()
    }

    override fun release() {
        editor?.release()
        access.release()
        contacts.release()
        dial.release()
        calls.release()
        super.release()
    }
}
