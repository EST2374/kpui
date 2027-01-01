package dev.kpui.examples.android

import android.Manifest
import android.app.Application
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import dev.kpui.examples.apps.calendar.EditScope
import dev.kpui.examples.apps.calendar.EventDraft
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * What the contacts and the calendar app hand the phone's stores when something new is saved:
 * the rows and their values, written down by a store made up for the test. What the real stores
 * make of them (a name split into its parts, an event's repeats), and changing or deleting what
 * is there, are the emulator's and the phone's (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class WritingTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val zone = TimeZone.getDefault()

    @BeforeTest
    fun vienna() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Vienna"))

    @AfterTest
    fun back() = TimeZone.setDefault(zone)

    @Test
    fun aNewContactGoesToTheStoreInOneBatch() = runBlocking {
        val store = Tables.at(ContactsContract.AUTHORITY)
        // The contact Android makes of the raw one.
        store.put(RawContacts.CONTENT_URI, mapOf(RawContacts.CONTACT_ID to 31L))
        val saved = AndroidContacts(app).save(
            ContactDraft(
                name = "Mia Schneider", starred = true, birthday = "--03-02",
                numbers = listOf(DraftNumber("0170 9876543", "Mobile"), DraftNumber("0221 4455667", "Shop")),
                emails = listOf(DraftEmail("mia@example.org", "Home")),
            ),
        )
        assertEquals(31L, saved, "the editor goes on with the contact, not with the row")

        val rows = store.inserted
        assertEquals(listOf("/raw_contacts", "/data", "/data", "/data", "/data", "/data"), rows.map { it.first })
        assertEquals(1, rows[0].second.getAsInteger(RawContacts.STARRED))
        assertEquals(setOf(1L), rows.drop(1).map { it.second.getAsLong(Data.RAW_CONTACT_ID) }.toSet(), "every row belongs to the new contact")
        assertEquals(
            listOf(StructuredName.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Phone.CONTENT_ITEM_TYPE, Email.CONTENT_ITEM_TYPE, Event.CONTENT_ITEM_TYPE),
            rows.drop(1).map { it.second.getAsString(Data.MIMETYPE) },
        )
        assertEquals("Mia Schneider", rows[1].second.getAsString(StructuredName.DISPLAY_NAME))
        assertEquals(Phone.TYPE_MOBILE, rows[2].second.getAsInteger(Phone.TYPE))
        assertEquals("0170 9876543", rows[2].second.getAsString(Phone.NUMBER))
        assertEquals(Phone.TYPE_CUSTOM, rows[3].second.getAsInteger(Phone.TYPE), "a label of the user's own")
        assertEquals("Shop", rows[3].second.getAsString(Phone.LABEL))
        assertEquals("mia@example.org", rows[4].second.getAsString(Email.ADDRESS))
        assertEquals(Event.TYPE_BIRTHDAY, rows[5].second.getAsInteger(Event.TYPE))
        assertEquals("--03-02", rows[5].second.getAsString(Event.START_DATE))
    }

    @Test
    fun aStoreThatRefusesAContactSavesNothing() = runBlocking {
        Tables.at(ContactsContract.AUTHORITY).refusal = SecurityException("Permission Denial: writing ContactsProvider2")
        assertNull(AndroidContacts(app).save(ContactDraft(name = "Mia Schneider")), "the editor stays open and says so")
    }

    @Test
    fun aNewEventGoesToItsCalendarWithItsReminders() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val store = Tables.at(CalendarContract.AUTHORITY)
        // A draft counts the minutes as the wall clock shows them: 15 January 2027, 10:30.
        val start = JANUARY_15 * 1440L + 10 * 60 + 30
        val saved = AndroidCalendars(app).save(
            EventDraft(calendar = "3", title = "Dentist", start = start, end = start + 45, location = "Ring 4", notify = listOf(10, 60)),
            EditScope.All,
        )
        assertEquals("1", saved)

        val (path, event) = store.inserted.first()
        assertEquals("/events", path)
        assertEquals(3L, event.getAsLong(Events.CALENDAR_ID))
        assertEquals("Dentist", event.getAsString(Events.TITLE))
        assertEquals("Ring 4", event.getAsString(Events.EVENT_LOCATION))
        val inVienna = (start - 60) * 60_000L
        assertEquals(inVienna, event.getAsLong(Events.DTSTART), "the moment it is 10:30 in Vienna, an hour ahead of UTC in winter")
        assertEquals(inVienna + 45 * 60_000L, event.getAsLong(Events.DTEND))
        assertEquals(0, event.getAsInteger(Events.ALL_DAY))
        assertEquals("Europe/Vienna", event.getAsString(Events.EVENT_TIMEZONE))
        assertNull(event.getAsString(Events.RRULE), "it comes once")

        assertEquals(listOf("/reminders"), store.deleted, "old reminders go before the new ones are written")
        val reminders = store.inserted.drop(1)
        assertEquals(listOf("/reminders", "/reminders"), reminders.map { it.first })
        assertEquals(listOf(10, 60), reminders.map { it.second.getAsInteger(Reminders.MINUTES) })
        assertEquals(setOf(1L), reminders.map { it.second.getAsLong(Reminders.EVENT_ID) }.toSet())
        assertEquals(setOf(Reminders.METHOD_ALERT), reminders.map { it.second.getAsInteger(Reminders.METHOD) }.toSet())
    }

    @Test
    fun aDayLongEventIsKeptInUtcAsTheStoreWantsIt() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val store = Tables.at(CalendarContract.AUTHORITY)
        val day = JANUARY_15 * 1440L
        AndroidCalendars(app).save(EventDraft(calendar = "3", title = "Trip", start = day, end = day + 1440, allDay = true), EditScope.All)
        val event = store.inserted.first().second
        assertEquals(1, event.getAsInteger(Events.ALL_DAY))
        assertEquals("UTC", event.getAsString(Events.EVENT_TIMEZONE))
        assertEquals(JANUARY_15 * 86_400_000L, event.getAsLong(Events.DTSTART), "midnight in UTC, whatever the phone's zone")
        assertEquals((JANUARY_15 + 1) * 86_400_000L, event.getAsLong(Events.DTEND))
    }

    @Test
    fun anEventWithoutACalendarIsNotWritten() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val store = Tables.at(CalendarContract.AUTHORITY)
        assertNull(AndroidCalendars(app).save(EventDraft(calendar = "", title = "Dentist", start = 0L, end = 1L), EditScope.All))
        assertEquals(emptyList(), store.inserted)
    }

    private companion object {
        // Days from 1970 to 15 January 2027.
        const val JANUARY_15 = 20_833L
    }
}
