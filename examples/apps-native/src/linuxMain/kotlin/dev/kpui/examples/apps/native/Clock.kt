package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.Notification
import dev.kpui.NotificationHost
import dev.kpui.RecordedNotifications
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockPlatform
import dev.kpui.examples.apps.clock.ClockTime
import dev.kpui.examples.apps.clock.ClockView
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.systemClock
import dev.kpui.examples.platform.systemZone
import dev.kpui.native.NativeNotifications
import dev.kpui.native.application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.posix.setenv
import platform.posix.system

/**
 * The clock: alarms, the time in other cities, a stopwatch and a timer. The zones are the system's
 * own, read from its zone files (examples/platform). An alarm and the timer's end come while the
 * program runs, as in the JVM's desktop app, whose alarms and cities these are too; what rings is
 * also a notification of the desktop, with its buttons.
 */
fun clock(@Suppress("UNUSED_PARAMETER") args: Array<String>) {
    prepare()
    val shown = NativeNotifications.install("kpui-clock", "Clock", icon = "alarm-symbolic")
    application {
        // Made in here: the platform counts on the UI thread, which is there from now on.
        val platform = LinuxClock(CoroutineScope(Kpui.uiDispatcher))
        val model = ClockModel(Kpui.settings("clock"), LinuxTime, platform, if (shown) DesktopsNotifications else RecordedNotifications())
        platform.model = model
        for (channel in listOf(ClockModel.ringingChannel, ClockModel.running)) {
            Kpui.notifications.onResponse(channel.id) { model.respond(it) }
        }
        window(title = "Clock", width = 420, height = 820) { ClockView(model) }.onClosed = {
            model.pause()
            platform.close()
            model.release()
        }
        model.refresh()
        model.resume()
    }
}

/** The computer's time, the zone it is set to now, and its locale's way of writing the time. */
internal object LinuxTime : ClockTime {
    override fun now(): Long = systemClock.now()
    override val zone: Zone get() = systemZone
    override val is24Hour: Boolean get() = !systemClock.twelveHours
}

private object DesktopsNotifications : NotificationHost {
    override fun post(notification: Notification) = Kpui.notifications.post(notification)
    override fun cancel(id: String) = Kpui.notifications.cancel(id)
}

/**
 * The clock's platform in a program for Linux: it wakes [model] from the UI thread, so an alarm or
 * the timer's end only comes while the program runs, and it rings with the desktop's own sound for
 * an alarm, through whichever of the usual programs is there to play it; an alarm that names another
 * sound rings with that one all the same.
 */
internal class LinuxClock(private val scope: CoroutineScope, private val play: () -> Unit = ::playAlarmSound) : ClockPlatform {
    /** The clock to wake; set once it is made, which needs this platform first. */
    var model: ClockModel? = null

    private var alarm: Job? = null
    private var timer: Job? = null
    private var rings: Job? = null

    override fun wakeForAlarm(at: Long?) {
        alarm?.cancel()
        alarm = at?.let(::wake)
    }

    override fun wakeForTimer(at: Long?) {
        timer?.cancel()
        timer = at?.let(::wake)
    }

    override fun ring(sound: String?, vibrate: Boolean) {
        rings?.cancel()
        rings = scope.launch {
            val end = systemClock.now() + ClockModel.RING_MINUTES * 60_000L
            while (systemClock.now() < end) {
                if (sound != Alarm.SILENT) play()
                delay(RING_EVERY)
            }
            // Nobody answered: an alarm counts as missed, as on a phone.
            model?.ringTimedOut()
        }
    }

    override fun silence() {
        rings?.cancel()
        rings = null
    }

    /** Ends the wakes and the ringing: the clock's window was closed. */
    fun close() = scope.cancel()

    private fun wake(at: Long): Job = scope.launch {
        // In steps, looking at the clock after each: a wait is not counted on while the computer sleeps,
        // and the clock may be set.
        while (true) {
            val left = at - systemClock.now()
            if (left <= 0) break
            delay(minOf(left, LONGEST_WAIT))
        }
        model?.fire()
    }

    private companion object {
        const val RING_EVERY = 2_500L
        const val LONGEST_WAIT = 30_000L
    }
}

/**
 * Plays the desktop's sound for an alarm once, without waiting for it: by libcanberra's player, which
 * knows the user's sound theme, or PipeWire's or PulseAudio's with the file every desktop has. Where
 * none of them is there, the alarm rings without a sound, on the screen and as a notification.
 */
private fun playAlarmSound() {
    setenv("KPUI_SOUND", "/usr/share/sounds/freedesktop/stereo/alarm-clock-elapsed.oga", 1)
    system("{ canberra-gtk-play -i alarm-clock-elapsed || pw-play \"\$KPUI_SOUND\" || paplay \"\$KPUI_SOUND\"; } >/dev/null 2>&1 &")
}
