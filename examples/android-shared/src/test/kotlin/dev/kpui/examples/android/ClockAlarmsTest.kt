package dev.kpui.examples.android

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import dev.kpui.Kpui
import dev.kpui.examples.apps.clock.Alarm
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * How the clock asks Android to wake it (ClockAndroid.kt): the next alarm as an alarm clock,
 * which rings in Doze and shows in the status bar, the timer's end as an exact alarm, and
 * neither once they are taken back. Whether the phone then really rings is the emulator's and
 * the phone's to show (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class ClockAlarmsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val platform = AndroidClockPlatform(app)

    @Test
    fun theNextAlarmIsAnAlarmClock() {
        val at = System.currentTimeMillis() + 8 * 3_600_000L
        platform.wakeForAlarm(at)
        val set = assertNotNull(alarms.peekNextScheduledAlarm())
        assertEquals(at, set.triggerAtMs)
        assertEquals(at, assertNotNull(set.alarmClockInfo, "shown in the status bar and on the lock screen").triggerTime)

        // A changed alarm takes the place of the one before, not a second one beside it.
        platform.wakeForAlarm(at + 60_000)
        assertEquals(listOf(at + 60_000), alarms.scheduledAlarms.map { it.triggerAtMs })

        platform.wakeForAlarm(null)
        assertNull(alarms.peekNextScheduledAlarm(), "no alarm on: nothing wakes the phone")
    }

    @Test
    fun aTimerEndsBesideTheAlarm() {
        val alarm = System.currentTimeMillis() + 3_600_000L
        val timer = System.currentTimeMillis() + 180_000L
        platform.wakeForAlarm(alarm)
        platform.wakeForTimer(timer)
        assertEquals(listOf(timer, alarm), alarms.scheduledAlarms.map { it.triggerAtMs }.sorted())
        assertEquals(AlarmManager.RTC_WAKEUP, alarms.scheduledAlarms.first { it.triggerAtMs == timer }.type)

        platform.wakeForTimer(null)
        assertEquals(listOf(alarm), alarms.scheduledAlarms.map { it.triggerAtMs }, "the alarm stays when the timer is stopped")
    }

    @Test
    fun anAlarmThatFellIntoTheStartOfThePhoneRingsFromAWakeOfItsOwn() {
        val due = Calendar.getInstance().apply {
            add(Calendar.MINUTE, -2)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val alarm = Alarm(1, due.get(Calendar.HOUR_OF_DAY), due.get(Calendar.MINUTE), label = "Up")
        Kpui.settings("clock").setLines("alarms", listOf(alarm.line()))

        ClockReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertNull(shadowOf(app).nextStartedService, "Android lets nothing play from the broadcast of the start")
        val wake = assertNotNull(alarms.peekNextScheduledAlarm())
        assertEquals(due.timeInMillis, wake.triggerAtMs, "a time that has passed: Android wakes the app at once")

        val intent = shadowOf(assertNotNull(wake.operation)).savedIntent
        assertEquals(ClockReceiver.ALARM, intent.action)
        ClockReceiver().onReceive(app, intent)
        assertEquals(ClockRinger::class.java.name, assertNotNull(shadowOf(app).nextStartedService, "it rings").component?.className)
    }
}
