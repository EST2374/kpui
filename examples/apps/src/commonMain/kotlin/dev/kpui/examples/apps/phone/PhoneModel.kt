package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker
import dev.kpui.examples.apps.contacts.ContactSource
import dev.kpui.examples.apps.contacts.ContactsModel
import dev.kpui.examples.apps.contacts.SampleContacts

/** The platform names of what the phone app asks for. */
object PhonePermissions {
    const val ReadContacts = "android.permission.READ_CONTACTS"
    const val ReadCallLog = "android.permission.READ_CALL_LOG"
}

/**
 * The phone app of APPS-ROADMAP.md (track T). It asks for the contacts and the call log (U1)
 * and lists the contacts (U3); the dial pad and the log follow (T1, T2).
 */
class PhoneModel(asker: PlatformAsker, source: ContactSource = SampleContacts()) : Entity() {
    /** Contacts and calls, which the dial pad's suggestions and the call log read. */
    val access = AccessModel(Need(listOf(PhonePermissions.ReadContacts, PhonePermissions.ReadCallLog)), asker)

    /** The phone's contacts, loaded once [access] allows it. */
    val contacts = ContactsModel(source)

    init {
        observe(access) { if (it.allowed) contacts.start() }
    }

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() = access.check()

    override fun release() {
        access.release()
        contacts.release()
        super.release()
    }
}
