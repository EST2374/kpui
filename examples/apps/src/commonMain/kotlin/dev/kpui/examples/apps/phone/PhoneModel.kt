package dev.kpui.examples.apps.phone

import dev.kpui.Entity
import dev.kpui.examples.apps.AccessModel
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.PlatformAsker

/** The platform names of what the phone app asks for. */
object PhonePermissions {
    const val ReadContacts = "android.permission.READ_CONTACTS"
    const val ReadCallLog = "android.permission.READ_CALL_LOG"
}

/**
 * The phone app of APPS-ROADMAP.md (track T). So far it knows only whether it may read the
 * contacts and the call log (U1); the dial pad, the log and the contacts follow (T1, T2, U3).
 */
class PhoneModel(asker: PlatformAsker) : Entity() {
    /** Contacts and calls, which the dial pad's suggestions and the call log read. */
    val access = AccessModel(Need(listOf(PhonePermissions.ReadContacts, PhonePermissions.ReadCallLog)), asker)

    /** Looks at what is allowed: when the app starts and each time it comes to the front. */
    fun resume() = access.check()

    override fun release() {
        access.release()
        super.release()
    }
}
