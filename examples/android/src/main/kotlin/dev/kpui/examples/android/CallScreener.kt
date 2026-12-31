package dev.kpui.examples.android

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.examples.apps.phone.CallScreening

/**
 * Turns callers away before the phone rings (T6), while kpui is the default phone app and the
 * user asked for it under "Blocked numbers": callers who hide their number, and numbers that
 * are no contact's. Telecom asks it about every incoming call and waits a few seconds for the
 * answer; a call it does not turn away rings as ever. Blocked numbers never get here: the
 * system drops them itself.
 */
class CallScreener : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        val reject = try {
            rejects(details)
        } catch (e: RuntimeException) {
            // Whatever went wrong: a call that rings is the smaller harm.
            Log.w(TAG, "Could not look at a call", e)
            false
        }
        val response = CallResponse.Builder()
        if (reject) {
            // Turned away, yet in the list of calls: the user sees who was kept off.
            response.setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(true)
        }
        respondToCall(details, response.build())
    }

    private fun rejects(details: Call.Details): Boolean {
        if (Build.VERSION.SDK_INT >= 29 && details.callDirection != Call.Details.DIRECTION_INCOMING) return false
        val settings = Kpui.settings(STORE)
        val hidden = settings.boolean(CallScreening.Hidden) == true
        val strangers = settings.boolean(CallScreening.Strangers) == true
        if (!hidden && !strangers) return false
        val number = details.handle?.schemeSpecificPart.orEmpty()
        // Without the contacts nobody can be told from a stranger: everybody rings then.
        val known = number.isBlank() || !strangers || inContacts(number) != false
        return CallScreening.rejects(number, known, hidden, strangers)
    }

    // `null` where the app may not read the contacts.
    private fun inContacts(number: String): Boolean? {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { it.moveToFirst() }
    }

    companion object {
        /** The name of the phone app's settings, which hold what the user chose. */
        const val STORE = "phone"
        private const val TAG = "kpui-screening"
    }
}
