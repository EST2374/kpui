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
import dev.kpui.examples.apps.settings.LockShortcut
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
    fun theLockScreensShortcutsAreReadAndWrittenAsOneUiKeepsThem() {
        val pkg = "dev.kpui.examples.gallery"
        // As it was on the S24 on 2026-12-28, Samsung's phone and camera.
        val samsungs = """{"leftShortcut":{"component":"com.samsung.android.dialer/com.samsung.android.dialer.DialtactsActivity","enable":true},""" +
            """"rightShortcut":{"component":"com.sec.android.app.camera/com.sec.android.app.camera.Camera","enable":true},"version":"1.0"}"""
        assertEquals(LockShortcut.OTHER, LockShortcuts.read(samsungs, left = true, pkg))
        assertEquals(LockShortcut.OTHER, LockShortcuts.read(samsungs, left = false, pkg))
        assertNull(LockShortcuts.read(null, left = true, pkg), "a phone without them")
        assertNull(LockShortcuts.read("not json", left = true, pkg))

        val phone = LockShortcuts.with(samsungs, left = true, LockShortcut.PHONE, pkg)!!
        assertEquals(LockShortcut.PHONE, LockShortcuts.read(phone, left = true, pkg))
        assertEquals(LockShortcut.OTHER, LockShortcuts.read(phone, left = false, pkg), "the other side stays")
        assertTrue("\"version\":\"1.0\"" in phone, "and what else One UI keeps there")
        assertTrue("$pkg/dev.kpui.examples.android.PhoneActivity" in phone.replace("\\/", "/"))

        val both = LockShortcuts.with(phone, left = false, LockShortcut.CAMERA, pkg)!!
        assertEquals(LockShortcut.CAMERA, LockShortcuts.read(both, left = false, pkg))
        val none = LockShortcuts.with(both, left = false, LockShortcut.NONE, pkg)!!
        assertEquals(LockShortcut.NONE, LockShortcuts.read(none, left = false, pkg))
        assertEquals(LockShortcut.PHONE, LockShortcuts.read(none, left = true, pkg))
        assertNull(LockShortcuts.with(none, left = true, LockShortcut.OTHER, pkg), "another app is the maker's page to choose")
    }

    @Test
    fun onlyTheSideKeyIsHandedOverNotTheHomeButtonOrAnotherLauncher() {
        val own = "dev.kpui.examples.gallery"
        val homes = setOf(own, "com.sec.android.app.launcher")
        val asApp = setOf(Intent.CATEGORY_LAUNCHER)
        // Samsung's side key starts the launcher as an app, from the system.
        assertTrue(SideKeyStart.forwards(Intent.ACTION_MAIN, asApp, "android", homes, own))
        assertTrue(SideKeyStart.forwards(Intent.ACTION_MAIN, asApp, null, homes, own), "a sender Android does not name")
        // The home button, in whichever way it comes.
        assertFalse(SideKeyStart.forwards(Intent.ACTION_MAIN, setOf(Intent.CATEGORY_HOME), "android", homes, own))
        assertFalse(SideKeyStart.forwards(Intent.ACTION_MAIN, setOf(Intent.CATEGORY_HOME, Intent.CATEGORY_LAUNCHER), "android", homes, own))
        // kpui's icon tapped in Samsung's launcher, or kpui starting itself.
        assertFalse(SideKeyStart.forwards(Intent.ACTION_MAIN, asApp, "com.sec.android.app.launcher", homes, own))
        assertFalse(SideKeyStart.forwards(Intent.ACTION_MAIN, asApp, own, homes, own))
        assertFalse(SideKeyStart.forwards(Intent.ACTION_VIEW, asApp, "android", homes, own))
        assertFalse(SideKeyStart.forwards(Intent.ACTION_MAIN, null, "android", homes, own), "no category: a start of the activity itself")
        assertEquals(CameraActivity::class.java, SideKeyStart.target(dev.kpui.examples.apps.settings.SideKeyApp.Camera))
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
