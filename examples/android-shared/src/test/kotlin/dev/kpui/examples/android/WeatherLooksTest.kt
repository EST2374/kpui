package dev.kpui.examples.android

import android.Manifest
import android.app.Application
import android.content.Intent
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.os.Looper
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.weather.NoticeChoices
import dev.kpui.examples.apps.weather.SampleWeather
import dev.kpui.examples.apps.weather.WeatherModel
import dev.kpui.examples.apps.weather.WeatherNotices
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import android.app.Notification as SystemNotification

/**
 * What the weather's notifications ask of Android (WeatherLooks.kt): which looks are planned for
 * which choices and how sparing they are, and what a notification is once it is Android's. When
 * Android then really starts a look, in Doze and with a saver on, and what that costs the
 * battery, is the phone's (docs/ANDROID-TESTING.md).
 */
@OptIn(ExperimentalKpuiApi::class)
@RunWith(RobolectricTestRunner::class)
class WeatherLooksTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val jobs = app.getSystemService(JobScheduler::class.java)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = TimeZone.getDefault()

    @BeforeTest
    fun start() {
        // The sample's noon is noon on this phone.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        WeatherNotices.keep(Kpui.settings("weather"), NoticeChoices())
        jobs.cancelAll()
        // As the app's manifest asks for them; this library's own, which the simulation reads, has neither.
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_NETWORK_STATE, Manifest.permission.RECEIVE_BOOT_COMPLETED)
    }

    @AfterTest
    fun end() {
        TimeZone.setDefault(zone)
    }

    @Test
    fun nothingIsPlannedUntilANotificationIsTurnedOn() {
        WeatherLooks.plan(app)
        assertTrue(jobs.allPendingJobs.isEmpty(), "the app costs nothing in the background as it comes")
    }

    @Test
    fun rainAndWarningsLookOnceAnHourWithANetworkAndNotOnALowBattery() {
        WeatherLooks.plan(app, NoticeChoices(rain = true))
        val watch = assertNotNull(jobs.getPendingJob(WeatherLooks.WATCH))
        assertTrue(watch.isPeriodic)
        assertEquals(3_600_000L, watch.intervalMillis)
        assertEquals(20 * 60_000L, watch.flexMillis, "in the last third of each hour, so two looks are about an hour apart")
        assertEquals(JobInfo.NETWORK_TYPE_ANY, watch.networkType, "no look without a network, which would only fail")
        assertTrue(watch.isRequireBatteryNotLow)
        assertTrue(watch.isPersisted, "it is there again after the phone was started anew")
        assertNull(jobs.getPendingJob(WeatherLooks.DAILY), "the day's weather is off")

        // Planned again, as when the app opens: the hour that is running is not begun anew.
        WeatherLooks.plan(app, NoticeChoices(rain = true, warnings = true))
        assertEquals(1, jobs.allPendingJobs.size)

        WeatherLooks.plan(app, NoticeChoices())
        assertTrue(jobs.allPendingJobs.isEmpty(), "turned off, nothing looks any more")
    }

    @Test
    fun anAppWithoutThePermissionsForItLooksAllTheSameAndDoesNotFall() {
        // Android throws at a job that waits for a network or outlives a restart from an app whose
        // manifest lacks the permission for it (seen on a Galaxy S24 with an app of the weather alone).
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_NETWORK_STATE, Manifest.permission.RECEIVE_BOOT_COMPLETED)
        WeatherLooks.plan(app, NoticeChoices(summary = true, rain = true))
        val watch = assertNotNull(jobs.getPendingJob(WeatherLooks.WATCH))
        assertEquals(JobInfo.NETWORK_TYPE_NONE, watch.networkType)
        assertTrue(!watch.isPersisted)
        assertNotNull(jobs.getPendingJob(WeatherLooks.DAILY))
    }

    @Test
    fun aTapOnANotificationAsksForTheWeatherNotThePageTheAppWasLeftOn() {
        WeatherLooks.notifications(app).post(
            dev.kpui.Notification(WeatherNotices.SUMMARY, WeatherNotices.summaryChannel, "Vienna: 4°, partly cloudy", "Today 1° to 9°."),
        )
        val opens = shadowOf(shadowOf(manager).allNotifications.single().contentIntent).savedIntent
        assertEquals(WeatherActivity::class.java.name, opens.component?.className)
        assertTrue(opens.getBooleanExtra(WeatherLooks.SHOW_WEATHER, false))
        // Reaches the activity that is open as a new intent, instead of only bringing it to the front.
        val flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        assertEquals(flags, opens.flags and flags)
    }

    @Test
    fun theDaysWeatherLooksOnceAtItsHour() {
        val now = System.currentTimeMillis()
        // An hour from now by the phone's clock.
        val at = ((WeatherNotices.minuteOfDay(now, 0) + 60) % (24 * 60))
        val choices = NoticeChoices(summary = true, summaryAt = at)
        WeatherNotices.keep(Kpui.settings("weather"), choices)
        WeatherLooks.plan(app, choices)
        val daily = assertNotNull(jobs.getPendingJob(WeatherLooks.DAILY))
        assertTrue(!daily.isPeriodic, "one look, planned anew after it")
        assertTrue(daily.minLatencyMillis in 58 * 60_000L..60 * 60_000L, "waits ${daily.minLatencyMillis / 60_000} minutes")
        assertEquals(JobInfo.NETWORK_TYPE_ANY, daily.networkType)
        assertNull(jobs.getPendingJob(WeatherLooks.WATCH), "nothing looks through the day for it")

        WeatherLooks.plan(app, NoticeChoices())
        assertNull(jobs.getPendingJob(WeatherLooks.DAILY))
    }

    @Test
    fun turnedOnInItsHoursTheDaysWeatherComesAtOnceAndAFailedLookWaits() {
        val now = System.currentTimeMillis()
        // Its hour was an hour ago and nothing was told today.
        val choices = NoticeChoices(summary = true, summaryAt = ((WeatherNotices.minuteOfDay(now, 0) - 60).mod(24 * 60)))
        WeatherNotices.keep(Kpui.settings("weather"), choices)
        WeatherLooks.plan(app, choices)
        assertEquals(0L, assertNotNull(jobs.getPendingJob(WeatherLooks.DAILY)).minLatencyMillis, "whoever turns it on sees what they asked for")

        // A look ended and it is still to tell: no forecast came. Not again at once, in a circle.
        WeatherLooks.plan(app, choices, after = true)
        assertEquals(20 * 60_000L, assertNotNull(jobs.getPendingJob(WeatherLooks.DAILY)).minLatencyMillis)
    }

    @Test
    fun theDaysWeatherBecomesANotificationOfTheWeatherAndIsToldOnce() {
        val noon = SampleDates.DEC_6_2026_NOON
        val settings = SettingsStore.inMemory()
        val model = WeatherModel(SampleWeather { noon }, settings, clock = { noon })
        try {
            model.add(SampleWeather.PLACES[0])
            repeat(50) {
                shadowOf(Looper.getMainLooper()).idle()
                if (model.loading.isNotEmpty()) Thread.sleep(20)
            }
            assertNotNull(model.forecasts[SampleWeather.PLACES[0].id], "the sample's forecast came")
            model.useNotices(NoticeChoices(summary = true, summaryAt = 12 * 60))

            // The phone does not let the app yet: nothing is shown, and nothing counts as told.
            shadowOf(manager).setNotificationsEnabled(false)
            WeatherLooks.tell(app, model)
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
            shadowOf(manager).setNotificationsEnabled(true)

            WeatherLooks.tell(app, model)
            val shown = shadowOf(manager).allNotifications.single()
            val title = shown.extras.getCharSequence(SystemNotification.EXTRA_TITLE).toString()
            assertTrue(title.startsWith(SampleWeather.PLACES[0].name + ": "), title)
            assertTrue(shown.extras.getCharSequence(SystemNotification.EXTRA_TEXT).toString().startsWith("Today "))
            assertEquals(WeatherNotices.summaryChannel.id, shown.channelId)
            assertEquals("The day's weather", manager.getNotificationChannel(shown.channelId).name.toString(), "each kind can be silenced by itself in Android's settings")

            // The widgets fetch every half hour and ask each time: nothing comes twice.
            assertEquals(1, shadowOf(manager).allNotifications.size)
            manager.cancelAll()
            WeatherLooks.tell(app, model)
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        } finally {
            model.release()
        }
    }

    @Test
    fun whatIsTurnedOffLeavesTheScreen() {
        val settings = SettingsStore.inMemory()
        val model = WeatherModel(SampleWeather { SampleDates.DEC_6_2026_NOON }, settings, planner = WeatherLooks.planner(app))
        try {
            model.useNotices(NoticeChoices(summary = true, rain = true))
            assertEquals(2, jobs.allPendingJobs.size, "the model plans the looks its choices need")
            WeatherLooks.notifications(app).post(
                dev.kpui.Notification(WeatherNotices.RAIN, WeatherNotices.rainChannel, "Rain from around 15:45", "Vienna: in about 45 minutes."),
            )
            assertEquals(1, shadowOf(manager).allNotifications.size)

            model.useNotices(NoticeChoices(summary = true))
            assertTrue(shadowOf(manager).allNotifications.isEmpty(), "a word about rain does not stay once rain is turned off")
            assertNull(jobs.getPendingJob(WeatherLooks.WATCH))
            assertNotNull(jobs.getPendingJob(WeatherLooks.DAILY))
        } finally {
            model.release()
        }
    }
}
