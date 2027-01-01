package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import dev.kpui.examples.apps.launcher.AppJob
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The step counter's widget as the home screen is given it, and in which app something opens
 * once the user chose one on "Your apps". How the widget's picture looks on a home screen is the
 * emulator's and the phone's (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class WidgetsAndChosenAppsTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    @Test
    fun theStepsWidgetIsDrawnAndWaitsForMidnightWithoutWakingThePhone() {
        val manager = AppWidgetManager.getInstance(app)
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        StepsWidgets.update(app)
        assertNull(alarms.peekNextScheduledAlarm(), "no widget on the home screen, nothing to wait for")

        shadowOf(manager).bindAppWidgetId(7, ComponentName(app, StepsTodayWidget::class.java))
        StepsWidgets.update(app, always = true)
        assertNotNull(shadowOf(manager).getViewFor(7), "the home screen got its picture")
        val wake = assertNotNull(alarms.peekNextScheduledAlarm())
        assertEquals(AlarmManager.RTC, wake.type, "the phone is not woken for a widget")
        val at = Calendar.getInstance().apply { timeInMillis = wake.triggerAtMs }
        assertEquals(listOf(0, 0), listOf(at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE)))
        assertTrue(wake.triggerAtMs > System.currentTimeMillis())

        StepsWidgets.sleep(app)
        assertNull(alarms.peekNextScheduledAlarm(), "the last widget is gone")
    }

    @Test
    fun aPlaceOpensInTheMapsAppTheUserChose() {
        shadowOf(app).checkActivities(true)
        // The apps open it from their activity; a test has only the application to start from.
        val place = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=Ring 4")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        assertFalse(ChosenApps.open(app, place, AppJob.Maps), "no app answers: the caller says so")

        // Two apps show places, and the user chose the second.
        for (name in listOf("org.example.maps", "org.example.other")) {
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(name, "$name.Main"))
            shadowOf(app.packageManager).addIntentFilterForActivity(
                ComponentName(name, "$name.Main"),
                android.content.IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("geo") },
            )
        }
        ChosenApps.keep(mapOf(AppJob.Maps.name to "org.example.other/.Main"))
        assertEquals("org.example.other", ChosenApps.of(AppJob.Maps)?.packageName)
        assertTrue(ChosenApps.open(app, place, AppJob.Maps))
        assertEquals("org.example.other", shadowOf(app).nextStartedActivity.`package`)

        // Nothing chosen any more: whatever answers opens it.
        ChosenApps.keep(emptyMap())
        assertNull(ChosenApps.of(AppJob.Maps))
        assertTrue(ChosenApps.open(app, place, AppJob.Maps))
        assertNull(shadowOf(app).nextStartedActivity.`package`)
    }
}
