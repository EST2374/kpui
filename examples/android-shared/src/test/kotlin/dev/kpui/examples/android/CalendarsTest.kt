package dev.kpui.examples.android

import android.Manifest
import android.app.Application
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The phone's calendars as the calendar app lists them (W12), from a provider made up for the
 * test, and the lengths of repeating events as the store writes them. Events, their repeats and
 * what another calendar app makes of what kpui wrote are the emulator's and the phone's
 * (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class CalendarsTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun calendar(id: Long, name: String?, account: String, type: String, access: Int, visible: Int = 1, color: Int = 0xFF3366CC.toInt()) = mapOf(
        Calendars._ID to id, Calendars.CALENDAR_DISPLAY_NAME to name, Calendars.CALENDAR_COLOR to color, Calendars.ACCOUNT_NAME to account,
        Calendars.ACCOUNT_TYPE to type, Calendars.CALENDAR_ACCESS_LEVEL to access, Calendars.VISIBLE to visible,
    )

    @Test
    fun thePhonesOwnCalendarComesFirst() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        Tables.at(CalendarContract.AUTHORITY).put(
            Calendars.CONTENT_URI,
            calendar(1, "Work", "anna@example.org", "org.example", Calendars.CAL_ACCESS_OWNER),
            calendar(2, "Holidays", "anna@example.org", "org.example", Calendars.CAL_ACCESS_READ, visible = 0),
            calendar(3, " ", "kpui", CalendarContract.ACCOUNT_TYPE_LOCAL, Calendars.CAL_ACCESS_OWNER),
        )
        val calendars = AndroidCalendars(app).calendars()
        assertEquals(listOf("3", "1", "2"), calendars.map { it.id }, "new events go to no one's cloud unless the user says so")
        assertEquals(listOf("Calendar", "Work", "Holidays"), calendars.map { it.name }, "one without a name still has one")
        assertEquals(listOf("This phone", "anna@example.org", "anna@example.org"), calendars.map { it.account })
        assertEquals(listOf(true, true, false), calendars.map { it.writable })
        assertEquals(listOf(true, true, false), calendars.map { it.shown })
        assertEquals(0x3366CC, calendars[1].color, "the colour without Android's alpha")
    }

    @Test
    fun aPhoneWithoutACalendarOfItsOwnIsOfferedOne() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        Tables.at(CalendarContract.AUTHORITY).put(Calendars.CONTENT_URI, calendar(1, "Work", "anna@example.org", "org.example", Calendars.CAL_ACCESS_OWNER))
        val calendars = AndroidCalendars(app).calendars()
        assertEquals(listOf("On this phone", "Work"), calendars.map { it.name })
        assertEquals("This phone", calendars.first().account)
        assertTrue(calendars.first().writable)
    }

    @Test
    fun aStoreThatRefusesReadsAsEmpty() = runBlocking {
        assertFalse(AndroidCalendars.allowed(app), "nothing granted yet")
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        assertTrue(AndroidCalendars.allowed(app))
        Tables.at(CalendarContract.AUTHORITY).refusal = SecurityException("Permission Denial: reading CalendarProvider2")
        assertEquals(emptyList(), AndroidCalendars(app).calendars(), "and the app goes on")
    }

    @Test
    fun lengthsOfRepeatingEventsAreWrittenAsTheStoreWantsThem() {
        assertEquals("P5400S", CalendarDuration.text(90 * 60_000L, allDay = false))
        assertEquals("P2D", CalendarDuration.text(2 * 86_400_000L, allDay = true))
        assertEquals(90 * 60_000L, CalendarDuration.millis("PT1H30M"))
        assertEquals(5_400_000L, CalendarDuration.millis("P5400S"))
        assertEquals(86_400_000L, CalendarDuration.millis("P1D"))
        assertEquals(8 * 86_400_000L, CalendarDuration.millis(" P1W1D "))
        assertEquals(-3_600_000L, CalendarDuration.millis("-PT1H"))
        assertNull(CalendarDuration.millis("an hour"))
        assertNull(CalendarDuration.millis(null))
    }
}
