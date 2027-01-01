package dev.kpui.examples.android

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import dev.kpui.examples.apps.steps.StepFinder

/**
 * Counts steps from the phone's motion, beside its step counter, which leaves out most of a short
 * or slow walk on some phones (measured on the Galaxy S24: 33 and 26 of 100 steps).
 *
 * The accelerometer is on only while the phone is carried: Android's "significant motion" sensor
 * wakes the phone when that begins, and after [STILL_MILLIS] without a walk everything is off
 * again until the next time. In between the processor stays awake, which the accelerometer needs,
 * since it wakes nothing by itself. A screen that shows the steps keeps it on without that.
 *
 * [begin] is called when it begins to look, [found] with steps and the times of the first and the
 * last of them in milliseconds since 1970 and says whether they are a walk: a car that shakes the
 * phone is none, and shall not keep it awake. Both are called on the thread of [handler].
 */
internal class MotionSteps(
    context: Context,
    private val handler: Handler,
    private val recorder: StepRecorder,
    private val begin: () -> Unit,
    private val found: (steps: Int, from: Long, to: Long) -> Boolean,
) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val carried = sensors?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private val awake = context.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kpui:steps")?.apply { setReferenceCounted(false) }
    private val finder = StepFinder()

    private var wanted = false
    private var live = false
    private var looking = false
    private var lookingLive = false
    private var lastStep = 0L

    private val motion = object : TriggerEventListener() {
        // It is told once; asked anew when the phone lies still again.
        override fun onTrigger(event: TriggerEvent) = look()
    }

    private val samples = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val at = event.timestamp / 1_000_000L
            recorder.sample(at, event.values[0], event.values[1], event.values[2])
            val steps = finder.add(at, event.values[0], event.values[1], event.values[2])
            if (steps == 0) return
            val now = SystemClock.elapsedRealtime()
            val boot = System.currentTimeMillis() - now
            val walk = found(steps, boot + finder.from, boot + finder.to)
            recorder.found(finder.from, finder.to, steps, walk)
            if (walk) lastStep = now
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val still = object : Runnable {
        override fun run() {
            if (!looking || live) return
            val left = lastStep + STILL_MILLIS - SystemClock.elapsedRealtime()
            if (left > 0) stayAwake(left) else rest()
        }
    }

    /** Watches for walks or not; [live] while a screen shows the steps. */
    fun watch(on: Boolean, live: Boolean) {
        val was = wanted
        wanted = on && accelerometer != null
        this.live = live && wanted
        when {
            !wanted -> if (was) stop()
            // Whoever closes the screen may walk on.
            this.live || looking -> look()
            !was -> rest()
        }
    }

    /** The phone's counter told of steps, so it is carried, whatever the motion sensor thinks. */
    fun stepped() {
        if (!looking) look()
    }

    private fun look() {
        if (!wanted) return
        val first = !looking
        if (first || lookingLive != live) {
            if (looking) sensors?.unregisterListener(samples)
            looking = sensors?.registerListener(samples, accelerometer, SAMPLE_MICROS, if (live) 0 else BATCH_MICROS, handler) == true
            lookingLive = live
            lastStep = SystemClock.elapsedRealtime()
        }
        if (first) {
            finder.reset()
            recorder.begin()
            begin()
        }
        handler.removeCallbacks(still)
        if (live) release() else stayAwake(STILL_MILLIS)
    }

    // The lock lets go by itself a little later, should the handler never come to it.
    private fun stayAwake(millis: Long) {
        awake?.acquire(millis + 10_000L)
        handler.postDelayed(still, millis)
    }

    private fun release() {
        if (awake?.isHeld == true) awake.release()
    }

    private fun rest() {
        stop()
        if (carried != null) sensors?.requestTriggerSensor(motion, carried)
    }

    private fun stop() {
        handler.removeCallbacks(still)
        sensors?.unregisterListener(samples)
        if (carried != null) sensors?.cancelTriggerSensor(motion, carried)
        looking = false
        recorder.end()
        release()
    }

    private companion object {
        const val SAMPLE_MICROS = 20_000
        const val BATCH_MICROS = 2_000_000

        /** How long nobody steps until the phone counts as put away. */
        const val STILL_MILLIS = 60_000L
    }
}
