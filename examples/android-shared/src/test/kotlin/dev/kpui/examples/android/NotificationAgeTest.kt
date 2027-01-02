package dev.kpui.examples.android

import android.app.Application
import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** From when the age of a notification in kpui's panel counts: its own time, if it shows one. */
@RunWith(RobolectricTestRunner::class)
class NotificationAgeTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun posted(build: Notification.Builder.() -> Unit): StatusBarNotification {
        val notification = Notification.Builder(app, "calls").setSmallIcon(android.R.drawable.sym_call_missed).apply(build).build()
        @Suppress("DEPRECATION") // The one constructor an app may call.
        return StatusBarNotification("dialer", "dialer", 1, null, Process.myUid(), 0, 0, notification, Process.myUserHandle(), POSTED)
    }

    @Test
    fun aMissedCallIsAsOldAsTheCallAndNotAsItsNotification() {
        assertEquals(POSTED - 20 * HOUR, posted { setWhen(POSTED - 20 * HOUR); setShowWhen(true) }.shownTime(NOW))
    }

    @Test
    fun withoutATimeOfItsOwnItIsAsOldAsItsPosting() {
        assertEquals(POSTED, posted { setWhen(POSTED - 20 * HOUR); setShowWhen(false) }.shownTime(NOW))
        // Not asked to show it: an app's mere default is no statement.
        assertEquals(POSTED, posted { setWhen(POSTED - 20 * HOUR) }.shownTime(NOW))
        assertEquals(POSTED, posted { setWhen(0); setShowWhen(true) }.shownTime(NOW))
        // An appointment in two hours.
        assertEquals(POSTED, posted { setWhen(NOW + 2 * HOUR); setShowWhen(true) }.shownTime(NOW))
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val NOW = 1_798_830_000_000L
        const val POSTED = NOW - HOUR
    }
}
