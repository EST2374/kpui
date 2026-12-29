package dev.kpui.examples.android

import android.app.Application
import android.net.Uri
import android.provider.CallLog.Calls
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import dev.kpui.examples.apps.phone.CallType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The phone's call log and contacts as the phone app reads them (T2, U3), from providers made
 * up for the test. What Samsung's or another maker's store really returns, and writing a contact,
 * are the emulator's and the phone's (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class CallLogAndContactsTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun call(id: Long, number: String, type: Int, name: String? = null, shown: Int = Calls.PRESENTATION_ALLOWED, seconds: Int = 0) = mapOf(
        Calls._ID to id, Calls.NUMBER to number, Calls.TYPE to type, Calls.DATE to 1_700_000_000_000L + id, Calls.DURATION to seconds,
        Calls.CACHED_NAME to name, Calls.NUMBER_PRESENTATION to shown,
    )

    @Test
    fun theCallLogBecomesTheAppsCalls() = runBlocking {
        Tables.at("call_log").put(
            Calls.CONTENT_URI,
            call(9, "+49 151 23456789", Calls.MISSED_TYPE, "Anna Berg"),
            call(8, "0221 4455667", Calls.INCOMING_TYPE, name = "", seconds = 48),
            call(7, "-2", Calls.REJECTED_TYPE, shown = Calls.PRESENTATION_RESTRICTED),
            call(6, "0170 9876543", Calls.OUTGOING_TYPE, seconds = 312),
            call(5, "0170 9876543", Calls.BLOCKED_TYPE),
            call(4, "0170 9876543", Calls.ANSWERED_EXTERNALLY_TYPE),
        )
        val calls = AndroidCalls(app).calls()
        assertEquals(listOf(9L, 8L, 7L, 6L, 5L, 4L), calls.map { it.id })
        assertEquals(
            listOf(CallType.Missed, CallType.Incoming, CallType.Rejected, CallType.Outgoing, CallType.Blocked, CallType.Incoming),
            calls.map { it.type }, "a call answered on another device came in",
        )
        assertEquals("Anna Berg", calls[0].name)
        assertNull(calls[1].name, "an empty name is none")
        assertEquals("", calls[2].number, "a caller who hides the number has none to show or to call back")
        assertEquals(listOf(0, 48, 0, 312, 0, 0), calls.map { it.seconds })
    }

    @Test
    fun aNewCallIsToldToWhoeverWatchesTheLog() {
        Tables.at("call_log")
        var told = 0
        val watching = AndroidCalls(app).observe { told++ }
        app.contentResolver.notifyChange(Uri.withAppendedPath(Calls.CONTENT_URI, "12"), null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, told)
        watching.cancel()
        app.contentResolver.notifyChange(Calls.CONTENT_URI, null)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(1, told, "nobody is told once the app looked away")
    }

    @Test
    fun contactsComeWithWhatTheyAreReachedBy() = runBlocking {
        val store = Tables.at(ContactsContract.AUTHORITY)
        store.put(
            Phone.CONTENT_URI,
            mapOf(Phone.CONTACT_ID to 1L, Phone.NUMBER to "+49 151 23456789", Phone.NORMALIZED_NUMBER to "+4915123456789", Phone.TYPE to Phone.TYPE_MOBILE),
            // The same number once more, from a second account.
            mapOf(Phone.CONTACT_ID to 1L, Phone.NUMBER to "0151 23456789", Phone.NORMALIZED_NUMBER to "+4915123456789", Phone.TYPE to Phone.TYPE_MOBILE),
            mapOf(Phone.CONTACT_ID to 1L, Phone.NUMBER to "0221 4455667", Phone.NORMALIZED_NUMBER to null, Phone.TYPE to Phone.TYPE_WORK),
        )
        store.put(
            Email.CONTENT_URI,
            mapOf(Email.CONTACT_ID to 2L, Email.ADDRESS to "Ben@Example.org", Email.TYPE to Email.TYPE_HOME),
            mapOf(Email.CONTACT_ID to 2L, Email.ADDRESS to "ben@example.org", Email.TYPE to Email.TYPE_WORK),
            mapOf(Email.CONTACT_ID to 2L, Email.ADDRESS to " ", Email.TYPE to Email.TYPE_WORK),
        )
        store.put(
            Data.CONTENT_URI,
            mapOf(Data.CONTACT_ID to 1L, Event.START_DATE to "1990-05-17"),
            mapOf(Data.CONTACT_ID to 2L, Event.START_DATE to "--03-02"),
            mapOf(Data.CONTACT_ID to 2L, Event.START_DATE to "some day in spring"),
        )
        store.put(
            ContactsContract.Contacts.CONTENT_URI,
            mapOf(ContactsContract.Contacts._ID to 1L, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY to "Anna Berg", ContactsContract.Contacts.STARRED to 1),
            mapOf(ContactsContract.Contacts._ID to 2L, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY to "Ben Hoffmann", ContactsContract.Contacts.STARRED to 0),
            mapOf(ContactsContract.Contacts._ID to 3L, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY to null, ContactsContract.Contacts.STARRED to 0),
        )

        val contacts = AndroidContacts(app).contacts()
        assertEquals(listOf("Anna Berg", "Ben Hoffmann"), contacts.map { it.name }, "one without a name has nothing to show")
        val (anna, ben) = contacts
        assertEquals(listOf("+49 151 23456789", "0221 4455667"), anna.numbers.map { it.number }, "a number saved twice shows once")
        assertEquals(true, anna.starred)
        assertEquals("1990-05-17", anna.birthday)
        assertEquals(listOf("Ben@Example.org"), ben.emails.map { it.number }, "an address in other capitals is the same one")
        assertEquals("--03-02", ben.birthday, "a birthday without its year")
        assertEquals(emptyList(), ben.numbers)
    }

    @Test
    fun aNumberFindsItsContact() = runBlocking {
        val store = Tables.at(ContactsContract.AUTHORITY)
        val contacts = AndroidContacts(app)
        assertNull(contacts.lookup("0170 9876543"), "nobody has this number")
        store.put(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            mapOf(ContactsContract.PhoneLookup._ID to 4L, ContactsContract.PhoneLookup.DISPLAY_NAME to "Mia Schneider", ContactsContract.PhoneLookup.STARRED to 0),
        )
        val found = contacts.lookup("0170 9876543")
        assertEquals("Mia Schneider", found?.name)
        assertEquals(listOf("0170 9876543"), found?.numbers?.map { it.number })
        assertEquals("/phone_lookup/0170 9876543", store.asked.last(), "the number goes to the phone's own matching, signs and all")
    }
}
