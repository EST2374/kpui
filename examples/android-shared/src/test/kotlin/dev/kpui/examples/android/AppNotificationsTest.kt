package dev.kpui.examples.android

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ActivityInfo
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Notification
import dev.kpui.NotificationChannel
import dev.kpui.android.AndroidNotifications
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.app.Notification as SystemNotification

/**
 * What an app's notification says once it is Android's (AppNotifications.kt): its words, its
 * channel, and in the development build, where all apps are one package, which app it is from.
 * How Android and a maker's status bar then draw it is the emulator's and the phone's
 * (docs/ANDROID-TESTING.md).
 */
@OptIn(ExperimentalKpuiApi::class)
@RunWith(RobolectricTestRunner::class)
class AppNotificationsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val steps = NotificationChannel("steps", "Steps of the day")
    private val reached = Notification("goal", steps, "8,000 steps", "You reached today's goal.")

    private fun notifications(activity: Class<out android.app.Activity>) =
        AppNotifications(app, activity, android.R.drawable.ic_dialog_info, open = { Intent(app, activity) })

    // An activity of the package with a name of its own, as the development APK's manifest gives each app.
    private fun install(activity: Class<*>, label: String) {
        app.applicationInfo.nonLocalizedLabel = "kpui"
        shadowOf(app.packageManager).addOrUpdateActivity(ActivityInfo().apply {
            packageName = app.packageName
            name = activity.name
            nonLocalizedLabel = label
            applicationInfo = app.applicationInfo
        })
    }

    @Test
    fun aNotificationSaysWhichOfThePackagesAppsItIsFrom() {
        install(HealthActivity::class.java, "kpui Health")
        val built = notifications(HealthActivity::class.java).build(reached)
        assertEquals("8,000 steps", built.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString())
        assertEquals("You reached today's goal.", built.extras.getCharSequence(SystemNotification.EXTRA_TEXT).toString())
        assertEquals("Health", built.extras.getCharSequence(SystemNotification.EXTRA_SUB_TEXT).toString(), "\"kpui · Health\", not \"kpui · kpui Health\"")
        assertEquals("kpui Health", built.extras.getString(AppNotifications.EXTRA_APP), "for kpui's own notification panel")
        assertEquals("steps", built.channelId)
        assertEquals("Steps of the day", manager.getNotificationChannel("steps").name.toString(), "the channel is made with the first notification")
    }

    @Test
    fun anAppInAPackageOfItsOwnShowsItAsItComes() {
        // A released app: the activity carries the package's own name.
        install(ClockActivity::class.java, "kpui")
        val built = notifications(ClockActivity::class.java).build(reached)
        assertEquals("8,000 steps", built.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString())
        assertNull(built.extras.getCharSequence(SystemNotification.EXTRA_SUB_TEXT))
        assertNull(built.extras.getString(AppNotifications.EXTRA_APP))
    }

    @Test
    fun postedAndTakenBackUnderTheSameNumber() {
        install(HealthActivity::class.java, "kpui Health")
        val host = notifications(HealthActivity::class.java)
        host.post(reached)
        val shown = shadowOf(manager).allNotifications.single()
        assertEquals("8,000 steps", shown.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString())
        assertEquals(shown, shadowOf(manager).getNotification(AndroidNotifications.androidId("goal")))
        // The same id again takes the place of the first one.
        host.post(Notification("goal", steps, "9,000 steps"))
        assertEquals(listOf("9,000 steps"), shadowOf(manager).allNotifications.map { it.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString() })
        host.cancel("goal")
        assertEquals(emptyList(), shadowOf(manager).allNotifications)
    }
}
