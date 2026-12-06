package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.Dates
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.SampleContacts

/** The platform names of what the phone app asks for. */
object PhonePermissions {
    const val ReadContacts = "android.permission.READ_CONTACTS"
    const val ReadCallLog = "android.permission.READ_CALL_LOG"
    const val CallPhone = "android.permission.CALL_PHONE"
}

/** The pages of the phone app, chosen in the bar at the bottom. */
enum class PhoneTab { Keypad, Recents, Contacts }

/**
 * The phone app of APPS-ROADMAP.md (track T). It asks for the contacts and the call log (U1),
 * lists the contacts (U3), dials (T1) and shows the calls (T2). Dialing needs neither, so the
 * keypad works before the app may read anything.
 */
class PhoneModel(
    asker: PlatformAsker,
    source: ContactSource = SampleContacts(),
    line: PhoneLine = SampleLine(),
    callLog: CallSource = SampleCalls(),
    dates: Dates = SampleDates(),
) : Entity() {
    /** Contacts and calls, which the dial pad's suggestions and the call log read. */
    val access = AccessModel(Need(listOf(PhonePermissions.ReadContacts, PhonePermissions.ReadCallLog)), asker)

    /** The phone's contacts, loaded once [access] allows it. */
    val contacts = ContactsModel(source)

    /** The call log, loaded once [access] allows it. */
    val calls = CallsModel(callLog, dates)

    /** The dial pad, which suggests from [contacts]. */
    val dial = DialModel(line, contacts, asker)

    /** The page shown. */
    var tab: PhoneTab by state(PhoneTab.Keypad)

    init {
        observe(access) {
            if (it.allowed) {
                contacts.start()
                calls.start()
            }
        }
    }

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() = access.check()

    override fun release() {
        access.release()
        contacts.release()
        dial.release()
        calls.release()
        super.release()
    }
}
