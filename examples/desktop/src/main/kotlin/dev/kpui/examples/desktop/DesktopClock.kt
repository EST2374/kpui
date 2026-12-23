package dev.kpui.examples.desktop

import dev.kpui.examples.apps.clock.ClockModel
import dev.kpui.examples.apps.clock.ClockPlatform
import dev.kpui.examples.apps.clock.ClockTime
import java.awt.Toolkit
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.TimeZone
import javax.swing.Timer

/** The computer's time and zone; 24 hours where its language writes times so. */
object SystemClockTime : ClockTime {
    override fun now(): Long = System.currentTimeMillis()

    override val zone: TimeZone get() = TimeZone.getDefault()

    override val is24Hour: Boolean =
        (DateFormat.getTimeInstance(DateFormat.SHORT) as? SimpleDateFormat)?.toPattern()?.contains('H') ?: true
}

/**
 * The clock's platform on the desktop: it wakes [model] with timers of the UI thread, so an
 * alarm or the timer's end only comes while the program runs, and it rings with the system's
 * beep, once a second, whatever sound the alarm names.
 */
class DesktopClockPlatform : ClockPlatform {
    /** The clock to wake; set once it is made, which needs this platform first. */
    var model: ClockModel? = null

    private var alarm: Timer? = null
    private var timer: Timer? = null
    private var beeps: Timer? = null

    override fun wakeForAlarm(at: Long?) {
        alarm?.stop()
        alarm = at?.let(::wake)
    }

    override fun wakeForTimer(at: Long?) {
        timer?.stop()
        timer = at?.let(::wake)
    }

    override fun ring(sound: String?, vibrate: Boolean) {
        beeps?.stop()
        Toolkit.getDefaultToolkit().beep()
        beeps = Timer(1000) { Toolkit.getDefaultToolkit().beep() }.apply { start() }
    }

    override fun silence() {
        beeps?.stop()
        beeps = null
    }

    /** Ends the wakes and the ringing: the clock's window was closed. */
    fun close() {
        alarm?.stop()
        timer?.stop()
        silence()
    }

    // A Swing timer counts in an Int of milliseconds; a wake further off than that is set again when it comes.
    private fun wake(at: Long): Timer {
        val wait = (at - System.currentTimeMillis()).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        return Timer(wait) { model?.fire() }.apply {
            isRepeats = false
            start()
        }
    }
}
