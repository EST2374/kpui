package dev.kpui.examples.android

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/**
 * What every app does when it hands something to another app (OtherApps.kt): the first app that
 * answers is started, and when none does the user is told. On Robolectric's Android, where which
 * apps are installed is the test's to say (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class OtherAppsTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @BeforeTest
    fun onlyInstalledAppsAnswer() {
        // As on a phone: an intent that no app answers throws.
        shadowOf(app).checkActivities(true)
    }

    private fun install(packageName: String, answers: Intent) {
        val info = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                this.packageName = packageName
                name = "$packageName.Main"
                applicationInfo = ApplicationInfo().apply { this.packageName = packageName }
            }
        }
        shadowOf(app.packageManager).addResolveInfoForIntent(answers, info)
    }

    @Test
    fun aTapThatFindsNoAppSaysSo() {
        val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", "0170 9876543", null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        assertFalse(startOrTell(app, "This device has no app that makes calls", dial))
        assertEquals("This device has no app that makes calls", ShadowToast.getTextOfLatestToast())
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun theFirstAppThatAnswersIsStarted() {
        val clock = Intent("dev.kpui.clock.OPEN").setPackage("dev.kpui.clock").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val any = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/alarms")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        install("org.example.browser", any)

        assertTrue(startOrTell(app, NO_APP, clock, any), "kpui's clock is not installed, the browser is")
        assertEquals(Intent.ACTION_VIEW, shadowOf(app).nextStartedActivity.action)
        assertNull(ShadowToast.getTextOfLatestToast(), "nothing to say when something opened")

        install("dev.kpui.clock", clock)
        assertTrue(startFirst(app, clock, any))
        assertEquals("dev.kpui.clock.OPEN", shadowOf(app).nextStartedActivity.action, "the app named first, once it is there")
    }
}
