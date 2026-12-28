package dev.kpui.examples.android

import android.app.Application
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import dev.kpui.examples.apps.settings.Quiet
import dev.kpui.examples.apps.settings.QuietSchedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * What kpui reads from and writes to the phone's own settings: quiet hours as Android's rules,
 * the roles an app holds, and the values the launcher's search shows a developer. That a rule
 * really silences the phone, and what a maker's Android answers, are the emulator's and the
 * phone's (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class PhoneSettingsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)

    @Test
    fun quietHoursBecomeARuleOfAndroidsAndComeBackTheSame() {
        assertNull(QuietSchedules.read(app), "without Do not disturb access there is nothing to read")
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        assertEquals(emptyList(), QuietSchedules.read(app))

        // Monday to Friday, 22:30 to 6:45, only alarms.
        val nights = QuietSchedule(name = "Work nights", days = 0b0011111, start = 22 * 60 + 30, end = 6 * 60 + 45, quiet = Quiet.Alarms)
        val rule = QuietSchedules.ruleOf(app, nights)
        assertEquals("Work nights", rule.name)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALARMS, rule.interruptionFilter)
        assertEquals("2.3.4.5.6", rule.conditionId.getQueryParameter("days"), "the days as Android counts them, Sunday first")
        assertEquals("22.30", rule.conditionId.getQueryParameter("start"))
        assertEquals("6.45", rule.conditionId.getQueryParameter("end"))
        assertEquals(SettingsActivity::class.java.name, rule.configurationActivity?.className, "a tap on the rule in Android's settings opens kpui's")

        val id = manager.addAutomaticZenRule(rule)
        manager.addAutomaticZenRule(QuietSchedules.ruleOf(app, QuietSchedule(name = "Nap", days = 0b1000001, start = 13 * 60, end = 14 * 60, quiet = Quiet.Nothing, enabled = false)))
        val read = QuietSchedules.read(app)!!
        assertEquals(listOf("Nap", "Work nights"), read.map { it.name }, "by when they start")
        assertEquals(nights.copy(id = id), read[1])
        assertEquals(listOf(0b1000001, Quiet.Nothing, false), read[0].let { listOf(it.days, it.quiet, it.enabled) })
    }

    @Test
    fun theRolesSayWhichAppSendsMessages() {
        assertFalse(holdsRole(app, RoleManager.ROLE_DIALER))
        assertFalse(isSmsApp(app))
        assertNull(smsApp(app), "a phone without any SMS app")

        // Another app answers a new message: it is the phone's SMS app.
        val write = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
        shadowOf(app.packageManager).addResolveInfoForIntent(write, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = "org.example.sms"; name = "org.example.sms.Compose" }
        })
        assertEquals("org.example.sms", smsApp(app))

        shadowOf(app.getSystemService(RoleManager::class.java)).addHeldRole(RoleManager.ROLE_SMS)
        assertTrue(isSmsApp(app))
        assertEquals(app.packageName, smsApp(app), "the role comes first")
    }

    @Test
    fun theLaunchersSearchShowsWhatThePhoneGives() {
        fun values() = readDeviceValues(app).associate { it.label to it.value }
        assertFalse("Wireless debugging" in values(), "a value the phone does not give is left out")
        assertFalse("Battery temperature" in values())

        Settings.Global.putString(app.contentResolver, "adb_wifi_enabled", "1")
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_TEMPERATURE, 285))
        assertEquals("On", values()["Wireless debugging"])
        assertEquals("28.5 °C", values()["Battery temperature"])
        Settings.Global.putString(app.contentResolver, "adb_wifi_enabled", "0")
        assertEquals("Off", values()["Wireless debugging"])
    }
}
